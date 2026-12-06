package com.stealthtranslate.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI

/**
 * Camera-OCR engine wrapping Tesseract4Android (spec §8).
 *
 * Requires a user-imported `.traineddata` in `filesDir/tessdata` (see
 * [Tessdata]); the engine reports [Result.NotInstalled] instead of failing
 * silently when the language pack is missing. Call [close] to release the
 * native handle; instances are single-use per recognition session.
 */
class TesseractEngine private constructor(
    private val tess: TessBaseAPI,
    val language: String,
) {

    sealed class Result {
        data class Text(val text: String, val meanConfidence: Int) : Result()
        data object NotInstalled : Result()
        data class Failed(val detail: String) : Result()
    }

    /**
     * Recognizes [bitmap]. The bitmap is not recycled. Confidence is the
     * Tesseract mean (0..100).
     */
    fun recognize(bitmap: Bitmap): Result {
        return try {
            tess.setImage(bitmap)
            val text = tess.getUTF8Text() ?: ""
            val confidence = try {
                tess.meanConfidence()
            } catch (_: Exception) {
                -1
            }
            Result.Text(text.trim(), confidence)
        } catch (t: Throwable) {
            Result.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    fun close() {
        try {
            tess.recycle()
        } catch (_: Exception) {
            // already freed
        }
    }

    companion object {
        /**
         * @param root app files dir (the one containing `tessdata/`).
         * @return null when [tessCode] is not installed (caller should prompt
         *   the user to import it).
         */
        fun create(root: java.io.File, tessCode: String): TesseractEngine? {
            if (!Tessdata.isInstalled(root, tessCode)) return null
            val api = TessBaseAPI()
            val ok = try {
                api.init(root.absolutePath, tessCode)
            } catch (t: Throwable) {
                api.recycle()
                return null
            }
            if (!ok) {
                api.recycle()
                return null
            }
            try {
                // Better results on phone photos of documents.
                api.setVariable("preserve_interword_spaces", "1")
                api.setVariable("user_defined_dpi", "300")
            } catch (_: Exception) {
                // Variables are best-effort.
            }
            return TesseractEngine(api, tessCode)
        }

        /** Convenience for the app: create for a UI language if available. */
        fun createForLanguage(root: java.io.File, language: com.stealthtranslate.core.model.Language): TesseractEngine? {
            val code = Tessdata.tessCodeFor(language) ?: return null
            return create(root, code)
        }

        /**
         * Copies a raw `.traineddata` byte stream into the tessdata dir with
         * validation (delegates to [Tessdata.importTrainedData]).
         */
        fun importTrainedData(context: Context, fileName: String, bytes: ByteArray, sha256: String? = null): String =
            Tessdata.importTrainedData(context.filesDir, fileName, bytes, sha256)
    }
}
