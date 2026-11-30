package dev.ollamobile.core.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
@Dao
interface ModelDao {
    @Query("SELECT * FROM models WHERE deleted = 0 ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE deleted = 0 ORDER BY importedAt DESC")
    suspend fun listAll(): List<ModelEntity>

    @Query("SELECT * FROM models WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun byName(name: String): ModelEntity?

    @Query("SELECT * FROM models WHERE path = :path AND deleted = 0")
    suspend fun byPath(path: String): List<ModelEntity>

    @Query("SELECT COUNT(*) FROM models WHERE path = :path AND deleted = 0")
    suspend fun countByPath(path: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ModelEntity)

    @Query("UPDATE models SET deleted = 1 WHERE id = :id")
    suspend fun markDeleted(id: String)

    @Query("UPDATE models SET lastUsedAt = :at WHERE id = :id")
    suspend fun touch(id: String, at: Long)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteRow(id: String)

    @Update
    suspend fun update(model: ModelEntity)
}

@Dao
interface ConversationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): ConversationEntity?

    @Query("UPDATE conversations SET title = :title, updatedAt = :at WHERE id = :id")
    suspend fun updateTitle(id: String, title: String, at: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface MessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: MessageEntity)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun listForConversation(conversationId: String): List<MessageEntity>

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt DESC LIMIT 1")
    suspend fun last(conversationId: String): MessageEntity?

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE modelName = :modelName LIMIT 1")
    suspend fun byModelName(modelName: String): DownloadEntity?

    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("UPDATE downloads SET downloadedBytes = :bytes, updatedAt = :at WHERE id = :id")
    suspend fun updateProgress(id: String, bytes: Long, at: Long)

    @Query("UPDATE downloads SET status = :status, error = :error, updatedAt = :at WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, error: String?, at: Long)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SettingsDao {
    @Query("SELECT value FROM settings WHERE key = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Query("SELECT * FROM settings")
    fun observeAll(): Flow<List<SettingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(setting: SettingEntity)

    @Query("DELETE FROM settings WHERE key = :key")
    suspend fun remove(key: String)
}

@Dao
interface RuntimeMetaDao {
    @Query("SELECT value FROM runtime_meta WHERE metaKey = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(meta: RuntimeMetaEntity)

    @Query("DELETE FROM runtime_meta WHERE metaKey = :key")
    suspend fun remove(key: String)
}
