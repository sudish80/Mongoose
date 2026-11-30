package dev.ollamobile.core.engine

/**
 * Domain types for the inference engine layer.
 *
 * These types are engine-agnostic: the llama.cpp JNI implementation
 * ([NativeEngine]) is the first (and today only) implementation, but a future
 * custom engine can implement the same interfaces without touching UI or API
 * code.
 */

/** Load-time engine parameters. */
data class EngineLoadParams(
    val contextLength: Int = 2048,
    val batchSize: Int = 512,
    val ubatchSize: Int = 512,
    /** 0 = auto (device core count, capped at 8). */
    val threads: Int = 0,
    /** 0 = auto (same as [threads]). */
    val threadsBatch: Int = 0,
    val useMmap: Boolean = true,
    val flashAttention: Boolean = false,
) {
    val resolvedThreads: Int
        get() = if (threads > 0) threads else Runtime.getRuntime().availableProcessors().coerceAtLeast(2).coerceAtMost(8)

    val resolvedThreadsBatch: Int
        get() = if (threadsBatch > 0) threadsBatch else resolvedThreads

    init {
        require(contextLength in 512..131072) { "contextLength out of range" }
        require(batchSize in 1..8192) { "batchSize out of range" }
        require(ubatchSize in 1..8192) { "ubatchSize out of range" }
    }
}

/** Result of attempting to load a model through an [InferenceEngine]. */
sealed class EngineLoadResult {
    data class Success(
        val engine: LoadedEngine,
        val actualContext: Int,
        val loadDurationNs: Long,
        val mmap: Boolean,
    ) : EngineLoadResult()

    data class Failure(
        val reason: EngineLoadFailure,
        val message: String,
        val suggestedContext: Int? = null,
    ) : EngineLoadResult()
}

enum class EngineLoadFailure {
    FILE_NOT_FOUND,
    INVALID_GGUF,
    LOAD_FAILED,
    CONTEXT_INIT_FAILED,
    OUT_OF_MEMORY,
    UNKNOWN,
}

/** Static metadata read from the GGUF (native side) after load. */
data class EngineInfo(
    val name: String,
    val architecture: String,
    val quantization: String,
    val fileSize: Long,
    val tensorSize: Long,
    val nCtxTrain: Int,
    val nLayer: Int,
    val nEmbd: Int,
    val nHead: Int,
    /** Actual context after auto-reduction (may be < requested). */
    val actualCtx: Int,
    val nParams: Long,
    val hasTemplate: Boolean,
    val mmap: Boolean,
    val backend: String,
) {
    val parameterLabel: String
        get() = formatParamCount(nParams)

    companion object {
        fun formatParamCount(n: Long): String = when {
            n >= 1_000_000_000 -> String.format("%.2fB", n / 1e9)
            n >= 1_000_000 -> String.format("%.1fM", n / 1e6)
            n >= 1_000 -> String.format("%.1fK", n / 1e3)
            else -> n.toString()
        }
    }
}

/** One chat message (role + text). Images are not supported in Phase A. */
data class ChatMessage(
    val role: String,
    val content: String,
)

/** Sampling / generation parameters (mirrors the Ollama `options` object). */
data class SamplingParams(
    val temperature: Float = 0.8f,
    val topK: Int = 40,
    val topP: Float = 0.9f,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.0f,
    val presencePenalty: Float = 0.0f,
    val frequencyPenalty: Float = 0.0f,
    val repeatLastN: Int = 64,
    /** 0 = random (native entropy). */
    val seed: Long = 0L,
    /** -1 = until EOS/stop (hard cap applied by the pipeline). */
    val numPredict: Int = -1,
    val stop: List<String> = emptyList(),
) {
    init {
        require(temperature >= 0f) { "temperature must be >= 0" }
        require(topK >= 0) { "top_k must be >= 0" }
        require(topP in 0f..1f) { "top_p must be in [0,1]" }
        require(minP in 0f..1f) { "min_p must be in [0,1]" }
        require(repeatPenalty >= 0f) { "repeat_penalty must be >= 0" }
        require(numPredict == -1 || numPredict > 0) { "num_predict must be -1 or > 0" }
    }
}

data class PromptStats(
    val tokens: Int,
    val durationNs: Long,
)

data class SessionStats(
    val promptEvalCount: Long = 0,
    val promptEvalDurationNs: Long = 0,
    val evalCount: Long = 0,
    val evalDurationNs: Long = 0,
)

/** Error codes returned by the native bridge (kept in sync with engine.h). */
enum class EngineErrorCode(val code: Int) {
    INVALID_PATH(1),
    MODEL_LOAD_FAILED(2),
    CONTEXT_INIT_FAILED(3),
    DECODE_NO_SLOT(4),
    DECODE_FAILED(5),
    CANCELLED(6),
    INVALID_BATCH(7),
    NO_TEMPLATE(8),
    INTERNAL(9);

    companion object {
        fun from(v: Int): EngineErrorCode = entries.firstOrNull { it.code == v } ?: INTERNAL
    }
}

open class EngineException(
    val errorCode: EngineErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class EngineLoadException(errorCode: EngineErrorCode, message: String) :
    EngineException(errorCode, message)

class EngineGenerateException(errorCode: EngineErrorCode, message: String) :
    EngineException(errorCode, message)

/** Thrown when the requested prompt/context exceeds the created context. */
class ContextOverflowException(context: Int) :
    EngineGenerateException(
        EngineErrorCode.DECODE_NO_SLOT,
        "context overflow: input exceeds the model context ($context tokens). " +
            "Increase num_ctx or truncate the conversation history.",
    )

/** Pre-load memory estimate (model weights + KV cache). */
data class MemoryEstimate(
    val weightsBytes: Long,
    val kvCacheBytes: Long,
    val totalBytes: Long,
    val contextLength: Int,
) {
    companion object {
        /**
         * KV cache size ≈ n_ctx × n_layer × n_embd × 4 bytes.
         * 2 bytes (f16) per element, K and V each, one pair per layer.
         */
        fun kvCacheBytes(nCtx: Int, nLayer: Int, nEmbd: Int): Long =
            nCtx.toLong() * nLayer * nEmbd * 4L
    }
}
