package com.stealthtranslate.core.text

/**
 * Masks parts of a text that must survive translation untouched: URLs, e-mails,
 * numbers with units, dates, formats and printf/position placeholders.
 *
 * Masking uses Unicode private-use area markers (U+E000..) chosen because they
 * never occur in normal prose and are preserved by sentencepiece-based models.
 */
object PlaceholderProtector {

    private const val START = '\uE000'
    private const val END = '\uE001'

    data class Protected(val text: String, val tokens: Map<String, String>) {
        val isEmpty: Boolean get() = tokens.isEmpty()
    }

    private val PATTERNS: List<Regex> = listOf(
        // URLs
        Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE),
        Regex("""www\.[^\s<>"')\]]+""", RegexOption.IGNORE_CASE),
        // E-mails
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
        // printf / format placeholders: %s %d %.2f {0} {{name}} [1]
        Regex("""%\d*\$?[sdfgxX]|\{\{?\w+\}?\}|\[\d+]"""),
        // ISO dates and times
        Regex("""\b\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2})?(?:Z|[+-]\d{2}:?\d{2})?)?\b"""),
        Regex("""\b\d{1,2}[:.]\d{2}(?::\d{2})?\b"""),
        // Numbers with units / percent / currency / thousands separators
        Regex("""\b\d+(?:[.,]\d+)?(?:\s?(?:km|m|cm|mm|kg|g|mg|t|l|ml|h|min|s|ms|MHz|GHz|KB|MB|GB|TB|€|\$|£|%|°[CF]?))\b"""),
        Regex("""\b\d{1,3}(?:[.,]\d{3})+(?:[.,]\d+)?\b"""),
        Regex("""\b\d+(?:[.,]\d+)?\b"""),
        // HTML/XML tags
        Regex("""</?[A-Za-z][A-Za-z0-9-]*(?:\s[^<>]*)?/?>"""),
        // Markdown inline code
        Regex("""`[^`\n]+`"""),
        // ALL-CAPS acronyms of 2+ letters (kept verbatim)
        Regex("""\b[A-Z]{2,}\b"""),
    )

    fun protect(text: String): Protected {
        if (text.isEmpty()) return Protected(text, emptyMap())
        val tokens = LinkedHashMap<String, String>()
        var index = 0
        var output = text
        for (regex in PATTERNS) {
            output = regex.replace(output) { match ->
                val value = match.value
                // Do not mask pure digits shorter than 3 when they are part of prose counts? Keep all — safe.
                val key = "$START$index$END"
                index++
                tokens[key] = value
                key
            }
        }
        return Protected(output, tokens)
    }

    fun restore(text: String, tokens: Map<String, String>): String {
        if (tokens.isEmpty()) return text
        var output = text
        for ((key, value) in tokens) {
            output = output.replace(key, value)
        }
        // Tolerant: engine may insert spaces inside the marker pair.
        val tolerant = Regex("${Regex.escape(START.toString())}\\s*(\\d+)\\s*${Regex.escape(END.toString())}")
        output = tolerant.replace(output) { m ->
            tokens["$START${m.groupValues[1]}$END"] ?: m.value
        }
        return output
    }

    /** Count of masked spans (UI debug/tests). */
    fun maskedCount(protected: Protected): Int = protected.tokens.size
}
