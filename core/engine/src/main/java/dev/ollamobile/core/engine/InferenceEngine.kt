package dev.ollamobile.core.engine

import kotlinx.coroutines.flow.Flow

/**
 * The engine abstraction. All inference in the app goes through this
 * interface; the llama.cpp JNI implementation ([NativeEngine]) is the first
 * backend. A custom engine can be added later as another implementation
 * without UI/API changes.
 */
interface InferenceEngine {
    val id: String
    val displayName: String

    /** Pre-load memory estimate; used to warn/refuse before loading. */
    fun estimateMemory(fileBytes: Long, params: EngineLoadParams, info: EngineInfo? = null): MemoryEstimate

    /** Loads a GGUF file. Never blocks the caller's thread (IO-bound). */
    suspend fun load(request: LoadRequest): EngineLoadResult

    /** Unloads the model and frees native memory. Safe to call when idle. */
    suspend fun unload()

    fun isLoaded(): Boolean
}

data class LoadRequest(
    val path: String,
    val params: EngineLoadParams,
)

/**
 * A loaded model. Sessions are created per generation request; each session
 * owns its own native context (KV cache), while the model weights are shared.
 */
interface LoadedEngine : AutoCloseable {
    val info: EngineInfo
    val actualContext: Int
    val vocabularySize: Int
    val eosToken: Int

    fun tokenize(text: String, addSpecial: Boolean = true): List<Int>
    fun detokenize(tokens: List<Int>, lstrip: Boolean = false): String

    /**
     * Renders a chat transcript into a prompt using the GGUF chat template.
     * Falls back to ChatML when the model has no template.
     */
    fun applyChatTemplate(messages: List<ChatMessage>, addAssistant: Boolean = true): String

    fun startSession(sampling: SamplingParams): GenerationSession

    override fun close()
}

/**
 * One generation run. Methods are blocking; call them from a background
 * dispatcher (e.g. Dispatchers.Default). The session is not thread-safe
 * except [cancel], which may be called from any thread.
 */
interface GenerationSession : AutoCloseable {
    val engine: LoadedEngine

    /** Tokenizes + decodes the prompt; positions the sampler at the end. */
    fun processPrompt(tokens: List<Int>): PromptStats

    /** Returns the next sampled token (>= 0) or throws [EngineGenerateException]. */
    fun sampleNext(): Int

    /** Accepts a token into the sampler state and decodes it. */
    fun accept(token: Int)

    /** Cooperative cancellation: checked between tokens (and during a long prompt decode). */
    fun cancel()

    val cancelled: Boolean

    fun clearMemory()

    val stats: SessionStats

    override fun close()
}
