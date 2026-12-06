package com.stealthtranslate.core.model

/** Which engine family serves a translation. */
enum class EngineKind {
    /** On-device neural machine translation (Bergamot/Marian). */
    LOCAL_NMT,

    /** On-device generative LLM (llama.cpp + GGUF). */
    LOCAL_LLM,

    /** External provider reached directly over the network (user-configured). */
    REMOTE,
}

/** User-facing engine selection. [AUTO] only ever picks local engines unless online use is explicitly authorized. */
enum class EngineChoice {
    AUTO,
    LOCAL_NMT,
    LOCAL_LLM,
    REMOTE;

    fun toKindOrNull(): EngineKind? = when (this) {
        AUTO -> null
        LOCAL_NMT -> EngineKind.LOCAL_NMT
        LOCAL_LLM -> EngineKind.LOCAL_LLM
        REMOTE -> EngineKind.REMOTE
    }
}

/** Translation register/style (spec §5). */
enum class TranslationStyle(val id: String, val labelEs: String, val labelEn: String) {
    STANDARD("standard", "Estándar", "Standard"),
    LITERAL("literal", "Literal", "Literal"),
    NATURAL("natural", "Natural", "Natural"),
    FORMAL("formal", "Formal", "Formal"),
    INFORMAL("informal", "Informal", "Informal"),
    PROFESSIONAL("professional", "Profesional", "Professional"),
    ACADEMIC("academic", "Académico", "Academic"),
    SCIENTIFIC("scientific", "Científico", "Scientific"),
    LEGAL("legal", "Jurídico y administrativo", "Legal & administrative"),
    TECHNICAL("technical", "Técnico", "Technical"),
    LITERARY("literary", "Literario", "Literary"),
    COMMERCIAL("commercial", "Comercial", "Commercial"),
    CONVERSATIONAL("conversational", "Conversacional", "Conversational"),
    ES_ES("es-ES", "Español de España", "Spanish (Spain)"),
    ES_MX("es-MX", "Español latinoamericano", "Latin American Spanish"),
    EN_GB("en-GB", "Inglés británico", "English (UK)"),
    EN_US("en-US", "Inglés estadounidense", "English (US)"),
    CUSTOM("custom", "Estilo personalizado", "Custom style");

    companion object {
        fun fromId(id: String): TranslationStyle =
            entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

/** How the router is allowed to select an engine (spec §4, Modo 4). */
data class EnginePolicy(
    /** When false the router never selects [EngineKind.REMOTE]. */
    val allowRemote: Boolean = false,
    /** When false the router never selects [EngineKind.LOCAL_LLM]. */
    val allowLocalLlm: Boolean = true,
    /** Maximum input length (characters) the router should send to the NMT engine. */
    val nmtMaxChars: Int = 6_000,
    /** Prefer the NMT engine for texts shorter than this many characters. */
    val preferNmtBelowChars: Int = 1_200,
)

/** A translation request; immutable value object, safe to hand to any engine. */
data class TranslationRequest(
    val text: String,
    val source: Language? = null,
    val target: Language,
    val engine: EngineChoice = EngineChoice.AUTO,
    val style: TranslationStyle = TranslationStyle.STANDARD,
    val customInstructions: String = "",
    val glossaryId: String? = null,
) {
    val trimmedText: String get() = text.trim()
    val isEmpty: Boolean get() = trimmedText.isEmpty()
}

/** Non-fatal notice attached to a result so the UI can explain what happened. */
enum class WarningCode {
    PIVOTED_THROUGH_ENGLISH,
    STYLE_NOT_SUPPORTED_BY_ENGINE,
    GLOSSARY_APPLIED,
    TRUNCATED_FOR_ENGINE_LIMIT,
    REMOTE_PROVIDER_USED,
    DETECTION_LOW_CONFIDENCE,
}

/** The outcome of a translation attempt. */
data class TranslationResult(
    val text: String,
    val detectedSource: Language? = null,
    val engineUsed: EngineKind? = null,
    val providerId: String? = null,
    val pivotedThrough: Language? = null,
    val alternatives: List<String> = emptyList(),
    val warnings: List<WarningCode> = emptyList(),
    val durationMs: Long = 0,
    val characterCount: Int = text.length,
    val wordCount: Int = countWords(text),
) {
    companion object {
        fun countWords(text: String): Int =
            text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
    }
}

/** Failure taxonomy shared by every engine so the UI can present actionable errors. */
sealed class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class EngineUnavailable(val kind: EngineKind, detail: String) :
        TranslationException("$kind unavailable: $detail")

    class ModelMissing(val modelId: String) :
        TranslationException("Required model is not installed: $modelId")

    class InvalidInput(detail: String) : TranslationException(detail)

    class Cancelled : TranslationException("Translation cancelled")

    class NetworkBlocked : TranslationException(
        "External connections are disabled by the privacy settings",
    )

    class RemoteFailed(val providerId: String, detail: String) :
        TranslationException("Provider $providerId failed: $detail")

    class RemoteDenied(detail: String) : TranslationException(detail)
}
