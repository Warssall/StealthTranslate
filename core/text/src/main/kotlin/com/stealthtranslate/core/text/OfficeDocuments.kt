package com.stealthtranslate.core.text

import com.stealthtranslate.core.text.XmlScanner.Event

/**
 * Structure-preserving text extraction and reinsertion for packaged XML
 * document formats: DOCX, PPTX, XLSX, ODT and EPUB.
 *
 * Strategy: scan the XML part into events, group translatable text nodes by
 * their nearest paragraph-level container, translate each group as a unit, then
 * rebuild the part with the first text node carrying the translation and the
 * remaining ones emptied (this keeps paragraph styles and runs intact while
 * accepting that inline formatting *inside* a translated paragraph is flattened
 * to the first run — reported to the user as a fidelity limitation).
 */
object OfficeDocuments {

    /** One translatable unit inside a package part. */
    data class TextUnit(
        val partName: String,
        val unitIndex: Int,
        val text: String,
    )

    /** Result of applying translations: rewritten package entries + notes. */
    data class ApplyResult(
        val entries: List<ZipArchive.Entry>,
        val replacedUnits: Int,
        val skippedParts: List<String>,
    )

    private data class TextRef(var eventIndex: Int, var emitted: Boolean)

    private val CONTAINER_TAGS = setOf(
        // OOXML
        "w:p", "w:hyperlink",
        // DrawingML
        "a:p",
        // Spreadsheet inline strings
        "is",
        // ODT
        "text:p", "text:h", "text:list-item", "text:annotation",
        // XHTML / EPUB
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "td", "th", "figcaption", "blockquote", "pre", "div", "span", "title",
    )

    private val TEXT_TAGS = setOf(
        "w:t", "a:t", "t", "text:p", "text:h", "text:span", "text:list-item",
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "td", "th", "figcaption",
        "blockquote", "div", "span", "title",
    )

    private val SKIP_CONTEXT = setOf(
        "w:instrText", "w:delText", "style", "script", "code", "pre", "w:fldSimple",
    )

    /** Parts of each format that can contain prose. */
    fun translatableParts(entries: List<ZipArchive.Entry>, format: DocumentFormat): List<String> = when (format) {
        DocumentFormat.DOCX -> entries.map { it.name }.filter {
            it == "word/document.xml" || (it.startsWith("word/") && it.endsWith(".xml") &&
                (it.contains("header") || it.contains("footer") || it.contains("footnotes") || it.contains("endnotes") || it.contains("comments")))
        }
        DocumentFormat.PPTX -> entries.map { it.name }.filter {
            it.startsWith("ppt/slides/slide") && it.endsWith(".xml")
        }
        DocumentFormat.XLSX -> entries.map { it.name }.filter {
            it == "xl/sharedStrings.xml" || it == "xl/comments1.xml" ||
                (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml"))
        }
        DocumentFormat.ODT -> listOfNotNull("content.xml", "styles.xml").filter { name ->
            entries.any { it.name == name }
        }
        DocumentFormat.EPUB -> entries.map { it.name }.filter {
            it.endsWith(".xhtml") || it.endsWith(".html")
        }
        else -> emptyList()
    }

    /**
     * Extracts translatable units from the given parts.
     * Whitespace-only nodes and code/field contexts are excluded.
     */
    fun extractUnits(
        entries: List<ZipArchive.Entry>,
        format: DocumentFormat,
    ): Pair<List<TextUnit>, List<String>> {
        val units = ArrayList<TextUnit>()
        val skipped = ArrayList<String>()
        for (partName in translatableParts(entries, format)) {
            val bytes = ZipArchive.find(entries, partName)?.data ?: continue
            val xml = ZipArchive.string(bytes)
            val events = try {
                XmlScanner.scan(xml)
            } catch (_: Exception) {
                skipped.add(partName)
                continue
            }
            val groups = groupTexts(events, format)
            for ((unitIndex, refs) in groups.withIndex()) {
                val joined = refs.joinToString(" ") { idx ->
                    (events[idx] as Event.Text).value.trim()
                }.trim()
                if (joined.any { it.isLetter() }) {
                    units.add(TextUnit(partName, unitIndex, joined))
                }
            }
        }
        return units to skipped
    }

    /** Rebuilds package entries with translated units applied. */
    fun applyTranslations(
        entries: List<ZipArchive.Entry>,
        format: DocumentFormat,
        translations: List<String>,
        extracted: List<TextUnit>,
    ): ApplyResult {
        require(translations.size == extracted.size) {
            "translations=${translations.size} units=${extracted.size}"
        }
        val byPart = extracted.mapIndexed { i, unit -> unit to translations[i] }
            .groupBy({ it.first.partName }, { it.second to it.first.unitIndex })

        var replaced = 0
        val output = entries.map { entry ->
            val partTranslations = byPart[entry.name]
                ?: return@map entry
            val events = XmlScanner.scan(ZipArchive.string(entry.data))
            val groups = groupTexts(events, format)
            val translationsByUnit = partTranslations.associate { (text, unitIndex) -> unitIndex to text }

            // Emit rebuilt XML with translations in place.
            val emitted = BooleanArray(events.size)
            val rebuilt = ArrayList<Event>(events.size)
            for ((unitIndex, refs) in groups.withIndex()) {
                val translated = translationsByUnit[unitIndex] ?: continue
                for ((refPos, eventIndex) in refs.withIndex()) {
                    emitted[eventIndex] = true
                    if (refPos == 0) {
                        rebuilt.add(Event.Text(translated.trim()))
                        replaced++
                    } else {
                        rebuilt.add(Event.Text(""))
                    }
                }
            }
            for ((index, event) in events.withIndex()) {
                if (!emitted[index]) rebuilt.add(event)
            }
            // Fix ordering: rebuilt currently holds translated texts in group order
            // then remaining events — that breaks document order. Do a linear pass instead.
            ZipArchive.Entry(entry.name, ZipArchive.utf8(rebuildInOrder(events, groups, translationsByUnit)))
        }
        return ApplyResult(output, replaced, emptyList())
    }

    /**
     * Linear rebuild preserving document order: for every text event inside a
     * group, emit the translation on the first reference and "" afterwards.
     */
    private fun rebuildInOrder(
        events: List<Event>,
        groups: List<List<Int>>,
        translationsByUnit: Map<Int, String>,
    ): String {
        val owner = HashMap<Int, Pair<Int, Int>>() // eventIndex -> (unitIndex, refPosition)
        for ((unitIndex, refs) in groups.withIndex()) {
            for ((refPosition, eventIndex) in refs.withIndex()) {
                owner[eventIndex] = unitIndex to refPosition
            }
        }
        val out = StringBuilder()
        for ((index, event) in events.withIndex()) {
            val slot = owner[index]
            if (slot != null) {
                val (unitIndex, refPosition) = slot
                val translated = translationsByUnit[unitIndex]
                if (translated != null) {
                    when (refPosition) {
                        0 -> out.append(XmlScanner.escapeText(translated.trim()))
                        else -> out.append("")
                    }
                    continue
                }
            }
            out.append(serialize(event))
        }
        return out.toString()
    }

    private fun serialize(event: Event): String = XmlScanner.write(listOf(event))

    /**
     * Groups translatable text nodes by their nearest container element.
     * Returns event indices in document order.
     */
    private fun groupTexts(events: List<Event>, format: DocumentFormat): List<List<Int>> {
        val groups = ArrayList<List<Int>>()
        val stack = ArrayList<String>()
        var current: MutableList<Int>? = null
        var skipDepth = 0

        for ((index, event) in events.withIndex()) {
            when (event) {
                is Event.Start -> {
                    stack.add(event.name)
                    if (event.name in SKIP_CONTEXT) skipDepth++
                    if (event.name in CONTAINER_TAGS && skipDepth == 0) {
                        current?.let { if (it.isNotEmpty()) groups.add(it.toList()) }
                        current = ArrayList()
                    }
                    if (event.selfClosing) {
                        // consume immediately
                        if (event.name in SKIP_CONTEXT && skipDepth > 0) skipDepth--
                        stack.removeAt(stack.lastIndex)
                    }
                }
                is Event.End -> {
                    if (stack.isNotEmpty() && stack.last() == event.name) {
                        stack.removeAt(stack.lastIndex)
                        if (event.name in SKIP_CONTEXT && skipDepth > 0) skipDepth--
                        if (event.name in CONTAINER_TAGS && skipDepth == 0) {
                            current?.let { if (it.isNotEmpty()) groups.add(it.toList()) }
                            current = null
                        }
                    }
                }
                is Event.Text -> {
                    if (skipDepth > 0) continue
                    if (event.isCdata) continue
                    if (event.value.isBlank()) continue
                    val inTextTag = stack.any { it in TEXT_TAGS }
                    if (!inTextTag) continue
                    // Do not translate pure punctuation/numbers.
                    if (!event.value.any { it.isLetter() }) continue
                    val target = current
                    if (target != null) {
                        target.add(index)
                    } else {
                        groups.add(listOf(index))
                    }
                }
                else -> Unit
            }
        }
        current?.let { if (it.isNotEmpty()) groups.add(it.toList()) }
        return groups
    }

    /** Formats handled by the packaged-XML pipeline. */
    enum class DocumentFormat { DOCX, PPTX, XLSX, ODT, EPUB, PDF, HTML, SRT, VTT, CSV, MARKDOWN, TXT }

    fun detectFormat(fileName: String, mime: String? = null): DocumentFormat? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DocumentFormat.DOCX
            ext == "pptx" || mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> DocumentFormat.PPTX
            ext == "xlsx" || mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> DocumentFormat.XLSX
            ext == "odt" || mime == "application/vnd.oasis.opendocument.text" -> DocumentFormat.ODT
            ext == "epub" || mime == "application/epub+zip" -> DocumentFormat.EPUB
            ext == "pdf" || mime == "application/pdf" -> DocumentFormat.PDF
            ext == "html" || ext == "htm" || mime == "text/html" -> DocumentFormat.HTML
            ext == "srt" -> DocumentFormat.SRT
            ext == "vtt" -> DocumentFormat.VTT
            ext == "csv" || mime == "text/csv" -> DocumentFormat.CSV
            ext == "md" || ext == "markdown" -> DocumentFormat.MARKDOWN
            ext == "txt" || mime == "text/plain" -> DocumentFormat.TXT
            else -> null
        }
    }
}
