package dev.ollamobile.core.runtime

import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.EngineInfo
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.SamplingParams
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface RuntimePhase {
    data object Idle : RuntimePhase

    data class Loading(
        val modelName: String,
        val progress: Float? = null,
    ) : RuntimePhase

    data class Loaded(
        val modelName: String,
        val actualContext: Int,
        val info: EngineInfo,
        val keepAliveUntil: Long?,
        val mmap: Boolean,
    ) : RuntimePhase
}

data class RuntimeState(
    val phase: RuntimePhase = RuntimePhase.Idle,
    val activeRequests: Int = 0,
    val lastError: String? = null,
) {
    val loadedModelName: String? get() = (phase as? RuntimePhase.Loaded)?.modelName
}

/** Errors surfaced by the runtime (typed, not just strings). */
sealed class RuntimeError(message: String? = null) : Exception(message) {
    data class ModelNotFound(val name: String) : RuntimeError("model not found: $name")
    data object EngineBusy : RuntimeError("engine busy with another request")
    data class LoadFailed(val reason: String) : RuntimeError("load failed: $reason")
    data class MemoryRefused(val estimateBytes: Long, val availableBytes: Long) :
        RuntimeError("not enough memory (need ~${estimateBytes / 1_000_000} MB)")
    data class NotInstalled(val name: String) : RuntimeError("model not installed: $name")
}

/** A model as seen by the API/UI (no file paths leaked). */
data class ModelSummary(
    val name: String,
    val displayName: String,
    val sizeBytes: Long,
    val digest: String?,
    val modifiedAtEpochMs: Long,
    val architecture: String?,
    val quantization: String?,
    val parameterSize: String?,
    val contextTrain: Int?,
)

/** Chat/generate request (domain shape; API DTOs are adapted to this). */
data class GenerateRequest(
    val modelName: String,
    /** Pre-rendered prompt. When null and [messages] is set, the engine templates them. */
    val prompt: String? = null,
    val messages: List<ChatMessage>? = null,
    val system: String? = null,
    /** Raw=true: use [prompt] verbatim (no template, no system). */
    val raw: Boolean = false,
    val sampling: SamplingParams = SamplingParams(),
    val keepAliveMs: Long? = null,
    val loadParams: EngineLoadParams = EngineLoadParams(),
)

sealed interface PullEvent {
    data class Status(val status: String) : PullEvent
    /** Real transfer progress (bytes). */
    data class Progress(val total: Long, val completed: Long) : PullEvent
    data object Done : PullEvent
    data class Failed(val message: String) : PullEvent
}

/** Summary of the most recent generation (real measured values). */
data class GenerationSummary(
    val promptEvalCount: Int = 0,
    val promptEvalDurationNs: Long = 0,
    val evalCount: Int = 0,
    val evalDurationNs: Long = 0,
    val stopReason: String? = null,
    val atMs: Long = System.currentTimeMillis(),
) {
    /** Decode tokens per second (0 when no eval happened). */
    val evalTps: Double
        get() = if (evalDurationNs > 0) evalCount * 1_000_000_000.0 / evalDurationNs else 0.0

    val totalDurationNs: Long get() = promptEvalDurationNs + evalDurationNs

    /** Tokens consumed in the context for this turn (prompt + generated). */
    val contextTokens: Int get() = promptEvalCount + evalCount
}

/** Live status of an in-flight model download (real bytes). */
data class ActiveDownload(
    val modelName: String,
    val total: Long,
    val completed: Long,
    val status: String,
) {
    val fraction: Float
        get() = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/**
 * The single entry point for UI and API. Implementations must be thread-safe
 * and own the engine lifecycle, the request queue, keep-alive, and eviction.
 */
interface RuntimeGateway {
    val state: StateFlow<RuntimeState>

    suspend fun listModels(): List<ModelSummary>

    suspend fun loadModel(name: String, params: EngineLoadParams = EngineLoadParams()): Result<Unit>

    suspend fun unloadModel()

    suspend fun deleteModel(name: String): Result<Unit>

    suspend fun copyModel(source: String, destination: String): Result<Unit>

    /** Pulls a catalog model with progress events. */
    fun pull(catalogName: String): Flow<PullEvent>

    /** Streaming generation. Cancelling the collection cancels generation. */
    fun generate(request: GenerateRequest): Flow<GenerationEvent>
}
