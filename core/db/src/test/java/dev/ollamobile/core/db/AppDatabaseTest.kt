package dev.ollamobile.core.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppDatabaseTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `model roundtrip`() = runBlocking {
        val model = ModelEntity(
            id = "m1",
            name = "qwen2.5:0.5b-q4-k-m",
            displayName = "Qwen 2.5 0.5B",
            path = "/data/user/0/app/files/models/qwen.gguf",
            sizeBytes = 397_000_000,
            digest = "sha256:abc",
            architecture = "qwen2",
            quantization = "Q4_K_M",
            parameterSize = "0.49B",
            contextTrain = 32768,
            sourceKind = "download",
            importedAt = 1L,
        )
        db.modelDao().upsert(model)

        val found = db.modelDao().byName("qwen2.5:0.5b-q4-k-m")
        assertThat(found).isNotNull()
        assertThat(found!!.displayName).isEqualTo("Qwen 2.5 0.5B")
        assertThat(found.path).isEqualTo("/data/user/0/app/files/models/qwen.gguf")
        assertThat(found.tag).isEqualTo("0.5b-q4-k-m")
    }

    @Test
    fun `soft delete keeps row but hides it`() = runBlocking {
        val model = ModelEntity(
            id = "m2", name = "x:latest", displayName = "X",
            path = "/p/x.gguf", sizeBytes = 1, digest = null,
            architecture = null, quantization = null, parameterSize = null,
            contextTrain = null, sourceKind = "import", importedAt = 2L,
        )
        db.modelDao().upsert(model)
        db.modelDao().markDeleted("m2")

        assertThat(db.modelDao().byName("x:latest")).isNull()
        assertThat(db.modelDao().listAll()).isEmpty()
        // physical file not pruned while any row references it
        assertThat(db.modelDao().countByPath("/p/x.gguf")).isEqualTo(0)
    }

    @Test
    fun `messages persist per conversation`() = runBlocking {
        val conv = ConversationEntity(
            id = "c1", title = "Test", modelName = "m:latest",
            createdAt = 1L, updatedAt = 1L,
        )
        db.conversationDao().upsert(conv)

        db.messageDao().insert(
            MessageEntity(
                id = "msg1", conversationId = "c1", role = "user",
                content = "hi", createdAt = 1L,
            ),
        )
        db.messageDao().insert(
            MessageEntity(
                id = "msg2", conversationId = "c1", role = "assistant",
                content = "hello", createdAt = 2L, prompt = "rendered prompt",
                promptTokens = 10, completionTokens = 5, stopReason = "stop",
            ),
        )

        val messages = db.messageDao().listForConversation("c1")
        assertThat(messages).hasSize(2)
        assertThat(messages[1].prompt).isEqualTo("rendered prompt")
        assertThat(messages[1].completionTokens).isEqualTo(5)
    }

    @Test
    fun `settings and runtime meta`() = runBlocking {
        db.settingsDao().put(SettingEntity("keep_alive_ms", "300000"))
        assertThat(db.settingsDao().get("keep_alive_ms")).isEqualTo("300000")

        db.runtimeMetaDao().put(RuntimeMetaEntity("server_token", "abc"))
        assertThat(db.runtimeMetaDao().get("server_token")).isEqualTo("abc")
    }
}
