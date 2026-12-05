package com.stealthtranslate.core.domain

import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.EnginePolicy
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.model.WarningCode

/**
 * Contract every translation engine implements.
 *
 * Implementations must be side-effect free with respect to networking: an engine
 * only ever talks to what it is (a local model, or a user-configured provider).
 */
interface TranslationEngine {
    val kind: EngineKind

    /** Human-readable identifier shown in the engine picker (e.g. "Bergamot NMT"). */
    val displayName: String

    /** Whether the engine can run right now (model installed / provider configured). */
    fun isAvailable(): Boolean

    /** Styles this engine can honour; the router warns when a style is dropped. */
    fun supportedStyles(): Set<TranslationStyle> =
        setOf(TranslationStyle.STANDARD, TranslationStyle.NATURAL, TranslationStyle.FORMAL, TranslationStyle.INFORMAL)

    /** True when the engine can translate this language pair (directly). */
    fun supports(source: Language, target: Language): Boolean

    suspend fun translate(request: TranslationRequest): TranslationResult

    /** Cancels any in-flight work; subsequent translate() calls start fresh. */
    fun cancel() {}
}

/** Read-only view of installed models used by the router and the UI. */
interface InstalledModels {
    /** Pairs like ("en","es") for which an NMT pack is installed. */
    fun installedNmtPairs(): Set<Pair<String, String>>

    /** True when at least one GGUF model usable for translation is installed. */
    fun hasLocalLlm(): Boolean

    fun nmtSupportsPivot(source: Language, target: Language): Boolean =
        installedNmtPairs().contains(source.baseCode to target.baseCode) ||
            installedNmtPairs().contains(target.baseCode to source.baseCode)

    companion object {
        val EMPTY = object : InstalledModels {
            override fun installedNmtPairs(): Set<Pair<String, String>> = emptySet()
            override fun hasLocalLlm(): Boolean = false
        }
    }
}

/** Decision produced by [TranslationRouter]. */
data class RouteDecision(
    val engineKind: EngineKind,
    val pivot: Language? = null,
    val reason: String,
    val warnings: List<WarningCode> = emptyList(),
)

/**
 * Hybrid router (spec §4, Modo 4).
 *
 * Rules:
 *  - Local-only by default; [EngineKind.REMOTE] requires an explicit policy grant.
 *  - NMT preferred for texts within its size limit when a (possibly pivoted) pack exists.
 *  - LLM used for long/complex texts or unsupported pairs when allowed.
 *  - Never falls back to a remote engine on local failure.
 */
class TranslationRouter(
    private val policy: EnginePolicy,
    private val models: InstalledModels,
) {

    fun select(request: TranslationRequest): RouteDecision {
        val source = request.source
        val target = request.target

        when (request.engine) {
            EngineChoice.REMOTE -> {
                if (!policy.allowRemote) {
                    throw TranslationException.NetworkBlocked()
                }
                return RouteDecision(EngineKind.REMOTE, null, "user-selected remote", listOf(WarningCode.REMOTE_PROVIDER_USED))
            }
            EngineChoice.LOCAL_NMT -> return decideNmt(source, target, request, mandatory = true)
            EngineChoice.LOCAL_LLM -> {
                if (!policy.allowLocalLlm) {
                    throw TranslationException.EngineUnavailable(EngineKind.LOCAL_LLM, "disabled in settings")
                }
                if (!models.hasLocalLlm()) {
                    throw TranslationException.ModelMissing("local-llm")
                }
                return RouteDecision(EngineKind.LOCAL_LLM, null, "user-selected local LLM")
            }
            EngineChoice.AUTO -> {
                // Auto: local engines only, unless remote use was explicitly authorized.
                if (models.installedNmtPairs().isNotEmpty() && fitsNmt(request)) {
                    return try {
                        decideNmt(source, target, request, mandatory = false)
                    } catch (_: TranslationException.ModelMissing) {
                        decideLlm(request)
                    }
                }
                return decideLlm(request)
            }
        }
    }

    private fun fitsNmt(request: TranslationRequest): Boolean =
        request.text.length <= policy.nmtMaxChars

    private fun decideNmt(
        source: Language?,
        target: Language,
        request: TranslationRequest,
        mandatory: Boolean,
    ): RouteDecision {
        val installed = models.installedNmtPairs()
        if (installed.isEmpty()) {
            if (mandatory) throw TranslationException.ModelMissing("nmt")
            throw TranslationException.ModelMissing("nmt")
        }

        if (source != null) {
            if (installed.contains(source.baseCode to target.baseCode)) {
                return RouteDecision(EngineKind.LOCAL_NMT, null, "direct pair")
            }
            if (installed.contains(source.baseCode to "en") && installed.contains("en" to target.baseCode) &&
                source.baseCode != "en" && target.baseCode != "en"
            ) {
                val warnings = if (request.style != TranslationStyle.STANDARD) {
                    listOf(WarningCode.PIVOTED_THROUGH_ENGLISH, WarningCode.STYLE_NOT_SUPPORTED_BY_ENGINE)
                } else listOf(WarningCode.PIVOTED_THROUGH_ENGLISH)
                return RouteDecision(EngineKind.LOCAL_NMT, com.stealthtranslate.core.model.Languages.ENGLISH, "pivot via en", warnings)
            }
        }

        // Source unknown (auto-detect happens inside the engine) — assume direct or pivot.
        if (installed.any { it.second == target.baseCode } || installed.any { it.first == target.baseCode }) {
            return RouteDecision(EngineKind.LOCAL_NMT, null, "pair unknown before detection")
        }

        if (mandatory) throw TranslationException.ModelMissing("nmt:${source?.baseCode}-${target.baseCode}")
        throw TranslationException.ModelMissing("nmt")
    }

    private fun decideLlm(request: TranslationRequest): RouteDecision {
        if (!policy.allowLocalLlm) {
            throw TranslationException.EngineUnavailable(EngineKind.LOCAL_LLM, "disabled in settings")
        }
        if (!models.hasLocalLlm()) {
            throw TranslationException.ModelMissing("local-llm")
        }
        val warnings = if (request.style != TranslationStyle.STANDARD) {
            listOf(WarningCode.STYLE_NOT_SUPPORTED_BY_ENGINE)
        } else emptyList()
        return RouteDecision(EngineKind.LOCAL_LLM, null, "LLM fallback for unsupported/long input", warnings)
    }
}
