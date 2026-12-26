package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.utils.SecretStringCodec
import java.util.Base64

internal object TestSecretCodec : SecretStringCodec {
    private const val PREFIX = "v1:test:"

    override fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    override fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val reversed = plaintext.toByteArray(Charsets.UTF_8).reversedArray()
        return PREFIX + Base64.getEncoder().encodeToString(reversed)
    }

    override fun decrypt(value: String): String {
        if (value.isEmpty()) return ""
        require(isEncrypted(value)) { "Expected test ciphertext" }
        val bytes = Base64.getDecoder().decode(value.removePrefix(PREFIX))
        return bytes.reversedArray().toString(Charsets.UTF_8)
    }
}
