package com.stealthtranslate.core.data

import com.stealthtranslate.core.domain.Glossary
import com.stealthtranslate.core.domain.GlossaryEntry
import com.stealthtranslate.core.json.JsonValue
import com.stealthtranslate.core.model.Languages
import java.io.File

/** Glossary storage (spec §5, §15). Glossaries stay local-only. */
interface GlossaryRepository {
    fun save(glossary: Glossary)
    fun get(id: String): Glossary?
    fun all(): List<Glossary>
    fun delete(id: String)
    fun clear()
}

class FileGlossaryRepository(private val file: File) : GlossaryRepository {

    private val lock = Any()

    override fun save(glossary: Glossary) = synchronized(lock) {
        val items = load().toMutableList()
        items.removeAll { it.id == glossary.id }
        items.add(glossary)
        saveAll(items)
    }

    override fun get(id: String): Glossary? = synchronized(lock) {
        load().firstOrNull { it.id == id }
    }

    override fun all(): List<Glossary> = synchronized(lock) { load() }

    override fun delete(id: String) = synchronized(lock) {
        val items = load().toMutableList()
        if (items.removeAll { it.id == id }) saveAll(items)
    }

    override fun clear() = synchronized(lock) { saveAll(emptyList()) }

    private fun load(): List<Glossary> {
        val payload = JsonFileStore.readPayload(file) as? JsonValue.Arr ?: return emptyList()
        return payload.items.mapNotNull { item ->
            val o = item as? JsonValue.Obj ?: return@mapNotNull null
            val srcCode = o.string("src") ?: return@mapNotNull null
            val tgtCode = o.string("tgt") ?: return@mapNotNull null
            val entries = o.arr("entries")?.mapNotNull { e ->
                val eo = e as? JsonValue.Obj ?: return@mapNotNull null
                val term = eo.string("s") ?: return@mapNotNull null
                val trans = eo.string("t") ?: return@mapNotNull null
                GlossaryEntry(term, trans, eo.bool("cs") ?: false)
            } ?: emptyList()
            Glossary(
                id = o.string("id") ?: return@mapNotNull null,
                name = o.string("name") ?: "",
                sourceLanguage = Languages.find(srcCode) ?: Languages.ENGLISH,
                targetLanguage = Languages.find(tgtCode) ?: Languages.ENGLISH,
                entries = entries,
            )
        }
    }

    private fun saveAll(items: List<Glossary>) {
        JsonFileStore.write(
            file,
            JsonValue.arr(items.map { g ->
                JsonValue.obj(
                    "id" to JsonValue.str(g.id),
                    "name" to JsonValue.str(g.name),
                    "src" to JsonValue.str(g.sourceLanguage.baseCode),
                    "tgt" to JsonValue.str(g.targetLanguage.baseCode),
                    "entries" to JsonValue.arr(g.entries.map { e ->
                        JsonValue.obj(
                            "s" to JsonValue.str(e.source),
                            "t" to JsonValue.str(e.target),
                            "cs" to JsonValue.bool(e.caseSensitive),
                        )
                    }),
                )
            }),
        )
    }
}

/**
 * App settings (privacy toggles, theme, defaults). Typed accessors with
 * defaults; values are stored as JSON scalars so the file stays greppable
 * and testable.
 */
interface SettingsRepository {
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getString(key: String, default: String): String?
    fun putString(key: String, value: String)
    fun getInt(key: String, default: Int): Int
    fun putInt(key: String, value: Int)
    fun clear()
}

class FileSettingsRepository(private val file: File) : SettingsRepository {

    private val lock = Any()

    override fun getBoolean(key: String, default: Boolean): Boolean = synchronized(lock) {
        (load()[key] as? JsonValue.Bool)?.value ?: default
    }

    override fun putBoolean(key: String, value: Boolean) = synchronized(lock) {
        put(key, JsonValue.bool(value))
    }

    override fun getString(key: String, default: String): String? = synchronized(lock) {
        (load()[key] as? JsonValue.Str)?.value ?: default
    }

    override fun putString(key: String, value: String) = synchronized(lock) {
        put(key, JsonValue.str(value))
    }

    override fun getInt(key: String, default: Int): Int = synchronized(lock) {
        (load()[key] as? JsonValue.Num)?.value?.toInt() ?: default
    }

    override fun putInt(key: String, value: Int) = synchronized(lock) {
        put(key, JsonValue.num(value))
    }

    override fun clear() = synchronized(lock) { JsonFileStore.write(file, JsonValue.obj()) }

    private fun load(): Map<String, JsonValue> {
        val obj = JsonFileStore.readPayload(file) as? JsonValue.Obj ?: return emptyMap()
        return obj.fields
    }

    private fun put(key: String, value: JsonValue) {
        val all = LinkedHashMap(load())
        all[key] = value
        JsonFileStore.write(file, JsonValue.Obj(all))
    }
}

/**
 * Local connection log for the Privacy & Security center (spec §12):
 * records that an engine ran and how much data moved, NEVER the text.
 * Append-only JSON lines so a crash cannot rewrite earlier entries.
 */
data class ConnectionEvent(
    val timestampMs: Long,
    val engine: String,
    val bytesIn: Long,
    val bytesOut: Long,
    val durationMs: Long,
    val outcome: String,
)

interface ConnectionLog {
    fun record(event: ConnectionEvent)
    fun recent(limit: Int = 100): List<ConnectionEvent>
    fun clear()
}

class FileConnectionLog(private val file: File) : ConnectionLog {

    private val lock = Any()

    override fun record(event: ConnectionEvent) = synchronized(lock) {
        JsonFileStore.appendLine(
            file,
            JsonValue.obj(
                "ts" to JsonValue.num(event.timestampMs),
                "eng" to JsonValue.str(event.engine),
                "in" to JsonValue.num(event.bytesIn),
                "out" to JsonValue.num(event.bytesOut),
                "dur" to JsonValue.num(event.durationMs),
                "ok" to JsonValue.str(event.outcome),
            ),
        )
    }

    override fun recent(limit: Int): List<ConnectionEvent> = synchronized(lock) {
        JsonFileStore.readLines(file).asReversed().take(limit).mapNotNull { v ->
            val o = v as? JsonValue.Obj ?: return@mapNotNull null
            ConnectionEvent(
                timestampMs = o.long("ts") ?: 0L,
                engine = o.string("eng") ?: "",
                bytesIn = o.long("in") ?: 0L,
                bytesOut = o.long("out") ?: 0L,
                durationMs = o.long("dur") ?: 0L,
                outcome = o.string("ok") ?: "",
            )
        }
    }

    override fun clear() = synchronized(lock) { if (file.exists()) file.delete() }
}
