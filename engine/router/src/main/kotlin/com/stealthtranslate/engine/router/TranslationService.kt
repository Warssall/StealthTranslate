package com.stealthtranslate.engine.router

import com.stealthtranslate.core.data.ConnectionEvent
import com.stealthtranslate.core.data.ConnectionLog
import com.stealthtranslate.core.data.GlossaryRepository
import com.stealthtranslate.core.domain.GlossaryApplier
import com.stealthtranslate.core.domain.InstalledModels
import com.stealthtranslate.core.domain.TranslationEngine
import com.stealthtranslate.core.domain.TranslationRouter
import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.EnginePolicy
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.model.WarningCode

/**
 * Application-facing translation orchestrator (spec §3–§4).
 *
 * Guarantees:
 *  - **Offline-only switch**: while enabled, any remote selection fails with
 *    [TranslationException.NetworkBlocked] before a single byte leaves.
 *  - **No silent fallback**: a local failure propagates; the service never
 *    retries with a remote engine.
 *  - Glossary terms are protected/restored around the engine call.
 *  - Every engine invocation is written to the local connection log (sizes
 *    and timing only — never the text).
 */
class TranslationService(
    private val policy: EnginePolicy,
    private val models: InstalledModels,
    private val engines: Map<EngineKind, TranslationEngine>,
    private val glossaries: GlossaryRepository? = null,
    private val connectionLog: ConnectionLog? = null,
) {
    private val router = TranslationRouter(policy, models)

    @Volatile
    var offlineOnly: Boolean = true

    fun cancel() {
        for (engine in engines.values) engine.cancel()
    }

    @Throws(TranslationException::class)
    suspend fun translate(request: TranslationRequest): TranslationResult {
        if (request.isEmpty) throw TranslationException.InvalidInput("empty text")
        if (offlineOnly && request.engine == EngineChoice.REMOTE) {
            throw TranslationException.NetworkBlocked()
        }

        // Glossary protection (spec §5): terms become opaque tokens so the
        // engine cannot alter specialist terminology.
        val glossary = request.glossaryId?.let { glossaries?.get(it) }
        val protected = GlossaryApplier.protect(request.text, glossary)
        val prepared = if (protected.text == request.text) {
            request
        } else {
            request.copy(text = protected.text)
        }

        val decision = router.select(prepared)

        if (decision.engineKind == EngineKind.REMOTE && offlineOnly) {
            throw TranslationException.NetworkBlocked()
        }
        if (decision.engineKind == EngineKind.REMOTE && decision.warnings.contains(WarningCode.REMOTE_PROVIDER_USED).not()) {
            // Remote always carries an explicit user grant through the router;
            // keep the warning visible in the UI.
        }

        val engine = engines[decision.engineKind]
            ?: throw TranslationException.EngineUnavailable(decision.engineKind, "engine not registered")
        if (!engine.isAvailable()) {
            throw TranslationException.EngineUnavailable(decision.engineKind, "no model installed")
        }

        val warnings = ArrayList(decision.warnings)
        if (prepared.style != TranslationStyle.STANDARD && prepared.style !in engine.supportedStyles()) {
            warnings.add(WarningCode.STYLE_NOT_SUPPORTED_BY_ENGINE)
        }

        val started = System.currentTimeMillis()
        val raw = try {
            engine.translate(prepared)
        } catch (t: Throwable) {
            record(decision.engineKind, started, prepared.text, "", "error")
            throw t // never retry remotely (spec §4)
        }

        val restored = GlossaryApplier.restore(raw.text, protected.tokens)
        val result = raw.copy(
            text = restored,
            warnings = (raw.warnings + warnings).distinct(),
        )
        record(decision.engineKind, started, prepared.text, result.text, "ok")
        if (glossary != null && protected.tokens.isNotEmpty()) {
            // Surface that the glossary was applied for the UI.
            return result.copy(warnings = (result.warnings + WarningCode.GLOSSARY_APPLIED).distinct())
        }
        return result
    }

    private fun record(kind: EngineKind, startedMs: Long, input: String, output: String, outcome: String) {
        val log = connectionLog ?: return
        log.record(
            ConnectionEvent(
                timestampMs = System.currentTimeMillis(),
                engine = kind.name,
                bytesIn = input.toByteArray(Charsets.UTF_8).size.toLong(),
                bytesOut = output.toByteArray(Charsets.UTF_8).size.toLong(),
                durationMs = System.currentTimeMillis() - startedMs,
                outcome = outcome,
            ),
        )
    }
}
