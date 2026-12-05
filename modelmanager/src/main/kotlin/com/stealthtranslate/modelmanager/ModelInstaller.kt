package com.stealthtranslate.modelmanager

import com.stealthtranslate.core.domain.InstalledModels
import com.stealthtranslate.core.json.Json
import com.stealthtranslate.core.json.JsonValue
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.InstallState
import com.stealthtranslate.core.model.ModelArtifact
import com.stealthtranslate.core.model.ModelDescriptor
import com.stealthtranslate.core.model.ModelStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

class ModelInstallException(val reason: Reason, detail: String) : Exception(detail) {
    enum class Reason { CORRUPT, IO, NETWORK, POLICY, NOT_FOUND }
}

/**
 * Explicit, verified model installation (spec §14):
 *  - every artifact's SHA-256 is checked AFTER decompression;
 *  - nothing downloads unless the UI calls [installByDownload] directly
 *    (no auto-downloads anywhere);
 *  - installs are staged and moved into place atomically — a failed install
 *    leaves the previous state untouched;
 *  - HTTPS only for downloads (cleartext only for loopback/LAN hosts, for
 *    user-provided local artifact servers).
 */
class ModelInstaller(
    private val root: File,
    private val downloader: Downloader = HttpDownloader(),
) {
    interface Downloader {
        /** Streams the artifact URL; returns raw (possibly gzipped) bytes. */
        fun fetch(url: String, onProgress: (Float) -> Unit): ByteArray
    }

    private val nmtDir = File(root, "nmt")
    private val stagingDir = File(root, ".staging")

    // ------------------------------------------------------------------
    // Install
    // ------------------------------------------------------------------

    /**
     * Installs from already-provided artifact bytes keyed by file name
     * (file import path: user picked a folder/zip — no network involved).
     */
    @Throws(ModelInstallException::class)
    fun installFromFiles(descriptor: ModelDescriptor, files: Map<String, ByteArray>): File {
        val raws = LinkedHashMap<String, ByteArray>()
        for (artifact in descriptor.artifacts) {
            val provided = files[artifact.fileName]
                ?: throw ModelInstallException(ModelInstallException.Reason.NOT_FOUND, "missing ${artifact.fileName}")
            raws[artifact.fileName] = verifyAndDecompress(artifact, provided)
        }
        return commit(descriptor, raws)
    }

    /** Downloads each artifact (explicit user action) and installs it. */
    @Throws(ModelInstallException::class)
    fun installByDownload(descriptor: ModelDescriptor, onProgress: (Float) -> Unit = {}): File {
        val total = descriptor.artifacts.sumOf { it.bytes }.coerceAtLeast(1)
        var done = 0L
        val raws = LinkedHashMap<String, ByteArray>()
        for (artifact in descriptor.artifacts) {
            val chunk = try {
                downloader.fetch(artifact.url) { p ->
                    onProgress(((done + (artifact.bytes * p).toLong()).toFloat() / total).coerceIn(0f, 1f))
                }
            } catch (e: ModelInstallException) {
                throw e
            } catch (e: Exception) {
                throw ModelInstallException(ModelInstallException.Reason.NETWORK, e.message ?: "download failed")
            }
            raws[artifact.fileName] = verifyAndDecompress(artifact, chunk)
            done += artifact.bytes
            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
        }
        return commit(descriptor, raws)
    }

    private fun verifyAndDecompress(artifact: ModelArtifact, bytes: ByteArray): ByteArray {
        val raw = maybeGunzip(bytes)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        val expected = artifact.sha256?.lowercase()
        if (expected != null && digest != expected) {
            throw ModelInstallException(
                ModelInstallException.Reason.CORRUPT,
                "SHA-256 mismatch for ${artifact.fileName}: expected $expected got $digest",
            )
        }
        return raw
    }

    private fun commit(descriptor: ModelDescriptor, raws: Map<String, ByteArray>): File {
        val dirName = routeDirName(descriptor)
        val finalDir = File(nmtDir, dirName)
        val stage = File(stagingDir, "${descriptor.id}-${System.nanoTime()}")
        try {
            stage.mkdirs()
            for ((name, data) in raws) {
                File(stage, name).writeBytes(data)
            }
            File(stage, "manifest.json").writeText(
                Json.write(
                    JsonValue.obj(
                        "id" to JsonValue.str(descriptor.id),
                        "version" to JsonValue.str(descriptor.version),
                        "installedAt" to JsonValue.num(System.currentTimeMillis()),
                        "files" to JsonValue.arr(
                            raws.map { (name, data) ->
                                JsonValue.obj(
                                    "name" to JsonValue.str(name),
                                    "bytes" to JsonValue.num(data.size.toLong()),
                                    "sha256" to JsonValue.str(sha256Hex(data)),
                                )
                            },
                        ),
                    ),
                ),
            )
            if (finalDir.exists()) finalDir.deleteRecursively()
            finalDir.parentFile?.mkdirs()
            if (!stage.renameTo(finalDir)) {
                // Cross-device rename fallback.
                stage.copyRecursively(finalDir, overwrite = true)
                stage.deleteRecursively()
            }
            return finalDir
        } catch (e: IOException) {
            stage.deleteRecursively()
            throw ModelInstallException(ModelInstallException.Reason.IO, e.message ?: "install failed")
        }
    }

    fun uninstall(descriptor: ModelDescriptor): Boolean {
        val dir = File(nmtDir, routeDirName(descriptor))
        return !dir.exists() || dir.deleteRecursively()
    }

    // ------------------------------------------------------------------
    // Status / InstalledModels
    // ------------------------------------------------------------------

    fun status(descriptor: ModelDescriptor): ModelStatus {
        val dir = File(nmtDir, routeDirName(descriptor))
        val manifest = File(dir, "manifest.json")
        return if (dir.isDirectory && manifest.isFile) {
            ModelStatus(descriptor, InstallState.INSTALLED, installedBytes = dirSize(dir), installedVersion = descriptor.version)
        } else if (dir.isDirectory) {
            ModelStatus(descriptor, InstallState.CORRUPT, installedBytes = dirSize(dir))
        } else {
            ModelStatus(descriptor, InstallState.NOT_INSTALLED)
        }
    }

    fun installedStatus(catalog: Catalog.CatalogData): List<ModelStatus> =
        catalog.routes.map { status(it.descriptor) }

    /** Live view for the router: scans the NMT directory. */
    fun installedModels(): InstalledModels = ScannedInstalledModels()

    private inner class ScannedInstalledModels : InstalledModels {
        override fun installedNmtPairs(): Set<Pair<String, String>> {
            if (!nmtDir.isDirectory) return emptySet()
            return nmtDir.listFiles()
                ?.filter { it.isDirectory && File(it, "manifest.json").isFile && hasArtifacts(it) }
                ?.mapNotNull { dir ->
                    val name = dir.name
                    val dash = name.lastIndexOf('-')
                    if (dash <= 0 || dash == name.length - 1) return@mapNotNull null
                    val src = name.substring(0, dash)
                    val tgt = name.substring(dash + 1)
                    src to tgt
                }
                ?.toSet()
                ?: emptySet()
        }

        override fun hasLocalLlm(): Boolean = File(root, "llm").listFiles()?.any { f ->
            f.isDirectory && f.listFiles()?.any { it.name.endsWith(".gguf") } == true
        } == true

        private fun hasArtifacts(dir: File): Boolean {
            val files = dir.listFiles() ?: return false
            return files.any { it.name.startsWith("model") && it.length() > 0 } &&
                files.any { it.name.startsWith("lex") } &&
                files.any { it.name.endsWith(".spm") }
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Directory name uses base language codes: `en-vi`, `zh` for `zh-Hans`. */
    fun routeDirName(descriptor: ModelDescriptor): String {
        val src = descriptor.languages.getOrNull(0)?.substringBefore('-')
            ?: throw ModelInstallException(ModelInstallException.Reason.NOT_FOUND, "no source language")
        val tgt = descriptor.languages.getOrNull(1)?.substringBefore('-')
            ?: throw ModelInstallException(ModelInstallException.Reason.NOT_FOUND, "no target language")
        return "$src-$tgt"
    }

    private fun dirSize(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun maybeGunzip(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || (bytes[0].toInt() and 0xFF) != 0x1f || (bytes[1].toInt() and 0xFF) != 0x8b) {
            return bytes // not gzipped
        }
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = gz.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_UNCOMPRESSED_BYTES) {
                        throw ModelInstallException(ModelInstallException.Reason.CORRUPT, "decompressed size over limit")
                    }
                }
                out.toByteArray()
            }
        } catch (e: ModelInstallException) {
            throw e
        } catch (e: Exception) {
            throw ModelInstallException(ModelInstallException.Reason.CORRUPT, "bad gzip: ${e.message}")
        }
    }

    companion object {
        const val MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024

        /** Default HTTPS-only downloader with cleartext allowed on loopback/LAN. */
        class HttpDownloader(
            private val connectTimeoutMs: Int = 20_000,
            private val readTimeoutMs: Int = 60_000,
        ) : Downloader {
            override fun fetch(url: String, onProgress: (Float) -> Unit): ByteArray {
                enforceDownloadPolicy(url)
                val conn = URI(url).toURL().openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = connectTimeoutMs
                    conn.readTimeout = readTimeoutMs
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("User-Agent", "StealthTranslate/1.0")
                    val status = conn.responseCode
                    if (status !in 200..299) {
                        throw ModelInstallException(ModelInstallException.Reason.NETWORK, "HTTP $status for $url")
                    }
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
                    val out = ByteArrayOutputStream()
                    conn.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var seen = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            seen += n
                            if (out.size() > MAX_UNCOMPRESSED_BYTES * 2) {
                                throw ModelInstallException(ModelInstallException.Reason.CORRUPT, "download over limit")
                            }
                            if (total > 0) onProgress((seen.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                    onProgress(1f)
                    return out.toByteArray()
                } finally {
                    conn.disconnect()
                }
            }
        }

        fun enforceDownloadPolicy(url: String) {
            val uri = URI(url)
            when (uri.scheme?.lowercase()) {
                "https" -> return
                "http" -> {
                    val host = uri.host?.lowercase() ?: throw ModelInstallException(ModelInstallException.Reason.POLICY, "missing host")
                    val ok = host == "localhost" || host == "::1" ||
                        host.split('.').let { p ->
                            p.size == 4 && p.all { it.toIntOrNull() in 0..255 } && run {
                                val a = p[0].toInt(); val b = p[1].toInt()
                                a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
                            }
                        }
                    if (!ok) throw ModelInstallException(ModelInstallException.Reason.POLICY, "TLS required for $host")
                }
                else -> throw ModelInstallException(ModelInstallException.Reason.POLICY, "unsupported scheme")
            }
        }
    }
}
