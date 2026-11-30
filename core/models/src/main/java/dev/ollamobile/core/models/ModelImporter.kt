package dev.ollamobile.core.models

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.ollamobile.core.db.ModelEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Imports GGUF models into app storage.
 *
 * Two sources:
 *  - storage access framework URIs (ACTION_OPEN_DOCUMENT results)
 *  - plain file paths (e.g. `adb push model.gguf /sdcard/Download/` then
 *    a direct path import from the debug screen)
 */
class ModelImporter(
    private val context: Context,
    private val repository: ModelRepository,
) {
    val lastError: String? = null

    /**
     * Copies the content stream from a SAF URI into the model store.
     * [suggestedName] is an Ollama-style name; when null it is derived from
     * the document display name.
     */
    suspend fun importUri(uri: Uri, suggestedName: String? = null): ModelEntity =
        withContext(Dispatchers.IO) {
            val doc = DocumentFile.fromSingleUri(context, uri)
                ?: throw IllegalArgumentException("cannot open document $uri")
            val displayName = doc.name ?: "model"
            val name = suggestedName ?: nameFromDisplay(displayName)
            val dest = repository.pathFor(name)

            val size = context.contentResolver.openAssetFileDescriptor(uri, "r")
                ?.length ?: -1L

            context.contentResolver.openInputStream(uri)?.use { input ->
                if (!GGUFParser.sniff(input)) {
                    throw IllegalArgumentException("not a GGUF file: $displayName")
                }
                dest.parentFile?.mkdirs()
                // stream copy
                val buf = ByteArray(128 * 1024)
                dest.outputStream().use { out ->
                    var written = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                    }
                }
            } ?: throw IllegalArgumentException("cannot read $uri")

            repository.register(dest, name, displayName = displayName, sourceKind = "import")
        }

    /** Direct path import (adb-pushed models, file managers). */
    suspend fun importPath(path: String, suggestedName: String? = null): ModelEntity =
        withContext(Dispatchers.IO) {
            val source = File(path)
            if (!source.exists()) throw IllegalArgumentException("file not found: $path")
            val name = suggestedName ?: nameFromDisplay(source.name)
            repository.register(source, name, displayName = source.name, sourceKind = "import")
        }

    /** "qwen2.5-0.5b-instruct-q4_k_m.gguf" -> "qwen2.5:0.5b-instruct-q4-k-m" */
    fun nameFromDisplay(displayName: String): String {
        val base = displayName.substringBeforeLast('.') // strip extension
        val cleaned = base
            .replace(Regex("[^A-Za-z0-9._-]"), "-")
            .trim('-')
        return if (cleaned.isEmpty()) "imported:latest" else "$cleaned:latest".replace("::", ":")
    }
}
