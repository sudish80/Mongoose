package dev.ollamobile.core.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

sealed interface GenerationEvent {
    data class PromptEvaluated(val stats: PromptStats) : GenerationEvent
    data class TokenDelta(val text: String) : GenerationEvent

    data class Done(
        val stopReason: StopReason,
        val stats: SessionStats,
        val generatedTokens: Int,
    ) : GenerationEvent

    data class Failed(val exception: Throwable) : GenerationEvent
}

enum class StopReason { STOP, LENGTH, CANCELLED }

/**
 * Engine-agnostic streaming generation loop:
 *
 *  - tokenizes the prompt and runs the (batched) prompt decode
 *  - samples tokens one at a time, detokenizing each piece
 *  - matches `stop` sequences on the accumulated text (multi-token safe) and
 *    truncates exactly at the stop boundary
 *  - enforces `num_predict` (and a hard safety cap)
 *  - cooperates with [GenerationSession.cancel] and coroutine cancellation
 *
 * The native engine does not know about stop strings or token caps; this
 * pipeline makes those behaviors uniform across backends. It is unit-tested
 * against a fake session.
 */
object GeneratePipeline {

    /** Hard cap when num_predict is -1 (model speaks forever otherwise). */
    const val MAX_UNBOUNDED_PREDICT = 4096

    fun generate(
        engine: LoadedEngine,
        prompt: String,
        sampling: SamplingParams,
    ): Flow<GenerationEvent> = flow {
        val session = engine.startSession(sampling)
        var finished = false
        try {
            val tokens = engine.tokenize(prompt)
            if (tokens.isEmpty()) {
                emit(GenerationEvent.Done(StopReason.STOP, session.stats, 0))
                finished = true
                return@flow
            }

            emit(GenerationEvent.PromptEvaluated(session.processPrompt(tokens)))

            val maxPredict = if (sampling.numPredict > 0) sampling.numPredict else MAX_UNBOUNDED_PREDICT
            val maxStopLen = sampling.stop.maxOfOrNull { it.length } ?: 0
            val buf = StringBuilder()
            var predicted = 0

            while (predicted < maxPredict && !finished) {
                currentCoroutineContext().ensureActive()
                if (session.cancelled) {
                    emit(GenerationEvent.Done(StopReason.CANCELLED, session.stats, predicted))
                    finished = true
                    break
                }

                val token = session.sampleNext()
                if (token == engine.eosToken || token < 0) {
                    emit(GenerationEvent.Done(StopReason.STOP, session.stats, predicted))
                    finished = true
                    break
                }

                val piece = engine.detokenize(listOf(token))
                session.accept(token)
                predicted++
                buf.append(piece)

                if (maxStopLen == 0) {
                    emit(GenerationEvent.TokenDelta(buf.toString()))
                    buf.setLength(0)
                } else {
                    // Flush a safe prefix: keep at most maxStopLen-1 chars so a
                    // multi-token stop sequence can still be detected.
                    while (buf.length > maxStopLen) {
                        val keep = maxStopLen - 1
                        val flushLen = buf.length - keep
                        emit(GenerationEvent.TokenDelta(buf.substring(0, flushLen)))
                        buf.delete(0, flushLen)
                    }
                    for (s in sampling.stop) {
                        if (s.isNotEmpty() && buf.length >= s.length && buf.endsWith(s)) {
                            val keep = buf.length - s.length
                            if (keep > 0) {
                                emit(GenerationEvent.TokenDelta(buf.substring(0, keep)))
                            }
                            buf.setLength(0)
                            emit(GenerationEvent.Done(StopReason.STOP, session.stats, predicted))
                            finished = true
                            break
                        }
                    }
                }
            }

            if (!finished) {
                // Flush anything still buffered (maxPredict exhausted).
                if (buf.isNotEmpty()) {
                    emit(GenerationEvent.TokenDelta(buf.toString()))
                    buf.setLength(0)
                }
                val reason = if (session.cancelled) StopReason.CANCELLED else StopReason.LENGTH
                emit(GenerationEvent.Done(reason, session.stats, predicted))
                finished = true
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!finished) {
                emit(GenerationEvent.Failed(e))
                finished = true
            }
        } finally {
            // Always stop the native decode loop and release the context.
            runCatching { session.cancel() }
            runCatching { session.close() }
        }
    }
}
