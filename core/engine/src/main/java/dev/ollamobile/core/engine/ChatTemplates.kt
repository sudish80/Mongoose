package dev.ollamobile.core.engine

/**
 * Chat template helpers. The GGUF-embedded template (llama.cpp
 * `llama_chat_apply_template`) is preferred; ChatML is the documented
 * fallback for models without a template.
 */
object ChatTemplates {

    /** Translates a role to a ChatML role token. */
    fun chatmlRole(messages: List<ChatMessage>): List<ChatMessage> = messages.map { m ->
        when (m.role.lowercase()) {
            "system" -> m
            "assistant" -> m
            else -> m.copy(role = "user")
        }
    }

    /**
     * ChatML fallback. `addAssistant` appends the assistant turn opener so the
     * model continues from "ready to answer".
     */
    fun chatml(messages: List<ChatMessage>, addAssistant: Boolean): String {
        val out = StringBuilder()
        for (m in messages) {
            val role = when (m.role.lowercase()) {
                "system" -> "system"
                "assistant" -> "assistant"
                else -> "user"
            }
            out.append("<|im_start|>$role\n")
            out.append(m.content)
            out.append("\n<|im_end|>\n")
        }
        if (addAssistant) {
            out.append("<|im_start|>assistant\n")
        }
        return out.toString()
    }
}
