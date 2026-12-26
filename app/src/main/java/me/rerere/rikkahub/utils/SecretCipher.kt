package me.rerere.rikkahub.utils

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretStringCodec {
    fun encrypt(plaintext: String): String
    fun decrypt(value: String): String
    fun isEncrypted(value: String): Boolean
}

/**
 * Encrypts sensitive strings (API keys, OAuth tokens, GitHub PAT, SSH credentials, passwords)
 * using a non-exportable AES-256-GCM key stored in Android Keystore.
 *
 * Ciphertext is bound to this device install: uninstalling or restoring to another device
 * invalidates the key, so callers should handle decryption failures cleanly.
 */
object SecretCipher : SecretStringCodec {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "ai_coder_secret_cipher"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val VERSION_PREFIX = "v1:"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    override fun isEncrypted(value: String): Boolean = value.startsWith(VERSION_PREFIX)

    override fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return VERSION_PREFIX + Base64.getEncoder().encodeToString(cipher.iv + ciphertext)
    }

    override fun decrypt(value: String): String {
        if (value.isEmpty()) return ""
        require(isEncrypted(value)) { "Unsupported secret format" }
        val bytes = Base64.getDecoder().decode(value.removePrefix(VERSION_PREFIX))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
        return cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).toString(Charsets.UTF_8)
    }

    fun decryptOrNull(value: String): String? = runCatching { decrypt(value) }.getOrNull()

    @Synchronized
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }
}
