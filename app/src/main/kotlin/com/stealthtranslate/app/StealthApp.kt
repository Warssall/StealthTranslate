package com.stealthtranslate.app

import android.app.Application
import android.content.Context
import com.stealthtranslate.core.data.ConnectionLog
import com.stealthtranslate.core.data.FileConnectionLog
import com.stealthtranslate.core.data.FileFavoritesRepository
import com.stealthtranslate.core.data.FileGlossaryRepository
import com.stealthtranslate.core.data.FileHistoryRepository
import com.stealthtranslate.core.data.FileSettingsRepository
import com.stealthtranslate.core.data.GlossaryRepository
import com.stealthtranslate.core.data.HistoryRepository
import com.stealthtranslate.core.data.SettingsRepository
import com.stealthtranslate.core.model.EnginePolicy
import com.stealthtranslate.core.domain.InstalledModels
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.security.EncryptedFileStore
import com.stealthtranslate.engine.bergamot.BergamotEngine
import com.stealthtranslate.engine.llama.LlamaEngine
import com.stealthtranslate.engine.remote.RemoteProvider
import com.stealthtranslate.engine.remote.RemoteProviderConfig
import com.stealthtranslate.engine.remote.RemoteEngine
import com.stealthtranslate.engine.router.TranslationService
import com.stealthtranslate.modelmanager.Catalog
import com.stealthtranslate.modelmanager.ModelInstaller
import java.io.File

/**
 * Manual DI container (no Hilt/Koin — spec: pinned, minimal dependencies).
 * Everything is process-wide and lazily consistent with the on-disk state.
 */
class AppContainer(context: Context) {

    val root: File = context.filesDir
    val isHybrid: Boolean = context.packageName.endsWith(".hybrid")

    val settings: SettingsRepository = FileSettingsRepository(File(root, "settings.json"))
    val history: HistoryRepository = FileHistoryRepository(File(root, "history.json"))
    val favorites = FileFavoritesRepository(File(root, "favorites.json"))
    val glossaries: GlossaryRepository = FileGlossaryRepository(File(root, "glossaries.json"))
    val connectionLog: ConnectionLog = FileConnectionLog(File(root, "connections.jsonl"))

    val keychain = AndroidKeychain(context)
    val secrets = EncryptedFileStore(File(root, "secrets.dat"), keychain)

    val modelInstaller = ModelInstaller(root)
    val catalog: Catalog.CatalogData = runCatching {
        context.assets.open(Catalog.RESOURCE_PATH).reader(Charsets.UTF_8).use { Catalog.parse(it.readText()) }
    }.getOrDefault(Catalog.CatalogData("", "catalog unavailable", emptyList()))

    val bergamot = BergamotEngine(root)

    /** Active GGUF for Modo 2 (set by the library screen after import).
     *  Cached so every service rebuild reuses one engine instance (the model
     *  loads lazily on first translate and must not be loaded twice). */
    @Volatile
    private var llamaCache: LlamaEngine? = null
    @Volatile
    private var llamaPath: String? = null

    /** Cache key includes the config so edits reload the engine. */
    private var llamaKey: String? = null

    val llama: LlamaEngine?
        get() {
            val path = settings.getString(KEY_LLM_PATH, "") ?: ""
            if (path.isBlank()) {
                synchronized(this) {
                    llamaCache?.close()
                    llamaCache = null
                    llamaPath = null
                    llamaKey = null
                }
                return null
            }
            val f = File(path)
            if (!f.isFile || f.length() <= 0L) return null
            val ctx = settings.getInt(KEY_LLM_CTX, 4096).coerceIn(512, 131_072)
            val threads = settings.getInt(KEY_LLM_THREADS, 0)
            val gpu = settings.getInt(KEY_LLM_GPU_LAYERS, 0).coerceIn(0, 99)
            val key = "$path|$ctx|$threads|$gpu"
            synchronized(this) {
                if (llamaKey != key || llamaCache == null) {
                    llamaCache?.close()
                    llamaCache = LlamaEngine(
                        f,
                        LlamaEngine.Config(
                            contextSize = ctx,
                            threads = if (threads > 0) threads else LlamaEngine.Config().threads,
                            gpuLayers = gpu,
                        ),
                    )
                    llamaPath = path
                    llamaKey = key
                }
                return llamaCache
            }
        }

    val installedModels: InstalledModels get() = modelInstaller.installedModels()

    @Volatile
    var service: TranslationService = buildService()
        private set

    /** Rebuilds the orchestrator after privacy/policy toggles change. */
    fun refreshPolicy() {
        service = buildService()
    }

    private fun buildPolicy(): EnginePolicy = EnginePolicy(
        allowRemote = settings.getBoolean(KEY_ALLOW_REMOTE, false) && !offlineOnly,
        allowLocalLlm = settings.getBoolean(KEY_ALLOW_LLM, true),
    )

    /** Master privacy switch: blocks ALL remote selection (spec §12). */
    val offlineOnly: Boolean
        get() = settings.getBoolean(KEY_OFFLINE_ONLY, true)

    private fun buildService(): TranslationService {
        val engines = HashMap<EngineKind, com.stealthtranslate.core.domain.TranslationEngine>()
        engines[EngineKind.LOCAL_NMT] = bergamot
        llama?.let { engines[EngineKind.LOCAL_LLM] = it }
        remoteEngine()?.let { engines[EngineKind.REMOTE] = it }
        return TranslationService(
            policy = buildPolicy(),
            models = installedModels,
            engines = engines,
            glossaries = glossaries,
            connectionLog = connectionLog,
        )
    }

    /** Builds the remote engine from encrypted settings; null when unset. */
    fun remoteEngine(): RemoteEngine? {
        val providerId = secrets.get(KEY_REMOTE_PROVIDER) ?: return null
        val provider = RemoteProvider.fromId(providerId) ?: return null
        val config = RemoteProviderConfig(
            provider = provider,
            baseUrl = secrets.get(KEY_REMOTE_URL)?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl,
            model = secrets.get(KEY_REMOTE_MODEL)?.takeIf { it.isNotBlank() } ?: provider.defaultModel,
            apiKey = secrets.get(KEY_REMOTE_KEY),
            enabled = secrets.get(KEY_REMOTE_ENABLED) == "1",
        )
        return if (config.validate() == null) RemoteEngine(config) else null
    }

    fun storeRemoteConfig(config: RemoteProviderConfig) {
        secrets.put(KEY_REMOTE_PROVIDER, config.provider.id)
        secrets.put(KEY_REMOTE_URL, config.baseUrl)
        secrets.put(KEY_REMOTE_MODEL, config.model)
        config.apiKey?.let { secrets.put(KEY_REMOTE_KEY, it) }
        secrets.put(KEY_REMOTE_ENABLED, if (config.enabled) "1" else "0")
        refreshPolicy()
    }

    fun clearRemote() {
        secrets.remove(KEY_REMOTE_PROVIDER)
        secrets.remove(KEY_REMOTE_URL)
        secrets.remove(KEY_REMOTE_MODEL)
        secrets.remove(KEY_REMOTE_KEY)
        secrets.remove(KEY_REMOTE_ENABLED)
        refreshPolicy()
    }

    fun close() {
        bergamot.close()
        llama?.close()
    }

    companion object {
        const val KEY_OFFLINE_ONLY = "offline_only"
        const val KEY_ALLOW_REMOTE = "allow_remote"
        const val KEY_ALLOW_LLM = "allow_local_llm"
        const val KEY_SCREENSHOT_GUARD = "screenshot_guard"
        const val KEY_INCOGNITO = "incognito"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_ACCENT = "accent_color"
        const val KEY_PIN_ENABLED = "pin_enabled"
        const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        const val KEY_PIN_RECORD = "pin_record"
        const val KEY_REMOTE_PROVIDER = "remote_provider"
        const val KEY_REMOTE_URL = "remote_url"
        const val KEY_REMOTE_MODEL = "remote_model"
        const val KEY_REMOTE_KEY = "remote_key"
        const val KEY_REMOTE_ENABLED = "remote_enabled"
        const val KEY_LLM_PATH = "llm_active_path"
        const val KEY_LLM_CTX = "llm_context_size"
        const val KEY_LLM_THREADS = "llm_threads"
        const val KEY_LLM_GPU_LAYERS = "llm_gpu_layers"
    }
}

class StealthApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTerminate() {
        container.close()
        super.onTerminate()
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as StealthApp).container
