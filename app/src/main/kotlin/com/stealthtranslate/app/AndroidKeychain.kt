package com.stealthtranslate.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.stealthtranslate.core.security.AesGcmVault
import com.stealthtranslate.core.security.KeychainStore
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Master-key storage backed by the Android Keystore (spec §12): a random
 * 256-bit data key is wrapped by a non-exportable Keystore AES key, so the
 * secret itself never rests in plaintext on disk. Used by [EncryptedFileStore]
 * for API keys and the PIN record.
 */
class AndroidKeychain(context: Context) : KeychainStore {

    private val wrapFile = File(context.filesDir, "master.wrap")

    @Synchronized
    override fun getOrCreateKey(): ByteArray {
        if (wrapFile.isFile && wrapFile.length() > 16) {
            runCatching { return unwrap(wrapFile.readBytes()) }
            // Corrupt/undecryptable (e.g. keystore wiped): fall through and rewrap.
        }
        val fresh = AesGcmVault.generateKeyBytes()
        wrapFile.writeBytes(wrap(fresh))
        return fresh
    }

    @Synchronized
    override fun clear() {
        if (wrapFile.exists()) wrapFile.delete()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        }
    }

    private fun keystoreCipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")

    private fun wrappingKey(): java.security.Key {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!ks.containsAlias(KEY_ALIAS)) {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }
        return ks.getKey(KEY_ALIAS, null) as java.security.Key
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val cipher = keystoreCipher()
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        return iv + sealed
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val sealed = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = keystoreCipher()
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(sealed)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "stealthtranslate_master_key"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
