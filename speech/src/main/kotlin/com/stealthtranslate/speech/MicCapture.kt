package com.stealthtranslate.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Microphone capture for ASR: 16 kHz mono PCM16 frames pushed to [Listener].
 * Requires RECORD_AUDIO granted by the caller (app layer). Cancel stops the
 * loop promptly; [close] releases the recorder.
 */
class MicCapture(
    private val listener: Listener,
    private val sampleRate: Int = VoskAsr.SAMPLE_RATE,
) {
    interface Listener {
        /** PCM16 little-endian mono samples. Called on the capture thread. */
        fun onFrame(pcm: ByteArray, length: Int)

        /** Root-mean-square of the frame in [0..1] (energy gate for endpointing). */
        fun onRms(rms: Double)

        fun onError(detail: String)
    }

    private val running = AtomicBoolean(false)
    @Volatile private var thread: Thread? = null
    private var recorder: AudioRecord? = null

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        thread = Thread({
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                val bufSize = maxOf(minBuf, sampleRate / 5 * 2) // >=200 ms
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize,
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    rec.release()
                    running.set(false)
                    listener.onError("AudioRecord not initialized (permission or busy)")
                    return@Thread
                }
                recorder = rec
                rec.startRecording()
                val frame = ByteArray(bufSize)
                while (running.get()) {
                    val n = rec.read(frame, 0, frame.size)
                    if (n > 0) {
                        listener.onFrame(frame.copyOf(n), n)
                        listener.onRms(rms16(frame, n))
                    } else if (n < 0) {
                        listener.onError("AudioRecord read error $n")
                        break
                    }
                }
                runCatching { rec.stop() }
                rec.release()
            } catch (t: Throwable) {
                listener.onError(t.message ?: "capture failed")
            } finally {
                recorder = null
                running.set(false)
            }
        }, "stealth-mic").apply {
            isDaemon = true
            start()
        }
    }

    fun cancel() {
        running.set(false)
        thread?.join(500)
        thread = null
    }

    private fun rms16(frame: ByteArray, length: Int): Double {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < length) {
            val sample = (frame[i].toInt() and 0xFF) or (frame[i + 1].toInt() shl 8)
            val signed = if (sample > 32767) sample - 65536 else sample
            sum += (signed / 32768.0) * (signed / 32768.0)
            count++
            i += 2
        }
        return if (count == 0) 0.0 else kotlin.math.sqrt(sum / count)
    }
}
