package dev.ollamobile.core.models

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream

class GGUFParserTest {

    @Test
    fun `parses metadata and skips arrays`() {
        val data = TestGguf.bytes()
        val meta = GGUFParser.parse(ByteArrayInputStream(data))

        assertThat(meta.name).isEqualTo("Test Model")
        assertThat(meta.architecture).isEqualTo("llama")
        assertThat(meta.fileType).isEqualTo(15)
        assertThat(meta.quantizationLabel).isEqualTo("Q4_K_M")
        assertThat(meta.contextLength).isEqualTo(4096)
        assertThat(meta.blockCount).isEqualTo(32)
        assertThat(meta.embeddingLength).isEqualTo(4096)
        assertThat(meta.headCount).isEqualTo(32)
        assertThat(meta.hasChatTemplate).isTrue()
    }

    @Test
    fun `parses without template`() {
        val data = TestGguf.bytes(withTemplate = false)
        val meta = GGUFParser.parse(ByteArrayInputStream(data))
        assertThat(meta.hasChatTemplate).isFalse()
    }

    @Test
    fun `rejects non-gguf magic`() {
        val junk = ByteArray(256) { 0x41.toByte() }
        var threw = false
        try {
            GGUFParser.parse(ByteArrayInputStream(junk))
        } catch (e: GGUFParser.GgufParseException) {
            threw = true
        }
        assertThat(threw).isTrue()
        assertThat(GGUFParser.sniff(ByteArrayInputStream(junk))).isFalse()
        assertThat(GGUFParser.sniff(ByteArrayInputStream(TestGguf.bytes()))).isTrue()
    }

    @Test
    fun `rejects truncated file`() {
        val data = TestGguf.bytes()
        val truncated = data.copyOf(data.size / 2)
        var threw = false
        try {
            GGUFParser.parse(ByteArrayInputStream(truncated))
        } catch (e: Exception) {
            threw = true
        }
        assertThat(threw).isTrue()
    }
}
