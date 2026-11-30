package dev.ollamobile.core.api

import dev.ollamobile.core.engine.EngineInfo
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.PromptStats
import dev.ollamobile.core.engine.SessionStats
import dev.ollamobile.core.engine.StopReason
import dev.ollamobile.core.runtime.GenerateRequest
import dev.ollamobile.core.runtime.ModelSummary
import dev.ollamobile.core.runtime.PullEvent
import dev.ollamobile.core.runtime.RuntimePhase
import dev.ollamobile.core.runtime.RuntimeState
import dev.ollamobile.core.runtime.RuntimeGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/**
 * Gateway used by API tests. Generates a scripted token stream.
 */
class FakeGateway : RuntimeGateway {

    val summaries = mutableListOf(
        ModelSummary(
            name = "qwen2.5:0.5b-q4-k-m",
            displayName = "Qwen 0.5B",
            sizeBytes = 397_000_000,
            digest = "sha256:abcd",
            modifiedAtEpochMs = 1_700_000_000_000,
            architecture = "qwen2",
            quantization = "Q4_K_M",
            parameterSize = "0.49B",
            contextTrain = 32768,
        ),
    )

    var tokenPieces = listOf("Hello", ", ", "world", "!")
    var failGenerate = false
    var pulled = false

    private val loaded = RuntimeState(
        phase = RuntimePhase.Loaded(
            modelName = "qwen2.5:0.5b-q4-k-m",
            actualContext = 2048,
            info = EngineInfo(
                name = "Qwen", architecture = "qwen2", quantization = "Q4_K_M",
                fileSize = 397_000_000, tensorSize = 397_000_000,
                nCtxTrain = 32768, nLayer = 24, nEmbd = 896, nHead = 14,
                actualCtx = 2048, nParams = 494_000_000, hasTemplate = true,
                mmap = true, backend = "llama.cpp-cpu",
            ),
            keepAliveUntil = null,
            mmap = true,
        ),
    )

    override val state: MutableStateFlow<RuntimeState> = MutableStateFlow(loaded)

    override suspend fun listModels(): List<ModelSummary> = summaries

    override suspend fun loadModel(name: String, params: EngineLoadParams): Result<Unit> =
        if (summaries.any { it.name == name }) Result.success(Unit)
        else Result.failure(NoSuchElementException("model '$name' not found"))

    override suspend fun unloadModel() {
        state.value = RuntimeState()
    }

    override suspend fun deleteModel(name: String): Result<Unit> {
        val removed = summaries.removeAll { it.name == name }
        return if (removed) Result.success(Unit)
        else Result.failure(NoSuchElementException("model '$name' not found"))
    }

    override suspend fun copyModel(source: String, destination: String): Result<Unit> {
        val src = summaries.firstOrNull { it.name == source }
            ?: return Result.failure(NoSuchElementException("model '$source' not found"))
        summaries += src.copy(name = destination, displayName = src.displayName)
        return Result.success(Unit)
    }

    override fun pull(catalogName: String): Flow<PullEvent> = flow {
        if (catalogName == "qwen2.5:0.5b-q4-k-m") {
            emit(PullEvent.Status("pulling manifest"))
            emit(PullEvent.Done)
            pulled = true
        } else {
            emit(PullEvent.Failed("model '$catalogName' not found in catalog"))
        }
    }

    override fun generate(request: GenerateRequest): Flow<GenerationEvent> = flow {
        if (failGenerate) {
            emit(GenerationEvent.Failed(IllegalStateException("boom")))
            return@flow
        }
        emit(GenerationEvent.PromptEvaluated(PromptStats(tokens = 12, durationNs = 1_000_000)))
        val cap = if (request.sampling.numPredict > 0) request.sampling.numPredict else tokenPieces.size
        var emitted = 0
        for (piece in tokenPieces) {
            if (emitted >= cap) break
            emit(GenerationEvent.TokenDelta(piece))
            emitted++
        }
        emit(
            GenerationEvent.Done(
                stopReason = if (emitted == cap && cap < tokenPieces.size) StopReason.LENGTH else StopReason.STOP,
                stats = SessionStats(
                    promptEvalCount = 12,
                    promptEvalDurationNs = 1_000_000,
                    evalCount = emitted.toLong(),
                    evalDurationNs = 500_000_000,
                ),
                generatedTokens = emitted,
            ),
        )
    }
}
