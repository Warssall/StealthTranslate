package com.stealthtranslate.engine.llama

import com.stealthtranslate.core.domain.TranslationEngine
import com.stealthtranslate.core.domain.TranslationPrompt
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device LLM engine (Modo 2). Loads a single GGUF model at a time and
 * translates through an instruction prompt. The model manager picks and
 * verifies the GGUF file; this engine only consumes it.
 */
class LlamaEngine(
    private val modelFile: File,
    private val config: Config = Config(),
) : TranslationEngine {

    data class Config(
        val contextSize: Int = 4096,
        val threads: Int = defaultThreads(),
        val gpuLayers: Int = 0,
        val maxTokens: Int = 2048,
        val temperature: Double = 0.2,
    )

    override val kind: EngineKind = EngineKind.LOCAL_LLM
    override val displayName: String = "Llama (offline LLM)"

    private val stateLock = Any()
    private var handle: Long = 0L
    @Volatile private var loadedPath: String? = null
    private val cancelled = AtomicBoolean(false)

    fun isModelPresent(): Boolean = modelFile.isFile && modelFile.length() > 0

    override fun isAvailable(): Boolean = isModelPresent()

    override fun supportedStyles(): Set<TranslationStyle> = TranslationStyle.entries.toSet()

    override fun supports(source: Language, target: Language): Boolean =
        source.baseCode != target.baseCode && isModelPresent()

    override suspend fun translate(request: TranslationRequest): TranslationResult =
        withContext(Dispatchers.IO) {
            if (!isModelPresent()) {
                throw TranslationException.ModelMissing("gguf:${modelFile.name}")
            }
            cancelled.set(false)
            val started = System.currentTimeMillis()
            ensureLoaded()

            val system = TranslationPrompt.systemPrompt(
                request.source, request.target, request.style, request.customInstructions,
            )
            val raw = try {
                if (cancelled.get()) throw LlamaNativeException("cancelled")
                LlamaNative.nativeTranslate(
                    handle, system, request.text, config.maxTokens, config.temperature,
                )
            } catch (e: LlamaNativeException) {
                throw mapNative(e)
            }

            TranslationResult(
                text = cleanOutput(raw),
                detectedSource = request.source,
                engineUsed = EngineKind.LOCAL_LLM,
                pivotedThrough = null,
                warnings = emptyList(),
                durationMs = System.currentTimeMillis() - started,
            )
        }

    override fun cancel() {
        cancelled.set(true)
        synchronized(stateLock) {
            if (handle != 0L) {
                runCatching { LlamaNative.nativeCancel(handle) }
            }
        }
    }

    fun close() {
        synchronized(stateLock) {
            unloadLocked()
        }
    }

    private fun ensureLoaded() {
        synchronized(stateLock) {
            if (handle != 0L && loadedPath == modelFile.absolutePath) return
            if (handle != 0L) unloadLocked()
            try {
                LlamaNative.nativeInit()
                handle = LlamaNative.nativeLoad(
                    modelFile.absolutePath,
                    config.contextSize,
                    config.threads,
                    config.gpuLayers,
                )
                loadedPath = modelFile.absolutePath
            } catch (e: LlamaNativeException) {
                handle = 0L
                loadedPath = null
                throw mapNative(e)
            }
        }
    }

    private fun unloadLocked() {
        if (handle != 0L) {
            runCatching { LlamaNative.nativeUnload(handle) }
            handle = 0L
            loadedPath = null
        }
    }

    private fun mapNative(e: LlamaNativeException): TranslationException = when (e.code) {
        "model_missing" -> TranslationException.ModelMissing("gguf:${modelFile.name}")
        "cancelled" -> TranslationException.Cancelled()
        "load_failed", "context_failed", "memory" ->
            TranslationException.EngineUnavailable(EngineKind.LOCAL_LLM, e.code)
        "busy" -> TranslationException.EngineUnavailable(EngineKind.LOCAL_LLM, "busy")
        else -> TranslationException.EngineUnavailable(EngineKind.LOCAL_LLM, e.code)
    }

    private fun cleanOutput(raw: String): String {
        var out = raw.trim()
        // Strip common wrapper artifacts.
        for (prefix in listOf("Translation:", "Traducción:", "```", "\"", "“")) {
            if (out.startsWith(prefix)) out = out.removePrefix(prefix).trimStart()
        }
        for (suffix in listOf("```", "\"", "”")) {
            if (out.endsWith(suffix)) out = out.removeSuffix(suffix).trimEnd()
        }
        return out.trim()
    }

    companion object {
        fun defaultThreads(): Int =
            (Runtime.getRuntime().availableProcessors().coerceAtMost(6)).coerceAtLeast(2)
    }
}
