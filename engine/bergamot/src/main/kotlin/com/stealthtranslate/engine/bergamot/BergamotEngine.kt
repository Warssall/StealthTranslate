package com.stealthtranslate.engine.bergamot

import com.stealthtranslate.core.domain.TranslationChunker
import com.stealthtranslate.core.domain.TranslationEngine
import com.stealthtranslate.core.langdetect.LanguageDetector
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.model.WarningCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device NMT engine backed by Bergamot (mozilla/translations inference).
 *
 * Model layout (created by the model manager):
 * ```
 * <root>/nmt/<src>-<tgt>/model*.bin, lex*.bin, vocab*.spm
 * <root>/configs/<src>-<tgt>.yml   (generated, atomic)
 * ```
 * Translation is chunked below the native input limit; English pivoting is
 * applied when only `src→en` and `en→tgt` packs are installed.
 */
class BergamotEngine(
    private val storageRoot: File,
    private val threadCount: Int = defaultThreads(),
) : TranslationEngine {

    override val kind: EngineKind = EngineKind.LOCAL_NMT
    override val displayName: String = "Bergamot NMT (offline)"

    private val nmtDir = File(storageRoot, "nmt")
    private val configDir = File(storageRoot, "configs").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bergamot-inference").apply { isDaemon = true }
    }
    private val stateLock = Any()
    private var handle: Long = 0L
    private val loadedRoutes = HashSet<String>()
    @Volatile private var cancelled = AtomicBoolean(false)

    // ------------------------------------------------------------------
    // Availability
    // ------------------------------------------------------------------

    /** Direct pairs whose artifacts are fully present on disk. */
    fun installedPairs(): Set<Pair<String, String>> {
        val root = nmtDir
        if (!root.isDirectory) return emptySet()
        return root.listFiles()
            ?.filter { it.isDirectory && hasModelFiles(it) }
            ?.mapNotNull { dir ->
                val name = dir.name
                if ('-' !in name) return@mapNotNull null
                val src = name.substringBeforeLast('-')
                val tgt = name.substringAfterLast('-')
                if (src.isEmpty() || tgt.isEmpty()) null else src to tgt
            }
            ?.toSet()
            ?: emptySet()
    }

    private fun hasModelFiles(dir: File): Boolean {
        val files = dir.listFiles() ?: return false
        return files.any { it.name.startsWith("model") && it.isFile && it.length() > 0 } &&
            files.any { it.name.startsWith("lex") && it.isFile } &&
            files.any { it.name.endsWith(".spm") && it.isFile }
    }

    override fun isAvailable(): Boolean = installedPairs().isNotEmpty()

    override fun supportedStyles(): Set<TranslationStyle> = setOf(
        TranslationStyle.STANDARD,
        TranslationStyle.LITERAL,
        TranslationStyle.NATURAL,
        TranslationStyle.FORMAL,
        TranslationStyle.INFORMAL,
        TranslationStyle.ES_ES,
        TranslationStyle.ES_MX,
        TranslationStyle.EN_GB,
        TranslationStyle.EN_US,
    )

    override fun supports(source: Language, target: Language): Boolean {
        val installed = installedPairs()
        val s = source.baseCode
        val t = target.baseCode
        if (s == t) return false
        if (installed.contains(s to t)) return true
        return installed.contains(s to "en") && installed.contains("en" to t)
    }

    fun hasPair(source: Language, target: Language): Boolean = supports(source, target)

    // ------------------------------------------------------------------
    // Translation
    // ------------------------------------------------------------------

    override suspend fun translate(request: TranslationRequest): TranslationResult =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            cancelled.set(false)
            val target = request.target
            val source = request.source ?: detectSource(request.text, target)
                ?: throw TranslationException.InvalidInput("Cannot detect source language")

            val warnings = ArrayList<WarningCode>()
            var pivot: Language? = null

            // Resolve route (direct or via English) and make sure both legs load.
            var route = routeOf(source, target)
            if (route !in installedPairRoutes()) {
                val leg1 = routeOf(source, Languages.ENGLISH)
                val leg2 = routeOf(Languages.ENGLISH, target)
                if (source.baseCode != "en" && target.baseCode != "en" &&
                    leg1 in installedPairRoutes() && leg2 in installedPairRoutes()
                ) {
                    pivot = Languages.ENGLISH
                    warnings.add(WarningCode.PIVOTED_THROUGH_ENGLISH)
                    ensureRoute(source, Languages.ENGLISH)
                    ensureRoute(Languages.ENGLISH, target)
                } else {
                    throw TranslationException.ModelMissing("nmt:${source.baseCode}-${target.baseCode}")
                }
            } else {
                ensureRoute(source, target)
            }

            val chunks = TranslationChunker.chunk(request.text, CHUNK_CHARS)
            val out = StringBuilder()
            for ((i, chunk) in chunks.withIndex()) {
                if (cancelled.get()) throw TranslationException.Cancelled()
                out.append(nativeTranslate(route, chunk))
                if (i < chunks.lastIndex) out.append(' ')
            }

            var text = out.toString().trim()
            if (pivot != null) {
                val leg2 = routeOf(pivot, target)
                val second = StringBuilder()
                val pivotChunks = TranslationChunker.chunk(text, CHUNK_CHARS)
                for ((i, chunk) in pivotChunks.withIndex()) {
                    if (cancelled.get()) throw TranslationException.Cancelled()
                    second.append(nativeTranslate(leg2, chunk))
                    if (i < pivotChunks.lastIndex) second.append(' ')
                }
                text = second.toString().trim()
            }

            TranslationResult(
                text = text,
                detectedSource = source,
                engineUsed = EngineKind.LOCAL_NMT,
                pivotedThrough = pivot,
                warnings = warnings,
                durationMs = System.currentTimeMillis() - started,
            )
        }

    override fun cancel() {
        cancelled.set(true)
    }

    private fun detectSource(text: String, target: Language): Language? {
        val installed = installedPairs()
        val candidates = Languages.ALL.filter { lang ->
            lang.baseCode != target.baseCode &&
                (installed.any { it.first == lang.baseCode } || installed.any { it.second == lang.baseCode })
        }
        if (candidates.isEmpty()) return null
        return LanguageDetector.detect(text, candidates).language
    }

    private fun installedPairRoutes(): Set<String> =
        installedPairs().map { (s, t) -> "$s-$t" }.toSet()

    private fun routeOf(source: Language, target: Language): String =
        "${source.baseCode}-${target.baseCode}"

    private fun ensureRoute(source: Language, target: Language) {
        val route = routeOf(source, target)
        if (route in loadedRoutes) return
        if (route !in installedPairRoutes()) {
            throw TranslationException.ModelMissing("nmt:$route")
        }
        val dir = File(nmtDir, route)
        val configFile = writeConfig(route, dir, source.baseCode)
        synchronized(stateLock) {
            if (handle == 0L) {
                handle = BergamotNative.nativeCreate()
            }
            try {
                BergamotNative.nativeLoad(
                    handle,
                    arrayOf(BergamotNative.encode(route)),
                    arrayOf(BergamotNative.encode(configFile.absolutePath)),
                )
                loadedRoutes.add(route)
            } catch (e: BergamotNativeException) {
                loadedRoutes.clear()
                closeHandleLocked()
                throw mapNative(e)
            }
        }
    }

    private fun mapNative(e: BergamotNativeException): TranslationException = when (e.code) {
        "model_missing" -> TranslationException.ModelMissing("nmt")
        "artifact_corrupt" -> TranslationException.EngineUnavailable(EngineKind.LOCAL_NMT, "corrupt model files")
        "memory" -> TranslationException.EngineUnavailable(EngineKind.LOCAL_NMT, "out of memory")
        "input_limit" -> TranslationException.InvalidInput("input too long for NMT engine")
        else -> TranslationException.EngineUnavailable(EngineKind.LOCAL_NMT, e.code)
    }

    private fun nativeTranslate(route: String, text: String): String {
        synchronized(stateLock) {
            if (handle == 0L) throw TranslationException.EngineUnavailable(EngineKind.LOCAL_NMT, "not loaded")
            return try {
                val bytes = BergamotNative.nativeTranslate(
                    handle,
                    BergamotNative.encode(route),
                    BergamotNative.encode(text),
                )
                BergamotNative.decode(bytes)
            } catch (e: BergamotNativeException) {
                loadedRoutes.clear()
                closeHandleLocked()
                throw mapNative(e)
            }
        }
    }

    /**
     * Generates the Marian YAML configuration for an installed pack.
     * gemm-precision follows the model file naming convention used by
     * Firefox Translations models (`*.alphas.*` -> int8shiftAlphaAll).
     */
    private fun writeConfig(route: String, dir: File, sourceLang: String): File {
        val target = File(configDir, "$route.yml")
        if (target.isFile && target.length() > 0 && target.lastModified() >= dir.lastModified()) {
            return target
        }
        val files = dir.listFiles() ?: throw TranslationException.ModelMissing("nmt:$route")
        val model = files.firstOrNull { it.name.startsWith("model") && it.isFile }
            ?: throw TranslationException.ModelMissing("nmt:$route")
        val lex = files.firstOrNull { it.name.startsWith("lex") && it.isFile }
            ?: throw TranslationException.ModelMissing("nmt:$route")
        val vocab = files.firstOrNull { it.name.endsWith(".spm") && it.isFile }
            ?: throw TranslationException.ModelMissing("nmt:$route")

        val precision = if (model.name.contains("alphas")) "int8shiftAlphaAll" else "int8shiftAll"
        val prefix = prefixFile(sourceLang)
        val yaml = buildString {
            append("models: [\"").append(model.absolutePath).append("\"]\n")
            append("vocabs: [\"").append(vocab.absolutePath).append("\", \"")
                .append(vocab.absolutePath).append("\"]\n")
            append("shortlist: [\"").append(lex.absolutePath).append("\", false]\n")
            append("ssplit-prefix-file: \"").append(prefix.absolutePath).append("\"\n")
            append("ssplit-mode: paragraph\n")
            append("beam-size: 1\n")
            append("normalize: 1.0\n")
            append("word-penalty: 0.0\n")
            append("max-length-factor: 2.0\n")
            append("max-length-break: 128\n")
            append("mini-batch-words: 1024\n")
            append("workspace: 128\n")
            append("cpu-threads: ").append(threadCount.coerceIn(1, 8)).append('\n')
            append("gemm-precision: ").append(precision).append('\n')
            append("skip-cost: true\n")
            append("alignment: soft\n")
            append("quiet: true\n")
            append("quiet-translation: true\n")
        }
        val stage = File(configDir, ".$route.${System.nanoTime()}.tmp")
        stage.writeText(yaml)
        if (!stage.renameTo(target)) {
            target.writeText(yaml)
            stage.delete()
        }
        return target
    }

    /** Moses nonbreaking prefixes shipped as assets by prepare-native.sh; empty fallback. */
    private fun prefixFile(lang: String): File {
        val out = File(configDir, "prefix-$lang.txt")
        if (out.isFile && (out.length() > 0 || assetPrefixes.isEmpty())) return out
        val fromAsset = assetPrefixes[lang]
        if (fromAsset != null) out.writeBytes(fromAsset)
        else if (!out.exists()) out.writeBytes(ByteArray(0))
        return out
    }

    fun close() {
        synchronized(stateLock) {
            closeHandleLocked()
            loadedRoutes.clear()
        }
        executor.shutdown()
    }

    private fun closeHandleLocked() {
        if (handle != 0L) {
            runCatching { BergamotNative.nativeClose(handle) }
            handle = 0L
        }
    }

    companion object {
        /** Optional pre-seeded prefix lists (language code -> file bytes). */
        @Volatile
        var assetPrefixes: Map<String, ByteArray> = emptyMap()

        private const val CHUNK_CHARS = 1200

        fun defaultThreads(): Int =
            (Runtime.getRuntime().availableProcessors().coerceAtMost(6)).coerceAtLeast(2)
    }
}
