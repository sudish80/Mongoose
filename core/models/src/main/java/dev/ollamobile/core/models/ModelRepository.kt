package dev.ollamobile.core.models

import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.db.DownloadEntity
import dev.ollamobile.core.db.ModelEntity
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Owns the synthetic file store and the Room metadata for models.
 *
 * Layout: <app-files>/models/<safe-name>.gguf
 * - "safe-name" is derived from the model id (name:tag) and is unique.
 * - Copies share the same physical file (reference counted); a physical file
 *   is removed when no non-deleted row references it.
 */
class ModelRepository(
    private val database: AppDatabase,
    private val baseDir: File,
) {
    init {
        baseDir.mkdirs()
    }

    val modelsDir: File get() = baseDir

    /** Stable file name for a model id: "name:tag" -> "name-tag.gguf". */
    fun fileNameFor(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-')
        return if (safe.isEmpty()) "model.gguf" else "$safe.gguf"
    }

    fun pathFor(name: String): File = File(baseDir, fileNameFor(name))

    fun listModels(): List<ModelEntity> = database.modelDao().listAll()

    fun observeModels(): Flow<List<ModelEntity>> = database.modelDao().observeAll()

    fun observeDownloads(): Flow<List<DownloadEntity>> = database.downloadDao().observeAll()

    fun getModel(name: String): ModelEntity? = database.modelDao().byName(name)

    fun isInstalled(name: String): Boolean = getModel(name) != null

    /**
     * Registers a model file that already lives in [modelsDir] (or copies it
     * there from [source]). Computes sha256, parses GGUF metadata and inserts
     * the row. Returns the new entity.
     */
    suspend fun register(
        source: File,
        name: String,
        displayName: String? = null,
        sourceKind: String = "import",
    ): ModelEntity = withContext(Dispatchers.IO) {
        require(source.exists()) { "source file missing: ${source.absolutePath}" }
        require(source.isFile) { "source is not a file" }

        val dest = pathFor(name)
        if (dest.absolutePath != source.absolutePath) {
            dest.parentFile?.mkdirs()
            source.copyTo(dest, overwrite = true)
        }

        val digest = sha256(dest)
        val metadata = try {
            dest.inputStream().use { GGUFParser.parse(it) }
        } catch (e: Exception) {
            GgufMetadata()
        }

        val entity = ModelEntity(
            id = UUID.randomUUID().toString(),
            name = name,
            displayName = displayName ?: name,
            path = dest.absolutePath,
            sizeBytes = dest.length(),
            digest = digest,
            architecture = metadata.architecture.ifEmpty { null },
            quantization = metadata.quantizationLabel.ifEmpty { null },
            parameterSize = null, // filled from native info at load time
            contextTrain = metadata.contextLength,
            sourceKind = sourceKind,
            importedAt = System.currentTimeMillis(),
        )
        database.modelDao().upsert(entity)
        entity
    }

    suspend fun delete(name: String) {
        val model = database.modelDao().byName(name) ?: return
        database.modelDao().markDeleted(model.id)
        pruneIfUnreferenced(model.path)
    }

    suspend fun copy(sourceName: String, destinationName: String): ModelEntity {
        val source = database.modelDao().byName(sourceName)
            ?: throw NoSuchElementException("model '$sourceName' not found")
        val entity = ModelEntity(
            id = UUID.randomUUID().toString(),
            name = destinationName,
            displayName = source.displayName,
            path = source.path,
            sizeBytes = source.sizeBytes,
            digest = source.digest,
            architecture = source.architecture,
            quantization = source.quantization,
            parameterSize = source.parameterSize,
            contextTrain = source.contextTrain,
            sourceKind = "copy",
            importedAt = System.currentTimeMillis(),
        )
        database.modelDao().upsert(entity)
        return entity
    }

    suspend fun touch(name: String) {
        val model = database.modelDao().byName(name) ?: return
        database.modelDao().touch(model.id, System.currentTimeMillis())
    }

    suspend fun renameDisplayName(name: String, newDisplayName: String) {
        val model = database.modelDao().byName(name) ?: return
        database.modelDao().update(model.copy(displayName = newDisplayName))
    }

    private suspend fun pruneIfUnreferenced(path: String) {
        if (database.modelDao().countByPath(path) == 0) {
            withContext(Dispatchers.IO) {
                runCatching { File(path).delete() }
            }
        }
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
