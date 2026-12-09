package com.stealthtranslate.documents

import com.stealthtranslate.core.text.XmlScanner

/**
 * HTML extraction/rebuild that preserves the markup byte-for-byte outside
 * the translated text nodes.
 *
 *  - Text nodes inside `<script>`, `<style>`, `<pre>` and `<code>` are never
 *    touched (formatting-sensitive or non-human content).
 *  - Entities are decoded before translation and re-escaped on write, so
 *    `&amp;` round-trips correctly.
 *  - Comments and tags are copied verbatim.
 */
object HtmlCodec {

    private val SKIP_TAGS = setOf("script", "style", "pre", "code")

    data class Node(val start: Int, val end: Int, val text: String)

    /** Translatable text nodes in document order. */
    fun extractNodes(html: String): List<Node> {
        val out = ArrayList<Node>()
        walk(html) { start, end, text, translatable ->
            if (translatable) out.add(Node(start, end, text))
        }
        return out
    }

    fun extract(html: String): List<String> =
        extractNodes(html).map { XmlScanner.decodeEntities(it.text).trim() }.filter { it.isNotEmpty() }

    /**
     * Replaces the translatable text nodes with [translations] in order.
     * @throws IllegalArgumentException when counts do not match.
     */
    fun apply(html: String, translations: List<String>): String {
        val nodes = extractNodes(html)
        require(translations.size == nodes.size) {
            "translations=${translations.size} nodes=${nodes.size}"
        }
        val out = StringBuilder(html.length + 64)
        var cursor = 0
        var k = 0
        for (node in nodes) {
            out.append(html, cursor, node.start)
            val translated = translations[k++].trim()
            out.append(XmlScanner.escapeText(translated))
            cursor = node.end
        }
        out.append(html, cursor, html.length)
        return out.toString()
    }

    private inline fun walk(
        html: String,
        onText: (start: Int, end: Int, text: String, translatable: Boolean) -> Unit,
    ) {
        var i = 0
        val n = html.length
        var skipUntil: String? = null // lowercase tag name whose content is skipped
        while (i < n) {
            val c = html[i]
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    val end = html.indexOf("-->", i + 4)
                    i = if (end < 0) n else end + 3
                    continue
                }
                val closing = i + 1 < n && html[i + 1] == '/'
                val tagEnd = findTagEnd(html, i)
                if (tagEnd < 0) break
                val rawName = tagName(html, i, tagEnd, closing)
                val name = rawName.lowercase()
                when {
                    skipUntil == null && !closing && name in SKIP_TAGS && !isSelfClosing(html, i, tagEnd) ->
                        skipUntil = name
                    skipUntil != null && closing && name == skipUntil ->
                        skipUntil = null
                }
                i = tagEnd + 1
                continue
            }
            // Text node up to next '<'
            var j = i
            while (j < n && html[j] != '<') j++
            val text = html.substring(i, j)
            val translatable = skipUntil == null && text.isNotBlank()
            onText(i, j, text, translatable)
            i = j
        }
    }

    /** Index of the '>' that ends the tag starting at [start], quote-aware. */
    private fun findTagEnd(html: String, start: Int): Int {
        var quote: Char? = null
        var i = start + 1
        while (i < html.length) {
            val c = html[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return i
            }
            i++
        }
        return -1
    }

    private fun tagName(html: String, start: Int, end: Int, closing: Boolean): String {
        var i = start + 1 + if (closing) 1 else 0
        while (i < end && html[i].isWhitespace()) i++
        val sb = StringBuilder()
        while (i < end && (html[i].isLetterOrDigit() || html[i] == '-' || html[i] == ':')) {
            sb.append(html[i]); i++
        }
        return sb.toString()
    }

    private fun isSelfClosing(html: String, start: Int, end: Int): Boolean {
        // '/>' just before '>'
        var i = end - 1
        while (i > start && html[i].isWhitespace()) i--
        return i > start && html[i] == '/'
    }
}
