package com.stealthtranslate.ocr

import com.stealthtranslate.core.model.Language
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * tessdata layout and verification for Tesseract (spec §8).
 *
 * The app NEVER downloads traineddata: the user imports `.traineddata` files
 * (e.g. from the tessdata_fast repository) into `filesDir/tessdata/`.
 * This pure-Kotlin helper maps UI language codes to Tesseract language names,
 * validates imports (magic/prefix + optional SHA-256) and reports which
 * languages are actually available on disk.
 */
object Tessdata {

    const val TESSDATA_DIR = "tessdata"

    /** ISO 639-1 (base) -> Tesseract language name. */
    private val TESS_CODES: Map<String, String> = mapOf(
        "en" to "eng", "es" to "spa", "ca" to "cat", "gl" to "glg", "eu" to "eus",
        "la" to "lat", "pt" to "por", "fr" to "fra", "de" to "deu", "it" to "ita",
        "nl" to "nld", "ru" to "rus", "zh" to "chi_sim", "ja" to "jpn", "ko" to "kor",
        "ar" to "ara", "hi" to "hin", "tr" to "tur", "pl" to "pol", "cs" to "ces",
        "sv" to "swe", "da" to "dan", "fi" to "fin", "el" to "ell", "he" to "heb",
        "ro" to "ron", "uk" to "ukr", "id" to "ind", "vi" to "vie", "th" to "tha",
        "no" to "nor", "sk" to "slk", "hu" to "hun", "bg" to "bul", "fa" to "fas",
        "ur" to "urd", "bn" to "ben", "ta" to "tam", "te" to "tel",
    )

    /** Reverse map for listing importable languages: tess name -> iso base. */
    val ISO_BY_TESS: Map<String, String> = TESS_CODES.entries.associate { (iso, tess) -> tess to iso }

    fun tessCodeFor(language: Language): String? =
        TESS_CODES[language.baseCode] ?: language.baseCode.takeIf { it.length == 3 }

    fun tessCodeFor(isoBaseCode: String): String? =
        TESS_CODES[isoBaseCode] ?: isoBaseCode.takeIf { it.length == 3 }

    fun tessDir(root: File): File = File(root, TESSDATA_DIR)

    /** Absolute path of the traineddata file for [tessCode] under [root]. */
    fun trainedDataFile(root: File, tessCode: String): File =
        File(tessDir(root), "$tessCode.traineddata")

    fun isInstalled(root: File, tessCode: String): Boolean {
        val f = trainedDataFile(root, tessCode)
        return f.isFile && f.length() > MIN_TRAINEDDATA_BYTES
    }

    /** All installed tess languages (sorted). */
    fun installedLanguages(root: File): List<String> {
        val dir = tessDir(root)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".traineddata") && it.length() > MIN_TRAINEDDATA_BYTES }
            ?.map { it.name.removeSuffix(".traineddata") }
            ?.sorted()
            ?: emptyList()
    }

    class ImportException(reason: String) : IOException(reason)

    /**
     * Validates and installs one `.traineddata` file.
     *
     * @param expectedSha256 optional hex digest; when present it MUST match.
     * @return the tess language code installed.
     * @throws ImportException when the file is not a traineddata payload,
     *   the digest mismatches, or the target name is not a known code.
     */
    @Throws(ImportException::class)
    fun importTrainedData(
        root: File,
        fileName: String,
        bytes: ByteArray,
        expectedSha256: String? = null,
    ): String {
        val base = fileName.substringAfterLast('/')
        if (!base.endsWith(".traineddata")) {
            throw ImportException("not a .traineddata file: $base")
        }
        val code = base.removeSuffix(".traineddata").lowercase()
        if (!code.matches(Regex("[a-z0-9_]{3,16}"))) {
            throw ImportException("invalid language code in file name: $code")
        }
        if (bytes.size < MIN_TRAINEDDATA_BYTES) {
            throw ImportException("file too small (${bytes.size} bytes) — truncated download?")
        }
        // Tesseract traineddata begins with a version header (e.g. 'tessdata_')
        // or an LSTM payload; require printable ASCII magic at the start.
        val magic = String(bytes, 0, minOf(bytes.size, 16), Charsets.US_ASCII)
        val printable = magic.count { it.code in 32..126 }
        if (printable < 8) {
            throw ImportException("not a traineddata payload (bad header)")
        }
        if (expectedSha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { "%02x".format(it) }
            if (!digest.equals(expectedSha256.trim().lowercase(), ignoreCase = true)) {
                throw ImportException("SHA-256 mismatch: expected $expectedSha256 got $digest")
            }
        }
        val target = trainedDataFile(root, code)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".$code-${System.nanoTime()}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        return code
    }

    /**
     * Builds the datapath Tesseract expects: a directory that CONTAINS a
     * `tessdata/` subdirectory. Returns null when no languages are installed.
     */
    fun datapathOrNull(root: File): String? =
        if (installedLanguages(root).isEmpty()) null else root.absolutePath

    const val MIN_TRAINEDDATA_BYTES = 10_000L
}
