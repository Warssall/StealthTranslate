package com.stealthtranslate.documents

import com.stealthtranslate.core.text.CsvCodec
import com.stealthtranslate.core.text.MarkdownCodec
import com.stealthtranslate.core.text.OfficeDocuments
import com.stealthtranslate.core.text.Subtitles
import com.stealthtranslate.core.text.ZipArchive

class DocumentPipelineException(detail: String) : RuntimeException(detail)

/** One translatable unit inside a document (paragraph, cue, cell, node…). */
data class DocumentUnit(val part: String, val index: Int, val text: String)

/** Result of rebuilding a document after translation. */
data class RebuiltDocument(
    val bytes: ByteArray,
    val replacedUnits: Int,
    val warnings: List<String> = emptyList(),
) {
    override fun equals(other: Any?): Boolean =
        other is RebuiltDocument && other.bytes.contentEquals(bytes) &&
            other.replacedUnits == replacedUnits && other.warnings == warnings

    override fun hashCode(): Int = bytes.contentHashCode() * 31 + replacedUnits
}

/**
 * Extract → translate → rebuild pipeline for every supported format
 * (spec §6). Extraction never mutates the input; rebuild preserves the
 * container structure (ZIP parts, markup, cue timings, CSV dialect) and
 * replaces only the unit texts.
 *
 * PDF specifics: extraction is a real text-operator parse; rebuild
 * regenerates a clean PDF (documented limitation, surfaced as warning).
 */
object DocumentPipeline {

    private const val PDF_REBUILD_WARNING =
        "PDF: el documento se regenera con el texto traducido (layout simplificado); " +
            "el diseño vectorial original no se conserva."

    private const val PDF_ENCODING_WARNING =
        "PDF: %d caracteres no representables en WinAnsi se sustituyeron por '?'; " +
            "la extracción de PDFs con fuentes CID/CJK no está soportada."

    data class Extracted(val format: OfficeDocuments.DocumentFormat, val units: List<DocumentUnit>, val state: Any)

    /** Detects the format from the file name, falling back to content sniffing. */
    fun detect(fileName: String, bytes: ByteArray): OfficeDocuments.DocumentFormat {
        OfficeDocuments.detectFormat(fileName)?.let { return it }
        val head = bytes.copyOfRange(0, minOf(bytes.size, 16))
        val text = String(head, Charsets.ISO_8859_1)
        return when {
            text.startsWith("%PDF") -> OfficeDocuments.DocumentFormat.PDF
            text.startsWith("PK") -> detectZipFormat(bytes)
            text.contains("<!DOCTYPE html") || text.contains("<html") ->
                OfficeDocuments.DocumentFormat.HTML
            else -> OfficeDocuments.DocumentFormat.TXT
        }
    }

    private fun detectZipFormat(bytes: ByteArray): OfficeDocuments.DocumentFormat {
        val entries = try {
            ZipArchive.read(bytes)
        } catch (_: Exception) {
            return OfficeDocuments.DocumentFormat.TXT
        }
        val names = entries.map { it.name }
        return when {
            names.contains("mimetype") &&
                ZipArchive.string(ZipArchive.find(entries, "mimetype")!!.data).contains("epub") ->
                OfficeDocuments.DocumentFormat.EPUB
            names.contains("mimetype") &&
                ZipArchive.string(ZipArchive.find(entries, "mimetype")!!.data).contains("opendocument") ->
                OfficeDocuments.DocumentFormat.ODT
            names.any { it == "word/document.xml" } -> OfficeDocuments.DocumentFormat.DOCX
            names.any { it.startsWith("ppt/slides/") } -> OfficeDocuments.DocumentFormat.PPTX
            names.any { it.startsWith("xl/") } -> OfficeDocuments.DocumentFormat.XLSX
            else -> OfficeDocuments.DocumentFormat.DOCX
        }
    }

    // ------------------------------------------------------------------
    // Extract
    // ------------------------------------------------------------------

    fun extract(fileName: String, bytes: ByteArray): Extracted {
        val format = detect(fileName, bytes)
        return when (format) {
            OfficeDocuments.DocumentFormat.DOCX,
            OfficeDocuments.DocumentFormat.PPTX,
            OfficeDocuments.DocumentFormat.XLSX,
            OfficeDocuments.DocumentFormat.ODT,
            OfficeDocuments.DocumentFormat.EPUB,
            -> {
                val entries = ZipArchive.read(bytes)
                val (units, _) = OfficeDocuments.extractUnits(entries, format)
                Extracted(
                    format,
                    units.map { DocumentUnit(it.partName, it.unitIndex, it.text) },
                    entries,
                )
            }

            OfficeDocuments.DocumentFormat.SRT,
            OfficeDocuments.DocumentFormat.VTT,
            -> {
                val doc = Subtitles.parse(String(bytes, Charsets.UTF_8))
                Extracted(
                    format,
                    doc.cues.mapIndexed { i, cue -> DocumentUnit("cue", i, cue.text) },
                    doc,
                )
            }

            OfficeDocuments.DocumentFormat.CSV -> {
                val table = CsvCodec.parse(String(bytes, Charsets.UTF_8))
                val cells = CsvCodec.translatableCells(table)
                Extracted(
                    format,
                    cells.mapIndexed { i, (r, c) -> DocumentUnit("cell", i, table.rows[r][c]) },
                    table,
                )
            }

            OfficeDocuments.DocumentFormat.MARKDOWN -> {
                val md = String(bytes, Charsets.UTF_8)
                val spans = MarkdownCodec.extractSpans(md)
                Extracted(
                    format,
                    spans.mapIndexed { i, span -> DocumentUnit("span", i, span.text) },
                    Pair(md, spans),
                )
            }

            OfficeDocuments.DocumentFormat.HTML -> {
                val html = String(bytes, Charsets.UTF_8)
                Extracted(format, HtmlCodec.extract(html).mapIndexed { i, t -> DocumentUnit("text", i, t) }, html)
            }

            OfficeDocuments.DocumentFormat.PDF -> {
                val lines = PdfCodec.extract(bytes)
                Extracted(format, lines.mapIndexed { i, line -> DocumentUnit("line", i, line) }, bytes.copyOf())
            }

            OfficeDocuments.DocumentFormat.TXT -> {
                val text = String(bytes, Charsets.UTF_8)
                val paragraphs = com.stealthtranslate.core.text.Segmenter.paragraphs(text)
                    .map { it.text.trim() }
                    .filter { it.isNotEmpty() }
                Extracted(format, paragraphs.mapIndexed { i, p -> DocumentUnit("para", i, p) }, text)
            }
        }
    }

    // ------------------------------------------------------------------
    // Apply
    // ------------------------------------------------------------------

    @Throws(DocumentPipelineException::class)
    fun apply(extracted: Extracted, translations: List<String>): RebuiltDocument {
        if (translations.size != extracted.units.size) {
            throw DocumentPipelineException(
                "translations=${translations.size} units=${extracted.units.size}",
            )
        }
        return when (extracted.format) {
            OfficeDocuments.DocumentFormat.DOCX,
            OfficeDocuments.DocumentFormat.PPTX,
            OfficeDocuments.DocumentFormat.XLSX,
            OfficeDocuments.DocumentFormat.ODT,
            OfficeDocuments.DocumentFormat.EPUB,
            -> {
                val entries = extracted.state as List<ZipArchive.Entry>
                val sourceUnits = extracted.units.map {
                    OfficeDocuments.TextUnit(it.part, it.index, it.text)
                }
                val result = OfficeDocuments.applyTranslations(entries, extracted.format, translations, sourceUnits)
                RebuiltDocument(ZipArchive.write(result.entries), result.replacedUnits)
            }

            OfficeDocuments.DocumentFormat.SRT,
            OfficeDocuments.DocumentFormat.VTT,
            -> {
                val doc = extracted.state as Subtitles.SubtitleDocument
                val translated = Subtitles.withTranslatedText(doc, translations)
                RebuiltDocument(Subtitles.write(translated).toByteArray(Charsets.UTF_8), translations.size)
            }

            OfficeDocuments.DocumentFormat.CSV -> {
                var table = extracted.state as CsvCodec.Table
                for ((i, unit) in extracted.units.withIndex()) {
                    val parts = unit.part // unused; index maps to cell list order
                    val cells = CsvCodec.translatableCells(table)
                    val (r, c) = cells[unit.index]
                    table = CsvCodec.withCell(table, r, c, translations[i])
                    check(parts == "cell")
                }
                RebuiltDocument(CsvCodec.write(table).toByteArray(Charsets.UTF_8), translations.size)
            }

            OfficeDocuments.DocumentFormat.MARKDOWN -> {
                val (md, spans) = extracted.state as Pair<String, List<MarkdownCodec.Span>>
                RebuiltDocument(
                    MarkdownCodec.applyTranslations(md, spans, translations).toByteArray(Charsets.UTF_8),
                    translations.size,
                )
            }

            OfficeDocuments.DocumentFormat.HTML -> {
                val html = extracted.state as String
                RebuiltDocument(HtmlCodec.apply(html, translations).toByteArray(Charsets.UTF_8), translations.size)
            }

            OfficeDocuments.DocumentFormat.PDF -> {
                val (pdf, replaced) = PdfCodec.write(translations)
                val warnings = ArrayList<String>()
                warnings.add(PDF_REBUILD_WARNING)
                if (replaced > 0) warnings.add(PDF_ENCODING_WARNING.format(replaced))
                RebuiltDocument(pdf, translations.size, warnings)
            }

            OfficeDocuments.DocumentFormat.TXT -> {
                val original = extracted.state as String
                RebuiltDocument(replaceInOrder(original, extracted.units, translations).toByteArray(Charsets.UTF_8), translations.size)
            }
        }
    }

    /**
     * Replaces each unit's original text inside [original] using a moving
     * cursor, so every byte outside the translated units (blank lines,
     * spacing, BOM) survives untouched.
     */
    private fun replaceInOrder(original: String, units: List<DocumentUnit>, translations: List<String>): String {
        val out = StringBuilder(original.length + 64)
        var cursor = 0
        for ((i, unit) in units.withIndex()) {
            val at = original.indexOf(unit.text, cursor)
            if (at < 0) continue // defensive: unit no longer matches (should not happen)
            out.append(original, cursor, at)
            out.append(translations[i])
            cursor = at + unit.text.length
        }
        out.append(original, cursor, original.length)
        return out.toString()
    }
}
