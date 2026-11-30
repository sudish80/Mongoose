package dev.ollamobile.core.models

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.ollamobile.core.db.AppDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModelRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var repo: ModelRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repo = ModelRepository(db, File(tmp.newFolder("models")))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `register copies file, hashes, parses metadata`() = runBlocking {
        val source = File(tmp.newFolder("src"), "my-model.gguf")
        source.writeBytes(TestGguf.bytes(name = "My Model", arch = "qwen2"))

        val entity = repo.register(source, "qwen2:test")

        assertThat(repo.getModel("qwen2:test")).isNotNull()
        assertThat(entity.path).isEqualTo(repo.pathFor("qwen2:test").absolutePath)
        assertThat(File(entity.path)).isEqualTo(repo.pathFor("qwen2:test"))
        assertThat(entity.digest).startsWith("sha256:")
        assertThat(entity.architecture).isEqualTo("qwen2")
        assertThat(entity.quantization).isEqualTo("Q4_K_M")
        assertThat(entity.contextTrain).isEqualTo(4096)
    }

    @Test
    fun `copy shares file and delete prunes only when unreferenced`() = runBlocking {
        val source = File(tmp.newFolder("src"), "m.gguf")
        source.writeBytes(TestGguf.bytes(name = "M"))

        repo.register(source, "a:latest")
        repo.copy("a:latest", "b:latest")

        val aPath = repo.pathFor("a:latest").absolutePath
        val bPath = repo.pathFor("b:latest").absolutePath
        assertThat(aPath).isEqualTo(bPath)
        assertThat(File(aPath).exists()).isTrue()

        repo.delete("a:latest")
        // b still references the file -> physical file survives
        assertThat(File(aPath).exists()).isTrue()

        repo.delete("b:latest")
        assertThat(File(aPath).exists()).isFalse()
    }

    @Test
    fun `file name sanitization`() {
        assertThat(repo.fileNameFor("qwen2.5:0.5b-q4-k-m"))
            .isEqualTo("qwen2.5-0.5b-q4-k-m.gguf")
        assertThat(repo.fileNameFor("a/b:c")).isEqualTo("a-b-c.gguf")
        assertThat(repo.fileNameFor("///")).isEqualTo("model.gguf")
    }

    @Test
    fun `sha256 helper matches known digest`() {
        val f = tmp.newFile("x.bin")
        f.writeBytes("hello".toByteArray())
        // sha256 of "hello"
        assertThat(ModelRepository.sha256(f)).isEqualTo("sha256:2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")
    }
}
