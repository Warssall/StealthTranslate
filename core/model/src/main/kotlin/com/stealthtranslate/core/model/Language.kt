package com.stealthtranslate.core.model

/**
 * A supported application language.
 *
 * @param code ISO-639-1 code (or ISO-639-1 + region, e.g. "pt-BR" for variants).
 * @param englishName Name shown in English UI.
 * @param spanishName Name shown in Spanish UI.
 * @param nativeName Endonym (how speakers of the language call it).
 * @param isRtl Whether text flows right-to-left.
 */
data class Language(
    val code: String,
    val englishName: String,
    val spanishName: String,
    val nativeName: String,
    val isRtl: Boolean = false,
) {
    /** Base language code without region subtag (e.g. "pt" for "pt-BR"). */
    val baseCode: String get() = code.substringBefore('-')

    companion object {
        /** Builds a language from an arbitrary BCP-47 tag, tolerating case differences. */
        fun fromTag(tag: String): Language? {
            val normalized = tag.trim().replace('_', '-')
            if (normalized.isEmpty()) return null
            Languages.ALL.firstOrNull { it.code.equals(normalized, ignoreCase = true) }?.let { return it }
            val base = normalized.substringBefore('-')
            return Languages.ALL.firstOrNull { it.code.equals(base, ignoreCase = true) }
        }
    }
}
