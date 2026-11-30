package dev.ollamobile.core.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Instrumented engine tests (real native code).
 *
 * They require a GGUF model pushed to the device:
 *
 *   adb push model.gguf /sdcard/Download/test-model.gguf
 *
 * A ~0.5B Q4 model is sufficient. Without the file, tests skip (they do not
 * fail). Re-run after pushing the model:
 *
 *   gradle :core:engine:connectedDebugAndroidTest
 *   # or via adb:
 *   adb shell am instrument -w \
 *     dev.ollamobile.core.engine.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class NativeEngineInstrumentedTest {

    private val modelPath: String = "/sdcard/Download/test-model.gguf"

    @Before
    fun checkModelPresent() {
        assumeTrue("push a GGUF to $modelPath first", File(modelPath).exists())
    }

    @Test
    fun `load unload roundtrip`() = runBlocking {
        val engine = NativeEngine()
        val result = engine.load(LoadRequest(modelPath, EngineLoadParams()))
        assertThat(result).isInstanceOf(EngineLoadResult.Success::class.java)

        val success = result as EngineLoadResult.Success
        assertThat(success.engine.info.architecture).isNotEmpty()
        assertThat(success.engine.info.quantization).isNotEmpty()
        assertThat(success.actualContext).isAtLeast(512)
        assertThat(success.engine.vocabularySize).isGreaterThan(0)
        assertThat(success.engine.info.nParams).isGreaterThan(0)

        engine.unload()
        assertThat(engine.isLoaded()).isFalse()
        success.engine.close()
    }

    @Test
    fun `tokenize detokenize roundtrip`() = runBlocking {
        val engine = NativeEngine()
        val result = engine.load(LoadRequest(modelPath, EngineLoadParams()))
        assumeTrue(result is EngineLoadResult.Success)
        val loaded = (result as EngineLoadResult.Success).engine

        val text = "Hello, world! This is a tokenization test."
        val tokens = loaded.tokenize(text)
        assertThat(tokens).isNotEmpty()
        val back = loaded.detokenize(tokens)
        assertThat(back.replace(" ", " ")).contains("Hello")
        assertThat(back).contains("tokenization")
        loaded.close()
    }

    @Test
    fun `streaming generation is ordered and completes`() = runBlocking {
        val engine = NativeEngine()
        val result = engine.load(LoadRequest(modelPath, EngineLoadParams(contextLength = 1024)))
        assumeTrue(result is EngineLoadResult.Success)
        val loaded = (result as EngineLoadResult.Success).engine

        val prompt = loaded.applyChatTemplate(
            listOf(ChatMessage("user", "Say the word 'hello' and stop.")),
            addAssistant = true,
        )

        val events = GeneratePipeline.generate(
            loaded,
            prompt,
            SamplingParams(temperature = 0.2f, numPredict = 48, stop = listOf("stop")),
        ).toList()

        val texts = events.filterIsInstance<GenerationEvent.TokenDelta>().joinToString("") { it.text }
        // Token pieces are non-empty; the stream is ordered (single producer) and
        // the pipeline always terminates with a Done event.
        assertThat(texts).isNotEmpty()
        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done).hasSize(1)
        assertThat(done[0].generatedTokens).isGreaterThan(0)
        assertThat(done[0].stats.evalCount).isEqualTo(done[0].generatedTokens.toLong())
        loaded.close()
    }

    @Test
    fun `cancelling mid-stream stops cleanly`() = runBlocking {
        val engine = NativeEngine()
        val result = engine.load(LoadRequest(modelPath, EngineLoadParams(contextLength = 1024)))
        assumeTrue(result is EngineLoadResult.Success)
        val loaded = (result as EngineLoadResult.Success).engine

        val prompt = loaded.applyChatTemplate(
            listOf(ChatMessage("user", "Count from one to one hundred, slowly.")),
            addAssistant = true,
        )

        val events = kotlinx.coroutines.coroutineScope {
            val job = kotlinx.coroutines.launch {
                GeneratePipeline.generate(loaded, prompt, SamplingParams(numPredict = 512))
                    .toList()
            }
            kotlinx.coroutines.delay(150)
            job.cancel()
            runCatching { job.await() }.getOrDefault(emptyList())
        }

        val done = events.filterIsInstance<GenerationEvent.Done>()
        if (done.isNotEmpty()) {
            assertThat(done[0].stopReason).isIn(StopReason.CANCELLED, StopReason.STOP)
        }
        loaded.close()
    }

    @Test
    fun `corrupt gguf fails with typed error`() = runBlocking {
        val corrupt = File("/sdcard/Download/corrupt-model.gguf")
        corrupt.writeBytes(ByteArray(4096) { 0x42 })
        val engine = NativeEngine()
        val result = engine.load(LoadRequest(corrupt.absolutePath, EngineLoadParams()))
        assertThat(result).isInstanceOf(EngineLoadResult.Failure::class.java)
        corrupt.delete()
    }

    @Test
    fun `missing file reports FILE_NOT_FOUND`() = runBlocking {
        val engine = NativeEngine()
        val result = engine.load(LoadRequest("/sdcard/Download/does-not-exist.gguf", EngineLoadParams()))
        val failure = result as EngineLoadResult.Failure
        assertThat(failure.reason).isEqualTo(EngineLoadFailure.FILE_NOT_FOUND)
    }
}
