package com.stealthtranslate.speech

/**
 * Endpointing for conversation mode (spec §9): decides when the user has
 * finished speaking so the app can translate and reply, then re-arm for the
 * next turn. Pure state machine over ASR events + silence timing — fully
 * unit-testable without a microphone.
 *
 * Events:
 *  - [onPartial]     — interim hypothesis (speech still going);
 *  - [onFinal]       — final result for a segment (Vosk `finalResult`);
 *  - [onSilenceTick] — elapsed milliseconds of continuous silence;
 *  - [onSpeechLevel] — mic RMS in [0..1] (optional energy gate).
 *
 * The detector emits [Event.END_OF_UTTERANCE] once per utterance when:
 *  - a final result exists, AND
 *  - silence ≥ [silenceEndMs] (or [maxUtteranceMs] reached while speaking), AND
 *  - the utterance lasted ≥ [minUtteranceMs] (rejects coughs/noise).
 */
class TurnDetector(
    private val silenceEndMs: Int = 700,
    private val minUtteranceMs: Int = 300,
    private val maxUtteranceMs: Int = 15_000,
    private val speechRmsThreshold: Double = 0.02,
) {
    enum class State { IDLE, SPEECH, CANDIDATE }
    enum class Event { START_OF_UTTERANCE, END_OF_UTTERANCE }

    var state: State = State.IDLE
        private set

    private var speechStartedAtMs: Long = -1
    private var lastSpeechAtMs: Long = -1
    private var sawFinal: Boolean = false
    private var lastFinalText: String = ""
    private var pendingEvents = ArrayDeque<Event>()

    /** Milliseconds of utterance so far (0 when idle). */
    fun utteranceDurationMs(nowMs: Long): Long =
        if (speechStartedAtMs < 0) 0 else (nowMs - speechStartedAtMs).coerceAtLeast(0)

    fun lastFinal(): String = lastFinalText

    /** Drain events emitted since the last call. */
    fun drainEvents(): List<Event> {
        val out = pendingEvents.toList()
        pendingEvents.clear()
        return out
    }

    fun onPartial(nowMs: Long) {
        ensureStarted(nowMs)
        lastSpeechAtMs = nowMs
        if (state == State.CANDIDATE) state = State.SPEECH
    }

    fun onFinal(text: String, nowMs: Long) {
        ensureStarted(nowMs)
        lastSpeechAtMs = nowMs
        sawFinal = true
        lastFinalText = text.trim()
        if (state != State.IDLE) state = State.CANDIDATE
        // Ending requires a FOLLOWING silence tick: a final segment is not
        // proof that the user stopped talking (they may keep going).
    }

    fun onSilenceTick(nowMs: Long, silenceMs: Int) {
        if (state == State.IDLE) return
        maybeEnd(nowMs, silenceMs)
    }

    fun onSpeechLevel(nowMs: Long, rms: Double) {
        if (rms >= speechRmsThreshold) {
            ensureStarted(nowMs)
            lastSpeechAtMs = nowMs
            if (state == State.CANDIDATE) state = State.SPEECH
        } else {
            // Energy below gate counts as silence for endpointing.
            if (state != State.IDLE && lastSpeechAtMs >= 0) {
                val silent = (nowMs - lastSpeechAtMs).toInt()
                maybeEnd(nowMs, silent)
            }
        }
    }

    /** Hard reset (user cancelled, engine restarted). */
    fun reset() {
        state = State.IDLE
        speechStartedAtMs = -1
        lastSpeechAtMs = -1
        sawFinal = false
        lastFinalText = ""
        pendingEvents.clear()
    }

    private fun ensureStarted(nowMs: Long) {
        if (state == State.IDLE) {
            state = State.SPEECH
            speechStartedAtMs = nowMs
            lastSpeechAtMs = nowMs
            sawFinal = false
            lastFinalText = ""
            pendingEvents.addLast(Event.START_OF_UTTERANCE)
        }
    }

    private fun maybeEnd(nowMs: Long, silenceMs: Int) {
        if (state == State.IDLE || speechStartedAtMs < 0) return
        val activeMs = if (lastSpeechAtMs >= speechStartedAtMs) {
            lastSpeechAtMs - speechStartedAtMs
        } else {
            0
        }
        val wallMs = nowMs - speechStartedAtMs
        val silenceDone = silenceMs >= silenceEndMs
        val overMax = wallMs >= maxUtteranceMs
        if (!silenceDone && !overMax) return
        val hasContent = sawFinal && lastFinalText.isNotEmpty()
        if (activeMs >= minUtteranceMs && hasContent) {
            pendingEvents.addLast(Event.END_OF_UTTERANCE)
            state = State.IDLE
            speechStartedAtMs = -1
            lastSpeechAtMs = -1
            sawFinal = false
        } else {
            // Too short / nothing recognised — drop the utterance silently.
            reset()
        }
    }
}
