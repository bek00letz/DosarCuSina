package com.ar.dosarcusina.app.security.codes

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException

/**
 * What the phone's Keystore says when it refuses a key: a key it took back is lost, and so is any key the
 * unlock opens once the phone has no screen lock; a moment's failure of the Keystore is passing, and only
 * a refused size lets the smaller key be tried. A key the cipher refuses
 * for good (`KeyPermanentlyInvalidatedException`, only on a phone) is pinned by the phone tests.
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
    fun `a key the unlock opens is gone with the screen lock, whatever the phone answers`() {
        // What Android 11 answers until a new lock is set: the key's files kept, the phone's own key gone.
        val uninitialized = UnrecoverableKeyException("Failed to obtain information about key")
            .apply { initCause(KeyStoreException("Keystore not initialized")) }
        val busy = KeyStoreException("System error")
        listOf(uninitialized, busy).forEach { error ->
            assertTrue(KeystorePhoneKeys.isLost(error, PhoneKeyKind.UNLOCK, hasScreenLock = false))
            assertFalse(KeystorePhoneKeys.isLost(error, PhoneKeyKind.UNLOCK, hasScreenLock = true))
            assertFalse(KeystorePhoneKeys.isLost(error, PhoneKeyKind.OPEN, hasScreenLock = false))
        }
        val takenBack = UnrecoverableKeyException("Failed to obtain information about key")
        assertTrue(KeystorePhoneKeys.isLost(takenBack, PhoneKeyKind.UNLOCK, hasScreenLock = true))
        assertTrue(KeystorePhoneKeys.isLost(takenBack, PhoneKeyKind.OPEN, hasScreenLock = false))
    }

    @Test
    fun `only a refused key size lets the smaller key be tried`() {
        assertTrue(KeystorePhoneKeys.refusesSize(InvalidAlgorithmParameterException("Unsupported key size: 3072")))
        val wrapped = IllegalStateException("Keystore").apply { initCause(KeyStoreException("UNSUPPORTED_KEY_SIZE")) }
        assertTrue(KeystorePhoneKeys.refusesSize(wrapped))
        assertFalse(KeystorePhoneKeys.refusesSize(InvalidAlgorithmParameterException("Secure lock screen must be on")))
    }
}
