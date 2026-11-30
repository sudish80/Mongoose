package dev.ollamobile.core.runtime

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.EngineInfo
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.EngineLoadResult
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.GenerationSession
import dev.ollamobile.core.engine.InferenceEngine
import dev.ollamobile.core.engine.LoadRequest
import dev.ollamobile.core.engine.LoadedEngine
import dev.ollamobile.core.engine.MemoryEstimate
import dev.ollamobile.core.engine.PromptStats
import dev.ollamobile.core.engine.SamplingParams
import dev.ollamobile.core.engine.SessionStats
import dev.ollamobile.core.models.ModelRepository
import dev.ollamobile.core.monitor.RuntimeMonitor
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeLoadedEngine : LoadedEngine {
    var blockedGate: CompletableDeferred<Unit>? = null
    var generatedTokens = mutableListOf<Int>()

    override val info: EngineInfo = EngineInfo(
        name = "fake", architecture = "llama", quantization = "Q4_K_M",
        fileSize = 1000, tensorSize = 1000, nCtxTrain = 4096,
        nLayer = 16, nEmbd = 1024, nHead = 16, actualCtx = 2048,
        nParams = 500_000_000, hasTemplate = true, mmap = true, backend = "fake",
    )
    override val actualContext: Int get() = 2048
    override val vocabularySize: Int get() = 32000
    override val eosToken: Int get() = 2

    override fun tokenize(text: String, addSpecial: Boolean): List<Int> =
        text.map { it.code % 100 }.toList()

    override fun detokenize(tokens: List<Int>, lstrip: Boolean): String =
        tokens.map { 'a' + (it % 26) }.joinToString("")

    override fun applyChatTemplate(messages: List<ChatMessage>, addAssistant: Boolean): String =
        messages.joinToString("\n") { "${it.role}: ${it.content}" } +
            if (addAssistant) "\nassistant:" else ""

    override fun startSession(sampling: SamplingParams): GenerationSession = object : GenerationSession {
        private var pos = 0
        override var cancelled = false
            private set
        override val engine: LoadedEngine get() = this@FakeLoadedEngine
        override val stats: SessionStats
            get() = SessionStats(evalCount = generatedTokens.size.toLong())
        override fun processPrompt(tokens: List<Int>): PromptStats =
            PromptStats(tokens.size, 1000)
        override fun sampleNext(): Int = if (pos < 20) pos++ else 2
        override fun accept(token: Int) {
            generatedTokens.add(token)
            blockedGate?.await()
        }
        override fun cancel() { cancelled = true }
        override fun clearMemory() { pos = 0; generatedTokens.clear() }
        override fun close() {}
    }

    override fun close() {}
}

private class FakeInferenceEngine : InferenceEngine {
    var loadCount = 0
    var unloadCount = 0
    var shouldFailLoad = false
    var current: FakeLoadedEngine? = null
    /** Assigned to the next loaded engine's session gate. */
    var nextGate: CompletableDeferred<Unit>? = null

    override val id: String = "fake"
    override val displayName: String = "Fake"

    override fun isLoaded(): Boolean = current != null

    override fun estimateMemory(fileBytes: Long, params: EngineLoadParams, info: EngineInfo?): MemoryEstimate =
        MemoryEstimate(fileBytes, 0, fileBytes, params.contextLength)

    override suspend fun load(request: LoadRequest): EngineLoadResult {
        loadCount++
        if (shouldFailLoad) {
            return EngineLoadResult.Failure(dev.ollamobile.core.engine.EngineLoadFailure.LOAD_FAILED, "fake failure")
        }
        val e = FakeLoadedEngine()
        e.blockedGate = nextGate
        current = e
        return EngineLoadResult.Success(e, 2048, 1, true)
    }

    override suspend fun unload() {
        unloadCount++
        current = null
    }
}

@RunWith(RobolectricTestRunner::class)
class RuntimeControllerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: ModelRepository
    private lateinit var settings: SettingsStore
    private lateinit var fakeEngine: FakeInferenceEngine
    private lateinit var controller: RuntimeController
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repository = ModelRepository(db, File(tmp.newFolder("models")))
        settings = SettingsStore(db)
        fakeEngine = FakeInferenceEngine()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        controller = RuntimeController(
            fakeEngine, repository, db, settings, RuntimeMonitor(context), scope,
        )
        registerModel("model-a", "a")
        registerModel("model-b", "b")
    }

    @After
    fun tearDown() {
        controller.dispose()
        db.close()
    }

    private fun registerModel(name: String, file: String) {
        val f = File(tmp.root, "$file.gguf")
        f.writeBytes(ByteArray(64) { 1 })
        runBlocking { repository.register(f, name, sourceKind = "import") }
    }

    @Test
    fun `loadModel succeeds and reports Loaded phase`() = runBlocking {
        val result = controller.loadModel("model-a")
        assertThat(result.isSuccess).isTrue()
        val phase = controller.state.value.phase as RuntimePhase.Loaded
        assertThat(phase.modelName).isEqualTo("model-a")
        assertThat(fakeEngine.loadCount).isEqualTo(1)
        assertThat(controller.state.value.loadedModelName).isEqualTo("model-a")
    }

    @Test
    fun `single flight never double loads`() = runBlocking {
        val a = async { controller.loadModel("model-a") }
        val b = async { controller.loadModel("model-a") }
        a.await(); b.await()
        assertThat(fakeEngine.loadCount).isEqualTo(1)
    }

    @Test
    fun `evicts current model before loading another`() = runBlocking {
        controller.loadModel("model-a")
        val result = controller.loadModel("model-b")
        assertThat(result.isSuccess).isTrue()
        assertThat(fakeEngine.unloadCount).isEqualTo(1)
        assertThat((controller.state.value.phase as RuntimePhase.Loaded).modelName).isEqualTo("model-b")
    }

    @Test
    fun `refuses loading a different model while busy`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        fakeEngine.nextGate = gate
        val gen = async {
            controller.generate(GenerateRequest(modelName = "model-a", prompt = "hi", raw = true))
                .toList()
        }
        delay(100)
        val loadResult = controller.loadModel("model-b")
        assertThat(loadResult.isFailure).isTrue()
        assertThat(loadResult.exceptionOrNull()).isInstanceOf(RuntimeError.EngineBusy::class.java)
        gate.complete(Unit)
        gen.await()
    }

    @Test
    fun `keep alive expiry unloads idle model`() = runBlocking {
        settings.putLong(SettingsStore.KEY_KEEP_ALIVE_MS, 50)
        controller.loadModel("model-a")
        assertThat(fakeEngine.isLoaded()).isTrue()
        delay(400)
        controller.maybeExpireIdle()
        assertThat(controller.state.value.phase).isEqualTo(RuntimePhase.Idle)
        assertThat(fakeEngine.isLoaded()).isFalse()
    }

    @Test
    fun `generate auto-loads and streams`() = runBlocking {
        val events = controller.generate(
            GenerateRequest(modelName = "model-a", prompt = "hello", raw = true, sampling = SamplingParams(numPredict = 5)),
        ).toList()
        assertThat(fakeEngine.loadCount).isEqualTo(1)
        assertThat(events.filterIsInstance<GenerationEvent.TokenDelta>()).isNotEmpty()
        val done = events.filterIsInstance<GenerationEvent.Done>()
        assertThat(done).hasSize(1)
        assertThat(done[0].generatedTokens).isEqualTo(5)
    }

    @Test
    fun `generations on one model are serialized`() = runBlocking {
        val g1 = async {
            controller.generate(GenerateRequest(modelName = "model-a", prompt = "1", raw = true, sampling = SamplingParams(numPredict = 3)))
                .toList()
        }
        val g2 = async {
            controller.generate(GenerateRequest(modelName = "model-a", prompt = "2", raw = true, sampling = SamplingParams(numPredict = 3)))
                .toList()
        }
        val (e1, e2) = g1.await() to g2.await()
        // both completed; no interleaving (tokens are appended in one session per request)
        assertThat(e1.filterIsInstance<GenerationEvent.TokenDelta>()).hasSize(3)
        assertThat(e2.filterIsInstance<GenerationEvent.TokenDelta>()).hasSize(3)
    }

    @Test
    fun `pull of unknown catalog model fails cleanly`() = runBlocking {
        val events = controller.pull("does-not-exist").toList()
        assertThat(events.last()).isInstanceOf(PullEvent.Failed::class.java)
    }

    @Test
    fun `delete refuses loaded model`() = runBlocking {
        controller.loadModel("model-a")
        val result = controller.deleteModel("model-a")
        assertThat(result.isFailure).isTrue()
        controller.unloadModel()
        val ok = controller.deleteModel("model-a")
        assertThat(ok.isSuccess).isTrue()
    }
}
