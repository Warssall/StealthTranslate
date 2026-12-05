package com.stealthtranslate.core.text

/**
 * Minimal XML event scanner (no dependencies, no reflection).
 *
 * Handles the subset of XML used by OOXML, ODT and XHTML packages: elements,
 * attributes, comments, CDATA, processing instructions, DOCTYPE and the five
 * predefined entities plus numeric character references. It intentionally does
 * not validate namespaces or schemas — the goal is faithful round-tripping with
 * surgical text replacement.
 */
object XmlScanner {

    sealed class Event {
        data class Start(
            val name: String,
            val attributes: List<Pair<String, String>>,
            val selfClosing: Boolean,
        ) : Event()

        data class End(val name: String) : Event()
        data class Text(val value: String, val isCdata: Boolean = false) : Event()
        data class Comment(val value: String) : Event()
        data class ProcessingInstruction(val value: String) : Event()
        data class DocType(val value: String) : Event()
        data class EntityRef(val value: String) : Event()
    }

    class XmlException(message: String) : Exception(message)

    fun scan(input: String): List<Event> {
        val events = ArrayList<Event>()
        var i = 0
        val n = input.length
        val text = StringBuilder()

        fun flushText() {
            if (text.isNotEmpty()) {
                events.add(Event.Text(text.toString()))
                text.setLength(0)
            }
        }

        while (i < n) {
            val c = input[i]
            if (c != '<') {
                // Entity references outside tags become their own events so the
                // serializer can decide how to emit them.
                if (c == '&') {
                    val semi = input.indexOf(';', i + 1)
                    if (semi in (i + 2)..(i + 12)) {
                        val entity = input.substring(i, semi + 1)
                        if (ENTITY_RE.matchAt(entity, 0) != null) {
                            flushText()
                            events.add(Event.EntityRef(entity))
                            i = semi + 1
                            continue
                        }
                    }
                }
                text.append(c)
                i++
                continue
            }

            when {
                input.startsWith("<!--", i) -> {
                    flushText()
                    val end = input.indexOf("-->", i + 4)
                    if (end < 0) throw XmlException("Unterminated comment at $i")
                    events.add(Event.Comment(input.substring(i + 4, end)))
                    i = end + 3
                }
                input.startsWith("<![CDATA[", i) -> {
                    flushText()
                    val end = input.indexOf("]]>", i + 9)
                    if (end < 0) throw XmlException("Unterminated CDATA at $i")
                    events.add(Event.Text(input.substring(i + 9, end), isCdata = true))
                    i = end + 3
                }
                input.startsWith("<?", i) -> {
                    flushText()
                    val end = input.indexOf("?>", i + 2)
                    if (end < 0) throw XmlException("Unterminated PI at $i")
                    events.add(Event.ProcessingInstruction(input.substring(i + 2, end)))
                    i = end + 2
                }
                input.startsWith("<!DOCTYPE", i) || input.startsWith("<!doctype", i) -> {
                    flushText()
                    // Skip internal subset if present.
                    var depth = 0
                    var j = i
                    var end = -1
                    while (j < n) {
                        val ch = input[j]
                        if (ch == '[') depth++
                        else if (ch == ']') depth--
                        else if (ch == '>' && depth <= 0) { end = j; break }
                        j++
                    }
                    if (end < 0) throw XmlException("Unterminated DOCTYPE at $i")
                    events.add(Event.DocType(input.substring(i, end + 1)))
                    i = end + 1
                }
                input.startsWith("</", i) -> {
                    flushText()
                    val end = input.indexOf('>', i + 2)
                    if (end < 0) throw XmlException("Unterminated end tag at $i")
                    events.add(Event.End(input.substring(i + 2, end).trim()))
                    i = end + 1
                }
                else -> {
                    flushText()
                    val parsed = parseStartTag(input, i)
                    events.add(parsed.event)
                    i = parsed.nextIndex
                }
            }
        }
        flushText()
        return events
    }

    private data class ParsedStart(val event: Event.Start, val nextIndex: Int)

    private fun parseStartTag(input: String, start: Int): ParsedStart {
        var i = start + 1
        val n = input.length
        val nameStart = i
        while (i < n && !input[i].isWhitespace() && input[i] != '>' && input[i] != '/') i++
        if (i == nameStart) throw XmlException("Empty element name at $start")
        val name = input.substring(nameStart, i)
        val attributes = ArrayList<Pair<String, String>>()
        while (i < n) {
            while (i < n && input[i].isWhitespace()) i++
            if (i >= n) throw XmlException("Unterminated tag <$name>")
            when (input[i]) {
                '>' -> {
                    i++
                    return ParsedStart(Event.Start(name, attributes, selfClosing = false), i)
                }
                '/' -> {
                    if (i + 1 >= n || input[i + 1] != '>') throw XmlException("Bad self-closing tag <$name>")
                    i += 2
                    return ParsedStart(Event.Start(name, attributes, selfClosing = true), i)
                }
                else -> {
                    val attrNameStart = i
                    while (i < n && !input[i].isWhitespace() && input[i] != '=' && input[i] != '>' && input[i] != '/') i++
                    val attrName = input.substring(attrNameStart, i)
                    while (i < n && input[i].isWhitespace()) i++
                    if (i >= n || input[i] != '=') throw XmlException("Attribute without value: $attrName")
                    i++
                    while (i < n && input[i].isWhitespace()) i++
                    if (i >= n || (input[i] != '"' && input[i] != '\'')) throw XmlException("Bad attribute value: $attrName")
                    val quote = input[i]
                    i++
                    val valueStart = i
                    while (i < n && input[i] != quote) i++
                    if (i >= n) throw XmlException("Unterminated attribute value: $attrName")
                    val rawValue = input.substring(valueStart, i)
                    i++
                    attributes.add(attrName to decodeEntities(rawValue))
                }
            }
        }
        throw XmlException("Unterminated tag <$name>")
    }

    private val ENTITY_RE = Regex("&(?:#[0-9]+|#x[0-9a-fA-F]+|amp|lt|gt|quot|apos);")

    fun decodeEntities(value: String): String {
        if ('&' !in value) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '&') {
                val semi = value.indexOf(';', i + 1)
                if (semi > i && semi - i <= 12) {
                    val entity = value.substring(i, semi + 1)
                    val decoded = when (entity) {
                        "&amp;" -> "&"
                        "&lt;" -> "<"
                        "&gt;" -> ">"
                        "&quot;" -> "\""
                        "&apos;" -> "'"
                        else -> when {
                            entity.startsWith("&#x") || entity.startsWith("&#X") ->
                                entity.substring(3, entity.length - 1).toIntOrNull(16)
                                    ?.let { cp -> String(Character.toChars(cp)) }
                            entity.startsWith("&#") ->
                                entity.substring(2, entity.length - 1).toIntOrNull()
                                    ?.let { cp -> String(Character.toChars(cp)) }
                            else -> null
                        }
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    fun escapeText(value: String): String = buildString(value.length) {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(c)
            }
        }
    }

    fun escapeAttribute(value: String): String = buildString(value.length) {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

    /** Serializes events back to an XML string. */
    fun write(events: List<Event>): String = buildString {
        for (event in events) {
            when (event) {
                is Event.Start -> {
                    append('<').append(event.name)
                    for ((k, v) in event.attributes) {
                        append(' ').append(k).append("=\"").append(escapeAttribute(v)).append('"')
                    }
                    if (event.selfClosing) append("/>") else append('>')
                }
                is Event.End -> append("</").append(event.name).append('>')
                is Event.Text -> if (event.isCdata) {
                    append("<![CDATA[").append(event.value).append("]]>")
                } else {
                    append(escapeText(event.value))
                }
                is Event.Comment -> append("<!--").append(event.value).append("-->")
                is Event.ProcessingInstruction -> append("<?").append(event.value).append("?>")
                is Event.DocType -> append(event.value)
                is Event.EntityRef -> append(event.value)
            }
        }
    }
}
