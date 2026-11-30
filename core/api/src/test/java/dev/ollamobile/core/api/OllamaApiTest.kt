package dev.ollamobile.core.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class OllamaApiTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private fun withApp(block: suspend FakeGateway.(io.ktor.client.HttpClient) -> Unit) = runTest {
        testApplication {
            val gateway = FakeGateway()
            application { ollamaModule(gateway, json) }
            val client = createClient {
                expectSuccess = false
            }
            gateway.block(client)
        }
    }

    private suspend fun io.ktor.client.HttpClient.postJson(
        path: String,
        body: String,
    ): HttpResponse = post(path) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    @Test
    fun `version endpoint`() = withApp { client ->
        val r = client.get("/api/version")
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        assertThat(json.decodeFromString<VersionResponseDto>(r.bodyAsText()).version)
            .isEqualTo(API_VERSION)
    }

    @Test
    fun `tags lists installed models`() = withApp { client ->
        val r = client.get("/api/tags")
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val tags = json.decodeFromString<ListResponseDto>(r.bodyAsText())
        assertThat(tags.models).hasSize(1)
        assertThat(tags.models[0].name).isEqualTo("qwen2.5:0.5b-q4-k-m")
        assertThat(tags.models[0].details.quantization_level).isEqualTo("Q4_K_M")
        assertThat(tags.models[0].details.parameter_size).isEqualTo("0.49B")
    }

    @Test
    fun `ps shows loaded model`() = withApp { client ->
        val r = client.get("/api/ps")
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val ps = json.decodeFromString<ProcessResponseDto>(r.bodyAsText())
        assertThat(ps.models).hasSize(1)
        assertThat(ps.models[0].name).isEqualTo("qwen2.5:0.5b-q4-k-m")
        assertThat(ps.models[0].context_length).isEqualTo(2048)
    }

    @Test
    fun `chat non-stream`() = withApp { client ->
        val body = json.encodeToString(
            ChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(MessageDto(role = "user", content = "hi")),
                stream = false,
            ),
        )
        val r = client.postJson("/api/chat", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val resp = json.decodeFromString<ChatResponseDto>(r.bodyAsText())
        assertThat(resp.done).isTrue()
        assertThat(resp.message.role).isEqualTo("assistant")
        assertThat(resp.message.content).isEqualTo("Hello, world!")
        assertThat(resp.eval_count).isEqualTo(4)
        assertThat(resp.done_reason).isEqualTo("stop")
    }

    @Test
    fun `chat streams ndjson`() = withApp { client ->
        val body = json.encodeToString(
            ChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(MessageDto(role = "user", content = "hi")),
                stream = true,
            ),
        )
        val r = client.postJson("/api/chat", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        assertThat(r.contentType()?.withoutParameters()).isEqualTo(ContentType("application", "x-ndjson"))

        val lines = r.bodyAsText().trim().lines()
        assertThat(lines).hasSize(5) // 4 token deltas + final done
        val last = json.decodeFromString<ChatResponseDto>(lines.last())
        assertThat(last.done).isTrue()
        assertThat(last.done_reason).isEqualTo("stop")
        val joined = lines.dropLast(1).joinToString("") { line ->
            json.decodeFromString<ChatResponseDto>(line).message.content
        }
        assertThat(joined).isEqualTo("Hello, world!")
    }

    @Test
    fun `generate non-stream with options`() = withApp { client ->
        val body = json.encodeToString(
            GenerateRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                prompt = "say hello",
                stream = false,
                options = mapOf("temperature" to json.parseToJsonElement("0.7")),
            ),
        )
        val r = client.postJson("/api/generate", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val resp = json.decodeFromString<GenerateResponseDto>(r.bodyAsText())
        assertThat(resp.response).isEqualTo("Hello, world!")
        assertThat(resp.prompt_eval_count).isEqualTo(12)
        assertThat(resp.eval_count).isEqualTo(4)
    }

    @Test
    fun `unknown model returns 404`() = withApp { client ->
        val body = json.encodeToString(
            ChatRequestDto(model = "nope:latest", messages = listOf(MessageDto("user", "x"))),
        )
        val r = client.postJson("/api/chat", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.NotFound)
        val err = json.decodeFromString<ErrorDto>(r.bodyAsText())
        assertThat(err.error).contains("nope")
    }

    @Test
    fun `invalid option type returns 400`() = withApp { client ->
        val body = json.encodeToString(
            ChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(MessageDto("user", "x")),
                options = mapOf("temperature" to json.parseToJsonElement("\"hot\"")),
            ),
        )
        val r = client.postJson("/api/chat", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.BadRequest)
    }

    @Test
    fun `images are rejected`() = withApp { client ->
        val body = json.encodeToString(
            ChatRequestDto(
                model = "qwen2.5:0.5b-q4-k-m",
                messages = listOf(MessageDto("user", "x", images = listOf("base64"))),
            ),
        )
        val r = client.postJson("/api/chat", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(json.decodeFromString<ErrorDto>(r.bodyAsText()).error).contains("images")
    }

    @Test
    fun `delete and copy`() = withApp { client ->
        val del = client.delete("/api/delete") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(DeleteRequestDto("qwen2.5:0.5b-q4-k-m")))
        }
        assertThat(del.status).isEqualTo(HttpStatusCode.OK)

        val copy = client.postJson("/api/copy", json.encodeToString(CopyRequestDto("qwen2.5:0.5b-q4-k-m", "q:copy")))
        assertThat(copy.status).isEqualTo(HttpStatusCode.OK)

        val del404 = client.delete("/api/delete") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(DeleteRequestDto("qwen2.5:0.5b-q4-k-m")))
        }
        assertThat(del404.status).isEqualTo(HttpStatusCode.NotFound)
    }

    @Test
    fun `pull streams progress then success`() = withApp { client ->
        val body = json.encodeToString(PullRequestDto("qwen2.5:0.5b-q4-k-m"))
        val r = client.postJson("/api/pull", body)
        assertThat(r.status).isEqualTo(HttpStatusCode.OK)
        val lines = r.bodyAsText().trim().lines()
        assertThat(lines.last()).contains("\"success\"")
        assertThat(pulled).isTrue()
    }

    @Test
    fun `pull unknown model returns 404`() = withApp { client ->
        val r = client.postJson("/api/pull", json.encodeToString(PullRequestDto("nope:latest")))
        assertThat(r.status).isEqualTo(HttpStatusCode.NotFound)
    }
}
