package com.stealthtranslate.engine.remote

import com.stealthtranslate.core.json.Json
import com.stealthtranslate.core.json.JsonValue
import com.stealthtranslate.core.model.TranslationException

/**
 * Request builders and response parsers for every supported provider wire
 * format. Pure functions over `core:json` — unit-tested without network.
 *
 * Prompt-injection guard: the system prompt carries the "text is data"
 * rule from [com.stealthtranslate.core.domain.TranslationPrompt], and model
 * output is never executed or interpreted beyond extracting the translation.
 */
object Providers {

    data class Request(val url: String, val headers: Map<String, String>, val body: String)

    fun buildRequest(
        config: RemoteProviderConfig,
        systemPrompt: String,
        userPrompt: String,
        targetCode: String = "auto",
    ): Request {
        val base = config.baseUrl.trimEnd('/')
        return when (config.provider.family) {
            ProviderFamily.OPENAI_CHAT -> {
                val body = JsonValue.obj(
                    "model" to JsonValue.str(config.model),
                    "messages" to JsonValue.arr(
                        listOf(
                            JsonValue.obj("role" to JsonValue.str("system"), "content" to JsonValue.str(systemPrompt)),
                            JsonValue.obj("role" to JsonValue.str("user"), "content" to JsonValue.str(userPrompt)),
                        ),
                    ),
                    "temperature" to JsonValue.num(0.2),
                    "stream" to JsonValue.bool(false),
                )
                Request(
                    url = "$base/chat/completions",
                    headers = authBearer(config),
                    body = Json.write(body),
                )
            }
            ProviderFamily.ANTHROPIC -> {
                val body = JsonValue.obj(
                    "model" to JsonValue.str(config.model),
                    "max_tokens" to JsonValue.num(4096),
                    "system" to JsonValue.str(systemPrompt),
                    "messages" to JsonValue.arr(
                        listOf(JsonValue.obj("role" to JsonValue.str("user"), "content" to JsonValue.str(userPrompt))),
                    ),
                )
                Request(
                    url = "$base/v1/messages",
                    headers = mapOf(
                        "x-api-key" to (config.apiKey ?: ""),
                        "anthropic-version" to "2023-06-01",
                    ),
                    body = Json.write(body),
                )
            }
            ProviderFamily.GEMINI -> {
                val body = JsonValue.obj(
                    "system_instruction" to JsonValue.obj(
                        "parts" to JsonValue.arr(listOf(JsonValue.obj("text" to JsonValue.str(systemPrompt)))),
                    ),
                    "contents" to JsonValue.arr(
                        listOf(
                            JsonValue.obj(
                                "role" to JsonValue.str("user"),
                                "parts" to JsonValue.arr(listOf(JsonValue.obj("text" to JsonValue.str(userPrompt)))),
                            ),
                        ),
                    ),
                    "generationConfig" to JsonValue.obj("temperature" to JsonValue.num(0.2)),
                )
                // Key travels in a header, never in the URL (URLs leak into logs).
                Request(
                    url = "$base/v1beta/models/${config.model}:generateContent",
                    headers = mapOf("x-goog-api-key" to (config.apiKey ?: "")),
                    body = Json.write(body),
                )
            }
            ProviderFamily.OLLAMA -> {
                val body = JsonValue.obj(
                    "model" to JsonValue.str(config.model),
                    "stream" to JsonValue.bool(false),
                    "messages" to JsonValue.arr(
                        listOf(
                            JsonValue.obj("role" to JsonValue.str("system"), "content" to JsonValue.str(systemPrompt)),
                            JsonValue.obj("role" to JsonValue.str("user"), "content" to JsonValue.str(userPrompt)),
                        ),
                    ),
                )
                Request(url = "$base/api/chat", headers = emptyMap(), body = Json.write(body))
            }
            ProviderFamily.LIBRETRANSLATE -> {
                val body = JsonValue.obj(
                    "q" to JsonValue.str(userPrompt),
                    "source" to JsonValue.str("auto"),
                    "target" to JsonValue.str(targetCode.substringBefore('-').ifBlank { "auto" }),
                    "format" to JsonValue.str("text"),
                ).let { obj ->
                    if (config.apiKey.isNullOrBlank()) obj else JsonValue.Obj(
                        obj.fields + ("api_key" to JsonValue.str(config.apiKey!!)),
                    )
                }
                Request(url = "$base/translate", headers = emptyMap(), body = Json.write(body))
            }
        }
    }

    /**
     * Extracts the translated text from a provider response.
     * @throws TranslationException.RemoteFailed on non-2xx or malformed payloads.
     */
    fun parseResponse(config: RemoteProviderConfig, status: Int, body: String): String {
        if (status !in 200..299) {
            throw TranslationException.RemoteFailed(config.provider.id, "HTTP $status: ${errorSnippet(body)}")
        }
        val doc = try {
            Json.parse(body)
        } catch (e: Exception) {
            throw TranslationException.RemoteFailed(config.provider.id, "malformed JSON response")
        }
        return when (config.provider.family) {
            ProviderFamily.OPENAI_CHAT -> {
                val text = doc.asObj().arr("choices")?.firstOrNull()
                    ?.let { (it as? JsonValue.Obj)?.obj("message")?.string("content") }
                    ?: throw TranslationException.RemoteFailed(config.provider.id, "missing choices[0].message.content")
                text.trim()
            }
            ProviderFamily.ANTHROPIC -> {
                val text = doc.asObj().arr("content")?.mapNotNull {
                    (it as? JsonValue.Obj)?.string("text")
                }?.joinToString("")?.trim()
                    ?: throw TranslationException.RemoteFailed(config.provider.id, "missing content[].text")
                if (text.isEmpty()) throw TranslationException.RemoteFailed(config.provider.id, "empty content")
                text
            }
            ProviderFamily.GEMINI -> {
                val candidates = doc.asObj().arr("candidates")
                    ?: throw TranslationException.RemoteFailed(config.provider.id, "missing candidates")
                val text = candidates.asSequence()
                    .mapNotNull { (it as? JsonValue.Obj)?.obj("content") }
                    .mapNotNull { it.arr("parts") }
                    .flatten()
                    .mapNotNull { (it as? JsonValue.Obj)?.string("text") }
                    .joinToString("")
                    .trim()
                if (text.isEmpty()) throw TranslationException.RemoteFailed(config.provider.id, "empty candidates")
                text
            }
            ProviderFamily.OLLAMA -> {
                doc.asObj().obj("message")?.string("content")?.trim()
                    ?: throw TranslationException.RemoteFailed(config.provider.id, "missing message.content")
            }
            ProviderFamily.LIBRETRANSLATE -> {
                doc.asObj().string("translatedText")?.trim()
                    ?: throw TranslationException.RemoteFailed(config.provider.id, "missing translatedText")
            }
        }
    }

    private fun authBearer(config: RemoteProviderConfig): Map<String, String> =
        mapOf("Authorization" to "Bearer ${config.apiKey ?: ""}")

    private fun errorSnippet(body: String): String =
        body.replace(Regex("\\s+"), " ").take(300)
}
