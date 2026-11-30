package dev.ollamobile.app

import android.app.Application
import dev.ollamobile.core.api.ApiServer
import dev.ollamobile.core.db.AppDatabase
import dev.ollamobile.core.engine.NativeEngine
import dev.ollamobile.core.models.ModelImporter
import dev.ollamobile.core.models.ModelRepository
import dev.ollamobile.core.monitor.RuntimeMonitor
import dev.ollamobile.core.runtime.RuntimeController
import dev.ollamobile.core.runtime.SettingsStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual DI graph. Kept deliberately small for Phase A; modules construct
 * their own collaborators on first access.
 */
class OllamaApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var settings: SettingsStore
        private set

    lateinit var models: ModelRepository
        private set

    lateinit var importer: ModelImporter
        private set

    lateinit var monitor: RuntimeMonitor
        private set

    lateinit var engine: NativeEngine
        private set

    lateinit var chatRepository: dev.ollamobile.core.runtime.ChatRepository
        private set

    lateinit var runtime: RuntimeController
        private set

    lateinit var apiServer: ApiServer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.build(this)
        settings = SettingsStore(database)
        models = ModelRepository(database, File(filesDir, "models"))
        importer = ModelImporter(this, models)
        monitor = RuntimeMonitor(this)
        engine = NativeEngine()
        chatRepository = dev.ollamobile.core.runtime.ChatRepository(database)
        runtime = RuntimeController(engine, models, database, settings, monitor, appScope)
        apiServer = ApiServer(runtime)
        initialize()
    }

    /** Warm-up that is safe to run at startup (no native model load yet). */
    private fun initialize() {
        // ensure the models directory exists
        models.modelsDir.mkdirs()
    }
}
