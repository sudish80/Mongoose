package dev.ollamobile.core.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EngineModelsTest {

    @Test
    fun `kv cache estimate matches formula`() {
        assertThat(MemoryEstimate.kvCacheBytes(nCtx = 2048, nLayer = 28, nEmbd = 2048))
            .isEqualTo(2048L * 28 * 2048 * 4)
    }

    @Test
    fun `estimate combines weights and kv`() {
        val e = MemoryEstimate(weightsBytes = 412_000_000, kvCacheBytes = 469_762_048, totalBytes = 0, contextLength = 2048)
        assertThat(e.totalBytes).isEqualTo(0)
        val est = e.copy(totalBytes = e.weightsBytes + e.kvCacheBytes)
        assertThat(est.totalBytes).isEqualTo(881_762_048)
    }

    @Test
    fun `param count formatting`() {
        assertThat(EngineInfo.formatParamCount(490_000_000)).isEqualTo("0.49B")
        assertThat(EngineInfo.formatParamCount(1_000_000_000)).isEqualTo("1.00B")
        assertThat(EngineInfo.formatParamCount(3_000_000)).isEqualTo("3.0M")
        assertThat(EngineInfo.formatParamCount(900)).isEqualTo("900")
    }

    @Test
    fun `sampling params validation`() {
        assertThat(SamplingParams().temperature).isEqualTo(0.8f)
        assertThat(SamplingParams().numPredict).isEqualTo(-1)

        var threw = false
        try {
            SamplingParams(temperature = -1f)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertThat(threw).isTrue()
    }

    @Test
    fun `engine load params resolve threads`() {
        val p = EngineLoadParams()
        assertThat(p.resolvedThreads).isAtLeast(2)
        assertThat(p.resolvedThreadsBatch).isEqualTo(p.resolvedThreads)
        val fixed = EngineLoadParams(threads = 6, threadsBatch = 3)
        assertThat(fixed.resolvedThreads).isEqualTo(6)
        assertThat(fixed.resolvedThreadsBatch).isEqualTo(3)
    }

    @Test
    fun `chatml fallback renders correctly`() {
        val messages = listOf(
            ChatMessage("system", "You are helpful."),
            ChatMessage("user", "Hi"),
            ChatMessage("assistant", "Hello!"),
            ChatMessage("user", "Bye"),
        )
        val rendered = ChatTemplates.chatml(messages, addAssistant = true)
        assertThat(rendered).contains("<|im_start|>system\nYou are helpful.\n<|im_end|>\n")
        assertThat(rendered).contains("<|im_start|>user\nHi\n<|im_end|>\n")
        assertThat(rendered).contains("<|im_start|>assistant\nHello!\n<|im_end|>\n")
        assertThat(rendered).endsWith("<|im_start|>assistant\n")
    }
}
