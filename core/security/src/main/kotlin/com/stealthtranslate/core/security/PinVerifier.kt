package com.stealthtranslate.core.security

import java.security.SecureRandom

/**
 * PIN storage and verification (spec §12). Pins are never stored in
 * plaintext: PBKDF2-HMAC-SHA256 (600k iterations) over a per-install salt,
 * verified with a constant-time comparison. The resulting verifier blob is
 * safe to persist; it cannot be reversed to the original PIN in reasonable time.
 */
class PinVerifier(
    private val iterations: Int = DEFAULT_ITERATIONS,
) {
    data class PinRecord(val saltHex: String, val verifierHex: String, val iterations: Int)

    fun create(pin: String): PinRecord {
        require(pin.length in MIN_PIN..MAX_PIN) { "PIN must be $MIN_PIN-$MAX_PIN digits" }
        require(pin.all { it.isDigit() }) { "PIN must be digits only" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val verifier = AesGcmVault.deriveKey(pin.toCharArray(), salt, iterations)
        return PinRecord(AesGcmVault.encode(salt), AesGcmVault.encode(verifier), iterations)
    }

    fun verify(pin: String, record: PinRecord): Boolean {
        if (pin.length !in MIN_PIN..MAX_PIN) return false
        val salt = try {
            AesGcmVault.decode(record.saltHex)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val expected = try {
            AesGcmVault.decode(record.verifierHex)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val actual = AesGcmVault.deriveKey(pin.toCharArray(), salt, record.iterations)
        return AesGcmVault.constantTimeEquals(expected, actual)
    }

    companion object {
        const val MIN_PIN = 4
        const val MAX_PIN = 8
        const val DEFAULT_ITERATIONS = 600_000
    }
}
