package com.stealthtranslate.core.text

/**
 * Structure-preserving segmentation: paragraphs and sentences.
 *
 * Translations operate segment-by-segment so blank-line structure, bullet lists
 * and subtitle timing are kept intact (spec §5 "conservación de párrafos").
 */
object Segmenter {

    data class Paragraph(val text: String, val index: Int)

    data class Sentence(val text: String)

    private val ABBREVIATIONS = setOf(
        "sr.", "sra.", "srta.", "dr.", "dra.", "prof.", "profa.", "ee.uu.", "p.ej.",
        "mr.", "mrs.", "ms.", "dr.", "mr.", "st.", "stm.", "etc.", "vs.", "v.gr.",
        "ee. uu.", "núm.", "n.º", "art.", "cap.", "apdo.", "tel.", "ej.", "cf.",
        "a.c.", "d.c.", "a.m.", "p.m.", "u.s.a.", "eeuu", "ing.", "lic.",
    )

    fun paragraphs(text: String): List<Paragraph> =
        text.split(Regex("\\n{2,}"))
            .mapIndexed { index, body -> Paragraph(body, index) }
            .filter { it.text.isNotBlank() || it.text.contains('\n') }

    fun sentences(paragraph: String): List<Sentence> {
        val flat = paragraph.replace('\n', ' ').trim()
        if (flat.isEmpty()) return emptyList()
        val result = ArrayList<Sentence>()
        val current = StringBuilder()
        var i = 0
        while (i < flat.length) {
            val c = flat[i]
            current.append(c)
            val isEnd = c == '.' || c == '!' || c == '?' || c == '…' || c == '。' || c == '！' || c == '？'
            if (isEnd) {
                // Look ahead: consume closing quotes/brackets.
                var j = i + 1
                while (j < flat.length && flat[j] in "\"'”’»)]") {
                    current.append(flat[j])
                    j++
                }
                val candidate = current.toString()
                val before = candidate.trim()
                val lastWord = before.split(Regex("\\s+")).lastOrNull()?.lowercase() ?: ""
                val endsAbbrev = lastWord in ABBREVIATIONS ||
                    (lastWord.length == 2 && lastWord[0].isLetter() && lastWord[1] == '.') ||
                    (lastWord.length == 3 && lastWord[0].isLetter() && lastWord[1] == '.' && lastWord[2].isLetter())
                val isLast = j >= flat.length
                if (!endsAbbrev || isLast || c == '!' || c == '…' || c == '。' || c == '！' || c == '？') {
                    result.add(Sentence(candidate.trim()))
                    current.clear()
                }
                i = j
                continue
            }
            i++
        }
        if (current.isNotBlank()) result.add(Sentence(current.toString().trim()))
        return result.filter { it.text.isNotEmpty() }
    }

    /** Re-joins sentences with the original single-space style. */
    fun joinSentences(sentences: List<Sentence>): String =
        sentences.joinToString(" ") { it.text }

    /** Word and character counters (spec §5). */
    data class TextStats(val characters: Int, val words: Int, val paragraphs: Int, val lines: Int)

    fun stats(text: String): TextStats = TextStats(
        characters = text.length,
        words = text.split(Regex("\\s+")).count { it.isNotBlank() },
        paragraphs = text.split(Regex("\\n{2,}")).count { it.isNotBlank() },
        lines = text.count { it == '\n' } + 1,
    )
}
