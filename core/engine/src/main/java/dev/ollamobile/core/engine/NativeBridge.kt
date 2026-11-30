package dev.ollamobile.core.engine

/**
 * Thin JNI surface. Method names/signatures must match the `RegisterNatives`
 * table in core/engine/src/main/cpp/jni_bridge.cpp.
 *
 * Native failures are surfaced as [NativeBridgeException] (thrown by C++).
 * Session state calls return 0 / non-negative values on success and negative
 * [EngineErrorCode] values on failure.
 */
internal object NativeBridge {

    // --- engine lifecycle ----------------------------------------------------

    fun create(path: String, params: EngineLoadParams): Long = nativeCreate(
        path,
        params.contextLength.toLong(),
        params.batchSize,
        params.ubatchSize,
        params.resolvedThreads,
        params.resolvedThreadsBatch,
        params.useMmap,
        params.flashAttention,
    )

    fun free(handle: Long) = nativeFree(handle)

    fun infoJson(handle: Long): String? = nativeInfoJson(handle)

    // --- tokenization / templating -------------------------------------------

    fun tokenize(handle: Long, text: String, addSpecial: Boolean): IntArray =
        nativeTokenize(handle, text, addSpecial)

    fun detokenize(handle: Long, tokens: IntArray, lstrip: Boolean): String =
        nativeDetokenize(handle, tokens, lstrip)

    fun applyChatTemplate(handle: Long, roles: Array<String>, contents: Array<String>, addAssistant: Boolean): String =
        nativeApplyChatTemplate(handle, roles, contents, addAssistant)

    fun vocabSize(handle: Long): Int = nativeVocabSize(handle)

    fun eosToken(handle: Long): Int = nativeEosToken(handle)

    // --- sessions ------------------------------------------------------------

    fun sessionCreate(engineHandle: Long, sampling: SamplingParams): Long = nativeSessionCreate(
        engineHandle,
        sampling.temperature,
        sampling.topK,
        sampling.topP,
        sampling.minP,
        sampling.repeatPenalty,
        sampling.presencePenalty,
        sampling.frequencyPenalty,
        sampling.repeatLastN,
        sampling.seed,
    )

    fun sessionFree(handle: Long) = nativeSessionFree(handle)
    fun sessionProcessPrompt(handle: Long, tokens: IntArray): Int = nativeSessionProcessPrompt(handle, tokens)
    fun sessionSampleNext(handle: Long): Int = nativeSessionSampleNext(handle)
    fun sessionAccept(handle: Long, token: Int): Int = nativeSessionAccept(handle, token)
    fun sessionCancel(handle: Long) = nativeSessionCancel(handle)
    fun sessionCancelled(handle: Long): Boolean = nativeSessionCancelled(handle)
    fun sessionClearMemory(handle: Long) = nativeSessionClearMemory(handle)
    fun sessionTokensDecoded(handle: Long): Long = nativeSessionTokensDecoded(handle)
    fun sessionEvalCount(handle: Long): Long = nativeSessionEvalCount(handle)
    fun sessionPromptEvalCount(handle: Long): Long = nativeSessionPromptEvalCount(handle)
    fun sessionEvalDurationNs(handle: Long): Long = nativeSessionEvalDurationNs(handle)
    fun sessionPromptEvalDurationNs(handle: Long): Long = nativeSessionPromptEvalDurationNs(handle)

    // --- native declarations --------------------------------------------------

    private external fun nativeCreate(
        path: String,
        nCtx: Long,
        nBatch: Int,
        nUbatch: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        useMmap: Boolean,
        flashAttn: Boolean,
    ): Long

    private external fun nativeFree(handle: Long)
    private external fun nativeInfoJson(handle: Long): String?
    private external fun nativeTokenize(handle: Long, text: String, addSpecial: Boolean): IntArray
    private external fun nativeDetokenize(handle: Long, tokens: IntArray, lstrip: Boolean): String
    private external fun nativeApplyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String

    private external fun nativeVocabSize(handle: Long): Int
    private external fun nativeEosToken(handle: Long): Int

    private external fun nativeSessionCreate(
        handle: Long,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        repeatPenalty: Float,
        presencePenalty: Float,
        frequencyPenalty: Float,
        repeatLastN: Int,
        seed: Long,
    ): Long

    private external fun nativeSessionFree(handle: Long)
    private external fun nativeSessionProcessPrompt(handle: Long, tokens: IntArray): Int
    private external fun nativeSessionSampleNext(handle: Long): Int
    private external fun nativeSessionAccept(handle: Long, token: Int): Int
    private external fun nativeSessionCancel(handle: Long)
    private external fun nativeSessionCancelled(handle: Long): Boolean
    private external fun nativeSessionClearMemory(handle: Long)
    private external fun nativeSessionTokensDecoded(handle: Long): Long
    private external fun nativeSessionEvalCount(handle: Long): Long
    private external fun nativeSessionPromptEvalCount(handle: Long): Long
    private external fun nativeSessionEvalDurationNs(handle: Long): Long
    private external fun nativeSessionPromptEvalDurationNs(handle: Long): Long
}
