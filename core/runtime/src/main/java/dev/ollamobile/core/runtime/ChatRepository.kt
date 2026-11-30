package dev.ollamobile.core.runtime

import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.db.ConversationEntity
import dev.ollamobile.core.db.MessageEntity
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * Chat history (conversations + messages) backed by Room. The UI talks to
 * this repository; the Ollama API can reuse it later for /api/chat history
 * semantics.
 */
class ChatRepository(private val database: AppDatabase) {

    suspend fun createConversation(modelName: String, title: String = "New chat"): ConversationEntity {
        val now = System.currentTimeMillis()
        val conv = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            modelName = modelName,
            createdAt = now,
            updatedAt = now,
        )
        database.conversationDao().upsert(conv)
        return conv
    }

    fun observeConversations(): Flow<List<ConversationEntity>> =
        database.conversationDao().observeAll()

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        database.messageDao().observeForConversation(conversationId)

    suspend fun messages(conversationId: String): List<MessageEntity> =
        database.messageDao().listForConversation(conversationId)

    suspend fun addMessage(conversationId: String, role: String, content: String): MessageEntity {
        val msg = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = role,
            content = content,
            createdAt = System.currentTimeMillis(),
        )
        database.messageDao().insert(msg)
        database.conversationDao().updateTitle(
            conversationId,
            title = content.take(48),
            at = System.currentTimeMillis(),
        )
        return msg
    }

    /** Records the assistant reply with measured metadata for regenerate/copy. */
    suspend fun addAssistantMessage(
        conversationId: String,
        content: String,
        prompt: String?,
        seed: Long?,
        completionTokens: Int?,
        stopReason: String?,
    ) {
        val msg = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = "assistant",
            content = content,
            createdAt = System.currentTimeMillis(),
            prompt = prompt,
            completionTokens = completionTokens,
            stopReason = stopReason,
            seed = seed,
        )
        database.messageDao().insert(msg)
        database.conversationDao().updateTitle(
            conversationId,
            title = content.take(48),
            at = System.currentTimeMillis(),
        )
    }

    suspend fun lastAssistant(conversationId: String): MessageEntity? =
        database.messageDao().last(conversationId)?.takeIf { it.role == "assistant" }

    suspend fun deleteMessage(messageId: String) {
        database.messageDao().delete(messageId)
    }

    suspend fun deleteConversation(conversationId: String) {
        database.messageDao().deleteForConversation(conversationId)
        database.conversationDao().delete(conversationId)
    }
}
