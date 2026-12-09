package com.stealthtranslate.engine.llama

/**
 * JNI surface of the llama.cpp engine (third_party/llama.cpp @ v1.1.1).
 * All methods are blocking; callers marshal onto background threads.
 */
object LlamaNative {

    init {
        System.loadLibrary("stealth_llama_jni")
    }

    /** Initializes the llama backend once per process. */
    external fun nativeInit()

    /**
     * Loads a GGUF model and creates a context.
     * @throws LlamaNativeException with code model_missing|load_failed|context_failed|invalid_input
     */
    external fun nativeLoad(modelPath: String, nCtx: Int, nThreads: Int, nGpuLayers: Int): Long

    /**
     * Formats the prompt (chat template when the model defines one), runs a
     * single generation and returns the raw model output.
     * @throws LlamaNativeException busy|not_loaded|cancelled|decode_failed|invalid_input
     */
    external fun nativeTranslate(
        handle: Long,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
    ): String

    /** Requests cooperative cancellation of an in-flight generation. */
    external fun nativeCancel(handle: Long)

    /** Releases the model and context (waits briefly for a running generation). */
    external fun nativeUnload(handle: Long)

    /** Frees the process-wide backend (optional; safe to call at shutdown). */
    external fun nativeShutdown()
}

class LlamaNativeException(val code: String) : RuntimeException("llama native error: $code")
