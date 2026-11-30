package dev.ollamobile.core.models

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed class DownloadResult {
    data class Success(val file: File, val sha256Hex: String?, val bytesDownloaded: Long) : DownloadResult()
    data class Failure(val message: String, val resumeable: Boolean = false) : DownloadResult()
}

/**
 * Resumable, sha256-verified HTTP downloader.
 *
 * - Partial data lives in `<dest>.part`.
 * - On start we attempt `Range: bytes=<partSize>-`; if the server answers
 *   200 (no range support) the partial file is truncated and we redownload.
 * - `onProgress(total, downloaded)` is called on a background thread at most
 *   every [throttleMs] milliseconds.
 * - Cancellation: call [cancel] (or cancel the calling coroutine and let
 *   [withContext] propagate; the OkHttp call is tied to the dispatcher).
 */
class ModelDownloader(
    private val client: OkHttpClient = ModelDownloader.defaultClient(),
    private val throttleMs: Long = 250,
) {
    @Volatile
    private var activeCall: okhttp3.Call? = null

    suspend fun download(
        url: String,
        dest: File,
        expectedSha256Hex: String? = null,
        onProgress: (total: Long, downloaded: Long) -> Unit = { _, _ -> },
    ): DownloadResult = withContext(Dispatchers.IO) {
        val part = File(dest.parentFile, dest.name + ".part")
        part.parentFile?.mkdirs()

        var offset = part.length()
        var lastEmit = 0L
        var lastEmitAt = 0L
        var total = 0L
        val digest = MessageDigest.getInstance("SHA-256")

        // hash any bytes already downloaded (resume path)
        if (offset > 0) {
            part.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                var remaining = offset
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    remaining -= n
                }
            }
        }

        val request = Request.Builder()
            .url(url)
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()

        val call = client.newCall(request)
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext DownloadResult.Failure("HTTP ${response.code}", resumeable = response.code == 416)
                }
                when {
                    // server ignored our range -> restart from zero
                    response.code == 200 && offset > 0 -> {
                        offset = 0
                        part.delete()
                        RandomAccessFile(part, "rw").use { it.setLength(0) }
                    }
                    // 206 partial
                    response.code == 206 -> {
                        // content-range says "bytes start-end/total"
                        val cr = response.header("Content-Range") ?: ""
                        val m = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").find(cr)
                        val start = m?.groupValues?.get(1)?.toLongOrNull() ?: offset
                        if (start != offset) {
                            // server gave us a different starting point than expected
                            offset = 0
                            part.delete()
                            RandomAccessFile(part, "rw").use { it.setLength(0) }
                            digest.reset()
                        } else {
                            total = m?.groupValues?.get(3)?.toLongOrNull()
                                ?: response.body?.contentLength()?.let { it + offset } ?: 0
                        }
                    }
                }

                val body = response.body ?: return@withContext DownloadResult.Failure("empty response body")
                if (total <= 0) total = body.contentLength().let { if (it in 1..Long.MAX_VALUE) it + offset else 0 }

                RandomAccessFile(part, "rw").use { raf ->
                    raf.seek(offset)
                    val buf = ByteArray(128 * 1024)
                    var downloaded = offset
                    while (true) {
                        val n = body.byteStream().read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmitAt >= throttleMs) {
                            lastEmitAt = now
                            onProgress(total, downloaded)
                        }
                    }
                }

                val finalSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedSha256Hex != null && !finalSha.equals(expectedSha256Hex, ignoreCase = true)) {
                    part.delete()
                    return@withContext DownloadResult.Failure("sha256 mismatch: expected $expectedSha256Hex got $finalSha")
                }

                val bytesDownloaded = part.length()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                DownloadResult.Success(dest, finalSha, bytesDownloaded)
            }
        } catch (e: java.io.IOException) {
            DownloadResult.Failure("network error: ${e.message}", resumeable = true)
        } finally {
            activeCall = null
        }
    }

    fun cancel() {
        activeCall?.cancel()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
