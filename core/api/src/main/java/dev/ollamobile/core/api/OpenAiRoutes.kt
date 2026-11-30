package dev.ollamobile.core.api

import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.StopReason
import dev.ollamobile.core.runtime.GenerateRequest
import dev.ollamobile.core.runtime.RuntimeGateway
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import dev.ollamobile.core.engine.SamplingParams

/**
 * OpenAI-compatible routes (/v1/*). Streaming uses SSE (`data: ...` frames
 * terminated by `data: [DONE]`), matching the OpenAI wire format.
 */

fun io.ktor.server.application.Application.openAiModule(gateway: RuntimeGateway, json: Json) {
    routing {
        route("/v1") {
            get("/models") {
                val data = gateway.listModels().map { m ->
                    OpenAiModelDto(
                        id = m.name,
                        created = m.modifiedAtEpochMs / 1000,
                    )
                }
                call.respondJson(json.encodeToString(OpenAiModelListDto(data = data)))
            }

            post("/chat/completions") {
                val body = receiveLimited<OpenAiChatRequestDto>(json)
                if (body.n != null && body.n != 1) {
                    throw ApiValidationException("n must be 1")
                }
                if (body.tools != null) {
                    throw ApiValidationException("tools are not supported by this build")
                }
                if (body.messages.isEmpty()) throw ApiValidationException("messages must not be empty")
                ensureInstalled(gateway, body.model)

                val sampling = SamplingParams(
                    temperature = body.temperature?.toFloat() ?: 0.8f,
                    topP = body.top_p?.toFloat() ?: 0.9f,
                    seed = body.seed ?: 0L,
                    presencePenalty = body.presence_penalty?.toFloat() ?: 0f,
                    frequencyPenalty = body.frequency_penalty?.toFloat() ?: 0f,
                    numPredict = body.max_tokens ?: body.max_completion_tokens ?: -1,
                    stop = parseOpenAiStop(body.stop),
                )
                val request = GenerateRequest(
                    modelName = body.model,
                    messages = body.messages.map { ChatMessage(it.role.lowercase(), it.content) },
                    sampling = sampling,
                    raw = false,
                )

                val stream = body.stream ?: true
                val id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
                if (stream) {
                    call.respondSse(gateway.generate(request).openAiChatChunks(json, id, body.model))
                } else {
                    call.respondJson(json.encodeToString(gateway.generate(request).collectOpenAiChat(json, id, body.model)))
                }
            }

            post("/completions") {
                val body = receiveLimited<OpenAiCompletionRequestDto>(json)
                if (body.n != null && body.n != 1) throw ApiValidationException("n must be 1")
                ensureInstalled(gateway, body.model)

                val prompt = when (val p = body.prompt) {
                    is JsonPrimitive -> p.contentOrNull ?: ""
                    is JsonArray -> p.joinToString("") { (it as? JsonPrimitive)?.contentOrNull ?: "" }
                    else -> ""
                }
                if (prompt.isBlank()) throw ApiValidationException("prompt is required")

                val sampling = SamplingParams(
                    temperature = body.temperature?.toFloat() ?: 0.8f,
                    topP = body.top_p?.toFloat() ?: 0.9f,
                    seed = body.seed ?: 0L,
                    presencePenalty = body.presence_penalty?.toFloat() ?: 0f,
                    frequencyPenalty = body.frequency_penalty?.toFloat() ?: 0f,
                    numPredict = body.max_tokens ?: -1,
                    stop = parseOpenAiStop(body.stop),
                )
                val request = GenerateRequest(
                    modelName = body.model,
                    prompt = prompt,
                    raw = true,
                    sampling = sampling,
                )

                val stream = body.stream ?: true
                val id = "cmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
                if (stream) {
                    call.respondSse(gateway.generate(request).openAiCompletionChunks(json, id, body.model))
                } else {
                    call.respondJson(json.encodeToString(gateway.generate(request).collectOpenAiCompletion(json, id, body.model)))
                }
            }
        }
    }
}

private fun parseOpenAiStop(stop: JsonElement?): List<String> = when (stop) {
    null -> emptyList()
    is JsonPrimitive -> listOf(stop.content)
    is JsonArray -> stop.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    else -> emptyList()
}

private suspend fun ensureInstalled(gateway: RuntimeGateway, name: String) {
    if (gateway.listModels().none { it.name == name }) {
        throw NoSuchElementException("model '$name' not found")
    }
}

private suspend inline fun <reified T> ApplicationCall.receiveLimited(json: Json): T {
    val text = receiveText()
    if (text.length > MAX_BODY_BYTES) throw ApiValidationException("request body too large")
    return json.decodeFromString<T>(text)
}

private fun ApplicationCall.respondSse(flow: Flow<String>) {
    respondTextWriter(contentType = ContentType("text", "event-stream")) {
        flow.collect { line ->
            write("data: ")
            write(line)
            write("\n\n")
            flush()
        }
        write("data: [DONE]\n\n")
        flush()
    }
}

private suspend fun ApplicationCall.respondJson(status: HttpStatusCode = HttpStatusCode.OK, payload: String) {
    respondText(payload, status = status, contentType = ContentType.Application.Json)
}

private fun Flow<GenerationEvent>.openAiChatChunks(json: Json, id: String, model: String): Flow<String> =
    map { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> json.encodeToString(
                OpenAiChatChunkDto(
                    id = id,
                    created = Instant.now().epochSecond,
                    model = model,
                    choices = listOf(
                        OpenAiChatChunkChoiceDto(delta = OpenAiMessageDto(role = "assistant", content = ev.text)),
                    ),
                ),
            )
            is GenerationEvent.Done -> json.encodeToString(
                OpenAiChatChunkDto(
                    id = id,
                    created = Instant.now().epochSecond,
                    model = model,
                    choices = listOf(
                        OpenAiChatChunkChoiceDto(
                            delta = OpenAiMessageDto(role = "assistant"),
                            finish_reason = ev.stopReason.toOpenAiFinishReason(),
                        ),
                    ),
                    usage = OpenAiUsageDto(
                        prompt_tokens = ev.stats.promptEvalCount.toInt(),
                        completion_tokens = ev.stats.evalCount.toInt(),
                        total_tokens = (ev.stats.promptEvalCount + ev.stats.evalCount).toInt(),
                    ),
                ),
            )
            is GenerationEvent.PromptEvaluated -> null
            is GenerationEvent.Failed -> throw ev.exception
        }
    }.filterNotNull()

private suspend fun Flow<GenerationEvent>.collectOpenAiChat(json: Json, id: String, model: String): OpenAiChatResponseDto {
    val sb = StringBuilder()
    var done: GenerationEvent.Done? = null
    collect { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> sb.append(ev.text)
            is GenerationEvent.Done -> done = ev
            is GenerationEvent.PromptEvaluated -> Unit
            is GenerationEvent.Failed -> throw ev.exception
        }
    }
    val d = done
    return OpenAiChatResponseDto(
        id = id,
        created = Instant.now().epochSecond,
        model = model,
        choices = listOf(
            OpenAiChatChoiceDto(
                message = OpenAiMessageDto(role = "assistant", content = sb.toString()),
                finish_reason = d?.stopReason?.toOpenAiFinishReason(),
            ),
        ),
        usage = OpenAiUsageDto(
            prompt_tokens = d?.stats?.promptEvalCount?.toInt() ?: 0,
            completion_tokens = d?.stats?.evalCount?.toInt() ?: 0,
            total_tokens = d?.let { (it.stats.promptEvalCount + it.stats.evalCount).toInt() } ?: 0,
        ),
    )
}

private fun Flow<GenerationEvent>.openAiCompletionChunks(json: Json, id: String, model: String): Flow<String> =
    map { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> json.encodeToString(
                OpenAiCompletionChunkDto(
                    id = id,
                    created = Instant.now().epochSecond,
                    model = model,
                    choices = listOf(OpenAiCompletionChoiceDto(text = ev.text)),
                ),
            )
            is GenerationEvent.Done -> json.encodeToString(
                OpenAiCompletionChunkDto(
                    id = id,
                    created = Instant.now().epochSecond,
                    model = model,
                    choices = listOf(OpenAiCompletionChoiceDto(text = "", finish_reason = ev.stopReason.toOpenAiFinishReason())),
                    usage = OpenAiUsageDto(
                        prompt_tokens = ev.stats.promptEvalCount.toInt(),
                        completion_tokens = ev.stats.evalCount.toInt(),
                        total_tokens = (ev.stats.promptEvalCount + ev.stats.evalCount).toInt(),
                    ),
                ),
            )
            is GenerationEvent.PromptEvaluated -> null
            is GenerationEvent.Failed -> throw ev.exception
        }
    }.filterNotNull()

private suspend fun Flow<GenerationEvent>.collectOpenAiCompletion(json: Json, id: String, model: String): OpenAiCompletionResponseDto {
    val sb = StringBuilder()
    var done: GenerationEvent.Done? = null
    collect { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> sb.append(ev.text)
            is GenerationEvent.Done -> done = ev
            is GenerationEvent.PromptEvaluated -> Unit
            is GenerationEvent.Failed -> throw ev.exception
        }
    }
    val d = done
    return OpenAiCompletionResponseDto(
        id = id,
        created = Instant.now().epochSecond,
        model = model,
        choices = listOf(
            OpenAiCompletionChoiceDto(
                text = sb.toString(),
                finish_reason = d?.stopReason?.toOpenAiFinishReason(),
            ),
        ),
        usage = OpenAiUsageDto(
            prompt_tokens = d?.stats?.promptEvalCount?.toInt() ?: 0,
            completion_tokens = d?.stats?.evalCount?.toInt() ?: 0,
            total_tokens = d?.let { (it.stats.promptEvalCount + it.stats.evalCount).toInt() } ?: 0,
        ),
    )
}

private fun StopReason.toOpenAiFinishReason(): String = when (this) {
    StopReason.STOP -> "stop"
    StopReason.LENGTH -> "length"
    StopReason.CANCELLED -> "content_filter"
}
