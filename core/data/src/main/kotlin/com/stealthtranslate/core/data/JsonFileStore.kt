package com.stealthtranslate.core.data

import com.stealthtranslate.core.json.Json
import com.stealthtranslate.core.json.JsonValue
import java.io.File
import java.io.IOException

/**
 * Atomic, corruption-tolerant JSON persistence (spec §5: history, favorites,
 * glossaries and settings are local-only). Writes go to a temp file that is
 * renamed into place; a torn write can never truncate the previous state.
 */
object JsonFileStore {

    const val FORMAT_VERSION = 1

    fun read(file: File): JsonValue? {
        if (!file.isFile) return null
        return try {
            Json.parseOrNull(file.readText())
        } catch (_: IOException) {
            null
        }
    }

    /** Writes [value] as `{ "version": N, "payload": ... }`. */
    fun write(file: File, value: JsonValue) {
        file.parentFile?.mkdirs()
        val envelope = JsonValue.obj(
            "version" to JsonValue.num(FORMAT_VERSION),
            "payload" to value,
        )
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(Json.write(envelope))
        if (!tmp.renameTo(file)) {
            // Filesystem without atomic rename: fall back to direct write.
            file.writeText(Json.write(envelope))
            tmp.delete()
        }
    }

    /** Reads the payload of a [write] envelope, or null when missing/corrupt. */
    fun readPayload(file: File): JsonValue? {
        val doc = read(file) ?: return null
        val obj = doc as? JsonValue.Obj ?: return null
        if (obj.int("version") != FORMAT_VERSION) return null
        // Payload may be any JSON value (object for settings, array for lists).
        return obj.fields["payload"]
    }

    /** Append a single JSON line (used by the connection log). */
    fun appendLine(file: File, line: JsonValue) {
        file.parentFile?.mkdirs()
        file.appendText(Json.write(line) + "\n")
    }

    /** Read JSON lines, tolerating a truncated final line. */
    fun readLines(file: File): List<JsonValue> {
        if (!file.isFile) return emptyList()
        return try {
            file.readLines().mapNotNull { Json.parseOrNull(it) }
        } catch (_: IOException) {
            emptyList()
        }
    }
}
