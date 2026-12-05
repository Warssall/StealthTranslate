package com.stealthtranslate.core.model

/**
 * Static registry of languages the application can present to the user.
 *
 * Availability of a language for a *particular* engine (NMT pack, LLM, ASR, OCR)
 * is resolved at runtime from the installed model catalog; this registry only
 * defines what the UI may offer. Order matters: the first entries are the
 * priority languages of the product specification.
 */
object Languages {

    val SPANISH = lang("es", "Spanish", "Español", "Español")
    val ENGLISH = lang("en", "English", "Inglés", "English")

    val ALL: List<Language> = buildList {
        // ——— Priority languages (product specification §10) ———
        add(lang("es", "Spanish", "Español", "Español"))
        add(lang("en", "English", "Inglés", "English"))
        add(lang("fr", "French", "Francés", "Français"))
        add(lang("de", "German", "Alemán", "Deutsch"))
        add(lang("it", "Italian", "Italiano", "Italiano"))
        add(lang("pt", "Portuguese", "Português", "Português"))
        add(lang("ca", "Catalan", "Catalán", "Català"))
        add(lang("gl", "Galician", "Gallego", "Galego"))
        add(lang("eu", "Basque", "Euskera", "Euskara"))
        add(lang("nl", "Dutch", "Neerlandés", "Nederlands"))
        add(lang("pl", "Polish", "Polaco", "Polski"))
        add(lang("ro", "Romanian", "Rumano", "Română"))
        add(lang("ru", "Russian", "Ruso", "Русский"))
        add(lang("uk", "Ukrainian", "Ucraniano", "Українська"))
        add(lang("ar", "Arabic", "Árabe", "العربية", isRtl = true))
        add(lang("he", "Hebrew", "Hebreo", "עברית", isRtl = true))
        add(lang("zh", "Chinese (Simplified)", "Chino simplificado", "简体中文"))
        add(lang("zh-TW", "Chinese (Traditional)", "Chino tradicional", "繁體中文"))
        add(lang("ja", "Japanese", "Japonés", "日本語"))
        add(lang("ko", "Korean", "Coreano", "한국어"))
        add(lang("hi", "Hindi", "Hindi", "हिन्दी"))
        add(lang("tr", "Turkish", "Turco", "Türkçe"))
        add(lang("el", "Greek", "Griego", "Ελληνικά"))
        add(lang("sv", "Swedish", "Sueco", "Svenska"))
        add(lang("no", "Norwegian", "Noruego", "Norsk"))
        add(lang("fi", "Finnish", "Finlandés", "Suomi"))
        add(lang("da", "Danish", "Danés", "Dansk"))
        add(lang("cs", "Czech", "Checo", "Čeština"))
        add(lang("hu", "Hungarian", "Húngaro", "Magyar"))
        add(lang("la", "Latin", "Latín", "Latina"))

        // ——— Extended coverage ———
        add(lang("bg", "Bulgarian", "Búlgaro", "Български"))
        add(lang("bn", "Bengali", "Bengalí", "বাংলা"))
        add(lang("bs", "Bosnian", "Bosnio", "Bosanski"))
        add(lang("ca-ES-valencia", "Valencian", "Valenciano", "Valencià"))
        add(lang("et", "Estonian", "Estonio", "Eesti"))
        add(lang("fa", "Persian", "Persa", "فارسی", isRtl = true))
        add(lang("fil", "Filipino", "Filipino", "Filipino"))
        add(lang("ga", "Irish", "Irlandés", "Gaeilge"))
        add(lang("hr", "Croatian", "Croata", "Hrvatski"))
        add(lang("id", "Indonesian", "Indonesio", "Bahasa Indonesia"))
        add(lang("is", "Icelandic", "Islandés", "Íslenska"))
        add(lang("km", "Khmer", "Jemer", "ខ្មែរ"))
        add(lang("lt", "Lithuanian", "Lituano", "Lietuvių"))
        add(lang("lv", "Latvian", "Letón", "Latviešu"))
        add(lang("mk", "Macedonian", "Macedonio", "Македонски"))
        add(lang("ml", "Malayalam", "Malayalam", "മലയാളം"))
        add(lang("mn", "Mongolian", "Mongol", "Монгол"))
        add(lang("ms", "Malay", "Malayo", "Bahasa Melayu"))
        add(lang("my", "Burmese", "Birmano", "မြန်မာဘာသာ"))
        add(lang("ne", "Nepali", "Nepalí", "नेपाली"))
        add(lang("nl-BE", "Flemish", "Flamenco", "Vlaams"))
        add(lang("nn", "Nynorsk", "Nynorsk", "Nynorsk"))
        add(lang("pa", "Punjabi", "Panyabí", "ਪੰਜਾਬੀ"))
        add(lang("pt-BR", "Portuguese (Brazil)", "Portugués de Brasil", "Português do Brasil"))
        add(lang("pt-PT", "Portuguese (Portugal)", "Portugués de Portugal", "Português de Portugal"))
        add(lang("sk", "Slovak", "Eslovaco", "Slovenčina"))
        add(lang("sl", "Slovenian", "Esloveno", "Slovenščina"))
        add(lang("sq", "Albanian", "Albanés", "Shqip"))
        add(lang("sr", "Serbian", "Serbio", "Српски"))
        add(lang("sw", "Swahili", "Suajili", "Kiswahili"))
        add(lang("ta", "Tamil", "Tamil", "தமிழ்"))
        add(lang("te", "Telugu", "Telugu", "తెలుగు"))
        add(lang("th", "Thai", "Tailandés", "ไทย"))
        add(lang("ur", "Urdu", "Urdu", "اردو", isRtl = true))
        add(lang("vi", "Vietnamese", "Vietnamita", "Tiếng Việt"))
        add(lang("cy", "Welsh", "Galés", "Cymraeg"))
        add(lang("af", "Afrikaans", "Afrikáans", "Afrikaans"))
        add(lang("az", "Azerbaijani", "Azerí", "Azərbaycan"))
        add(lang("hy", "Armenian", "Armenio", "Հայերեն"))
        add(lang("ka", "Georgian", "Georgiano", "ქართული"))
        add(lang("kk", "Kazakh", "Kazajo", "Қазақ тілі"))
        add(lang("uz", "Uzbek", "Uzbeko", "Oʻzbekcha"))
    }

    private fun lang(
        code: String,
        en: String,
        es: String,
        native: String,
        isRtl: Boolean = false,
    ) = Language(code, en, es, native, isRtl)

    private val byCode: Map<String, Language> = buildMap {
        for (language in ALL) {
            put(language.code.lowercase(), language)
            putIfAbsent(language.baseCode.lowercase(), language)
        }
    }

    fun find(code: String): Language? {
        val normalized = code.trim().replace('_', '-').lowercase()
        if (normalized.isEmpty()) return null
        byCode[normalized]?.let { return it }
        // Region fallback: "zh-CN" -> "zh", "pt-BR" -> "pt".
        val base = normalized.substringBefore('-')
        return byCode[base]
    }

    fun require(code: String): Language =
        find(code) ?: error("Unknown language code: $code")

    /** Languages sorted by localized display name. */
    fun sortedByDisplayName(spanish: Boolean): List<Language> =
        ALL.sortedBy { if (spanish) it.spanishName else it.englishName }
}
