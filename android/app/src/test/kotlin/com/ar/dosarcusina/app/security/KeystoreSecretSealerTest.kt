package com.ar.dosarcusina.app.security

import com.ar.dosarcusina.app.ai.KeyCipher
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.security.SecretFieldError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException

class KeystoreSecretSealerTest {
    @Test
    fun `round-trips plain secret with sealed prefix and distinct ciphertexts`() {
        val sealer = KeystoreSecretSealer.ephemeral()
        val first = sealer.seal("123456")
        val second = sealer.seal("123456")
        assertTrue(SealedText.isSealed(first))
        assertTrue(SealedText.isSealed(second))
        assertNotEquals(first, second)
        assertEquals("123456", sealer.open(first))
        assertEquals("123456", sealer.open(second))
    }

    @Test
    fun `opening with a different key throws Unreadable with Android wording`() {
        val first = KeystoreSecretSealer.ephemeral()
        val second = KeystoreSecretSealer.ephemeral()
        val sealed = first.seal("9876")
        val error = assertThrows(SecretFieldError.Unreadable::class.java) {
            second.open(sealed)
        }
        val msg = SaveFailureWording.message(error, formKept = false)
        assertTrue(msg.contains("alt telefon"))
        assertTrue(msg.contains("Editează"))
    }

    @Test
    fun `rejects non-sealed or corrupt payload as Unreadable`() {
        val sealer = KeystoreSecretSealer.ephemeral()
        assertThrows(SecretFieldError.Unreadable::class.java) { sealer.open("1234") }
        assertThrows(SecretFieldError.Unreadable::class.java) { sealer.open(SealedText.PREFIX + "%%%not-base64%%%") }
    }

    @Test
    fun `cipher failure on seal throws KeyUnavailable`() {
        val broken = CipherSecretSealer(
            object : KeyCipher {
                override fun encrypt(plain: ByteArray): ByteArray = throw GeneralSecurityException("locked")
                override fun decrypt(blob: ByteArray): ByteArray = throw GeneralSecurityException("locked")
            },
        )
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { broken.seal("1234") }
    }
}
