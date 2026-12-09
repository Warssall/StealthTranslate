package com.stealthtranslate.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * System TTS wrapper for read-aloud and conversation replies (spec §9).
 *
 * Uses whatever TTS engine the device provides. On de-Googled systems
 * (GrapheneOS/LineageOS) NO engine may be installed — [State.ENGINE_MISSING]
 * tells the user to install an offline TTS engine (e.g. a local Voices
 * pack); we never bundle or download one.
 */
class SystemTts(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onEngineMissing()
        fun onUtteranceDone(utteranceId: String)
        fun onUtteranceError(utteranceId: String)
    }

    enum class State { INITIALIZING, READY, ENGINE_MISSING }

    private var tts: TextToSpeech? = null
    @Volatile var state: State = State.INITIALIZING
        private set
    private var pending: Pair<String, Locale>? = null
    private val callbacks = ConcurrentHashMap<String, (Boolean) -> Unit>()

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine == null) {
                    state = State.ENGINE_MISSING
                    listener.onEngineMissing()
                } else {
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) {}
                        override fun onDone(utteranceId: String) {
                            callbacks.remove(utteranceId)?.invoke(true)
                            listener.onUtteranceDone(utteranceId)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String) {
                            callbacks.remove(utteranceId)?.invoke(false)
                            listener.onUtteranceError(utteranceId)
                        }
                        override fun onError(utteranceId: String, errorCode: Int) {
                            callbacks.remove(utteranceId)?.invoke(false)
                            listener.onUtteranceError(utteranceId)
                        }
                    })
                    state = State.READY
                    listener.onReady()
                    pending?.let { (text, locale) -> speakNow(text, locale) }
                    pending = null
                }
            } else {
                state = State.ENGINE_MISSING
                listener.onEngineMissing()
            }
        }
    }

    /** Speaks [text]; when called before init completes, it is queued. */
    fun speak(text: String, locale: Locale, utteranceId: String, onDone: ((Boolean) -> Unit)? = null) {
        onDone?.let { callbacks[utteranceId] = it }
        val engine = tts
        if (engine == null || state != State.READY) {
            pending = text to locale
            return
        }
        speakNow(text, locale, utteranceId)
    }

    private fun speakNow(text: String, locale: Locale, utteranceId: String? = null) {
        val engine = tts ?: return
        engine.language = locale
        engine.setSpeechRate(1.0f)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId ?: "utt-${System.nanoTime()}")
    }

    /** True when the device has a TTS engine that can serve [locale]. */
    fun isLocaleAvailable(locale: Locale): Boolean {
        val engine = tts ?: return false
        return engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        state = State.ENGINE_MISSING
    }
}
