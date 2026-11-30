package dev.ollamobile.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Wire DTOs mirroring Ollama's `api/types.go` field names (verified against
 * upstream) and the OpenAI wire format. Only the subset we support is
 * modeled; unknown fields are ignored by kotlinx.serialization.
 */

// --- Ollama --------------------------------------------------------------

@Serializable
data class ChatRequestDto(
    val model: String,
    val messages: List<MessageDto> = emptyList(),
    val stream: Boolean? = null,
    val format: JsonElement? = null,
    val keep_alive: String? = null,
    val tools: JsonElement? = null,
    val options: Map<String, JsonElement> = emptyMap(),
    val think: JsonElement? = null,
    val images: List<String>? = null,
    val truncate: Boolean? = null,
    val shift: Boolean? = null,
    val _debug_render_only: Boolean? = null,
)

@Serializable
data class MessageDto(
    val role: String,
    val content: String = "",
    val images: List<String>? = null,
    val tool_calls: JsonElement? = null,
)

@Serializable
data class GenerateRequestDto(
    val model: String,
    val prompt: String = "",
    val suffix: String? = null,
    val system: String? = null,
    val template: String? = null,
    val context: List<Int>? = null,
    val stream: Boolean? = null,
    val raw: Boolean = false,
    val format: JsonElement? = null,
    val keep_alive: String? = null,
    val images: List<String>? = null,
    val options: Map<String, JsonElement> = emptyMap(),
    val think: JsonElement? = null,
    val truncate: Boolean? = null,
    val shift: Boolean? = null,
    val _debug_render_only: Boolean? = null,
)

@Serializable
data class DeleteRequestDto(
    val model: String,
    val name: String? = null,
)

@Serializable
data class CopyRequestDto(
    val source: String,
    val destination: String,
)

@Serializable
data class PullRequestDto(
    val model: String,
    val stream: Boolean? = null,
)

@Serializable
data class ShowRequestDto(
    val model: String,
    val verbose: Boolean? = null,
)

@Serializable
data class GenerateResponseDto(
    val model: String = "",
    val created_at: String = "",
    val response: String = "",
    val done: Boolean = false,
    val done_reason: String? = null,
    val context: List<Int>? = null,
    val total_duration: Long = 0,
    val load_duration: Long = 0,
    val prompt_eval_count: Int = 0,
    val prompt_eval_duration: Long = 0,
    val eval_count: Int = 0,
    val eval_duration: Long = 0,
)

@Serializable
data class ChatResponseDto(
    val model: String = "",
    val created_at: String = "",
    val message: MessageDto = MessageDto(role = "assistant"),
    val done: Boolean = false,
    val done_reason: String? = null,
    val total_duration: Long = 0,
    val load_duration: Long = 0,
    val prompt_eval_count: Int = 0,
    val prompt_eval_duration: Long = 0,
    val eval_count: Int = 0,
    val eval_duration: Long = 0,
)

@Serializable
data class ProgressResponseDto(
    val status: String,
    val digest: String? = null,
    val total: Long? = null,
    val completed: Long? = null,
)

@Serializable
data class ModelDetailsDto(
    val parent_model: String = "",
    val format: String = "gguf",
    val family: String = "",
    val families: List<String> = emptyList(),
    val parameter_size: String = "",
    val quantization_level: String = "",
    val context_length: Int? = null,
)

@Serializable
data class ListModelResponseDto(
    val name: String,
    val model: String,
    val modified_at: String,
    val size: Long,
    val digest: String,
    val details: ModelDetailsDto = ModelDetailsDto(),
)

@Serializable
data class ListResponseDto(
    val models: List<ListModelResponseDto> = emptyList(),
)

@Serializable
data class ProcessModelResponseDto(
    val name: String,
    val model: String,
    val size: Long,
    val digest: String,
    val details: ModelDetailsDto = ModelDetailsDto(),
    val expires_at: String = "",
    val size_vram: Long = 0,
    val context_length: Int = 0,
)

@Serializable
data class ProcessResponseDto(
    val models: List<ProcessModelResponseDto> = emptyList(),
)

@Serializable
data class ShowResponseDto(
    val license: String = "",
    val modelfile: String = "",
    val parameters: String = "",
    val template: String = "",
    val system: String = "",
    val details: ModelDetailsDto? = null,
    val model_info: Map<String, String> = emptyMap(),
    val modified_at: String = "",
)

@Serializable
data class VersionResponseDto(
    val version: String,
)

@Serializable
data class ErrorDto(
    val error: String,
)

// --- OpenAI ----------------------------------------------------------------

@Serializable
data class OpenAiMessageDto(
    val role: String,
    val content: String = "",
)

@Serializable
data class OpenAiChatRequestDto(
    val model: String,
    val messages: List<OpenAiMessageDto> = emptyList(),
    val stream: Boolean? = null,
    val temperature: Double? = null,
    val top_p: Double? = null,
    val max_tokens: Int? = null,
    val max_completion_tokens: Int? = null,
    val stop: JsonElement? = null,
    val seed: Long? = null,
    val presence_penalty: Double? = null,
    val frequency_penalty: Double? = null,
    val n: Int? = null,
    val top_k: Int? = null,
    val user: String? = null,
    val stream_options: JsonElement? = null,
    val tools: JsonElement? = null,
)

@Serializable
data class OpenAiCompletionRequestDto(
    val model: String,
    val prompt: JsonElement,
    val stream: Boolean? = null,
    val temperature: Double? = null,
    val top_p: Double? = null,
    val max_tokens: Int? = null,
    val stop: JsonElement? = null,
    val seed: Long? = null,
    val presence_penalty: Double? = null,
    val frequency_penalty: Double? = null,
    val n: Int? = null,
    val suffix: String? = null,
    val user: String? = null,
)

@Serializable
data class OpenAiUsageDto(
    val prompt_tokens: Int = 0,
    val completion_tokens: Int = 0,
    val total_tokens: Int = 0,
)

@Serializable
data class OpenAiChatChoiceDto(
    val index: Int = 0,
    val message: OpenAiMessageDto = OpenAiMessageDto(role = "assistant"),
    val finish_reason: String? = null,
)

@Serializable
data class OpenAiChatChunkChoiceDto(
    val index: Int = 0,
    val delta: OpenAiMessageDto = OpenAiMessageDto(role = "assistant"),
    val finish_reason: String? = null,
)

@Serializable
data class OpenAiChatResponseDto(
    val id: String,
    @SerialName("object") val object_type: String = "chat.completion",
    val created: Long,
    val model: String,
    val choices: List<OpenAiChatChoiceDto>,
    val usage: OpenAiUsageDto? = null,
)

@Serializable
data class OpenAiChatChunkDto(
    val id: String,
    @SerialName("object") val object_type: String = "chat.completion.chunk",
    val created: Long,
    val model: String,
    val choices: List<OpenAiChatChunkChoiceDto>,
    val usage: OpenAiUsageDto? = null,
)

@Serializable
data class OpenAiCompletionChoiceDto(
    val text: String,
    val index: Int = 0,
    val finish_reason: String? = null,
)

@Serializable
data class OpenAiCompletionResponseDto(
    val id: String,
    @SerialName("object") val object_type: String = "text_completion",
    val created: Long,
    val model: String,
    val choices: List<OpenAiCompletionChoiceDto>,
    val usage: OpenAiUsageDto? = null,
)

@Serializable
data class OpenAiCompletionChunkDto(
    val id: String,
    @SerialName("object") val object_type: String = "text_completion.chunk",
    val created: Long,
    val model: String,
    val choices: List<OpenAiCompletionChoiceDto> = emptyList(),
    val usage: OpenAiUsageDto? = null,
)

@Serializable
data class OpenAiModelDto(
    val id: String,
    val `object`: String = "model",
    val created: Long,
    val owned_by: String = "ollama-mobile",
)

@Serializable
data class OpenAiModelListDto(
    val `object`: String = "list",
    val data: List<OpenAiModelDto> = emptyList(),
)

@Serializable
data class OpenAiErrorDto(
    val error: OpenAiErrorBodyDto,
)

@Serializable
data class OpenAiErrorBodyDto(
    val message: String,
    val type: String = "invalid_request_error",
    val code: String? = null,
)
