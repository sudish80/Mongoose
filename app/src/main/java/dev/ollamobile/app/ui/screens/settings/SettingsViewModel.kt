package dev.ollamobile.app.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.app.ui.formatBytes
import dev.ollamobile.core.runtime.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val contextLength: Int = 2048,
    val threads: Int = 0,
    val maxThreads: Int = 8,
    val temperature: Float = 0.8f,
    val keepAliveMs: Long = 300_000,
    val port: Int = 11434,
    val useMmap: Boolean = true,
    val reduceEffects: Boolean = false,
    val gpuAcceleration: Boolean = false,
    val storageUsedBytes: Long = 0,
    val storageTotalBytes: Long = 0,
    val memoryWarn: String? = null,
    val contextOptions: List<Int> = listOf(512, 1024, 2048, 4096, 8192, 16384, 32768),
) {
    val keepAliveMinutes: Int
        get() = (keepAliveMs / 60_000).toInt()
}

class SettingsViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(SettingsUiState())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val s = app.settings
            _ui.update {
                it.copy(
                    contextLength = s.getInt(SettingsStore.KEY_CONTEXT_LENGTH, SettingsStore.DEFAULT_CONTEXT_LENGTH),
                    threads = s.getInt(SettingsStore.KEY_THREADS, 0),
                    temperature = s.getString(SettingsStore.KEY_TEMPERATURE)?.toFloatOrNull() ?: SettingsStore.DEFAULT_TEMPERATURE,
                    keepAliveMs = s.getLong(SettingsStore.KEY_KEEP_ALIVE_MS, SettingsStore.DEFAULT_KEEP_ALIVE_MS),
                    port = s.getInt(SettingsStore.KEY_SERVER_PORT, SettingsStore.DEFAULT_SERVER_PORT),
                    useMmap = s.getBoolean(SettingsStore.KEY_USE_MMAP, true),
                    reduceEffects = s.getBoolean(SettingsStore.KEY_REDUCE_EFFECTS, false),
                    gpuAcceleration = s.getBoolean(SettingsStore.KEY_GPU_ACCELERATION, false),
                    maxThreads = Runtime.getRuntime().availableProcessors().coerceAtLeast(2),
                )
            }
        }
        viewModelScope.launch {
            while (true) {
                val storage = app.monitor.storage()
                _ui.update { it.copy(storageUsedBytes = storage.modelDirBytes, storageTotalBytes = storage.internalTotalBytes) }
                kotlinx.coroutines.delay(5000)
            }
        }
    }

    private fun persist(block: suspend (SettingsStore) -> Unit) {
        viewModelScope.launch { block(app.settings) }
    }

    fun setContextLength(value: Int) {
        _ui.update { it.copy(contextLength = value) }
        persist { s -> s.putInt(SettingsStore.KEY_CONTEXT_LENGTH, value) }
    }

    fun setThreads(value: Int) {
        _ui.update { it.copy(threads = value) }
        persist { s -> s.putInt(SettingsStore.KEY_THREADS, value) }
    }

    fun setTemperature(value: Float) {
        _ui.update { it.copy(temperature = value) }
        persist { s -> s.putString(SettingsStore.KEY_TEMPERATURE, value.toString()) }
    }

    fun setKeepAliveMinutes(value: Int) {
        val ms = value.coerceAtLeast(0) * 60_000L
        _ui.update { it.copy(keepAliveMs = ms) }
        persist { s -> s.putLong(SettingsStore.KEY_KEEP_ALIVE_MS, ms) }
    }

    fun setPort(value: Int) {
        _ui.update { it.copy(port = value) }
        persist { s -> s.putInt(SettingsStore.KEY_SERVER_PORT, value) }
    }

    fun setUseMmap(value: Boolean) {
        _ui.update { it.copy(useMmap = value) }
        persist { s -> s.putBoolean(SettingsStore.KEY_USE_MMAP, value) }
    }

    fun setReduceEffects(value: Boolean) {
        _ui.update { it.copy(reduceEffects = value) }
        persist { s -> s.putBoolean(SettingsStore.KEY_REDUCE_EFFECTS, value) }
    }

    fun setGpuAcceleration(value: Boolean) {
        _ui.update { it.copy(gpuAcceleration = value) }
        persist { s -> s.putBoolean(SettingsStore.KEY_GPU_ACCELERATION, value) }
    }

    fun memoryWarningFor(ctx: Int): String? {
        val installed = app.models.listModels().firstOrNull() ?: return null
        val estimate = app.engine.estimateMemory(
            installed.sizeBytes,
            dev.ollamobile.core.engine.EngineLoadParams(contextLength = ctx),
        )
        val mem = app.monitor.memory()
        return if (mem.availableRamBytes > 0 && estimate.totalBytes > 0.7 * mem.availableRamBytes) {
            "Estimate ${formatBytes(estimate.totalBytes)} may exceed available RAM (${formatBytes(mem.availableRamBytes)})."
        } else null
    }
}
