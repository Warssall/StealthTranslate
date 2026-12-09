package com.stealthtranslate.core.security

import java.io.File
import java.io.IOException

/**
 * Where the 256-bit master key lives. Two implementations:
 *  - [FileKeychainStore]: plain file with owner-only permissions, used in
 *    tests and as a fallback;
 *  - Android Keystore-backed store (app module) which never exports the key.
 */
interface KeychainStore {
    /** Returns an existing key or creates one. */
    @Throws(IOException::class)
    fun getOrCreateKey(): ByteArray

    /** Removes the stored key (factory reset of secrets). */
    fun clear()
}

class FileKeychainStore(private val file: File) : KeychainStore {

    override fun getOrCreateKey(): ByteArray {
        if (file.isFile && file.length() == 32L) {
            return file.readBytes()
        }
        val key = AesGcmVault.generateKeyBytes()
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(key)
        tmp.setReadable(false, false)
        tmp.setWritable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(file)) throw IOException("cannot persist keychain file")
        return key
    }

    override fun clear() {
        if (file.exists()) file.delete()
    }
}

/**
 * Encrypted key-value store for small local secrets (remote API keys, PIN
 * record, privacy toggles that must not be readable in backups as plaintext).
 *
 * File format: `version:1\n<json object of base64-ish hex ciphertexts>` where
 * each value is encrypted with the master key under AAD = key name, so entries
 * cannot be swapped between keys.
 */
class EncryptedFileStore(
    private val file: File,
    keychain: KeychainStore,
) {
    private val key: ByteArray = keychain.getOrCreateKey()
    private val lock = Any()

    fun put(name: String, value: String) = synchronized(lock) {
        val all = loadAll()
        all[name] = AesGcmVault.encryptString(key, value, aad = name)
        saveAll(all)
    }

    fun get(name: String): String? = synchronized(lock) {
        val blob = loadAll()[name] ?: return null
        return try {
            AesGcmVault.decryptString(key, blob, aad = name)
        } catch (_: Exception) {
            null // tampered or wrong key: fail closed
        }
    }

    fun remove(name: String) = synchronized(lock) {
        val all = loadAll()
        if (all.remove(name) != null) saveAll(all)
    }

    fun names(): Set<String> = synchronized(lock) { loadAll().keys.toSet() }

    private fun loadAll(): MutableMap<String, String> {
        if (!file.isFile) return LinkedHashMap()
        return try {
            val text = file.readText()
            if (!text.startsWith("version:1\n")) return LinkedHashMap()
            val body = text.removePrefix("version:1\n")
            val out = LinkedHashMap<String, String>()
            // Minimal line format: name=hex per line (JSON is handled by callers
            // that need structure; secrets store is flat).
            for (line in body.lineSequence()) {
                if ('=' !in line) continue
                out[line.substringBefore('=')] = line.substringAfter('=')
            }
            out
        } catch (_: IOException) {
            LinkedHashMap()
        }
    }

    private fun saveAll(entries: Map<String, String>) {
        file.parentFile?.mkdirs()
        val sb = StringBuilder("version:1\n")
        for ((k, v) in entries) {
            sb.append(k).append('=').append(v).append('\n')
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(sb.toString())
        tmp.setReadable(false, false)
        tmp.setWritable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(file)) {
            file.writeText(sb.toString())
            tmp.delete()
        }
    }
}
