package dev.ollamobile.app

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.SamplingParams
import dev.ollamobile.core.runtime.GenerateRequest
import dev.ollamobile.core.runtime.RuntimePhase
import dev.ollamobile.core.runtime.RuntimeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class DebugUiState(
    val modelPath: String = "",
    val importedModels: List<String> = emptyList(),
    val rpmState: RuntimeState = RuntimeState(),
    val loading: Boolean = false,
    val loadMessage: String? = null,
    val prompt: String = "",
    val isGenerating: Boolean = false,
    val output: String = "",
    val outputEvents: Int = 0,
    val tokensPerSecond: Double = 0.0,
    val serverRunning: Boolean = false,
    val serverPort: Int = 0,
    val lastError: String? = null,
)

/**
 * Milestone 1 debug view model. It exercises the full runtime path:
 * install → load → generate → stop → unload, plus the API server for the
 * adb-forward smoke tests.
 */
class DebugViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(DebugUiState())
    val ui: StateFlow<DebugUiState> = _ui.asStateFlow()

    private var generationJob: Job? = null

    init {
        refreshModels()
    }

    fun refreshModels() {
        viewModelScope.launch {
            val names = app.runtime.listModels().map { it.name }
            _ui.update { it.copy(importedModels = names) }
        }
    }

    fun setPrompt(value: String) {
        _ui.update { it.copy(prompt = value) }
    }

    fun setModelPath(value: String) {
        _ui.update { it.copy(modelPath = value) }
    }

    fun importViaUri(uri: Uri) {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, loadMessage = "Importing…") }
            runCatching { app.importer.importUri(uri) }
                .onSuccess { model ->
                    _ui.update {
                        it.copy(
                            loading = false,
                            modelPath = model.path,
                            loadMessage = "Imported ${model.name} (${model.sizeBytes / 1_000_000} MB)",
                        )
                    }
                    refreshModels()
                }
                .onFailure { e ->
                    _ui.update {
                        it.copy(loading = false, loadMessage = "Import failed: ${e.message}")
                    }
                }
        }
    }

    fun importPath(path: String) {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, loadMessage = "Importing $path…") }
            runCatching { app.importer.importPath(path) }
                .onSuccess { model ->
                    _ui.update {
                        it.copy(
                            loading = false,
                            modelPath = model.path,
                            loadMessage = "Imported ${model.name}",
                        )
                    }
                    refreshModels()
                }
                .onFailure { e ->
                    _ui.update { it.copy(loading = false, loadMessage = "Import failed: ${e.message}") }
                }
        }
    }

    fun loadModel() {
        val path = _ui.value.modelPath.trim()
        if (path.isEmpty()) return
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, loadMessage = "Loading $path…") }
            val result = app.engine.load(
                dev.ollamobile.core.engine.LoadRequest(path, EngineLoadParams()),
            )
            when (result) {
                is dev.ollamobile.core.engine.EngineLoadResult.Success -> {
                    _ui.update {
                        it.copy(
                            loading = false,
                            loadMessage = buildString {
                                append("Loaded ")
                                append(result.engine.info.name.ifEmpty { "model" })
                                append(" (ctx ${result.actualContext}, ")
                                append(result.engine.info.quantization)
                                append(")")
                            },
                        )
                    }
                }
                is dev.ollamobile.core.engine.EngineLoadResult.Failure -> {
                    _ui.update {
                        it.copy(loading = false, loadMessage = "Load failed: ${result.message}")
                    }
                }
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            app.runtime.unloadModel()
            app.engine.unload()
            _ui.update { it.copy(loadMessage = "Unloaded") }
        }
    }

    fun generate() {
        val prompt = _ui.value.prompt.trim()
        if (prompt.isEmpty()) return
        if (generationJob?.isActive == true) return

        _ui.update { it.copy(isGenerating = true, output = "", outputEvents = 0, lastError = null) }

        val req = GenerateRequest(
            modelName = _ui.value.importedModels.firstOrNull()
                ?: run {
                    _ui.update { it.copy(isGenerating = false, lastError = "No model installed yet") }
                    return
                },
            prompt = prompt,
            raw = true,
            sampling = SamplingParams(temperature = 0.7f, numPredict = 256),
        )

        val startNs = System.nanoTime()
        var evalCount = 0
        var evalDurationNs = 0L
        var eventCount = 0

        generationJob = viewModelScope.launch {
            app.runtime.generate(req).collect { ev ->
                when (ev) {
                    is GenerationEvent.TokenDelta -> {
                        _ui.update { it.copy(output = it.output + ev.text, outputEvents = ++eventCount) }
                    }
                    is GenerationEvent.Done -> {
                        evalCount = ev.generatedTokens
                        evalDurationNs = ev.stats.evalDurationNs
                        val tps = if (evalDurationNs > 0) evalCount * 1_000_000_000.0 / evalDurationNs else 0.0
                        _ui.update {
                            it.copy(
                                isGenerating = false,
                                tokensPerSecond = tps,
                                output = it.output,
                            )
                        }
                    }
                    is GenerationEvent.PromptEvaluated -> Unit
                    is GenerationEvent.Failed -> {
                        _ui.update {
                            it.copy(isGenerating = false, lastError = ev.exception.message)
                        }
                    }
                }
            }
            _ui.update { it.copy(isGenerating = false) }
        }
    }

    fun stopGenerate() {
        generationJob?.cancel()
        generationJob = null
        _ui.update { it.copy(isGenerating = false) }
    }

    fun clearOutput() {
        _ui.update { it.copy(output = "", outputEvents = 0, tokensPerSecond = 0.0) }
    }

    fun toggleServer() {
        viewModelScope.launch {
            if (_ui.value.serverRunning) {
                app.apiServer.stop()
                _ui.update { it.copy(serverRunning = false, serverPort = 0) }
            } else {
                app.apiServer.start(port = 11434, host = "127.0.0.1", authToken = null)
                _ui.update { it.copy(serverRunning = true, serverPort = app.apiServer.port) }
            }
        }
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-')
}
