package com.stealthtranslate.core.text

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Thin ZIP helper built on java.util.zip (available on Android and the JVM).
 *
 * Keeps entry order and preserves STORED entries (needed for DOCX/XLSX so the
 * output package stays close to the original).
 */
object ZipArchive {

    data class Entry(val name: String, val data: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Entry && other.name == name && other.data.contentEquals(data)

        override fun hashCode(): Int = name.hashCode() * 31 + data.contentHashCode()
    }

    fun read(bytes: ByteArray): List<Entry> {
        val entries = ArrayList<Entry>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                entries.add(Entry(entry.name, out.toByteArray()))
                zip.closeEntry()
            }
        }
        return entries
    }

    fun write(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (entry in entries) {
                val ze = ZipEntry(entry.name)
                // Use DEFLATE for everything: simplest and valid everywhere.
                zip.putNextEntry(ze)
                zip.write(entry.data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun find(entries: List<Entry>, name: String): Entry? =
        entries.firstOrNull { it.name == name || it.name.removeSuffix("/") == name }

    fun replace(entries: List<Entry>, name: String, data: ByteArray): List<Entry> {
        var replaced = false
        val result = entries.map { entry ->
            if (entry.name == name) {
                replaced = true
                Entry(name, data)
            } else entry
        }
        return if (replaced) result else result + Entry(name, data)
    }

    /** CRC32 helper used when writing STORED zip entries manually. */
    fun crc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    fun utf8(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    fun string(data: ByteArray): String = String(data, Charsets.UTF_8)
}
