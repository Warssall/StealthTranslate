package com.stealthtranslate.core.text

/**
 * Markdown segment extraction: returns the translatable text spans while
 * leaving syntax (headers, emphasis markers, links, code fences) untouched.
 *
 * The codec works on line/offset pairs so translation results can be spliced
 * back into the original document byte-for-byte outside the translated spans.
 */
object MarkdownCodec {

    data class Span(val start: Int, val end: Int, val text: String) {
        val isEmpty: Boolean get() = start >= end
    }

    private val CODE_FENCE = Regex("""^\s*(```|~~~)""")
    private val HEADING = Regex("""^\s{0,3}#{1,6}\s+""")
    private val BULLET = Regex("""^\s{0,3}(?:[-*+]|\d+\.)\s+""")
    private val BLOCKQUOTE = Regex("""^\s{0,3}>\s?""")
    private val LINK_INLINE = Regex("""!?\[([^\]]*)]\([^)]*\)""")
    private val IMAGE = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val INLINE_CODE = Regex("""`[^`\n]+`""")
    private val HTML_TAG = Regex("""</?[A-Za-z][^>\n]*>""")
    private val FRONT_MATTER = Regex("""^---\n.*?\n---\n""", RegexOption.DOT_MATCHES_ALL)

    fun extractSpans(markdown: String): List<Span> {
        val spans = ArrayList<Span>()
        var offset = 0
        var inFence = false
        var fenceMarker = ""
        val lines = markdown.split('\n')
        // Skip YAML front matter
        var textStart = 0
        val frontMatter = FRONT_MATTER.find(markdown)
        if (frontMatter != null) textStart = frontMatter.range.last + 1
        offset = textStart

        for ((lineIndex, rawLine) in lines.withIndex()) {
            val lineStart = offset
            offset += rawLine.length + 1
            if (lineStart < textStart) continue

            val fenceMatch = CODE_FENCE.find(rawLine)
            if (fenceMatch != null) {
                if (!inFence) {
                    inFence = true
                    fenceMarker = fenceMatch.groupValues[1]
                } else if (rawLine.trimStart().startsWith(fenceMarker)) {
                    inFence = false
                }
                continue
            }
            if (inFence) continue
            if (rawLine.isBlank()) continue

            var contentStart = 0
            var line = rawLine
            HEADING.find(line)?.let { contentStart = it.range.last + 1 }
            if (contentStart == 0) BULLET.find(line)?.let { contentStart = it.range.last + 1 }
            if (contentStart == 0) BLOCKQUOTE.find(line)?.let { contentStart = it.range.last + 1 }

            val content = line.substring(contentStart)
            // Tokenize inline constructs so every span maps to a CONTIGUOUS
            // run of plain text (offsets stay exact; syntax is never inside
            // a span). Emphasis delimiters are skipped, link labels and image
            // alt text are translated, code/HTML tags are not.
            var pos = 0
            for (match in INLINE_TOKEN.findAll(content)) {
                addPlainSpan(spans, content, pos, match.range.first, lineStart + contentStart)
                val token = match.value
                if (token.startsWith("[")) {
                    // [label](url) -> translate the label only
                    val close = token.indexOf(']')
                    if (close > 1) {
                        addPlainSpan(spans, token, 1, close, lineStart + contentStart + match.range.first)
                    }
                } else if (token.startsWith("![")) {
                    val close = token.indexOf(']')
                    if (close > 2) {
                        addPlainSpan(spans, token, 2, close, lineStart + contentStart + match.range.first)
                    }
                }
                pos = match.range.last + 1
            }
            addPlainSpan(spans, content, pos, content.length, lineStart + contentStart)
        }
        return spans
    }

    private val INLINE_TOKEN = Regex(
        """!\[[^\]]*\]\([^)]*\)|\[[^\]]*\]\([^)]*\)|`+[^`]+`+|<[^>]+>|[*_~]{1,3}""",
    )

    /** Adds [from, to) of [text] as a span when it contains letters, trimming edges. */
    private fun addPlainSpan(spans: MutableList<Span>, text: String, from: Int, to: Int, baseOffset: Int) {
        if (from >= to) return
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start >= end) return
        val chunk = text.substring(start, end)
        if (chunk.any { it.isLetter() }) {
            spans.add(Span(baseOffset + start, baseOffset + end, chunk))
        }
    }

    private fun firstIndexOf(content: String, cleaned: String): Int {
        if (cleaned.isEmpty()) return 0
        val firstChar = cleaned.first()
        val idx = content.indexOf(firstChar)
        return if (idx >= 0) idx else 0
    }

    private fun stripInline(content: String): String {
        var s = content
        s = IMAGE.replace(s, "")
        s = LINK_INLINE.replace(s) { it.groupValues[1] }
        s = INLINE_CODE.replace(s, "")
        s = HTML_TAG.replace(s, "")
        s = s.replace(Regex("""[*_~]{1,3}"""), "")
        s = s.replace(Regex("""\s+"""), " ")
        return s.trim()
    }

    /**
     * Replaces each span's text with the matching translation, preserving all
     * markdown syntax around it.
     */
    fun applyTranslations(markdown: String, spans: List<Span>, translations: List<String>): String {
        require(spans.size == translations.size) { "spans=${spans.size} translations=${translations.size}" }
        val sorted = spans.zip(translations).sortedByDescending { it.first.start }
        var result = markdown
        for ((span, translated) in sorted) {
            if (span.start <= result.length && span.end <= result.length) {
                result = result.substring(0, span.start) + translated + result.substring(span.end)
            }
        }
        return result
    }
}
