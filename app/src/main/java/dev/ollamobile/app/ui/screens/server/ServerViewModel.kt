package dev.ollamobile.app.ui.screens.server

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.core.api.RequestLogEntry
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServerUiState(
    val running: Boolean = false,
    val port: Int = 11434,
    val clients: Int = 0,
    val log: List<RequestLogEntry> = emptyList(),
    val lanEnabled: Boolean = false,
    val lanToken: String? = null,
    val showLanConfirm: Boolean = false,
    val lastError: String? = null,
)

class ServerViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(ServerUiState())
    val ui: StateFlow<ServerUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            app.apiServer.requestLog.entries.collect { entries ->
                _ui.update {
                    it.copy(
                        log = entries,
                        clients = app.apiServer.requestLog.activeClients.value,
                        running = app.apiServer.isRunning,
                        port = app.apiServer.port.let { p -> if (p > 0) p else it.port },
                    )
                }
            }
        }
        viewModelScope.launch {
            app.apiServer.requestLog.activeClients.collect { clients ->
                _ui.update { it.copy(clients = clients) }
            }
        }
        refreshLanState()
    }

    private fun refreshLanState() {
        viewModelScope.launch {
            val lan = app.settings.getBoolean(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_ENABLED, false)
            val token = app.settings.getString(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_TOKEN)
            _ui.update { it.copy(lanEnabled = lan, lanToken = token) }
        }
    }

    fun startServer() {
        viewModelScope.launch {
            val lanEnabled = _ui.value.lanEnabled
            val port = app.settings.getInt(dev.ollamobile.core.runtime.SettingsStore.KEY_SERVER_PORT, 11434)
            val token = if (lanEnabled) _ui.value.lanToken else null
            runCatching {
                app.apiServer.start(port = port, host = if (lanEnabled) "0.0.0.0" else "127.0.0.1", authToken = token)
            }.onFailure { e ->
                _ui.update { it.copy(lastError = e.message) }
            }
        }
    }

    fun stopServer() {
        viewModelScope.launch {
            app.apiServer.stop()
            _ui.update { it.copy(running = false, clients = 0) }
        }
    }

    fun requestLanEnable() {
        _ui.update { it.copy(showLanConfirm = true) }
    }

    fun cancelLanConfirm() {
        _ui.update { it.copy(showLanConfirm = false) }
    }

    fun confirmLanEnable() {
        viewModelScope.launch {
            val token = _ui.value.lanToken ?: generateToken()
            app.settings.putString(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_TOKEN, token)
            app.settings.putBoolean(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_ENABLED, true)
            _ui.update { it.copy(showLanConfirm = false, lanEnabled = true, lanToken = token) }
            // restart with the new bind/auth
            if (app.apiServer.isRunning) {
                app.apiServer.stop()
            }
            startServer()
        }
    }

    fun disableLan() {
        viewModelScope.launch {
            app.settings.putBoolean(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_ENABLED, false)
            _ui.update { it.copy(lanEnabled = false) }
            if (app.apiServer.isRunning) {
                app.apiServer.stop()
                startServer()
            }
        }
    }

    fun regenerateToken() {
        viewModelScope.launch {
            val token = generateToken()
            app.settings.putString(dev.ollamobile.core.runtime.SettingsStore.KEY_LAN_TOKEN, token)
            _ui.update { it.copy(lanToken = token) }
            if (_ui.value.lanEnabled && app.apiServer.isRunning) {
                app.apiServer.stop()
                startServer()
            }
        }
    }

    fun clearError() {
        _ui.update { it.copy(lastError = null) }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
