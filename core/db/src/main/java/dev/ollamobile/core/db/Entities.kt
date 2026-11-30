package dev.ollamobile.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A model on disk. The GGUF binary itself lives in app-specific storage
 * ([ModelRepository] in :core:models); only metadata is stored here.
 */
@Entity(
    tableName = "models",
    indices = [Index(value = ["name"], unique = true), Index(value = ["path"])],
)
data class ModelEntity(
    @PrimaryKey val id: String,
    /** Ollama-style id, e.g. "qwen2.5:0.5b-q4-k-m". */
    val name: String,
    val displayName: String,
    /** Absolute path of the GGUF file. */
    val path: String,
    val sizeBytes: Long,
    /** "sha256:<hex>" when known (computed at import/download time). */
    val digest: String?,
    /** GGUF architecture, e.g. "qwen2". */
    val architecture: String?,
    val quantization: String?,
    /** Human-readable parameter size, e.g. "0.49B". */
    val parameterSize: String?,
    val contextTrain: Int?,
    /** "catalog" | "download" | "import". */
    val sourceKind: String,
    val importedAt: Long,
    val lastUsedAt: Long?,
    /** Soft delete flag; the physical file is pruned when unreferenced. */
    val deleted: Boolean = false,
) {
    val tag: String
        get() = name.substringAfter(':', "latest")
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** Model id (name:tag) this conversation runs on. */
    val modelName: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "messages", indices = [Index(value = ["conversationId"])])
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** "user" | "assistant" | "system". */
    val role: String,
    val content: String,
    val createdAt: Long,
    /** Rendered prompt used for this assistant reply (regenerate support). */
    val prompt: String? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val stopReason: String? = null,
    /** Sampling seed used (0 = random). */
    val seed: Long? = null,
)

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["modelName"], unique = true)],
)
data class DownloadEntity(
    @PrimaryKey val id: String,
    val modelName: String,
    val url: String,
    val fileName: String,
    val totalBytes: Long?,
    val downloadedBytes: Long,
    val digestExpected: String?,
    val status: String,
    val error: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "runtime_meta")
data class RuntimeMetaEntity(
    @PrimaryKey val metaKey: String,
    val value: String,
)
