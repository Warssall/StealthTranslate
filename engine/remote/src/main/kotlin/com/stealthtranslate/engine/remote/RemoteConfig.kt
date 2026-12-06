package com.stealthtranslate.engine.remote

/** Wire format used by a provider's HTTP API. */
enum class ProviderFamily { OPENAI_CHAT, ANTHROPIC, GEMINI, OLLAMA, LIBRETRANSLATE }

/**
 * Supported remote providers (spec §7). None is enabled by default; the user
 * must provide their own key (or URL, for self-hosted/local servers).
 *
 * Default endpoints are only a convenience — every provider accepts a custom
 * base URL (LibreTranslate self-hosted, Ollama on LAN, LM Studio, …).
 */
enum class RemoteProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val family: ProviderFamily,
    val requiresApiKey: Boolean,
) {
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", ProviderFamily.OPENAI_CHAT, true),
    ANTHROPIC("anthropic", "Anthropic", "https://api.anthropic.com", "claude-3-5-haiku-latest", ProviderFamily.ANTHROPIC, true),
    GEMINI("gemini", "Google Gemini", "https://generativelanguage.googleapis.com", "gemini-2.0-flash", ProviderFamily.GEMINI, true),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", ProviderFamily.OPENAI_CHAT, true),
    MISTRAL("mistral", "Mistral AI", "https://api.mistral.ai/v1", "mistral-small-latest", ProviderFamily.OPENAI_CHAT, true),
    GROQ("groq", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", ProviderFamily.OPENAI_CHAT, true),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "meta-llama/llama-3.3-70b-instruct:free", ProviderFamily.OPENAI_CHAT, true),
    OLLAMA("ollama", "Ollama", "http://127.0.0.1:11434", "llama3.2", ProviderFamily.OLLAMA, false),
    LMSTUDIO("lmstudio", "LM Studio", "http://127.0.0.1:1234/v1", "local-model", ProviderFamily.OPENAI_CHAT, false),
    LIBRETRANSLATE("libretranslate", "LibreTranslate (self-hosted)", "http://127.0.0.1:5000", "", ProviderFamily.LIBRETRANSLATE, false);

    companion object {
        fun fromId(id: String): RemoteProvider? = entries.firstOrNull { it.id == id }
    }
}

/**
 * User configuration for one provider. The API key is held in memory only
 * here; persistence is the responsibility of the encrypted store
 * (`core:security`) at the application layer.
 */
data class RemoteProviderConfig(
    val provider: RemoteProvider,
    val baseUrl: String = provider.defaultBaseUrl,
    val model: String = provider.defaultModel,
    val apiKey: String? = null,
    /** Master switch per provider — always false until the user opts in. */
    val enabled: Boolean = false,
) {
    val hasKey: Boolean get() = !apiKey.isNullOrBlank()

    fun validate(): String? = when {
        !enabled -> "provider disabled"
        provider.requiresApiKey && !hasKey -> "missing API key"
        baseUrl.isBlank() -> "missing base URL"
        else -> null
    }
}
