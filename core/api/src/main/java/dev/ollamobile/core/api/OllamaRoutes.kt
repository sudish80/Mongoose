package dev.ollamobile.core.api

import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.SamplingParams
import dev.ollamobile.core.engine.StopReason
import dev.ollamobile.core.runtime.GenerateRequest
import dev.ollamobile.core.runtime.PullEvent
import dev.ollamobile.core.runtime.RuntimeError
import dev.ollamobile.core.runtime.RuntimeGateway
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.delete
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Ollama-compatible routes mounted on the Ktor application. All handlers talk
 * only to [RuntimeGateway]; the DTOs mirror Ollama's JSON field names
 * (verified against api/types.go).
 */

const val API_VERSION = "0.1.0"
const val MAX_BODY_BYTES = 16 * 1024 * 1024

fun Application.ollamaModule(gateway: RuntimeGateway, json: Json) {
    install(StatusPages) {
        exception<ApiValidationException> { call, cause ->
            call.respondJson(HttpStatusCode.BadRequest, json.encodeToString(ErrorDto(cause.message ?: "invalid request")))
        }
        exception<IllegalArgumentException> { call, cause ->
            call.respondJson(HttpStatusCode.BadRequest, json.encodeToString(ErrorDto(cause.message ?: "invalid request")))
        }
        exception<NoSuchElementException> { call, cause ->
            call.respondJson(HttpStatusCode.NotFound, json.encodeToString(ErrorDto(cause.message ?: "not found")))
        }
        exception<RuntimeError.EngineBusy> { call, _ ->
            call.respondJson(HttpStatusCode.Conflict, json.encodeToString(ErrorDto("engine is busy with another request")))
        }
        exception<RuntimeError.MemoryRefused> { call, cause ->
            call.respondJson(HttpStatusCode.ServiceUnavailable, json.encodeToString(ErrorDto(cause.message ?: "not enough memory")))
        }
        exception<Throwable> { call, cause ->
            call.respondJson(
                HttpStatusCode.InternalServerError,
                json.encodeToString(ErrorDto(cause.message ?: "internal error")),
            )
        }
    }

    routing {
        route("/api") {
            get("/version") {
                call.respondJson(json.encodeToString(VersionResponseDto(API_VERSION)))
            }

            get("/tags") {
                val models = gateway.listModels().map { m ->
                    ListModelResponseDto(
                        name = m.name,
                        model = m.name,
                        modified_at = Instant.ofEpochMilli(m.modifiedAtEpochMs).toString(),
                        size = m.sizeBytes,
                        digest = m.digest ?: "sha256:unknown",
                        details = ModelDetailsDto(
                            family = m.architecture ?: "",
                            parameter_size = m.parameterSize ?: "",
                            quantization_level = m.quantization ?: "",
                            context_length = m.contextTrain,
                        ),
                    )
                }
                call.respondJson(json.encodeToString(ListResponseDto(models)))
            }

            get("/ps") {
                val phase = gateway.state.value.phase as? dev.ollamobile.core.runtime.RuntimePhase.Loaded
                val models = if (phase == null) emptyList() else {
                    val row = gateway.listModels().firstOrNull { it.name == phase.modelName }
                    listOf(
                        ProcessModelResponseDto(
                            name = phase.modelName,
                            model = phase.modelName,
                            size = row?.sizeBytes ?: phase.info.fileSize,
                            digest = row?.digest ?: "sha256:unknown",
                            details = ModelDetailsDto(
                                family = phase.info.architecture,
                                parameter_size = phase.info.parameterLabel,
                                quantization_level = phase.info.quantization,
                                context_length = phase.info.nCtxTrain,
                            ),
                            expires_at = phase.keepAliveUntil?.let { Instant.ofEpochMilli(it).toString() } ?: "",
                            size_vram = 0,
                            context_length = phase.actualContext,
                        ),
                    )
                }
                call.respondJson(json.encodeToString(ProcessResponseDto(models)))
            }

            post("/show") {
                val body = receiveLimited<ShowRequestDto>(json)
                val model = gateway.listModels().firstOrNull { it.name == body.model }
                    ?: throw NoSuchElementException("model '${body.model}' not found")
                call.respondJson(
                    json.encodeToString(
                        ShowResponseDto(
                            license = "MIT (see THIRD_PARTY_NOTICES)",
                            modelfile = "FROM ${model.displayName}\n",
                            parameters = "temperature 0.8\nnum_ctx 2048\n",
                            template = "",
                            system = "",
                            details = ModelDetailsDto(
                                family = model.architecture ?: "",
                                parameter_size = model.parameterSize ?: "",
                                quantization_level = model.quantization ?: "",
                                context_length = model.contextTrain,
                            ),
                            model_info = mapOf(
                                "general.architecture" to (model.architecture ?: ""),
                                "general.file_type" to (model.quantization ?: ""),
                                "general.parameter_count" to (model.parameterSize ?: ""),
                            ),
                            modified_at = Instant.ofEpochMilli(model.modifiedAtEpochMs).toString(),
                        ),
                    ),
                )
            }

            post("/chat") {
                val body = receiveLimited<ChatRequestDto>(json)
                handleChat(gateway, json, body)
            }

            post("/generate") {
                val body = receiveLimited<GenerateRequestDto>(json)
                handleGenerate(gateway, json, body)
            }

            post("/pull") {
                val body = receiveLimited<PullRequestDto>(json)
                // Pull events are few; collect them first so failures can be
                // returned as structured errors before the stream starts.
                val events = gateway.pull(body.model).toList()
                val failed = events.filterIsInstance<PullEvent.Failed>().firstOrNull()
                if (failed != null) {
                    call.respondJson(HttpStatusCode.NotFound, json.encodeToString(ErrorDto(failed.message)))
                    return@post
                }
                val lines = events.mapNotNull { ev ->
                    when (ev) {
                        is PullEvent.Status -> json.encodeToString(ProgressResponseDto(ev.status))
                        PullEvent.Done -> json.encodeToString(ProgressResponseDto("success"))
                        is PullEvent.Failed -> null
                    }
                }
                call.respondNdjson(lines)
            }

            delete("/delete") {
                val body = receiveLimited<DeleteRequestDto>(json)
                val name = body.model.ifBlank { body.name ?: "" }
                if (name.isBlank()) throw ApiValidationException("model is required")
                val result = gateway.deleteModel(name)
                if (result.isFailure) {
                    throw result.exceptionOrNull() ?: IllegalStateException("delete failed")
                }
                call.respond(HttpStatusCode.OK)
            }

            post("/delete") {
                val body = receiveLimited<DeleteRequestDto>(json)
                val name = body.model.ifBlank { body.name ?: "" }
                if (name.isBlank()) throw ApiValidationException("model is required")
                val result = gateway.deleteModel(name)
                if (result.isFailure) throw result.exceptionOrNull() ?: IllegalStateException("delete failed")
                call.respond(HttpStatusCode.OK)
            }

            post("/copy") {
                val body = receiveLimited<CopyRequestDto>(json)
                val result = gateway.copyModel(body.source, body.destination)
                if (result.isFailure) throw result.exceptionOrNull() ?: IllegalStateException("copy failed")
                call.respond(HttpStatusCode.OK)
            }
        }
    }
}

private suspend fun ApplicationCall.respondJson(status: HttpStatusCode = HttpStatusCode.OK, payload: String) {
    respondText(payload, status = status, contentType = ContentType.Application.Json)
}

private suspend fun ApplicationCall.handleChat(gateway: RuntimeGateway, json: Json, body: ChatRequestDto) {
    if (body.model.isBlank()) throw ApiValidationException("model is required")
    if (body.messages.isEmpty()) throw ApiValidationException("messages must not be empty")
    if (!body.images.isNullOrEmpty()) throw ApiValidationException("images are not supported by this build")
    if (body.tools != null) throw ApiValidationException("tools are not supported by this build")
    if (body.format != null) throw ApiValidationException("format is not supported by this build")
    ensureInstalled(gateway, body.model)

    val sampling = OptionsParser.toSampling(body.options)
    val loadParams = OptionsParser.toLoadParams(body.options)
    val request = GenerateRequest(
        modelName = body.model,
        messages = body.messages.map { ChatMessage(it.role.lowercase(), it.content) },
        sampling = sampling,
        keepAliveMs = OptionsParser.keepAliveMs(body.keep_alive),
        loadParams = loadParams,
    )
    val stream = body.stream ?: true
    if (stream) {
        call.respondNdjson(gateway.generate(request).chatChunks(json, body.model))
    } else {
        call.respondJson(json.encodeToString(gateway.generate(request).collectChat(json, body.model)))
    }
}

private suspend fun ApplicationCall.handleGenerate(gateway: RuntimeGateway, json: Json, body: GenerateRequestDto) {
    if (body.model.isBlank()) throw ApiValidationException("model is required")
    if (body.prompt.isBlank() && body.context.isNullOrEmpty() && body._debug_render_only != true) {
        throw ApiValidationException("prompt is required")
    }
    if (!body.images.isNullOrEmpty()) throw ApiValidationException("images are not supported by this build")
    if (body.format != null) throw ApiValidationException("format is not supported by this build")
    if (!body.suffix.isNullOrBlank()) throw ApiValidationException("suffix is not supported by this build")
    ensureInstalled(gateway, body.model)

    val sampling = OptionsParser.toSampling(body.options)
    val loadParams = OptionsParser.toLoadParams(body.options)
    val request = GenerateRequest(
        modelName = body.model,
        prompt = body.prompt.ifBlank { null },
        messages = null,
        system = body.system,
        raw = body.raw,
        sampling = sampling,
        keepAliveMs = OptionsParser.keepAliveMs(body.keep_alive),
        loadParams = loadParams,
    )
    val stream = body.stream ?: true
    if (stream) {
        call.respondNdjson(gateway.generate(request).generateChunks(json, body.model))
    } else {
        call.respondJson(json.encodeToString(gateway.generate(request).collectGenerate(json, body.model)))
    }
}

private suspend fun ensureInstalled(gateway: RuntimeGateway, name: String) {
    if (gateway.listModels().none { it.name == name }) {
        throw NoSuchElementException("model '$name' not found")
    }
}

/** Reads a JSON body with a size cap. */
private suspend inline fun <reified T> ApplicationCall.receiveLimited(json: Json): T {
    val text = receiveText()
    if (text.length > MAX_BODY_BYTES) {
        throw ApiValidationException("request body too large")
    }
    return json.decodeFromString<T>(text)
}

private fun ApplicationCall.respondNdjson(lines: List<String>) {
    respondTextWriter(contentType = ContentType("application", "x-ndjson")) {
        for (line in lines) {
            write(line)
            write("\n")
            flush()
        }
    }
}

private fun ApplicationCall.respondNdjson(flow: Flow<String>) {
    respondTextWriter(contentType = ContentType("application", "x-ndjson")) {
        flow.collect { line ->
            write(line)
            write("\n")
            flush()
        }
    }
}

private fun Flow<GenerationEvent>.chatChunks(json: Json, model: String): Flow<String> = map { ev ->
    when (ev) {
        is GenerationEvent.TokenDelta -> json.encodeToString(
            ChatResponseDto(
                model = model,
                created_at = Instant.now().toString(),
                message = MessageDto(role = "assistant", content = ev.text),
            ),
        )
        is GenerationEvent.Done -> json.encodeToString(
            ChatResponseDto(
                model = model,
                created_at = Instant.now().toString(),
                done = true,
                done_reason = ev.stopReason.toDoneReason(),
                total_duration = ev.stats.promptEvalDurationNs + ev.stats.evalDurationNs,
                prompt_eval_count = ev.stats.promptEvalCount.toInt(),
                prompt_eval_duration = ev.stats.promptEvalDurationNs,
                eval_count = ev.stats.evalCount.toInt(),
                eval_duration = ev.stats.evalDurationNs,
            ),
        )
        is GenerationEvent.PromptEvaluated -> null
        is GenerationEvent.Failed -> throw ev.exception
    }
}.filterNotNull()

private suspend fun Flow<GenerationEvent>.collectChat(json: Json, model: String): ChatResponseDto {
    var text = StringBuilder()
    var done: GenerationEvent.Done? = null
    collect { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> text.append(ev.text)
            is GenerationEvent.Done -> done = ev
            is GenerationEvent.PromptEvaluated -> Unit
            is GenerationEvent.Failed -> throw ev.exception
        }
    }
    val d = done
    return ChatResponseDto(
        model = model,
        created_at = Instant.now().toString(),
        message = MessageDto(role = "assistant", content = text.toString()),
        done = true,
        done_reason = d?.stopReason?.toDoneReason(),
        total_duration = d?.let { it.stats.promptEvalDurationNs + it.stats.evalDurationNs } ?: 0,
        prompt_eval_count = d?.stats?.promptEvalCount?.toInt() ?: 0,
        prompt_eval_duration = d?.stats?.promptEvalDurationNs ?: 0,
        eval_count = d?.stats?.evalCount?.toInt() ?: 0,
        eval_duration = d?.stats?.evalDurationNs ?: 0,
    )
}

private fun Flow<GenerationEvent>.generateChunks(json: Json, model: String): Flow<String> = map { ev ->
    when (ev) {
        is GenerationEvent.TokenDelta -> json.encodeToString(
            GenerateResponseDto(model = model, created_at = Instant.now().toString(), response = ev.text),
        )
        is GenerationEvent.Done -> json.encodeToString(
            GenerateResponseDto(
                model = model,
                created_at = Instant.now().toString(),
                done = true,
                done_reason = ev.stopReason.toDoneReason(),
                total_duration = ev.stats.promptEvalDurationNs + ev.stats.evalDurationNs,
                prompt_eval_count = ev.stats.promptEvalCount.toInt(),
                prompt_eval_duration = ev.stats.promptEvalDurationNs,
                eval_count = ev.stats.evalCount.toInt(),
                eval_duration = ev.stats.evalDurationNs,
            ),
        )
        is GenerationEvent.PromptEvaluated -> null
        is GenerationEvent.Failed -> throw ev.exception
    }
}.filterNotNull()

private suspend fun Flow<GenerationEvent>.collectGenerate(json: Json, model: String): GenerateResponseDto {
    var text = StringBuilder()
    var done: GenerationEvent.Done? = null
    collect { ev ->
        when (ev) {
            is GenerationEvent.TokenDelta -> text.append(ev.text)
            is GenerationEvent.Done -> done = ev
            is GenerationEvent.PromptEvaluated -> Unit
            is GenerationEvent.Failed -> throw ev.exception
        }
    }
    val d = done
    return GenerateResponseDto(
        model = model,
        created_at = Instant.now().toString(),
        response = text.toString(),
        done = true,
        done_reason = d?.stopReason?.toDoneReason(),
        total_duration = d?.let { it.stats.promptEvalDurationNs + it.stats.evalDurationNs } ?: 0,
        prompt_eval_count = d?.stats?.promptEvalCount?.toInt() ?: 0,
        prompt_eval_duration = d?.stats?.promptEvalDurationNs ?: 0,
        eval_count = d?.stats?.evalCount?.toInt() ?: 0,
        eval_duration = d?.stats?.evalDurationNs ?: 0,
    )
}

private fun StopReason.toDoneReason(): String = when (this) {
    StopReason.STOP -> "stop"
    StopReason.LENGTH -> "length"
    StopReason.CANCELLED -> "cancel"
}
