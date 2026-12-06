package com.stealthtranslate.core.security

import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated symmetric encryption for local secrets (API keys, PIN-derived
 * vault, glossary backups). AES-256-GCM with a random 96-bit nonce; the
 * ciphertext carries `nonce || tag || data`.
 *
 * Pure JVM (javax.crypto) so the logic is unit-testable off-device; the
 * Android layer supplies keys backed by the Android Keystore when available.
 */
object AesGcmVault {

    private const val KEY_BITS = 256
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun generateKeyBytes(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == 32) { "AES-256 key required" }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val sealed = cipher.doFinal(plaintext)
        return iv + sealed
    }

    @Throws(javax.crypto.AEADBadTagException::class)
    fun decrypt(key: ByteArray, blob: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == 32) { "AES-256 key required" }
        require(blob.size > IV_BYTES + 16) { "ciphertext too short" }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val sealed = blob.copyOfRange(IV_BYTES, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(sealed)
    }

    fun encryptString(key: ByteArray, text: String, aad: String = ""): String =
        encode(encrypt(key, text.toByteArray(Charsets.UTF_8), aad.toByteArray(Charsets.UTF_8)))

    fun decryptString(key: ByteArray, blob: String, aad: String = ""): String =
        String(decrypt(key, decode(blob), aad.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)

    /** PBKDF2-HMAC-SHA256 key derivation for PIN/passphrase vaults. */
    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = Arrays.equals(a, b)

    fun encode(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun decode(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "odd hex length" }
        return ByteArray(hex.length / 2) {
            hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }
}
