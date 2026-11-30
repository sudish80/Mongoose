package dev.ollamobile.core.models

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelDownloaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: ModelDownloader

    private val payload = ByteArray(4096) { (it % 251).toByte() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = ModelDownloader(throttleMs = 0)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `full download verifies sha256`() = runBlocking {
        val sha = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        server.enqueue(
            MockResponse().setBody(payload).addHeader("Content-Length", payload.size.toString()),
        )

        val dest = tmp.newFile("model.gguf")
        val result = downloader.download(server.url("/model.gguf").toString(), dest, sha)

        assertThat(result).isInstanceOf(DownloadResult.Success::class.java)
        val success = result as DownloadResult.Success
        assertThat(success.bytesDownloaded).isEqualTo(payload.size.toLong())
        assertThat(success.sha256Hex).isEqualTo(sha)
        assertThat(dest.readBytes()).isEqualTo(payload)
    }

    @Test
    fun `hash mismatch fails and removes partial`() = runBlocking {
        server.enqueue(MockResponse().setBody(payload))
        val dest = tmp.newFile("model.gguf")
        val result = downloader.download(server.url("/model.gguf").toString(), dest, "0".repeat(64))

        assertThat(result).isInstanceOf(DownloadResult.Failure::class.java)
        val failure = result as DownloadResult.Failure
        assertThat(failure.message).contains("sha256 mismatch")
        assertThat(dest.exists()).isFalse()
        assertThat(File(dest.absolutePath + ".part").exists()).isFalse()
    }

    @Test
    fun `resume continues from range offset`() = runBlocking {
        val half = payload.copyOfRange(0, payload.size / 2)
        val rest = payload.copyOfRange(payload.size / 2, payload.size)

        // first "attempt" left a partial file
        val dest = tmp.newFile("model.gguf")
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(half)

        // server supports ranges: serve 206 with the remainder
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setBody(rest)
                .addHeader("Content-Range", "bytes=${half.size}-${payload.size - 1}/${payload.size}")
                .addHeader("Content-Length", rest.size.toString()),
        )

        var requestedRange: String? = null
        val result = downloader.download(
            server.url("/model.gguf").toString(),
            dest,
            onProgress = { _, _ -> },
            expectedSha256Hex = null,
        ).also {
            requestedRange = server.takeRequest().getHeader("Range")
        }

        assertThat(requestedRange).isEqualTo("bytes=${half.size}-")
        assertThat(result).isInstanceOf(DownloadResult.Success::class.java)
        assertThat(dest.readBytes()).isEqualTo(payload)
    }

    @Test
    fun `server ignoring range restarts cleanly`() = runBlocking {
        val half = payload.copyOfRange(0, payload.size / 2)
        val dest = tmp.newFile("model.gguf")
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(half)

        // server answers 200 (full body) even though we asked for a range
        server.enqueue(MockResponse().setBody(payload))

        val result = downloader.download(server.url("/model.gguf").toString(), dest)

        assertThat(result).isInstanceOf(DownloadResult.Success::class.java)
        assertThat(dest.readBytes()).isEqualTo(payload)
    }

    @Test
    fun `cancel stops the call`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(payload)
                .setHeadersDelay(5, java.util.concurrent.TimeUnit.SECONDS),
        )
        val dest = tmp.newFile("model.gguf")
        val job = kotlinx.coroutines.launch {
            downloader.download(server.url("/model.gguf").toString(), dest)
        }
        kotlinx.coroutines.delay(200)
        downloader.cancel()
        val result = job.await()
        assertThat(result).isInstanceOf(DownloadResult.Failure::class.java)
        val failure = result as DownloadResult.Failure
        assertThat(failure.resumeable).isTrue()
    }
}
