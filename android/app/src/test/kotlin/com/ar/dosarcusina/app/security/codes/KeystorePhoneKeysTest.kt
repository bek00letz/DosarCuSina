package com.ar.dosarcusina.app.security.codes

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException

/**
 * What the phone's Keystore says when it refuses a key: a key it took back is lost, and so is any key the
 * unlock opens once the phone has no screen lock; a moment's failure of the Keystore is passing, and only
 * a refused size lets the smaller key be tried. A key the cipher refuses for good
 * (`KeyPermanentlyInvalidatedException`, only on a phone) is pinned by the phone tests.
 */
class KeystorePhoneKeysTest {
    @Test
    fun `a key refused as it loads with no cause is one the phone took back`() {
        assertTrue(KeystorePhoneKeys.isLost(UnrecoverableKeyException("Failed to obtain information about key")))
    }

    @Test
    fun `a key refused because the key store itself failed is passing, not lost`() {
        val passing = UnrecoverableKeyException("Failed to obtain information about key")
            .apply { initCause(KeyStoreException("System error")) }
        assertFalse(KeystorePhoneKeys.isLost(passing))
        assertFalse(KeystorePhoneKeys.isLost(GeneralSecurityException("Something else")))
    }

    @Test
    fun `a key the unlock opens is gone with the screen lock, without asking the key store`() {
        val noLock = KeystorePhoneKeys(hasScreenLock = { false })
        assertThrows(PhoneKeyLost::class.java) { noLock.opener(PhoneKeyInfo("phone", PhoneKeyKind.UNLOCK, SIZE)) }
        // A key that opens without asking goes to the key store, here none: its refusal is passed on as it
        // is, never as lost (PhoneKeyLost is no GeneralSecurityException).
        assertThrows(GeneralSecurityException::class.java) {
            noLock.opener(PhoneKeyInfo("phone", PhoneKeyKind.OPEN, SIZE))
        }
        val withALock = KeystorePhoneKeys(hasScreenLock = { true })
        assertThrows(GeneralSecurityException::class.java) {
            withALock.opener(PhoneKeyInfo("phone", PhoneKeyKind.UNLOCK, SIZE))
        }
    }

    @Test
    fun `only a refused key size lets the smaller key be tried`() {
        assertTrue(KeystorePhoneKeys.refusesSize(InvalidAlgorithmParameterException("Unsupported key size: 3072")))
        val wrapped = IllegalStateException("Keystore").apply { initCause(KeyStoreException("UNSUPPORTED_KEY_SIZE")) }
        assertTrue(KeystorePhoneKeys.refusesSize(wrapped))
        assertFalse(KeystorePhoneKeys.refusesSize(InvalidAlgorithmParameterException("Secure lock screen must be on")))
    }

    private companion object {
        const val SIZE = 2048
    }
}
