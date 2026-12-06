package com.stealthtranslate.engine.bergamot

/** Thrown from native code; [code] is a stable machine-readable failure code. */
class BergamotNativeException(val code: String) : RuntimeException(code)

/**
 * Low-level JNI surface for the Bergamot/Marian NMT engine.
 *
 * Text is exchanged as UTF-8 byte arrays (never modified-UTF-8 jstrings) so
 * astral-plane characters survive the boundary intact.
 */
internal object BergamotNative {

    init {
        System.loadLibrary("bergamot_jni")
    }

    external fun nativeCreate(): Long

    /** Incremental: routes already loaded are skipped. */
    external fun nativeLoad(handle: Long, routes: Array<ByteArray>, configs: Array<ByteArray>)

    external fun nativeTranslate(handle: Long, route: ByteArray, text: ByteArray): ByteArray

    external fun nativeClose(handle: Long)

    fun encode(value: String): ByteArray = value.toByteArray(Charsets.UTF_8)

    fun decode(value: ByteArray): String = String(value, Charsets.UTF_8)
}
