package dev.ollamobile.core.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Exception thrown by the JNI bridge. `code` maps to [EngineErrorCode].
 */
class NativeBridgeException(val code: Int, message: String?) : Exception(message)

@Serializable
internal data class NativeInfoDto(
    val name: String = "",
    val architecture: String = "",
    val quantization: String = "",
    val fileSize: Long = 0,
    val tensorSize: Long = 0,
    val nCtxTrain: Int = 0,
    val nLayer: Int = 0,
    val nEmbd: Int = 0,
    val nHead: Int = 0,
    val actualCtx: Int = 0,
    val nParams: Long = 0,
    val hasTemplate: Boolean = false,
    val mmap: Boolean = false,
    val backend: String = "llama.cpp-cpu",
)

/**
 * llama.cpp backend (JNI). All native calls go through [NativeBridge]; the
 * object lifecycle is managed by [LoadedNativeEngine]/[NativeGenerationSession].
 */
class NativeEngine : InferenceEngine {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var handle: Long = 0L

    @Volatile
    private var info: EngineInfo? = null

    @Volatile
    private var loaded = false

    override val id: String = "llama.cpp"
    override val displayName: String = "llama.cpp (CPU)"

    override fun isLoaded(): Boolean = loaded

    override fun estimateMemory(fileBytes: Long, params: EngineLoadParams, info: EngineInfo?): MemoryEstimate {
        val eff = info
        val ctx = if (eff != null) {
            minOf(params.contextLength, eff.nCtxTrain.coerceAtLeast(512))
        } else {
            params.contextLength
        }
        val kv = if (eff != null) MemoryEstimate.kvCacheBytes(ctx, eff.nLayer, eff.nEmbd) else 0L
        return MemoryEstimate(weightsBytes = fileBytes, kvCacheBytes = kv, totalBytes = fileBytes + kv, contextLength = ctx)
    }

    override suspend fun load(request: LoadRequest): EngineLoadResult = withContext(Dispatchers.Default) {
        val file = File(request.path)
        if (!file.exists()) {
            return@withContext EngineLoadResult.Failure(
                EngineLoadFailure.FILE_NOT_FOUND,
                "file not found: ${request.path}",
            )
        }
        if (!file.isFile) {
            return@withContext EngineLoadResult.Failure(EngineLoadFailure.INVALID_GGUF, "not a file: ${request.path}")
        }

        val t0 = System.nanoTime()
        try {
            val h = NativeBridge.create(
                path = request.path,
                params = request.params,
            )
            if (h == 0L) {
                return@withContext EngineLoadResult.Failure(
                    EngineLoadFailure.UNKNOWN,
                    "native engine returned a null handle",
                )
            }
            handle = h
            val engineInfo = parseInfo(NativeBridge.infoJson(h))
            info = engineInfo
            loaded = true
            EngineLoadResult.Success(
                engine = LoadedNativeEngine(this@NativeEngine, engineInfo),
                actualContext = engineInfo.actualCtx,
                loadDurationNs = System.nanoTime() - t0,
                mmap = engineInfo.mmap,
            )
        } catch (e: NativeBridgeException) {
            val code = EngineErrorCode.from(e.code)
            val reason = when (code) {
                EngineErrorCode.INVALID_PATH -> EngineLoadFailure.FILE_NOT_FOUND
                EngineErrorCode.MODEL_LOAD_FAILED -> EngineLoadFailure.InVALID_GGUF
                EngineErrorCode.CONTEXT_INIT_FAILED -> EngineLoadFailure.CONTEXT_INIT_FAILED
                else -> EngineLoadFailure.LOAD_FAILED
            }
            EngineLoadResult.Failure(reason, e.message ?: "native load failed")
        } catch (e: Throwable) {
            EngineLoadResult.Failure(EngineLoadFailure.UNKNOWN, e.message ?: "unknown load error")
        }
    }

    override suspend fun unload() {
        withContext(Dispatchers.Default) {
            val h = handle
            if (h != 0L) {
                releaseNative(h)
            }
        }
    }

    private fun parseInfo(raw: String?): EngineInfo {
        if (raw.isNullOrBlank()) {
            throw EngineLoadException(EngineErrorCode.INTERNAL, "engine info unavailable")
        }
        val dto = json.decodeFromString<NativeInfoDto>(raw)
        return EngineInfo(
            name = dto.name,
            architecture = dto.architecture,
            quantization = dto.quantization,
            fileSize = dto.fileSize.let { if (it > 0) it else dto.tensorSize },
            tensorSize = dto.tensorSize,
            nCtxTrain = dto.nCtxTrain,
            nLayer = dto.nLayer,
            nEmbd = dto.nEmbd,
            nHead = dto.nHead,
            actualCtx = dto.actualCtx,
            nParams = dto.nParams,
            hasTemplate = dto.hasTemplate,
            mmap = dto.mmap,
            backend = dto.backend,
        )
    }

    internal fun requireHandle(): Long {
        val h = handle
        if (h == 0L) throw EngineLoadException(EngineErrorCode.INTERNAL, "engine is not loaded")
        return h
    }

    /**
     * Frees a native engine handle. Safe to call repeatedly; only the
     * currently-owned handle is freed, so load/unload/close cannot double-free.
     */
    internal fun releaseNative(handle: Long) {
        if (handle == 0L) return
        if (this.handle != handle) return
        this.handle = 0L
        loaded = false
        info = null
        runCatching { NativeBridge.free(handle) }
    }

    internal fun currentInfo(): EngineInfo? = info

    companion object {
        private const val LIBRARY = "engine_jni"

        init {
            System.loadLibrary(LIBRARY)
        }
    }
}

private class LoadedNativeEngine(
    private val owner: NativeEngine,
    override val info: EngineInfo,
) : LoadedEngine {

    private val handle: Long = owner.requireHandle()

    override val actualContext: Int get() = info.actualCtx
    override val vocabularySize: Int get() = NativeBridge.vocabSize(handle)
    override val eosToken: Int get() = NativeBridge.eosToken(handle)

    override fun tokenize(text: String, addSpecial: Boolean): List<Int> =
        NativeBridge.tokenize(handle, text, addSpecial).toList()

    override fun detokenize(tokens: List<Int>, lstrip: Boolean): String =
        NativeBridge.detokenize(handle, tokens.toIntArray(), lstrip)

    override fun applyChatTemplate(messages: List<ChatMessage>, addAssistant: Boolean): String {
        if (!info.hasTemplate) {
            return ChatTemplates.chatml(messages, addAssistant)
        }
        return NativeBridge.applyChatTemplate(
            handle,
            messages.map { it.role }.toTypedArray(),
            messages.map { it.content }.toTypedArray(),
            addAssistant,
        )
    }

    override fun startSession(sampling: SamplingParams): GenerationSession =
        NativeGenerationSession(owner, this, sampling)

    override fun close() {
        owner.releaseNative(handle)
    }
}

private class NativeGenerationSession(
    private val owner: NativeEngine,
    override val engine: LoadedEngine,
    sampling: SamplingParams,
) : GenerationSession {

    private val handle: Long = NativeBridge.sessionCreate(
        engineHandle = owner.requireHandle(),
        sampling = sampling,
    )

    @Volatile
    private var closed = false

    override val cancelled: Boolean
        get() = if (closed) true else NativeBridge.sessionCancelled(handle)

    override fun cancel() {
        if (!closed) NativeBridge.sessionCancel(handle)
    }

    override fun processPrompt(tokens: List<Int>): PromptStats {
        val rc = NativeBridge.sessionProcessPrompt(handle, tokens.toIntArray())
        if (rc < 0 && rc != EngineErrorCode.CANCELLED.code) {
            throw mapError(rc, "prompt processing failed")
        }
        // On cancellation the session flag is set and the pipeline emits
        // Done(CANCELLED); we do not treat it as an error here.
        return PromptStats(tokens = tokens.size, durationNs = stats.promptEvalDurationNs)
    }

    override fun sampleNext(): Int {
        val rc = NativeBridge.sessionSampleNext(handle)
        if (rc < 0) throw mapError(rc, "sampling failed")
        return rc
    }

    override fun accept(token: Int) {
        val rc = NativeBridge.sessionAccept(handle, token)
        if (rc < 0 && rc != EngineErrorCode.CANCELLED.code) {
            throw mapError(rc, "token decode failed")
        }
    }

    override fun clearMemory() {
        NativeBridge.sessionClearMemory(handle)
    }

    override val stats: SessionStats
        get() = SessionStats(
            promptEvalCount = NativeBridge.sessionPromptEvalCount(handle),
            promptEvalDurationNs = NativeBridge.sessionPromptEvalDurationNs(handle),
            evalCount = NativeBridge.sessionEvalCount(handle),
            evalDurationNs = NativeBridge.sessionEvalDurationNs(handle),
        )

    override fun close() {
        if (closed) return
        closed = true
        runCatching { NativeBridge.sessionCancel(handle) }
        runCatching { NativeBridge.sessionFree(handle) }
    }

    private fun mapError(rc: Int, what: String): EngineGenerateException {
        val code = EngineErrorCode.from(rc)
        if (code == EngineErrorCode.DECODE_NO_SLOT) {
            return ContextOverflowException(engine.actualContext)
        }
        return EngineGenerateException(code, "$what (native error $rc)")
    }
}
