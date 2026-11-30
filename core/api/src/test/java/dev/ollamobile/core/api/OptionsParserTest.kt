package dev.ollamobile.core.api

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Test

class OptionsParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `numeric keep alive is seconds`() {
        assertThat(OptionsParser.keepAliveMs("30")).isEqualTo(30_000)
        assertThat(OptionsParser.keepAliveMs("1.5")).isEqualTo(1_500)
        assertThat(OptionsParser.keepAliveMs("-1")).isEqualTo(-1)
        assertThat(OptionsParser.keepAliveMs(null)).isNull()
    }

    @Test
    fun `go duration keep alive`() {
        assertThat(OptionsParser.keepAliveMs("5m")).isEqualTo(300_000)
        assertThat(OptionsParser.keepAliveMs("2h")).isEqualTo(7_200_000)
        assertThat(OptionsParser.keepAliveMs("500ms")).isEqualTo(500)
        assertThat(OptionsParser.keepAliveMs("1d")).isEqualTo(86_400_000)
    }

    @Test
    fun `invalid keep alive throws`() {
        var threw = false
        try {
            OptionsParser.keepAliveMs("banana")
        } catch (e: ApiValidationException) {
            threw = true
        }
        assertThat(threw).isTrue()
    }

    @Test
    fun `options map maps to sampling params`() {
        val opts = json.parseToJsonElement(
            """{"temperature":0.9,"top_k":10,"top_p":0.5,"min_p":0.1,
               "repeat_penalty":1.2,"presence_penalty":0.3,"frequency_penalty":0.4,
               "repeat_last_n":32,"seed":42,"num_predict":100,"stop":["END","</s>"]}""",
        ).jsonObject

        val p = OptionsParser.toSampling(opts)
        assertThat(p.temperature).isEqualTo(0.9f)
        assertThat(p.topK).isEqualTo(10)
        assertThat(p.topP).isEqualTo(0.5f)
        assertThat(p.minP).isEqualTo(0.1f)
        assertThat(p.repeatPenalty).isEqualTo(1.2f)
        assertThat(p.presencePenalty).isEqualTo(0.3f)
        assertThat(p.frequencyPenalty).isEqualTo(0.4f)
        assertThat(p.repeatLastN).isEqualTo(32)
        assertThat(p.seed).isEqualTo(42)
        assertThat(p.numPredict).isEqualTo(100)
        assertThat(p.stop).containsExactly("END", "</s>").inOrder()
    }

    @Test
    fun `defaults when options absent`() {
        val p = OptionsParser.toSampling(emptyMap())
        assertThat(p.temperature).isEqualTo(0.8f)
        assertThat(p.topK).isEqualTo(40)
        assertThat(p.topP).isEqualTo(0.9f)
        assertThat(p.numPredict).isEqualTo(-1)
    }

    @Test
    fun `runner options map to load params`() {
        val opts = json.parseToJsonElement(
            """{"num_ctx":4096,"num_batch":256,"num_thread":6,"use_mmap":false}""",
        ).jsonObject
        val lp = OptionsParser.toLoadParams(opts)
        assertThat(lp.contextLength).isEqualTo(4096)
        assertThat(lp.batchSize).isEqualTo(256)
        assertThat(lp.threads).isEqualTo(6)
        assertThat(lp.useMmap).isFalse()
    }

    @Test
    fun `unknown options are ignored`() {
        val opts = json.parseToJsonElement("""{"totally_unknown":1}""").jsonObject
        val p = OptionsParser.toSampling(opts)
        assertThat(p.temperature).isEqualTo(0.8f)
    }
}
