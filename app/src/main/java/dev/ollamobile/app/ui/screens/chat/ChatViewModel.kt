package dev.ollamobile.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.core.db.ConversationEntity
import dev.ollamobile.core.db.MessageEntity
import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.SamplingParams
import dev.ollamobile.core.runtime.GenerateRequest
import dev.ollamobile.core.runtime.RuntimePhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val conversations: List<ConversationEntity> = emptyList(),
    val currentId: String? = null,
    val messages: List<MessageEntity> = emptyList(),
    val downloadedModels: List<String> = emptyList(),
    val loadedModelName: String? = null,
    val loadedQuant: String? = null,
    val input: String = "",
    val isGenerating: Boolean = false,
    val tokenRate: Double = 0.0,
    /** Streaming assistant text for the current generation. */
    val draftText: String = "",
    val lastError: String? = null,
    val showModelPicker: Boolean = false,
) {
    val selectedModel: String?
        get() = loadedModelName ?: downloadedModels.firstOrNull()
}

class ChatViewModel(private val app: OllamaApp) : ViewModel() {

    private val _ui = MutableStateFlow(ChatUiState())
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private var generationJob: Job? = null

    init {
        viewModelScope.launch {
            app.chatRepository.observeConversations().collect { convs ->
                _ui.update { it.copy(conversations = convs) }
                if (it.currentId == null) {
                    val active = convs.firstOrNull()
                    if (active != null) {
                        _ui.update { s -> s.copy(currentId = active.id) }
                    }
                }
            }
        }

        viewModelScope.launch {
            _ui.map { it.currentId }.distinctUntilChanged().filterNotNull().collectLatest { id ->
                app.chatRepository.observeMessages(id).collect { msgs ->
                    _ui.update { it.copy(messages = msgs) }
                }
            }
        }

        viewModelScope.launch {
            app.runtime.state.collect { state ->
                val loaded = state.phase as? RuntimePhase.Loaded
                _ui.update {
                    it.copy(
                        loadedModelName = loaded?.modelName,
                        loadedQuant = loaded?.info?.quantization,
                    )
                }
            }
        }

        viewModelScope.launch {
            app.runtime.metrics.tokenRate.collect { tps ->
                _ui.update { it.copy(tokenRate = tps) }
            }
        }

        refreshModels()
    }

    fun refreshModels() {
        viewModelScope.launch {
            val names = app.runtime.listModels().map { it.name }
            _ui.update { it.copy(downloadedModels = names) }
        }
    }

    fun newChat() {
        viewModelScope.launch {
            val model = _ui.value.selectedModel
            if (model == null) {
                _ui.update { it.copy(lastError = "Install a model first (Models tab)") }
                return@launch
            }
            val conv = app.chatRepository.createConversation(model)
            _ui.update { it.copy(currentId = conv.id) }
        }
    }

    fun selectConversation(id: String) {
        _ui.update { it.copy(currentId = id) }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            app.chatRepository.deleteConversation(id)
            val current = _ui.value.currentId
            if (current == id) _ui.update { it.copy(currentId = null) }
        }
    }

    fun setInput(value: String) {
        _ui.update { it.copy(input = value) }
    }

    fun showModelPicker() {
        _ui.update { it.copy(showModelPicker = true) }
    }

    fun dismissModelPicker() {
        _ui.update { it.copy(showModelPicker = false) }
    }

    fun selectModel(name: String) {
        viewModelScope.launch {
            val loaded = (app.runtime.state.value.phase as? RuntimePhase.Loaded)?.modelName
            if (loaded != name) {
                val params = app.settings.engineLoadParams()
                app.runtime.loadModel(name, params)
            }
            _ui.update { it.copy(showModelPicker = false) }
            refreshModels()
        }
    }

    fun send() {
        val text = _ui.value.input.trim()
        if (text.isEmpty() || _ui.value.isGenerating) return

        val model = _ui.value.selectedModel
        if (model == null) {
            _ui.update { it.copy(lastError = "No model installed — add one in Models.") }
            return
        }

        viewModelScope.launch {
            val convId = _ui.value.currentId
                ?: app.chatRepository.createConversation(model).id
            app.chatRepository.addMessage(convId, "user", text)
            _ui.update { it.copy(currentId = convId, input = "", isGenerating = true, draftText = "", lastError = null) }

            val messagesForPrompt = app.chatRepository.messages(convId)
                .filter { it.role == "user" || it.role == "assistant" }
                .map { ChatMessage(it.role, it.content) }
            val temperature = app.settings.samplingTemperature()

            generationJob = viewModelScope.launch {
                val request = GenerateRequest(
                    modelName = model,
                    messages = messagesForPrompt,
                    sampling = SamplingParams(temperature = temperature, numPredict = 1024),
                )
                try {
                    app.runtime.generate(request).collect { ev ->
                        when (ev) {
                            is GenerationEvent.TokenDelta -> {
                                _ui.update { it.copy(draftText = it.draftText + ev.text) }
                            }
                            is GenerationEvent.Done -> {
                                val finalText = _ui.value.draftText
                                app.chatRepository.addAssistantMessage(
                                    conversationId = convId,
                                    content = finalText,
                                    prompt = null,
                                    seed = request.sampling.seed,
                                    completionTokens = ev.generatedTokens,
                                    stopReason = ev.stopReason.name,
                                )
                                _ui.update {
                                    it.copy(
                                        isGenerating = false,
                                        draftText = "",
                                        tokenRate = 0.0,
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
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // user stop
                } catch (e: Throwable) {
                    _ui.update { it.copy(isGenerating = false, lastError = e.message) }
                } finally {
                    _ui.update { it.copy(isGenerating = false) }
                }
            }
        }
    }

    fun stop() {
        generationJob?.cancel()
        generationJob = null
        _ui.update { it.copy(isGenerating = false) }
    }

    /** Re-runs the last assistant reply from its stored prompt and seed. */
    fun regenerate() {
        val convId = _ui.value.currentId ?: return
        if (_ui.value.isGenerating) return
        viewModelScope.launch {
            val last = app.chatRepository.lastAssistant(convId) ?: return@launch
            val prompt = last.prompt
            val model = _ui.value.selectedModel ?: return@launch
            _ui.update { it.copy(isGenerating = true, draftText = "") }

            val request = GenerateRequest(
                modelName = model,
                prompt = prompt,
                raw = true,
                sampling = SamplingParams(
                    seed = last.seed ?: 0L,
                    numPredict = 1024,
                ),
            )
            generationJob = viewModelScope.launch {
                try {
                    app.runtime.generate(request).collect { ev ->
                        when (ev) {
                            is GenerationEvent.TokenDelta -> {
                                _ui.update { it.copy(draftText = it.draftText + ev.text) }
                            }
                            is GenerationEvent.Done -> {
                                app.chatRepository.deleteMessage(last.id)
                                app.chatRepository.addAssistantMessage(
                                    conversationId = convId,
                                    content = _ui.value.draftText,
                                    prompt = prompt,
                                    seed = last.seed,
                                    completionTokens = ev.generatedTokens,
                                    stopReason = ev.stopReason.name,
                                )
                                _ui.update { it.copy(isGenerating = false, draftText = "") }
                            }
                            is GenerationEvent.PromptEvaluated -> Unit
                            is GenerationEvent.Failed -> {
                                _ui.update { it.copy(isGenerating = false, lastError = ev.exception.message) }
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                } finally {
                    _ui.update { it.copy(isGenerating = false) }
                }
            }
        }
    }

    fun clearError() {
        _ui.update { it.copy(lastError = null) }
    }
}
