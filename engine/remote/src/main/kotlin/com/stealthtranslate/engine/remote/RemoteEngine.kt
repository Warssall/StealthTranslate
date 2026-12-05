package com.stealthtranslate.engine.remote

import com.stealthtranslate.core.domain.TranslationChunker
import com.stealthtranslate.core.domain.TranslationEngine
import com.stealthtranslate.core.domain.TranslationPrompt
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.model.WarningCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Remote AI provider engine (Modo 3). Disabled unless the user explicitly
 * enables a provider with their own key/URL — the router never selects it
 * without that grant, and this engine adds [WarningCode.REMOTE_PROVIDER_USED]
 * to every result so the UI can surface it.
 *
 * Never logs prompts, completions or keys; errors carry only status codes
 * and short provider messages.
 */
class RemoteEngine(
    private val config: RemoteProviderConfig,
    private val transport: HttpTransport = HttpTransport(),
) : TranslationEngine {

    override val kind: EngineKind = EngineKind.REMOTE
    override val displayName: String = config.provider.displayName

    override fun isAvailable(): Boolean = config.validate() == null

    override fun supportedStyles(): Set<TranslationStyle> = TranslationStyle.entries.toSet()

    override fun supports(source: Language, target: Language): Boolean =
        source.baseCode != target.baseCode

    override suspend fun translate(request: TranslationRequest): TranslationResult =
        withContext(Dispatchers.IO) {
            val problem = config.validate()
            if (problem != null) {
                throw TranslationException.RemoteDenied(
                    "${config.provider.displayName}: $problem",
                )
            }
            transport.reset()

            val started = System.currentTimeMillis()
            val system = TranslationPrompt.systemPrompt(
                request.source, request.target, request.style, request.customInstructions,
            )
            val user = TranslationPrompt.userPrompt(request.text)

            val chunks = TranslationChunker.chunk(user, REMOTE_CHUNK_CHARS)
            val parts = ArrayList<String>(chunks.size)
            for (chunk in chunks) {
                val spec = Providers.buildRequest(config, system, chunk, request.target.baseCode)
                val response = transport.postJson(spec.url, spec.headers, spec.body)
                parts.add(Providers.parseResponse(config, response.status, response.body))
            }

            val joined = parts.joinToString(" ").trim()
            TranslationResult(
                text = TranslationPrompt.extractTranslation(joined),
                detectedSource = request.source,
                engineUsed = EngineKind.REMOTE,
                providerId = config.provider.id,
                pivotedThrough = null,
                warnings = listOf(WarningCode.REMOTE_PROVIDER_USED),
                durationMs = System.currentTimeMillis() - started,
            )
        }

    override fun cancel() {
        transport.cancel()
    }

    companion object {
        private const val REMOTE_CHUNK_CHARS = 6_000
    }
}
