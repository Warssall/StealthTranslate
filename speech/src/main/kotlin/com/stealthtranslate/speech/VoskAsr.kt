package com.stealthtranslate.speech

import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline ASR engine wrapping Vosk (spec §9). The model is a directory the
 * user imported (e.g. `vosk-model-small-es-0.15`); nothing is downloaded.
 *
 * Feed 16 kHz mono PCM16 frames via [feed]; results are JSON strings
 * (`{"text": ...}` for finals, `{"partial": ...}` for partials). Instances
 * are NOT thread-safe: call from the capture thread only.
 */
class VoskAsr private constructor(
    private val model: Model,
    private val recognizer: Recognizer,
    val modelPath: String,
) {
    private val closed = AtomicBoolean(false)

    /** Accepts PCM16 little-endian mono samples. Returns true when a FINAL result is ready. */
    fun feed(pcm: ByteArray, offset: Int, length: Int): Boolean {
        if (closed.get()) return false
        return try {
            // vosk-android 0.3.75 exposes acceptWaveForm(data, len) — no offset.
            if (offset == 0 && length == pcm.size) {
                recognizer.acceptWaveForm(pcm, length)
            } else {
                recognizer.acceptWaveForm(pcm.copyOfRange(offset, offset + length), length)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun partialResult(): String = runCatching { recognizer.getPartialResult() }.getOrDefault("""{"partial":""}""")

    fun finalResult(): String = runCatching { recognizer.getResult() }.getOrDefault("""{"text":""}""")

    /** Flushes the current utterance and returns its final text JSON. */
    fun finish(): String = runCatching { recognizer.getFinalResult() }.getOrDefault("""{"text":""}""")

    fun close() {
        if (closed.compareAndSet(false, false)) {
            runCatching { recognizer.close() }
            runCatching { model.close() }
            closed.set(true)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        /** Extracts `"text"` / `"partial"` from a Vosk result JSON without a JSON library. */
        fun textOf(voskJson: String): String {
            val key = if (voskJson.contains("\"partial\"")) "\"partial\"" else "\"text\""
            val at = voskJson.indexOf(key)
            if (at < 0) return ""
            val colon = voskJson.indexOf(':', at)
            if (colon < 0) return ""
            val firstQuote = voskJson.indexOf('"', colon + 1)
            if (firstQuote < 0) return ""
            val sb = StringBuilder()
            var i = firstQuote + 1
            while (i < voskJson.length) {
                val c = voskJson[i]
                if (c == '\\' && i + 1 < voskJson.length) {
                    when (val e = voskJson[i + 1]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> {}
                        '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                        'u' -> if (i + 5 < voskJson.length) {
                            val hex = voskJson.substring(i + 2, i + 6)
                            hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                    i += 2
                    continue
                }
                if (c == '"') break
                sb.append(c)
                i++
            }
            return sb.toString()
        }

        /**
         * Opens a model directory (must contain `am/`, `graph/` etc. as
         * extracted by the user). Returns null when the path is not a model.
         */
        fun open(modelDir: File): VoskAsr? {
            if (!modelDir.isDirectory) return null
            return try {
                runCatching { org.vosk.LibVosk.vosk_set_log_level(-1) }
                val model = Model(modelDir.absolutePath)
                val recognizer = Recognizer(model, SAMPLE_RATE.toFloat())
                VoskAsr(model, recognizer, modelDir.absolutePath)
            } catch (_: Exception) {
                null
            }
        }
    }
}
