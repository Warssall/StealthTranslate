package com.stealthtranslate.engine.remote

import com.stealthtranslate.core.model.TranslationException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

/**
 * Minimal HTTPS JSON transport for remote providers.
 *
 * Security posture (spec §7, §18):
 *  - TLS validation is ALWAYS the system default — no permissive trust
 *    managers, no hostname bypasses, ever.
 *  - Plaintext `http://` is accepted only for loopback/private-network hosts
 *    (Ollama, LM Studio, self-hosted LibreTranslate on LAN). Public hosts
 *    must use HTTPS or the call is refused before any bytes are sent.
 *  - Redirects are refused so an API key header can never be replayed to a
 *    different origin.
 *  - Responses are size-capped to bound memory.
 *  - The active connection is kept for [cancel] so an in-flight request can
 *    be aborted (disconnect unblocks the reader).
 */
class HttpTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000,
    private val maxResponseBytes: Int = 1_000_000,
) {
    data class HttpResponse(val status: Int, val body: String)

    @Volatile
    private var active: HttpURLConnection? = null

    @Volatile
    var cancelled: Boolean = false
        private set

    fun reset() {
        cancelled = false
    }

    /** Aborts the in-flight request, if any. Thread-safe. */
    fun cancel() {
        cancelled = true
        active?.disconnect()
    }

    @Throws(TranslationException::class)
    fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse {
        if (cancelled) throw TranslationException.Cancelled()
        enforceTransportPolicy(url)

        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        active = conn
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "StealthTranslate/1.0")
            for ((k, v) in headers) conn.setRequestProperty(k, v)

            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val status = conn.responseCode
            if (status in 300..399) {
                throw TranslationException.RemoteFailed(
                    "http", "redirect $status refused (origin change not allowed)",
                )
            }
            val stream: InputStream? = if (status >= 400) conn.errorStream else conn.inputStream
            val text = stream?.use { readCapped(it) } ?: ""
            if (cancelled) throw TranslationException.Cancelled()
            return HttpResponse(status, text)
        } catch (e: TranslationException) {
            throw e
        } catch (e: IOException) {
            if (cancelled) throw TranslationException.Cancelled()
            throw TranslationException.RemoteFailed("http", e.message ?: e.javaClass.simpleName)
        } finally {
            active = null
            conn.disconnect()
        }
    }

    private fun readCapped(stream: InputStream): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            if (out.size() + n > maxResponseBytes) {
                throw TranslationException.RemoteFailed("http", "response exceeds $maxResponseBytes bytes")
            }
            out.write(buffer, 0, n)
        }
        return out.toString("UTF-8")
    }

    companion object {
        /** Public hosts require TLS; cleartext only for loopback/RFC1918. */
        fun enforceTransportPolicy(url: String) {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase() ?: ""
            if (scheme == "https") return
            if (scheme != "http") {
                throw TranslationException.RemoteDenied("unsupported scheme: $scheme")
            }
            val host = uri.host ?: throw TranslationException.RemoteDenied("missing host")
            if (!isPrivateOrLoopback(host)) {
                throw TranslationException.RemoteDenied(
                    "TLS required for public hosts (got http://$host)",
                )
            }
        }

        fun isPrivateOrLoopback(host: String): Boolean {
            val h = host.lowercase()
            if (h == "localhost" || h == "::1" || h == "[::1]") return true
            // Literal IP check.
            val parts = h.split('.')
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
            }
            // Best effort for hostnames: resolve and re-check (LAN names like
            // "nas.local" that point at private addresses).
            return try {
                val addrs = InetAddress.getAllByName(h)
                addrs.isNotEmpty() && addrs.all { addr ->
                    val bytes = addr.address
                    if (bytes.size != 4) return@all addr.isLoopbackAddress
                    val a = bytes[0].toInt() and 0xFF
                    val b = bytes[1].toInt() and 0xFF
                    a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
                }
            } catch (_: Exception) {
                false // cannot resolve -> not provably private -> refuse cleartext
            }
        }
    }
}
