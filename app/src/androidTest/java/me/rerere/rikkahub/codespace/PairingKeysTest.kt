package me.rerere.rikkahub.codespace

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class PairingKeysTest {
    @Test
    fun rsaOaepSha256Mgf1Sha1RoundTripSucceeds() {
        val pem = PairingKeys.publicKeyPem()
        assertTrue(pem.startsWith("-----BEGIN PUBLIC KEY-----"))
        assertTrue(pem.trimEnd().endsWith("-----END PUBLIC KEY-----"))

        val secret = """{"u":"https://demo.trycloudflare.com","t":"tok_0123456789abcdef0123456789"}"""
            .toByteArray(StandardCharsets.UTF_8)
        val encryptedB64 = PairingKeys.encryptForTest(secret)
        val decrypted = PairingKeys.decrypt(encryptedB64)
        assertArrayEquals(secret, decrypted)
    }
}
