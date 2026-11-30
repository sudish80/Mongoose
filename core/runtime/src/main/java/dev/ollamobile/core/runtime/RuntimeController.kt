package dev.ollamobile.core.runtime

import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.engine.ChatMessage
import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.EngineLoadResult
import dev.ollamobile.core.engine.GenerationEvent
import dev.ollamobile.core.engine.InferenceEngine
import dev.ollamobile.core.engine.LoadRequest
import dev.ollamobile.core.engine.LoadedEngine
import dev.ollamobile.core.engine.SamplingParams
import dev.ollamobile.core.engine.GeneratePipeline
import dev.ollamobile.core.models.ModelCatalog
import dev.ollamobile.core.models.ModelDownloader
import dev.ollamobile.core.models.ModelRepository
import dev.ollamobile.core.monitor.RuntimeMonitor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The runtime controller. Implements [RuntimeGateway] and owns:
 *
 *  - single-flight model loading (never loads the same model twice)
 *  - one loaded model at a time (configurable later); eviction before load
 *  - a per-model serialized generation queue
 *  - keep-alive expiry (default 5 min, matching Ollama)
 *  - memory pre-check (warn/refuse before loading)
 *  - model pulls through [ModelDownloader]
 */
class RuntimeController(
    private val engine: InferenceEngine,
    private val repository: ModelRepository,
    private val database: AppDatabase,
    private val settings: SettingsStore,
    private val monitor: RuntimeMonitor,
    private val scope: CoroutineScope,
    private val metricsHub: RuntimeMetricsHub = RuntimeMetricsHub(),
) : RuntimeGateway {

    private val _state = MutableStateFlow(RuntimeState())
    override val state = _state.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, ActiveDownload>> = _downloads.asStateFlow()

    /** Live measured generation metrics (shared with the UI). */
    val metrics: RuntimeMetricsHub get() = metricsHub

    private val loadMutex = Mutex()
    private var loadedEngine: LoadedEngine? = null
    private var keepAliveJob: Job? = null

    private val activeRequests = AtomicInteger(0)
    private val generationMutexByModel = HashMap<String, Mutex>()

    private fun generationMutex(model: String): Mutex =
        generationMutexByModel.getOrPut(model) { Mutex() }

    // --- RuntimeGateway ------------------------------------------------------

    override suspend fun listModels(): List<ModelSummary> =
        repository.listModels().map { m ->
            ModelSummary(
                name = m.name,
                displayName = m.displayName,
                sizeBytes = m.sizeBytes,
                digest = m.digest,
                modifiedAtEpochMs = m.importedAt,
                architecture = m.architecture,
                quantization = m.quantization,
                parameterSize = m.parameterSize,
                contextTrain = m.contextTrain,
            )
        }

    override suspend fun loadModel(name: String, params: EngineLoadParams): Result<Unit> {
        val model = repository.getModel(name)
            ?: return Result.failure(IllegalArgumentException("model '$name' is not installed"))
        // A model file may be registered but missing on disk.
        if (!java.io.File(model.path).exists()) {
            return Result.failure(IllegalStateException("model file missing: ${model.path}"))
        }

        // Memory pre-check (refuse above 90% of available RAM).
        val estimate = engine.estimateMemory(model.sizeBytes, params)
        when (monitor.canFit(estimate.totalBytes)) {
            RuntimeMonitor.FitVerdict.REFUSE -> {
                _state.update { it.copy(lastError = "Not enough RAM for ${model.name} " +
                    "(need ~${estimate.totalBytes / 1_000_000} MB)") }
                return Result.failure(RuntimeError.MemoryRefused(estimate.totalBytes, monitor.memory().availableRamBytes))
            }
            else -> Unit
        }

        return loadMutex.withLock {
            val current = _state.value.phase as? RuntimePhase.Loaded
            if (current?.modelName == name && engine.isLoaded()) {
                // already loaded — just refresh keep-alive
                scheduleKeepAlive(params)
                return@withLock Result.success(Unit)
            }
            if (current != null && activeRequests.get() > 0 && current.modelName != name) {
                return@withLock Result.failure(RuntimeError.EngineBusy)
            }

            // evict the current model before loading another
            if (current != null) {
                engine.unload()
                loadedEngine = null
            }

            _state.update { it.copy(phase = RuntimePhase.Loading(name)) }

            val result = engine.load(LoadRequest(model.path, params))
            when (result) {
                is EngineLoadResult.Success -> {
                    loadedEngine = result.engine
                    _state.update {
                        it.copy(
                            phase = RuntimePhase.Loaded(
                                modelName = name,
                                actualContext = result.actualContext,
                                info = result.engine.info,
                                keepAliveUntil = null,
                                mmap = result.mmap,
                            ),
                            lastError = null,
                        )
                    }
                    repository.touch(name)
                    scheduleKeepAlive(params)
                    Result.success(Unit)
                }
                is EngineLoadResult.Failure -> {
                    _state.update {
                        it.copy(
                            phase = RuntimePhase.Idle,
                            lastError = "failed to load ${model.name}: ${result.message}",
                        )
                    }
                    Result.failure(RuntimeError.LoadFailed(result.message))
                }
            }
        }
    }

    override suspend fun unloadModel() {
        loadMutex.withLock {
            if (activeRequests.get() > 0) return
            engine.unload()
            loadedEngine = null
            keepAliveJob?.cancel()
            keepAliveJob = null
            _state.update { it.copy(phase = RuntimePhase.Idle) }
        }
    }

    override suspend fun deleteModel(name: String): Result<Unit> {
        val current = _state.value.phase as? RuntimePhase.Loaded
        if (current?.modelName == name) {
            return Result.failure(IllegalStateException("model '$name' is loaded; unload it first"))
        }
        return runCatching {
            if (repository.getModel(name) == null) {
                throw NoSuchElementException("model '$name' not found")
            }
            repository.delete(name)
        }
    }

    override suspend fun copyModel(source: String, destination: String): Result<Unit> =
        runCatching { repository.copy(source, destination) }

    override fun pull(catalogName: String): Flow<PullEvent> = flow {
        val entry = ModelCatalog.resolve(catalogName)
            ?: run {
                emit(PullEvent.Failed("model '$catalogName' not found in catalog"))
                return@flow
            }
        val existing = repository.getModel(entry.name)
        if (existing != null) {
            emit(PullEvent.Status("already installed"))
            emit(PullEvent.Done)
            return@flow
        }

        val downloader = ModelDownloader()
        val dest = repository.pathFor(entry.name)
        emit(PullEvent.Status("pulling manifest"))
        _downloads.update { it + (entry.name to ActiveDownload(entry.name, entry.sizeBytesApprox, 0, "downloading")) }

        // The downloader reports progress from its worker thread; we bridge it
        // into the flow through a channel consumed by this coroutine.
        val channel = kotlinx.coroutines.channels.Channel<PullEvent>(
            kotlinx.coroutines.channels.Channel.UNLIMITED,
        )
        coroutineScope {
            val producer = launch {
                try {
                    val dl = downloader.download(
                        url = entry.url,
                        dest = dest,
                        expectedSha256Hex = entry.sha256,
                        onProgress = { total, downloaded ->
                            _downloads.update {
                                it + (entry.name to ActiveDownload(entry.name, total.coerceAtLeast(1), downloaded, "downloading"))
                            }
                            channel.trySend(PullEvent.Progress(total, downloaded))
                        },
                    )
                    when (dl) {
                        is dev.ollamobile.core.models.DownloadResult.Success -> {
                            channel.trySend(PullEvent.Status("verifying sha256 digest"))
                            val entity = repository.register(
                                source = dest,
                                name = entry.name,
                                displayName = entry.displayName,
                                sourceKind = "download",
                            )
                            channel.trySend(PullEvent.Status("writing model ${entity.name}"))
                            channel.trySend(PullEvent.Done)
                        }
                        is dev.ollamobile.core.models.DownloadResult.Failure -> {
                            channel.trySend(PullEvent.Failed(dl.message))
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    downloader.cancel()
                    throw e
                } catch (e: Throwable) {
                    channel.trySend(PullEvent.Failed(e.message ?: "download failed"))
                } finally {
                    if (_downloads.value.containsKey(entry.name)) {
                        _downloads.update { it - entry.name }
                    }
                    channel.close()
                }
            }
            try {
                for (ev in channel) emit(ev)
            } finally {
                producer.cancel()
                downloader.cancel()
            }
        }
    }

    override fun generate(request: GenerateRequest): Flow<GenerationEvent> = flow {
        val model = repository.getModel(request.modelName)
            ?: run {
                emit(GenerationEvent.Failed(NoSuchElementException("model '${request.modelName}' is not installed")))
                return@flow
            }

        // Ensure the requested model is the loaded one (switch if idle).
        val loadedPhase = _state.value.phase as? RuntimePhase.Loaded
        if (loadedPhase?.modelName != request.modelName) {
            val load = loadModel(request.modelName, request.loadParams)
            if (load.isFailure) {
                emit(GenerationEvent.Failed(load.exceptionOrNull() ?: RuntimeException("load failed")))
                return@flow
            }
        }
        val loaded = loadedEngine ?: run {
            emit(GenerationEvent.Failed(IllegalStateException("engine unavailable")))
            return@flow
        }

        val mutex = generationMutex(request.modelName)
        val count = activeRequests.incrementAndGet()
        try {
            _state.update { it.copy(activeRequests = count) }
            mutex.withLock {
                // serialized per model
                val prompt = buildPrompt(loaded, request)
                GeneratePipeline.generate(loaded, prompt, request.sampling).collect { ev ->
                    metricsHub.onEvent(ev)
                    emit(ev)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            val remaining = activeRequests.decrementAndGet()
            _state.update { it.copy(activeRequests = remaining) }
            scheduleKeepAlive(request.loadParams)
        }
    }

    /**
     * Called periodically (1 s ticker) and by tests to expire idle models.
     */
    suspend fun maybeExpireIdle() {
        val phase = _state.value.phase as? RuntimePhase.Loaded ?: return
        val until = phase.keepAliveUntil ?: return
        if (System.currentTimeMillis() >= until && activeRequests.get() == 0) {
            loadMutex.withLock {
                if (activeRequests.get() == 0) {
                    engine.unload()
                    loadedEngine = null
                    _state.update { it.copy(phase = RuntimePhase.Idle) }
                }
            }
        }
    }

    // --- internals -----------------------------------------------------------

    private fun buildPrompt(loaded: LoadedEngine, request: GenerateRequest): String {
        if (request.raw) {
            return request.prompt.orEmpty()
        }
        val prompt = request.prompt
        if (prompt != null) {
            // caller-supplied final prompt
            return prompt
        }
        val messages = request.messages.orEmpty().toMutableList()
        if (!request.system.isNullOrBlank()) {
            messages.add(0, ChatMessage("system", request.system))
        }
        return loaded.applyChatTemplate(messages, addAssistant = true)
    }

    private fun scheduleKeepAlive(params: EngineLoadParams) {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            val keepAliveMs = settings.getLong(SettingsStore.KEY_KEEP_ALIVE_MS, SettingsStore.DEFAULT_KEEP_ALIVE_MS)
            if (keepAliveMs <= 0) return@launch // keep forever
            val until = System.currentTimeMillis() + keepAliveMs
            _state.update {
                val phase = it.phase as? RuntimePhase.Loaded
                if (phase != null) it.copy(phase = phase.copy(keepAliveUntil = until)) else it
            }
            delay(keepAliveMs)
            maybeExpireIdle()
        }
    }

    /** Stops the ticker and unloads (called by the app on exit). */
    fun dispose() {
        keepAliveJob?.cancel()
        scope.cancel()
    }
}
