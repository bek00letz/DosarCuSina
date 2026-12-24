package com.ar.dosarcusina.app.security.codes

import android.app.KeyguardManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.locks.DeviceSecurity
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * The codes' keys in the phone's own Keystore, through `KeystorePhoneKeys` itself: what the phone seals
 * and opens, what it asks for, and what it does with a key the unlock opens once the screen lock goes.
 * The keys here have aliases of their own ([PREFIX]), beside the app's, so neither lets go of the other's.
 */
@RunWith(AndroidJUnit4::class)
class CodesOnThePhoneTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val keyguard get() = context.getSystemService(KeyguardManager::class.java)
    private val keys = KeystorePhoneKeys(hasScreenLock = { keyguard.isDeviceSecure }, prefix = PREFIX)
    private val random = SecureRandom()
    private val folder = File(context.cacheDir, "codes-on-the-phone-${UUID.randomUUID()}")

    @After
    fun letGo() {
        keys.ours().forEach(keys::delete)
        folder.deleteRecursively()
    }

    @Test
    fun aKeyThatOpensWithoutAskingOpensWhatItsPublicHalfSealed() {
        assertFalse("The phone starts without a screen lock", keyguard.isDeviceSecure)
        val made = keys.make(keys.newAlias(), PhoneKeyKind.OPEN)
        assertTrue("Size ${made.size}", made.size == LARGER || made.size == SMALLER)
        val secret = ByteArray(SECRET_BYTES).also { random.nextBytes(it) }
        assertArrayEquals(secret, keys.opener(made).doFinal(keys.wrapKey(made.alias, secret)))
    }

    @Test
    fun aWholeVaultSealsACodeToItsPairAndOpensItOnThePhone() = runBlocking {
        assertFalse("The phone starts without a screen lock", keyguard.isDeviceSecure)
        val failures = mutableListOf<PersistenceLog.Entry>()
        val vault = CodeVault(
            legacy = KeystoreSecretSealer.ephemeral(),
            phoneKeys = keys,
            file = KeysFileStore(folder) {},
            hasScreenLock = { keyguard.isDeviceSecure },
            log = PersistenceLog { failures += it },
            recoveryIterations = FEW_ROUNDS,
        )
        vault.prepare(binderHoldsSealedToAPair = false)
        assertEquals(emptyList<PersistenceLog.Entry>(), failures)
        assertTrue(vault.isReady)
        val sealed = vault.seal(CODE)
        assertTrue(sealed.startsWith(SealedText.V2_PREFIX))
        val withoutALock = DeviceSecurity { false }
        val session = UnlockSession(LockPrompt.Direct, monotonicClock = { 0L }, deviceSecurity = withoutALock)
        val opened = vault.reveal(sealed, "PIN", session)
        assertEquals(CODE, (opened as CodeOpening.Opened).code)
    }

    @Test
    fun withAScreenLockAKeyTheUnlockOpensIsMadeWithoutAskingOpensOnlyThroughItAndGoesWithTheLock() {
        assertFalse("The phone starts without a screen lock", keyguard.isDeviceSecure)
        val secret = ByteArray(SECRET_BYTES).also { random.nextBytes(it) }
        setPin()
        val made = try {
            keys.make(keys.newAlias(), PhoneKeyKind.UNLOCK).also { key ->
                val wrapped = keys.wrapKey(key.alias, secret)
                val cipher = keys.opener(key)
                val unasked = runCatching { cipher.doFinal(wrapped) }
                assertTrue("Opened without the unlock: ${unasked.getOrNull()?.size} bytes", unasked.isFailure)
            }
        } finally {
            clearPin()
        }
        val afterTheLock = runCatching { keys.opener(made) }.exceptionOrNull()
        assertTrue(
            "Without its lock the key gave $afterTheLock, caused by ${afterTheLock?.cause}",
            afterTheLock is PhoneKeyLost,
        )
        // A new lock never brings it back.
        setPin()
        try {
            val withANewLock = runCatching { keys.opener(made) }.exceptionOrNull()
            assertTrue(
                "With a new lock the key gave $withANewLock, caused by ${withANewLock?.cause}",
                withANewLock is PhoneKeyLost,
            )
        } finally {
            clearPin()
        }
        // What the phone leaves of a key it took back goes, refused or not.
        keys.delete(made.alias)
        assertFalse("The key's entry is still there", made.alias in keys.ours())
    }

    private fun setPin() {
        val said = shell("locksettings set-pin $PIN")
        waitFor("the screen lock to be set (locksettings said: $said)") { keyguard.isDeviceSecure }
    }

    private fun clearPin() {
        val said = shell("locksettings clear --old $PIN")
        waitFor("the screen lock to be cleared (locksettings said: $said)") { !keyguard.isDeviceSecure }
    }

    private fun shell(command: String): String {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString().trim() }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Waited ${WAIT_MS / MS_PER_SECOND} s for $what" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private companion object {
        /** The test's own keys, beside the app's (`PhoneKeys.ALIAS_PREFIX`). */
        const val PREFIX = "com.ar.dosarcusina.app.secrets.v2.test."
        const val PIN = "0000"
        const val CODE = "0000"
        const val LARGER = 3072
        const val SMALLER = 2048
        const val SECRET_BYTES = 32
        const val FEW_ROUNDS = 1000

        /** How long the phone may take to set or clear its lock: far more than it needs, a bound only. */
        const val WAIT_MS = 10_000L
        const val POLL_MS = 100L
        const val MS_PER_SECOND = 1000L
    }
}
