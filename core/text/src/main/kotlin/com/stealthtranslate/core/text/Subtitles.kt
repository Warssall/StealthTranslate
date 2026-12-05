package com.stealthtranslate.core.text

/**
 * Subtitle codecs: SRT and WebVTT.
 *
 * Parsing preserves cue indices, timestamps, positioning tags (`{\an8}`) and
 * note/comment blocks so a translated subtitle file remains valid (spec §6).
 */
object Subtitles {

    data class Cue(
        val index: Int,
        val start: String,
        val end: String,
        val settings: String = "",
        val text: String,
        val rawIndexLine: String? = null,
    )

    data class SubtitleDocument(
        val format: Format,
        val cues: List<Cue>,
        val header: String = "",
        val trailing: String = "",
    )

    enum class Format { SRT, VTT }

    private val SRT_TIME = Regex("""\d{2}:\d{2}:\d{2},\d{3}""")
    private val VTT_TIME = Regex("""\d{2}:\d{2}(?::\d{2})?\.\d{3}""")
    private val VTT_ARROW = Regex("""-->""")

    fun isSrt(content: String): Boolean =
        content.trimStart().startsWith("WEB ").not() && SRT_TIME.containsMatchIn(content)

    fun isVtt(content: String): Boolean =
        content.trimStart().startsWith("WEBVTT")

    fun parse(content: String): SubtitleDocument {
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n')
        return if (isVtt(normalized)) parseVtt(normalized) else parseSrt(normalized)
    }

    private fun parseSrt(content: String): SubtitleDocument {
        val blocks = content.split(Regex("\n{2,}"))
        val cues = ArrayList<Cue>()
        var header = ""
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeLineIndex = lines.indexOfFirst { SRT_TIME.containsMatchIn(it) && it.contains("-->") }
            if (timeLineIndex == -1) {
                if (cues.isEmpty()) header = (header + "\n" + block).trimStart('\n')
                continue
            }
            val index = lines.getOrNull(timeLineIndex - 1)?.toIntOrNull() ?: cues.size + 1
            val times = parseTimeLine(lines[timeLineIndex], Format.SRT)
            val text = lines.drop(timeLineIndex + 1).joinToString("\n")
            cues.add(Cue(index, times.first, times.second, text = text))
        }
        return SubtitleDocument(Format.SRT, cues, header)
    }

    private fun parseVtt(content: String): SubtitleDocument {
        val blocks = content.split(Regex("\n{2,}"))
        val cues = ArrayList<Cue>()
        var header = ""
        var first = true
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (first) {
                first = false
                if (lines.first().startsWith("WEBVTT")) {
                    header = block.trim()
                    if (lines.size == 1) continue
                }
            }
            val timeLineIndex = lines.indexOfFirst { VTT_ARROW.containsMatchIn(it) }
            if (timeLineIndex == -1) {
                if (cues.isEmpty() && !block.startsWith("WEBVTT")) header = (header + "\n" + block).trimStart('\n')
                continue
            }
            val indexLine = lines.getOrNull(timeLineIndex - 1)
            val index = indexLine?.toIntOrNull() ?: cues.size + 1
            val times = parseTimeLine(lines[timeLineIndex], Format.VTT)
            val text = lines.drop(timeLineIndex + 1).joinToString("\n")
            cues.add(
                Cue(
                    index = index,
                    start = times.first,
                    end = times.second,
                    settings = times.third,
                    text = text,
                    rawIndexLine = indexLine?.takeIf { it.toIntOrNull() == null },
                ),
            )
        }
        return SubtitleDocument(Format.VTT, cues, header)
    }

    private fun parseTimeLine(line: String, format: Format): Triple<String, String, String> {
        val parts = line.split("-->")
        val start = parts[0].trim()
        val rest = parts.getOrElse(1) { "" }.trim()
        val restParts = rest.split(Regex("\\s+"))
        val end = restParts.firstOrNull() ?: ""
        val settings = restParts.drop(1).joinToString(" ")
        return Triple(start, end, settings)
    }

    /** Writes a document back, using the original format. */
    fun write(document: SubtitleDocument): String = when (document.format) {
        Format.SRT -> writeSrt(document)
        Format.VTT -> writeVtt(document)
    }

    private fun writeSrt(document: SubtitleDocument): String = buildString {
        if (document.header.isNotBlank()) {
            append(document.header.trim('\n')).append("\n\n")
        }
        for ((i, cue) in document.cues.withIndex()) {
            append(cue.index).append('\n')
            append(cue.start).append(" --> ").append(cue.end).append('\n')
            append(cue.text)
            if (i != document.cues.lastIndex) append("\n\n")
        }
        if (document.cues.isNotEmpty()) append('\n')
    }

    private fun writeVtt(document: SubtitleDocument): String = buildString {
        if (document.header.isNotBlank()) {
            append(document.header.trim('\n')).append("\n\n")
        } else {
            append("WEBVTT\n\n")
        }
        for ((i, cue) in document.cues.withIndex()) {
            val indexLine = cue.rawIndexLine ?: cue.index.toString()
            append(indexLine).append('\n')
            append(cue.start).append(" --> ").append(cue.end)
            if (cue.settings.isNotBlank()) append(' ').append(cue.settings)
            append('\n')
            append(cue.text)
            if (i != document.cues.lastIndex) append("\n\n")
        }
        if (document.cues.isNotEmpty()) append('\n')
    }

    /** Replaces cue text while keeping timing (used by the document pipeline). */
    fun withTranslatedText(document: SubtitleDocument, translations: List<String>): SubtitleDocument {
        require(translations.size == document.cues.size) {
            "translations=${translations.size} cues=${document.cues.size}"
        }
        return document.copy(cues = document.cues.mapIndexed { i, cue -> cue.copy(text = translations[i]) })
    }

    /** Total character count of cue texts (progress reporting). */
    fun totalChars(document: SubtitleDocument): Int = document.cues.sumOf { it.text.length }
}
