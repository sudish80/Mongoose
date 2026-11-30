package dev.ollamobile.app.ui.screens.runtime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.app.ui.CpuFeatures
import dev.ollamobile.app.ui.formatDurationMs
import dev.ollamobile.core.runtime.RuntimePhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RuntimeUiState(
    val phase: RuntimePhase = RuntimePhase.Idle,
    val activeRequests: Int = 0,
    val tps: Double = 0.0,
    val promptTokens: Int = 0,
    val evalTokens: Int = 0,
    val contextUsed: Int = 0,
    val contextTotal: Int = 0,
    val memoryUsedBytes: Long = 0,
    val memoryTotalBytes: Long = 0,
    val keepAliveRemainingMs: Long? = null,
    val cpuLabel: String = "NEON",
    val threads: Int = 0,
    val backend: String = "CPU",
    val warningLine: String? = null,
) {
    val statusText: String
        get() = when (phase) {
            is RuntimePhase.Loaded -> if (activeRequests > 0) "Generating" else "Ready"
            is RuntimePhase.Loading -> "Loading"
            RuntimePhase.Idle -> "Idle"
        }

    val statusActive: Boolean
        get() = phase is RuntimePhase.Loaded || phase is RuntimePhase.Loading
}

class RuntimeViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(RuntimeUiState())
    val ui: StateFlow<RuntimeUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            app.runtime.state.collect { state ->
                val loaded = state.phase as? RuntimePhase.Loaded
                _ui.update {
                    it.copy(
                        phase = state.phase,
                        activeRequests = state.activeRequests,
                        contextTotal = loaded?.actualContext ?: it.contextTotal,
                        backend = loaded?.info?.backend ?: "CPU",
                        keepAliveRemainingMs = loaded?.keepAliveUntil?.let { k -> (k - System.currentTimeMillis()).coerceAtLeast(0) },
                    )
                }
            }
        }

        viewModelScope.launch {
            app.runtime.metrics.tokenRate.collect { tps ->
                _ui.update { it.copy(tps = tps) }
            }
        }

        viewModelScope.launch {
            app.runtime.metrics.lastGeneration.collect { summary ->
                if (summary != null) {
                    _ui.update {
                        it.copy(
                            promptTokens = summary.promptEvalCount,
                            evalTokens = summary.evalCount,
                            contextUsed = summary.contextTokens,
                            tps = summary.evalTps,
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            val cpu = CpuFeatures.detect()
            val params = app.settings.engineLoadParams()
            _ui.update { it.copy(cpuLabel = cpu.label, threads = params.resolvedThreads) }
        }

        viewModelScope.launch {
            while (true) {
                val mem = app.monitor.memory()
                val proc = app.monitor.processMemory()
                val used = proc.rssBytes
                val total = mem.totalRamBytes

                val loaded = _ui.value.phase as? RuntimePhase.Loaded
                val estimate = loaded?.let {
                    app.engine.estimateMemory(it.info.fileSize, dev.ollamobile.core.engine.EngineLoadParams(contextLength = it.actualContext), it.info)
                }
                val warn = when {
                    estimate == null -> null
                    mem.availableRamBytes > 0 && estimate.totalBytes > 0.7 * mem.availableRamBytes ->
                        "Memory estimate ${formatM(estimate.totalBytes)} may not fit in available RAM (${formatM(mem.availableRamBytes)})."
                    else -> null
                }

                _ui.update { it.copy(memoryUsedBytes = used, memoryTotalBytes = total, warningLine = warn) }
                delay(1000)
            }
        }
    }

    private fun formatM(bytes: Long): String =
        if (bytes <= 0) "—" else String.format("%.0f MB", bytes / 1_000_000.0)

    fun unload() {
        viewModelScope.launch { app.runtime.unloadModel() }
    }

    fun keepAliveLabel(): String {
        val ms = _ui.value.keepAliveRemainingMs
        return if (ms == null) "—" else formatDurationMs(ms)
    }
}
