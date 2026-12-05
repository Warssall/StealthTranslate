package com.stealthtranslate.documents

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterInputStream
import kotlin.math.min

/**
 * Minimal but real PDF text support (spec section 6).
 *
 * Extraction: scans the file for stream objects, inflates FlateDecode
 * content streams and reads the text-showing operators (Tj, TJ, '),
 * honouring Td/TD/T* as line breaks. Encodings: literal strings with
 * escapes, hex strings, UTF-16BE (BOM FEFF) and single-byte WinAnsi/ASCII.
 *
 * Documented limitations (honest scope):
 *  - CID/custom font encodings (CJK, emoji) are NOT decoded - such glyphs
 *    appear garbled or are skipped.
 *  - Scanned/image-only PDFs contain no text operators (use OCR instead).
 *  - Applying translations REGENERATES a clean PDF (Helvetica, simple
 *    layout); the original vector layout is not patched in place. The
 *    result carries a warning saying so.
 */
object PdfCodec {

    /** Extracted text lines in stream order. Blank lines dropped. */
    fun extract(pdf: ByteArray): List<String> {
        val out = ArrayList<String>()
        for (stream in inflateStreams(pdf)) {
            val text = parseContentStream(stream) ?: continue
            for (line in text.split('\n')) {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty()) out.add(trimmed)
            }
        }
        return out
    }

    private fun inflateStreams(pdf: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var i = 0
        while (true) {
            val s = indexOf(pdf, "stream".toByteArray(), i) ?: break
            var dataStart = s + 6
            if (dataStart < pdf.size && pdf[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < pdf.size && pdf[dataStart] == '\n'.code.toByte()) dataStart++
            val e = indexOf(pdf, "endstream".toByteArray(), dataStart) ?: break
            var dataEnd = e
            if (dataEnd > dataStart && pdf[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
            if (dataEnd > dataStart && pdf[dataEnd - 1] == '\r'.code.toByte()) dataEnd--
            if (dataEnd > dataStart) {
                val raw = pdf.copyOfRange(dataStart, dataEnd)
                val inflated = tryInflate(raw)
                if (inflated != null) {
                    out.add(inflated)
                } else {
                    // Uncompressed content stream (no /Filter): accept it when
                    // it actually looks like a text-showing content stream.
                    val probe = String(raw, 0, minOf(raw.size, 512), Charsets.ISO_8859_1)
                    if (probe.contains("BT") && (probe.contains("Tj") || probe.contains("TJ"))) {
                        out.add(raw)
                    }
                }
            }
            i = e + 9
        }
        return out
    }

    private fun tryInflate(raw: ByteArray): ByteArray? {
        tryInflate(raw, nowrap = false)?.let { return it }
        return tryInflate(raw, nowrap = true)
    }

    private fun tryInflate(raw: ByteArray, nowrap: Boolean): ByteArray? {
        return try {
            val inflater = java.util.zip.Inflater(nowrap)
            val input = InflaterInputStream(ByteArrayInputStream(raw), inflater)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var overflow = false
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > 32 * 1024 * 1024) {
                    overflow = true
                    break
                }
            }
            when {
                overflow -> null
                inflater.finished() -> out.toByteArray()
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Parses a decoded content stream into newline-separated text. */
    internal fun parseContentStream(content: ByteArray): String? {
        val s = String(content, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var i = 0
        var newlinePending = false
        var sawText = false
        val n = s.length
        while (i < n) {
            val c = s[i]
            when {
                c == '(' -> {
                    val (str, next) = readLiteralString(s, i)
                    out.append(str)
                    i = next
                    sawText = true
                    newlinePending = true
                }
                c == '<' && i + 1 < n && s[i + 1] != '<' -> {
                    val (str, next) = readHexString(s, i)
                    out.append(str)
                    i = next
                    sawText = true
                    newlinePending = true
                }
                c == 'T' && i + 1 < n -> {
                    when (s[i + 1]) {
                        '*' -> { if (sawText) out.append('\n'); i += 2; newlinePending = false }
                        'd', 'D' -> {
                            if (sawText && newlinePending) out.append('\n')
                            i += 2
                            newlinePending = false
                        }
                        'j', 'J', '"' -> i += 2
                        else -> i++
                    }
                }
                c == '\'' -> {
                    if (sawText) out.append('\n')
                    i++
                    newlinePending = false
                }
                else -> i++
            }
        }
        return if (sawText) out.toString() else null
    }

    private fun readLiteralString(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var depth = 0
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') {
                i++
                if (i >= s.length) break
                when (val e = s[i]) {
                    'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                    'b' -> sb.append('\b'); 'f' -> sb.append(12.toChar())
                    '(' -> sb.append('('); ')' -> sb.append(')'); '\\' -> sb.append('\\')
                    '\r' -> { if (i + 1 < s.length && s[i + 1] == '\n') i++ }
                    '\n' -> {}
                    in '0'..'7' -> {
                        var oct = e - '0'
                        var k = 1
                        while (k < 3 && i + 1 < s.length && s[i + 1] in '0'..'7') {
                            i++; oct = oct * 8 + (s[i] - '0'); k++
                        }
                        sb.append(oct.toChar())
                    }
                    else -> sb.append(e)
                }
                i++
                continue
            }
            if (c == '(') {
                depth++
                if (depth > 1) sb.append('(')
                i++; continue
            }
            if (c == ')') {
                depth--
                if (depth == 0) return sb.toString() to i + 1
                sb.append(')'); i++; continue
            }
            sb.append(c); i++
        }
        return sb.toString() to s.length
    }

    private fun readHexString(s: String, start: Int): Pair<String, Int> {
        val end = s.indexOf('>', start + 1)
        if (end < 0) return "" to s.length
        val hex = s.substring(start + 1, end).filter { !it.isWhitespace() }
        val bytes = ByteArray(hex.length / 2)
        var k = 0
        while (k + 1 < hex.length) {
            bytes[k / 2] = hex.substring(k, k + 2).toInt(16).toByte()
            k += 2
        }
        return decodePdfText(bytes) to end + 1
    }

    private fun decodePdfText(bytes: ByteArray): String {
        if (bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFE && (bytes[1].toInt() and 0xFF) == 0xFF) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int? {
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return null
    }

    // ------------------------------------------------------------------
    // Write (translated output)
    // ------------------------------------------------------------------

    private const val LINES_PER_PAGE = 46
    private const val WRAP_COLS = 92

    /**
     * Regenerates a simple, valid PDF containing [lines]. Returns the PDF
     * bytes plus how many glyphs were replaced because WinAnsi cannot
     * represent them (surfaced as a warning by the pipeline).
     */
    fun write(lines: List<String>): Pair<ByteArray, Int> {
        val wrapped = ArrayList<String>()
        var replaced = 0
        for (line in lines) {
            val pieces = wrap(line)
            for (piece in pieces) {
                val encoded = winAnsiEncode(piece)
                replaced += encoded.second
                wrapped.add(encoded.first)
            }
            if (pieces.isEmpty()) wrapped.add("")
        }
        val pages = wrapped.chunked(LINES_PER_PAGE).ifEmpty { listOf(emptyList()) }

        val objects = LinkedHashMap<Int, ByteArray>()
        val fontObj = 3 + pages.size * 2
        objects[1] = "<< /Type /Catalog /Pages 2 0 R >>".toByteArray()
        val kids = pages.indices.joinToString(" ") { "${3 + it * 2} 0 R" }
        objects[2] = "<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>".toByteArray()
        pages.forEachIndexed { idx, pageLines ->
            val pageId = 3 + idx * 2
            val contentId = pageId + 1
            objects[pageId] = (
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                    "/Resources << /Font << /F1 $fontObj 0 R >> >> /Contents $contentId 0 R >>"
                ).toByteArray()
            val content = buildContent(pageLines)
            val stream = "<< /Length ${content.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1) +
                content + "\nendstream".toByteArray(Charsets.ISO_8859_1)
            objects[contentId] = stream
        }
        objects[fontObj] = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".toByteArray()

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray())
        val offsets = HashMap<Int, Int>()
        val maxId = objects.keys.max()
        for (id in 1..maxId) {
            val body = objects[id] ?: continue
            offsets[id] = out.size()
            out.write("$id 0 obj\n".toByteArray())
            out.write(body)
            out.write("\nendobj\n".toByteArray())
        }
        val xrefPos = out.size()
        val count = maxId + 1
        val xref = StringBuilder("xref\n0 $count\n0000000000 65535 f \n")
        for (id in 1..maxId) {
            xref.append("%010d 00000 n \n".format(offsets[id] ?: 0))
        }
        out.write(xref.toString().toByteArray())
        out.write("trailer\n<< /Size $count /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n".toByteArray())
        return out.toByteArray() to replaced
    }

    private fun buildContent(pageLines: List<String>): ByteArray {
        val sb = StringBuilder()
        sb.append("BT\n/F1 10 Tf\n14 TL\n72 740 Td\n")
        if (pageLines.isEmpty()) {
            sb.append("() Tj\n")
        } else {
            for ((idx, line) in pageLines.withIndex()) {
                if (idx > 0) sb.append("T*\n")
                sb.append('(').append(escapePdfLiteral(line)).append(") Tj\n")
            }
        }
        sb.append("ET\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun escapePdfLiteral(line: String): String = buildString {
        for (c in line) {
            when (c) {
                '\\' -> append("\\\\")
                '(' -> append("\\(")
                ')' -> append("\\)")
                '\n' -> append("\\n")
                '\r' -> {}
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun wrap(line: String): List<String> {
        if (line.length <= WRAP_COLS) return listOf(line)
        val out = ArrayList<String>()
        var i = 0
        while (i < line.length) {
            var end = min(i + WRAP_COLS, line.length)
            if (end < line.length) {
                val breakAt = line.lastIndexOf(' ', end)
                if (breakAt > i) end = breakAt
            }
            out.add(line.substring(i, end).trimStart())
            i = end
        }
        return out
    }

    private fun winAnsiEncode(text: String): Pair<String, Int> {
        var replaced = 0
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c.code in 32..255 && c.code != 127) {
                sb.append(c)
            } else {
                replaced++
                sb.append('?')
            }
        }
        return sb.toString() to replaced
    }
}
