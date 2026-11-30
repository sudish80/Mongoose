package dev.ollamobile.core.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Scripted fake engine/session for testing the pipeline without native code. */
class FakeEngine(
    private val pieces: List<String>,
    private val eos: Int = 99,
    private val failAfter: Int = Int.MAX_VALUE,
) : LoadedEngine {

    val tokens = pieces.indices.toList()
    var cancelledAfter = Int.MAX_VALUE

    override val info: EngineInfo = EngineInfo(
        name = "fake", architecture = "fake", quantization = "Q4_K_M",
        fileSize = 1, tensorSize = 1, nCtxTrain = 1024, nLayer = 1,
        nEmbd = 1, nHead = 1, actualCtx = 512, nParams = 500_000_000,
        hasTemplate = true, mmap = true, backend = "fake",
    )

    override val actualContext: Int get() = 512
    override val vocabularySize: Int get() = 100
    override val eosToken: Int get() = eos

    override fun tokenize(text: String, addSpecial: Boolean): List<Int> =
        text.split(" ").map { it.hashCode() % 97 }

    override fun detokenize(tokens: List<Int>, lstrip: Boolean): String {
        check(tokens.size == 1)
        val t = tokens[0]
        return if (t == eos) "" else pieces.getOrElse(t) { "?" }
    }

    override fun applyChatTemplate(messages: List<ChatMessage>, addAssistant: Boolean): String =
        ChatTemplates.chatml(messages, addAssistant)

    override fun startSession(sampling: SamplingParams): GenerationSession = FakeSession(this, sampling)
    override fun close() {}
}

class FakeSession(
    override val engine: LoadedEngine,
    private val sampling: SamplingParams,
) : GenerationSession {

    private val fake = engine as FakeEngine
    private var pos = 0
    private val promptTokens = mutableListOf<Int>()
    private val accepted = mutableListOf<Int>()
    override var cancelled = false
        private set

    override fun processPrompt(tokens: List<Int>): PromptStats {
        promptTokens.addAll(tokens)
        return PromptStats(tokens = tokens.size, durationNs = 10_000_000)
    }

    override fun sampleNext(): Int =
        if (pos >= fake.tokens.size) fake.eosToken else fake.tokens[pos]

    override fun accept(token: Int) {
        accepted.add(token)
        pos++
        if (pos >= fake.cancelledAfter) cancelled = true
    }

    override fun cancel() { cancelled = true }
    override fun clearMemory() { pos = 0; accepted.clear() }

    override val stats: SessionStats
        get() = SessionStats(
            promptEvalCount = promptTokens.size.toLong(),
            promptEvalDurationNs = 10_000_000,
            evalCount = accepted.size.toLong(),
            evalDurationNs = 5_000_000,
        )

    override fun close() {}
}

class GeneratePipelineTest {

    @Test
    fun `streams all tokens in order`() = runTest {
        val engine = FakeEngine(listOf("Hello", ", ", "world", "!"))
        val events = GeneratePipeline.generate(engine, "hello world", SamplingParams()).toList()

        val texts = events.filterIsInstance<GenerationEvent.TokenDelta>().joinToString("") { it.text }
        assertThat(texts).isEqualTo("Hello, world!")

        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done).hasSize(1)
        assertThat(done[0].stopReason).isEqualTo(StopReason.STOP)
        assertThat(done[0].generatedTokens).isEqualTo(4)
        assertThat(done[0].stats.evalCount).isEqualTo(4)
    }

    @Test
    fun `numPredict caps generation`() = runTest {
        val engine = FakeEngine(listOf("a", "b", "c", "d", "e"))
        val events = GeneratePipeline.generate(
            engine,
            "p",
            SamplingParams(numPredict = 3),
        ).toList()

        val texts = events.filterIsInstance<GenerationEvent.TokenDelta>().joinToString("") { it.text }
        assertThat(texts).isEqualTo("abc")
        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done[0].stopReason).isEqualTo(StopReason.LENGTH)
        assertThat(done[0].generatedTokens).isEqualTo(3)
    }

    @Test
    fun `stop sequence truncates exactly at the boundary`() = runTest {
        val engine = FakeEngine(listOf("Hello", ", ", "world", " ST", "OP"))
        val events = GeneratePipeline.generate(
            engine,
            "p",
            SamplingParams(stop = listOf("STOP")),
        ).toList()

        val texts = events.filterIsInstance<GenerationEvent.TokenDelta>().joinToString("") { it.text }
        assertThat(texts).isEqualTo("Hello, world ")
        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done[0].stopReason).isEqualTo(StopReason.STOP)
    }

    @Test
    fun `short stop token splits pieces safely`() = runTest {
        val engine = FakeEngine(listOf("aa", "bb", "cc", "dd"))
        val events = GeneratePipeline.generate(
            engine,
            "p",
            SamplingParams(stop = listOf("d")),
        ).toList()

        val texts = events.filterIsInstance<GenerationEvent.TokenDelta>().joinToString("") { it.text }
        assertThat(texts).isEqualTo("aabbc")
    }

    @Test
    fun `cancelled session emits Done(CANCELLED)`() = runTest {
        val engine = FakeEngine(listOf("a", "b", "c", "d"))
        engine.cancelledAfter = 2
        val events = GeneratePipeline.generate(engine, "p", SamplingParams()).toList()

        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done).hasSize(1)
        assertThat(done[0].stopReason).isEqualTo(StopReason.CANCELLED)
    }

    @Test
    fun `empty prompt completes immediately`() = runTest {
        val engine = FakeEngine(listOf("a", "b"))
        val events = GeneratePipeline.generate(engine, "", SamplingParams()).toList()
        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done).hasSize(1)
        assertThat(done[0].stopReason).isEqualTo(StopReason.STOP)
        assertThat(done[0].generatedTokens).isEqualTo(0)
    }
}
