package dev.ollamobile.core.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class OpenAiApiTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private fun withApp(block: suspend FakeGateway.(io.ktor.client.HttpClient) -> Unit) = runTest {
        testApplication {
            val gateway = FakeGateway()
            application {
                ollamaModule(gateway, json)
                openAiModule(gateway, json)
            }
            val client = createClient { expectSuccess = false }
            gateway.block(client)
        }
    }

    @Test
    fun `models list`() = withApp { client ->
        val r = client.get("/v1/models")
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val list = json.decodeFromString<OpenAiModelListDto>(r.bodyAsText())
        assertThat(list.data).hasSize(1)
        assertThat(list.data[0].id).isEqualTo("qwen2.5:0.5b-q4-k-m")
    }

    @Test
    fun `chat completions non-stream`() = withApp { client ->
        val body = json.encodeToString(
            OpenAiChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(OpenAiMessageDto("user", "hi")),
                stream = false,
                max_tokens = 4,
            ),
        )
        val r = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val resp = json.decodeFromString<OpenAiChatResponseDto>(r.bodyAsText())
        assertThat(resp.`object`).isEqualTo("chat.completion")
        assertThat(resp.choices).hasSize(1)
        assertThat(resp.choices[0].message.content).isEqualTo("Hello, world!")
        assertThat(resp.choices[0].finish_reason).isEqualTo("stop")
        assertThat(resp.usage!!.prompt_tokens).isEqualTo(12)
        assertThat(resp.usage!!.completion_tokens).isEqualTo(4)
    }

    @Test
    fun `chat completions streams sse`() = withApp { client ->
        val body = json.encodeToString(
            OpenAiChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(OpenAiMessageDto("user", "hi")),
                stream = true,
            ),
        )
        val r = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        assertThat(r.contentType()?.withoutParameters()).isEqualTo(ContentType("text", "event-stream"))

        val text = r.bodyAsText()
        assertThat(text).contains("data: [DONE]\n\n")
        val chunks = text.split("data: ").mapNotNull { s ->
            s.substringBefore("\n\n").takeIf { it.isNotBlank() && it != "[DONE]" }
        }
        assertThat(chunks).isNotEmpty()
        val last = json.decodeFromString<OpenAiChatChunkDto>(chunks.last())
        assertThat(last.choices[0].finish_reason).isEqualTo("stop")
        assertThat(last.usage).isNotNull()
        val joined = chunks.dropLast(1).joinToString("") { c ->
            json.decodeFromString<OpenAiChatChunkDto>(c).choices[0].delta.content
        }
        assertThat(joined).isEqualTo("Hello, world!")
    }

    @Test
    fun `completions non-stream`() = withApp { client ->
        val body = json.encodeToString(
            OpenAiCompletionRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                prompt = json.parseToJsonElement("\"say hi\""),
                stream = false,
                max_tokens = 4,
            ),
        )
        val r = client.post("/v1/completions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val resp = json.decodeFromString<OpenAiCompletionResponseDto>(r.bodyAsText())
        assertThat(resp.choices[0].text).isEqualTo("Hello, world!")
        assertThat(resp.usage!!.total_tokens).isEqualTo(16)
    }

    @Test
    fun `unknown model returns openai-shaped error`() = withApp { client ->
        val body = json.encodeToString(
            OpenAiChatRequestDto(
                model = "nope:latest",
                messages = listOf(OpenAiMessageDto("user", "x")),
            ),
        )
        val r = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertThat(r.status).isEqualTo(HttpStatusCode.NotFound)
        val err = json.decodeFromString<OpenAiErrorDto>(r.bodyAsText())
        assertThat(err.error.message).contains("nope")
    }

    @Test
    fun `n greater than 1 is rejected`() = withApp { client ->
        val body = json.encodeToString(
            OpenAiChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(OpenAiMessageDto("user", "x")),
                n = 2,
            ),
        )
        val r = client.post("/v1/chat/completions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertThat(r.status).isEqualTo(HttpStatusCode.BadRequest)
    }
}
