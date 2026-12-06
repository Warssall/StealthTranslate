package com.stealthtranslate.core.json

/**
 * Minimal, dependency-free JSON parser/writer.
 *
 * Written for StealthTranslate so that JSON handling is pure Kotlin (JVM-testable,
 * no reflection, no code generation) and adds no third-party surface to the APK.
 * It follows RFC 8259 for parsing and emits compact, valid JSON on output.
 */
sealed class JsonValue {

    data class Obj(val fields: Map<String, JsonValue>) : JsonValue() {
        operator fun get(key: String): JsonValue? = fields[key]
        fun string(key: String): String? = (fields[key] as? Str)?.value
        fun long(key: String): Long? = when (val v = fields[key]) {
            is Num -> v.value.toLong()
            is Str -> v.value.toLongOrNull()
            else -> null
        }
        fun int(key: String): Int? = long(key)?.toInt()
        fun double(key: String): Double? = when (val v = fields[key]) {
            is Num -> v.value
            is Str -> v.value.toDoubleOrNull()
            else -> null
        }
        fun bool(key: String): Boolean? = (fields[key] as? Bool)?.value
        fun arr(key: String): List<JsonValue>? = (fields[key] as? Arr)?.items
        fun obj(key: String): Obj? = fields[key] as? Obj
        fun strList(key: String): List<String> = arr(key)?.mapNotNull { (it as? Str)?.value } ?: emptyList()
    }

    data class Arr(val items: List<JsonValue>) : JsonValue() {
        val size: Int get() = items.size
        operator fun get(index: Int): JsonValue = items[index]
        fun strings(): List<String> = items.mapNotNull { (it as? Str)?.value }
    }

    data class Str(val value: String) : JsonValue()
    data class Num(val value: Double) : JsonValue()
    data class Bool(val value: Boolean) : JsonValue()
    data object Null : JsonValue()

    fun asObj(): Obj = this as? Obj ?: throw JsonException("Expected JSON object")
    fun asArr(): Arr = this as? Arr ?: throw JsonException("Expected JSON array")
    fun asString(): String = (this as? Str)?.value ?: throw JsonException("Expected JSON string")

    companion object {
        fun obj(vararg pairs: Pair<String, JsonValue>): Obj = Obj(pairs.toMap())
        fun str(value: String): Str = Str(value)
        fun num(value: Number): Num = Num(value.toDouble())
        fun bool(value: Boolean): Bool = Bool(value)
        fun arr(values: List<JsonValue>): Arr = Arr(values)
    }
}

class JsonException(message: String, val position: Int = -1) : Exception(message)

object Json {

    fun parse(text: String): JsonValue = Parser(text).parseDocument()

    fun parseOrNull(text: String): JsonValue? = try {
        parse(text)
    } catch (_: Exception) {
        null
    }

    fun write(value: JsonValue): String = buildString { writeValue(this, value) }

    fun writePretty(value: JsonValue, indent: String = "  "): String {
        val sb = StringBuilder()
        writeValuePretty(sb, value, indent, 0)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: JsonValue) {
        when (value) {
            is JsonValue.Obj -> {
                sb.append('{')
                var first = true
                for ((key, v) in value.fields) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, key)
                    sb.append(':')
                    writeValue(sb, v)
                }
                sb.append('}')
            }
            is JsonValue.Arr -> {
                sb.append('[')
                for ((i, v) in value.items.withIndex()) {
                    if (i > 0) sb.append(',')
                    writeValue(sb, v)
                }
                sb.append(']')
            }
            is JsonValue.Str -> writeString(sb, value.value)
            is JsonValue.Num -> {
                val d = value.value
                if (d == Math.floor(d) && !d.isInfinite() && Math.abs(d) < 9.007199254740992E15) {
                    sb.append(d.toLong().toString())
                } else {
                    sb.append(d.toString())
                }
            }
            is JsonValue.Bool -> sb.append(if (value.value) "true" else "false")
            JsonValue.Null -> sb.append("null")
        }
    }

    private fun writeValuePretty(sb: StringBuilder, value: JsonValue, indent: String, depth: Int) {
        val pad = indent.repeat(depth)
        val padInner = indent.repeat(depth + 1)
        when (value) {
            is JsonValue.Obj -> {
                if (value.fields.isEmpty()) { sb.append("{}"); return }
                sb.append("{\n")
                var first = true
                for ((key, v) in value.fields) {
                    if (!first) sb.append(",\n")
                    first = false
                    sb.append(padInner)
                    writeString(sb, key)
                    sb.append(": ")
                    writeValuePretty(sb, v, indent, depth + 1)
                }
                sb.append('\n').append(pad).append('}')
            }
            is JsonValue.Arr -> {
                if (value.items.isEmpty()) { sb.append("[]"); return }
                sb.append("[\n")
                for ((i, v) in value.items.withIndex()) {
                    if (i > 0) sb.append(",\n")
                    sb.append(padInner)
                    writeValuePretty(sb, v, indent, depth + 1)
                }
                sb.append('\n').append(pad).append(']')
            }
            else -> writeValue(sb, value)
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                else -> if (c < ' ') {
                    sb.append("\\u").append(String.format("%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun parseDocument(): JsonValue {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != text.length) fail("Trailing characters")
            return value
        }

        private fun parseValue(): JsonValue = when (val c = peek()) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> JsonValue.Str(parseString())
            't' -> { expect("true"); JsonValue.Bool(true) }
            'f' -> { expect("false"); JsonValue.Bool(false) }
            'n' -> { expect("null"); JsonValue.Null }
            '-', in '0'..'9' -> parseNumber()
            else -> fail("Unexpected character '$c'")
        }

        private fun parseObject(): JsonValue.Obj {
            expect('{')
            skipWs()
            val fields = LinkedHashMap<String, JsonValue>()
            if (peek() == '}') { pos++; return JsonValue.Obj(fields) }
            while (true) {
                skipWs()
                if (peek() != '"') fail("Expected string key")
                val key = parseString()
                skipWs()
                expect(':')
                skipWs()
                fields[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> { pos++; return JsonValue.Obj(fields) }
                    else -> fail("Expected ',' or '}' in object")
                }
            }
        }

        private fun parseArray(): JsonValue.Arr {
            expect('[')
            skipWs()
            val items = ArrayList<JsonValue>()
            if (peek() == ']') { pos++; return JsonValue.Arr(items) }
            while (true) {
                skipWs()
                items.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> { pos++; return JsonValue.Arr(items) }
                    else -> fail("Expected ',' or ']' in array")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (pos >= text.length) fail("Unterminated string")
                when (val c = text[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) fail("Unterminated escape")
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append(12.toChar())
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail("Bad unicode escape")
                                val hex = text.substring(pos, pos + 4)
                                pos += 4
                                val code = hex.toIntOrNull(16) ?: fail("Bad unicode escape")
                                if (code in 0xD800..0xDBFF && pos + 6 <= text.length &&
                                    text[pos] == '\\' && text[pos + 1] == 'u'
                                ) {
                                    val hex2 = text.substring(pos + 2, pos + 6)
                                    val low = hex2.toIntOrNull(16)
                                    if (low != null && low in 0xDC00..0xDFFF) {
                                        pos += 6
                                        val combined = 0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                                        sb.append(String(Character.toChars(combined)))
                                    } else {
                                        sb.append(code.toChar())
                                    }
                                } else {
                                    sb.append(code.toChar())
                                }
                            }
                            else -> fail("Bad escape '\\$e'")
                        }
                    }
                    else -> {
                        if (c.code < 0x20) fail("Raw control character in string")
                        sb.append(c)
                    }
                }
            }
        }

        private fun parseNumber(): JsonValue.Num {
            val start = pos
            if (peek() == '-') pos++
            while (pos < text.length && text[pos].isDigit()) pos++
            if (pos < text.length && text[pos] == '.') {
                pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            val slice = text.substring(start, pos)
            return JsonValue.Num(slice.toDoubleOrNull() ?: fail("Bad number '$slice'"))
        }

        private fun skipWs() {
            while (pos < text.length && text[pos].let { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) pos++
        }

        private fun peek(): Char {
            if (pos >= text.length) fail("Unexpected end of input")
            return text[pos]
        }

        private fun expect(c: Char) {
            if (pos >= text.length || text[pos] != c) fail("Expected '$c'")
            pos++
        }

        private fun expect(literal: String) {
            if (!text.startsWith(literal, pos)) fail("Expected '$literal'")
            pos += literal.length
        }

        private fun fail(message: String): Nothing =
            throw JsonException("$message at position $pos", pos)
    }
}
