package com.stealthtranslate.core.data

import com.stealthtranslate.core.json.JsonValue
import java.io.File
import java.util.UUID

/** One stored translation (spec §5). Never leaves the device. */
data class HistoryEntry(
    val id: String,
    val timestampMs: Long,
    val sourceCode: String,
    val targetCode: String,
    val input: String,
    val output: String,
    val engine: String,
)

interface HistoryRepository {
    fun add(entry: HistoryEntry)
    fun recent(limit: Int): List<HistoryEntry>
    fun search(query: String, limit: Int = 100): List<HistoryEntry>
    fun delete(id: String)
    fun clear()
    fun size(): Int
}

/**
 * File-backed history with a hard cap so the store cannot grow unbounded
 * (spec §14: no auto-download of anything, including history growth).
 */
class FileHistoryRepository(
    private val file: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) : HistoryRepository {

    private val lock = Any()

    override fun add(entry: HistoryEntry) = synchronized(lock) {
        val entries = load().toMutableList()
        entries.removeAll { it.id == entry.id }
        entries.add(0, entry)
        while (entries.size > maxEntries) entries.removeAt(entries.size - 1)
        save(entries)
    }

    override fun recent(limit: Int): List<HistoryEntry> = synchronized(lock) {
        load().take(limit.coerceAtLeast(0))
    }

    override fun search(query: String, limit: Int): List<HistoryEntry> = synchronized(lock) {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val lower = q.lowercase()
        load().asSequence()
            .filter {
                it.input.lowercase().contains(lower) || it.output.lowercase().contains(lower)
            }
            .take(limit.coerceAtLeast(0))
            .toList()
    }

    override fun delete(id: String) = synchronized(lock) {
        val entries = load().toMutableList()
        if (entries.removeAll { it.id == id }) save(entries)
    }

    override fun clear() = synchronized(lock) { save(emptyList()) }

    override fun size(): Int = synchronized(lock) { load().size }

    private fun load(): List<HistoryEntry> {
        val payload = JsonFileStore.readPayload(file) as? JsonValue.Arr ?: return emptyList()
        return payload.items.mapNotNull { item ->
            val o = item as? JsonValue.Obj ?: return@mapNotNull null
            val id = o.string("id") ?: return@mapNotNull null
            HistoryEntry(
                id = id,
                timestampMs = o.long("ts") ?: 0L,
                sourceCode = o.string("src") ?: "",
                targetCode = o.string("tgt") ?: "",
                input = o.string("in") ?: "",
                output = o.string("out") ?: "",
                engine = o.string("eng") ?: "",
            )
        }
    }

    private fun save(entries: List<HistoryEntry>) {
        val arr = JsonValue.arr(entries.map { e ->
            JsonValue.obj(
                "id" to JsonValue.str(e.id),
                "ts" to JsonValue.num(e.timestampMs),
                "src" to JsonValue.str(e.sourceCode),
                "tgt" to JsonValue.str(e.targetCode),
                "in" to JsonValue.str(e.input),
                "out" to JsonValue.str(e.output),
                "eng" to JsonValue.str(e.engine),
            )
        })
        JsonFileStore.write(file, arr)
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1000
        fun newId(): String = UUID.randomUUID().toString()
    }
}

/** Standalone favorite (a saved pair), independent of history retention. */
data class FavoriteEntry(
    val id: String,
    val timestampMs: Long,
    val sourceCode: String,
    val targetCode: String,
    val input: String,
    val output: String,
)

interface FavoritesRepository {
    fun add(entry: FavoriteEntry)
    fun remove(id: String)
    fun all(): List<FavoriteEntry>
    fun clear()
}

class FileFavoritesRepository(private val file: File) : FavoritesRepository {

    private val lock = Any()

    override fun add(entry: FavoriteEntry) = synchronized(lock) {
        val entries = load().toMutableList()
        entries.removeAll { it.id == entry.id }
        entries.add(0, entry)
        save(entries)
    }

    override fun remove(id: String) = synchronized(lock) {
        val entries = load().toMutableList()
        if (entries.removeAll { it.id == id }) save(entries)
    }

    override fun all(): List<FavoriteEntry> = synchronized(lock) { load() }

    override fun clear() = synchronized(lock) { save(emptyList()) }

    private fun load(): List<FavoriteEntry> {
        val payload = JsonFileStore.readPayload(file) as? JsonValue.Arr ?: return emptyList()
        return payload.items.mapNotNull { item ->
            val o = item as? JsonValue.Obj ?: return@mapNotNull null
            FavoriteEntry(
                id = o.string("id") ?: return@mapNotNull null,
                timestampMs = o.long("ts") ?: 0L,
                sourceCode = o.string("src") ?: "",
                targetCode = o.string("tgt") ?: "",
                input = o.string("in") ?: "",
                output = o.string("out") ?: "",
            )
        }
    }

    private fun save(entries: List<FavoriteEntry>) {
        JsonFileStore.write(
            file,
            JsonValue.arr(entries.map { e ->
                JsonValue.obj(
                    "id" to JsonValue.str(e.id),
                    "ts" to JsonValue.num(e.timestampMs),
                    "src" to JsonValue.str(e.sourceCode),
                    "tgt" to JsonValue.str(e.targetCode),
                    "in" to JsonValue.str(e.input),
                    "out" to JsonValue.str(e.output),
                )
            }),
        )
    }
}
