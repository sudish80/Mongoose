package dev.ollamobile.core.runtime

import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.db.SettingEntity

/**
 * App settings persisted via Room. Keys are stable strings; unknown keys
 * return defaults. Kept deliberately small for Phase A.
 */
class SettingsStore(private val database: AppDatabase) {

    companion object {
        const val KEY_KEEP_ALIVE_MS = "keep_alive_ms"
        const val KEY_SERVER_PORT = "server_port"
        const val KEY_LAN_ENABLED = "lan_enabled"
        const val KEY_LAN_TOKEN = "lan_token"
        const val KEY_USE_MMAP = "use_mmap"
        const val KEY_CONTEXT_LENGTH = "context_length"
        const val KEY_THREADS = "threads"
        const val KEY_TEMPERATURE = "temperature"
        const val KEY_REDUCE_EFFECTS = "reduce_effects"
        const val KEY_GPU_ACCELERATION = "gpu_acceleration"
        const val DEFAULT_KEEP_ALIVE_MS = 300_000L // 5 minutes, like Ollama
        const val DEFAULT_SERVER_PORT = 11434
        const val DEFAULT_CONTEXT_LENGTH = 2048
        const val DEFAULT_TEMPERATURE = 0.8f
    }

    suspend fun getLong(key: String, default: Long): Long =
        database.settingsDao().get(key)?.toLongOrNull() ?: default

    suspend fun getInt(key: String, default: Int): Int =
        database.settingsDao().get(key)?.toIntOrNull() ?: default

    suspend fun getBoolean(key: String, default: Boolean): Boolean =
        database.settingsDao().get(key)?.toBooleanStrictOrNull() ?: default

    suspend fun getString(key: String, default: String? = null): String? =
        database.settingsDao().get(key) ?: default

    suspend fun putLong(key: String, value: Long) {
        database.settingsDao().put(SettingEntity(key, value.toString()))
    }

    suspend fun putInt(key: String, value: Int) {
        database.settingsDao().put(SettingEntity(key, value.toString()))
    }

    suspend fun putBoolean(key: String, value: Boolean) {
        database.settingsDao().put(SettingEntity(key, value.toString()))
    }

    suspend fun putString(key: String, value: String) {
        database.settingsDao().put(SettingEntity(key, value))
    }

    /** Engine load params from stored settings. */
    suspend fun engineLoadParams(): dev.ollamobile.core.engine.EngineLoadParams =
        dev.ollamobile.core.engine.EngineLoadParams(
            contextLength = getInt(KEY_CONTEXT_LENGTH, DEFAULT_CONTEXT_LENGTH),
            threads = getInt(KEY_THREADS, 0),
            useMmap = getBoolean(KEY_USE_MMAP, true),
        )

    /** Sampling temperature from settings. */
    suspend fun samplingTemperature(): Float =
        getString(KEY_TEMPERATURE)?.toFloatOrNull() ?: DEFAULT_TEMPERATURE
}
