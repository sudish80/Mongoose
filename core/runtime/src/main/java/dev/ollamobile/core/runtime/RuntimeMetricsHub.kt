package dev.ollamobile.core.runtime

import dev.ollamobile.core.engine.GenerationEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live generation metrics shared by the UI. The Chat screen consumes the
 * generation flow and reports events here; the Runtime screen observes the
 * summaries and the sliding token rate. All values are measured — when
 * nothing has run yet the flows expose null / 0.0.
 */
class RuntimeMetricsHub {

    private val _lastGeneration = MutableStateFlow<GenerationSummary?>(null)
    val lastGeneration: StateFlow<GenerationSummary?> = _lastGeneration.asStateFlow()

    private val _tokenRate = MutableStateFlow(0.0)
    val tokenRate: StateFlow<Double> = _tokenRate.asStateFlow()

    @Volatile
    private var streamStartMs = 0L

    @Volatile
    private var streamTokens = 0

    fun onEvent(event: GenerationEvent) {
        when (event) {
            is GenerationEvent.TokenDelta -> {
                val now = System.currentTimeMillis()
                val start = streamStartMs
                if (start == 0L) streamStartMs = now
                streamTokens++
                val elapsed = now - start
                if (elapsed >= 500) {
                    _tokenRate.value = streamTokens * 1000.0 / elapsed
                }
            }
            is GenerationEvent.Done -> {
                val summary = GenerationSummary(
                    promptEvalCount = event.stats.promptEvalCount.toInt(),
                    promptEvalDurationNs = event.stats.promptEvalDurationNs,
                    evalCount = event.generatedTokens,
                    evalDurationNs = event.stats.evalDurationNs,
                    stopReason = event.stopReason.name,
                )
                _lastGeneration.value = summary
                _tokenRate.value = summary.evalTps
                streamTokens = 0
                streamStartMs = 0L
            }
            is GenerationEvent.PromptEvaluated -> Unit
            is GenerationEvent.Failed -> {
                streamTokens = 0
                streamStartMs = 0L
            }
        }
    }

    fun reset() {
        _lastGeneration.value = null
        _tokenRate.value = 0.0
        streamTokens = 0
        streamStartMs = 0L
    }
}
