package dev.ollamobile.app.ui.screens.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.app.ui.formatBytes
import dev.ollamobile.core.models.ModelCatalog
import dev.ollamobile.core.models.ModelEntity
import dev.ollamobile.core.runtime.ActiveDownload
import dev.ollamobile.core.runtime.PullEvent
import dev.ollamobile.core.runtime.RuntimePhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ModelStatus { LOADED, DOWNLOADED, DOWNLOADING, NOT_DOWNLOADED }

data class ModelCardState(
    val name: String,
    val displayName: String,
    val arch: String,
    val quant: String,
    val sizeBytes: Long,
    val ctxTrain: Int?,
    val status: ModelStatus,
    val progress: Float,
    val digest: String?,
    val sourceKind: String,
) {
    val subtitle: String
        get() = listOf(
            arch.ifEmpty { null },
            quant.ifEmpty { null },
            if (sizeBytes > 0) formatBytes(sizeBytes) else null,
            ctxTrain?.let { "$it ctx" },
        ).filterNotNull().joinToString(" · ")
}

data class ModelsUiState(
    val cards: List<ModelCardState> = emptyList(),
    val storageUsedBytes: Long = 0,
    val storageTotalBytes: Long = 0,
    val storageFreeBytes: Long = 0,
    val busy: Boolean = false,
    val error: String? = null,
    val infoModel: ModelCardState? = null,
    val renameModel: String? = null,
)

class ModelsViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(ModelsUiState())
    val ui: StateFlow<ModelsUiState> = _ui.asStateFlow()

    private val downloadJobs = HashMap<String, Job>()

    init {
        viewModelScope.launch {
            app.runtime.state.collect { state ->
                refreshCards()
            }
        }
        viewModelScope.launch {
            app.runtime.downloads.collect { downloads ->
                refreshCards(downloads)
            }
        }
        viewModelScope.launch {
            while (true) {
                val s = app.monitor.storage()
                _ui.update { it.copy(storageUsedBytes = s.modelDirBytes, storageTotalBytes = s.internalTotalBytes, storageFreeBytes = s.internalFreeBytes) }
                kotlinx.coroutines.delay(5000)
            }
        }
    }

    private fun refreshCards(downloads: Map<String, ActiveDownload> = emptyMap()) {
        viewModelScope.launch {
            val installed = app.models.listModels()
            val loadedName = (app.runtime.state.value.phase as? RuntimePhase.Loaded)?.modelName
            val cards = mutableListOf<ModelCardState>()

            for (m in installed) {
                val dl = downloads[m.name]
                val status = when {
                    m.name == loadedName -> ModelStatus.LOADED
                    dl != null -> ModelStatus.DOWNLOADING
                    else -> ModelStatus.DOWNLOADED
                }
                cards += m.toCard(status, dl?.fraction ?: 0f)
            }

            // catalog entries that are not installed yet
            val installedNames = installed.map { it.name }.toSet()
            for (entry in ModelCatalog.entries) {
                if (entry.name !in installedNames) {
                    val dl = downloads[entry.name]
                    cards += ModelCardState(
                        name = entry.name,
                        displayName = entry.displayName,
                        arch = "",
                        quant = "Q4_K_M",
                        sizeBytes = entry.sizeBytesApprox,
                        ctxTrain = null,
                        status = if (dl != null) ModelStatus.DOWNLOADING else ModelStatus.NOT_DOWNLOADED,
                        progress = dl?.fraction ?: 0f,
                        digest = entry.sha256,
                        sourceKind = "catalog",
                    )
                }
            }

            _ui.update {
                it.copy(cards = cards.sortedBy { c -> c.name })
            }
        }
    }

    private fun ModelEntity.toCard(status: ModelStatus, progress: Float) = ModelCardState(
        name = name,
        displayName = displayName,
        arch = architecture ?: "",
        quant = quantization ?: "",
        sizeBytes = sizeBytes,
        ctxTrain = contextTrain,
        status = status,
        progress = progress,
        digest = digest,
        sourceKind = sourceKind,
    )

    fun importViaUri(uri: Uri) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null) }
            runCatching { app.importer.importUri(uri) }
                .onSuccess { _ui.update { it.copy(busy = false) } }
                .onFailure { e -> _ui.update { it.copy(busy = false, error = e.message) } }
        }
    }

    fun load(name: String) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null) }
            val params = app.settings.engineLoadParams()
            val result = app.runtime.loadModel(name, params)
            _ui.update { it.copy(busy = false) }
            if (result.isFailure) {
                _ui.update { it.copy(error = result.exceptionOrNull()?.message) }
            }
        }
    }

    fun unload() {
        viewModelScope.launch { app.runtime.unloadModel() }
    }

    fun download(name: String) {
        if (downloadJobs[name]?.isActive == true) return
        downloadJobs[name] = viewModelScope.launch {
            app.runtime.pull(name).collect { ev ->
                when (ev) {
                    is PullEvent.Failed -> _ui.update { it.copy(error = ev.message) }
                    else -> Unit
                }
            }
            downloadJobs.remove(name)
        }
    }

    fun cancelDownload(name: String) {
        downloadJobs[name]?.cancel()
        downloadJobs.remove(name)
    }

    fun delete(name: String) {
        viewModelScope.launch {
            val result = app.runtime.deleteModel(name)
            if (result.isFailure) _ui.update { it.copy(error = result.exceptionOrNull()?.message) }
        }
    }

    fun rename(name: String, newDisplay: String) {
        viewModelScope.launch {
            runCatching { app.models.renameDisplayName(name, newDisplay.trim()) }
                .onFailure { e -> _ui.update { it.copy(error = e.message) } }
            _ui.update { it.copy(renameModel = null) }
        }
    }

    fun showInfo(name: String) {
        _ui.update { it.copy(infoModel = _ui.value.cards.firstOrNull { c -> c.name == name }) }
    }

    fun dismissInfo() {
        _ui.update { it.copy(infoModel = null) }
    }

    fun requestRename(name: String) {
        _ui.update { it.copy(renameModel = name) }
    }

    fun dismissRename() {
        _ui.update { it.copy(renameModel = null) }
    }

    fun clearError() {
        _ui.update { it.copy(error = null) }
    }
}
