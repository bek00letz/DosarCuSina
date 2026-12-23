package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.KeyPrompt
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.SecretReveal
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher

/**
 * The binder's codes on this phone: sealed to the current pair without asking, opened only through the
 * phone's unlock, once per code; the first pair made by itself only where no code needs keys kept before;
 * and a phone key let go of only once the keys that no longer need it are kept.
 */
class CodeVaultTest {
    @TempDir
    lateinit var folder: File

    private val random = SecureRandom()
    private val phoneKeys = SoftwarePhoneKeys()
    private val legacy = KeystoreSecretSealer.ephemeral()
    private var screenLock = true
    private var keyQuestions = 0
    private var lockQuestions = 0
    private var keyAnswer: (Cipher) -> KeyAnswer = { KeyAnswer.Authorized(it) }
    private val failures = mutableListOf<String>()

    private val session = UnlockSession(
        prompt = LockPrompt {
            lockQuestions += 1
            UnlockResult.SUCCESS
        },
        monotonicClock = { 0L },
        keyPrompt = KeyPrompt { _, cipher ->
            keyQuestions += 1
            keyAnswer(cipher)
        },
    )

    private fun vault(keys: PhoneKeys = phoneKeys): CodeVault = CodeVault(
        legacy = legacy,
        phoneKeys = keys,
        file = KeysFileStore(File(folder, "secrets")) {},
        hasScreenLock = { screenLock },
        log = PersistenceLog { failures += it.step },
        random = random,
        recoveryIterations = FEW_ROUNDS,
    )

    private fun keysFile() = File(folder, "secrets/keys.json")

    @Test
    fun `before its keys are ready a code is sealed and opened as before`() {
        val codes = vault()
        val sealed = codes.seal("0000")
        assertTrue(sealed.startsWith(SealedText.PREFIX))
        assertEquals("0000", codes.open(sealed))
        assertFalse(codes.isReady)
    }

    @Test
    fun `the first pair is made by itself and a code sealed to it opens through the unlock once`() = runBlocking {
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertTrue(codes.isReady)
        assertTrue(keysFile().exists())
        val sealed = codes.seal("0000")
        assertTrue(sealed.startsWith(SealedText.V2_PREFIX))
        assertEquals(CodeStanding.CURRENT_PAIR, codes.standing(sealed))
        val opened = codes.reveal(sealed, "PIN", session)
        assertEquals("0000", (opened as CodeOpening.Opened).code)
        assertEquals(1, keyQuestions)
        assertEquals(0, lockQuestions)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `the screens open a code sealed to a pair through the unlock, and one of the form before as before`() =
        runBlocking {
            val before = legacy.seal("0000")
            val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
            val sealed = codes.seal("1111")
            assertEquals(SecretRevealOutcome.Revealed("1111"), SecretReveal(session, codes).open(sealed, "PIN"))
            assertEquals(1, keyQuestions)
            assertEquals(0, lockQuestions)
            assertEquals(SecretRevealOutcome.Revealed("0000"), SecretReveal(session, codes).open(before, "PIN"))
            assertEquals(1, keyQuestions)
            assertEquals(1, lockQuestions)
        }

    @Test
    fun `a code sealed to a pair stays closed when the unlock is cancelled`() = runBlocking {
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        keyAnswer = { KeyAnswer.Refused(UnlockResult.CANCELLED) }
        assertEquals(CodeOpening.NotAuthenticated, codes.reveal(sealed, "PIN", session))
        assertEquals(1, keyQuestions)
    }

    @Test
    fun `keys kept before are never replaced when the binder holds codes sealed to a pair`() {
        val first = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        val aliases = phoneKeys.ours()
        first.seal("0000")
        assertTrue(keysFile().delete())
        val again = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertFalse(again.isReady)
        assertFalse(keysFile().exists())
        assertEquals(aliases, phoneKeys.ours())
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { again.seal("0000") }
    }

    @Test
    fun `keys that can't be read are set aside and no pair is made in their place`() {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("{}")
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertFalse(codes.isReady)
        assertTrue(phoneKeys.ours().isEmpty())
        assertTrue(File(folder, "secrets").list().orEmpty().any { it.startsWith("keys.json.unread-") })
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { codes.seal("0000") }
    }

    @Test
    fun `keys a later build wrote stay as they are, and nothing is sealed or made in their place`() {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("""{"format":2}""")
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { codes.seal("0000") }
        assertEquals("""{"format":2}""", keysFile().readText())
        assertTrue(phoneKeys.ours().isEmpty())
    }

    @Test
    fun `keys a phone doesn't open as it sealed them are never kept, and codes are sealed as before`() {
        val codes = vault(OtherPadding(phoneKeys)).also { it.prepare(binderHoldsSealedToAPair = false) }
        assertFalse(codes.isReady)
        assertFalse(keysFile().exists())
        assertTrue(phoneKeys.ours().isEmpty())
        assertTrue(codes.seal("0000").startsWith(SealedText.PREFIX))
        assertEquals(listOf("codes.makeFirstPair"), failures)
    }

    @Test
    fun `the keys are read again at the next start and open what was sealed before`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        val next = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals("0000", (next.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
    }

    @Test
    fun `a code whose phone key is gone doesn't open, and says the key is lost`() = runBlocking {
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        phoneKeys.ours().forEach(phoneKeys::lose)
        val opening = codes.reveal(sealed, "PIN", session)
        assertEquals(CodeNotOpened.KEY_LOST, (opening as CodeOpening.NotOpened).why)
        assertEquals(0, keyQuestions)
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { codes.seal("0000") }
        val next = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertFalse(next.isReady)
        assertThrows(SecretFieldError.KeyUnavailable::class.java) { next.seal("0000") }
    }

    @Test
    fun `a refusal of the phone's key store is something passing, not a lost key`() = runBlocking {
        val refusing = Refusing(phoneKeys)
        val codes = vault(refusing).also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        refusing.refuses = true
        val opening = codes.reveal(sealed, "PIN", session)
        assertEquals(CodeNotOpened.TRY_AGAIN, (opening as CodeOpening.NotOpened).why)
        assertTrue(codes.seal("1111").startsWith(SealedText.V2_PREFIX))
    }

    @Test
    fun `a screen lock set while the app runs moves the pair to a key the unlock opens at once`() = runBlocking {
        screenLock = false
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        val openKey = phoneKeys.ours().single()
        screenLock = true
        codes.screenLockMayHaveChanged()
        assertNotEquals(setOf(openKey), phoneKeys.ours())
        assertEquals("0000", (codes.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
        assertEquals(1, keyQuestions)
        assertEquals(0, lockQuestions)
    }

    @Test
    fun `without a screen lock the phone key opens without one, and moves to one the unlock opens once there is`() =
        runBlocking {
            screenLock = false
            val before = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
            val sealed = before.seal("0000")
            val openKey = phoneKeys.ours().single()
            assertEquals("0000", (before.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
            assertEquals(0, keyQuestions)
            assertEquals(1, lockQuestions)

            screenLock = true
            val after = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
            val unlockKey = phoneKeys.ours().single()
            assertNotEquals(openKey, unlockKey)
            val kept = (KeysFileStore(File(folder, "secrets")) {}.read() as KeysFileStore.Read.Found).keys
            assertEquals(PhoneKeyInfo(unlockKey, PhoneKeyKind.UNLOCK, kept.phoneKey.size), kept.phoneKey)
            assertEquals("0000", (after.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
            assertEquals(1, keyQuestions)
        }

    @Test
    fun `a phone key moves only once the keys that name the new one are kept`() = runBlocking {
        screenLock = false
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        val openKey = phoneKeys.ours().single()
        // Nothing can be written: the new keys' file is in the way.
        File(folder, "secrets/keys.json.new").mkdirs()
        screenLock = true
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(setOf(openKey), phoneKeys.ours())
        assertTrue(failures.isNotEmpty())
        assertEquals("0000", (codes.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
    }

    @Test
    fun `phone keys nothing names go, unless a file of keys can't be read`() {
        vault().prepare(binderHoldsSealedToAPair = false)
        val named = phoneKeys.ours().single()
        val stray = phoneKeys.make(phoneKeys.newAlias(), PhoneKeyKind.UNLOCK).alias
        vault().prepare(binderHoldsSealedToAPair = true)
        assertEquals(setOf(named), phoneKeys.ours())

        val strayAgain = phoneKeys.make(phoneKeys.newAlias(), PhoneKeyKind.UNLOCK).alias
        File(folder, "secrets/keys.json.unread-earlier").writeText("not keys")
        vault().prepare(binderHoldsSealedToAPair = true)
        assertEquals(setOf(named, strayAgain), phoneKeys.ours())
        assertFalse(stray in phoneKeys.ours())
    }

    @Test
    fun `a code stands by the pair it is sealed to`() {
        val older = CodeSealing.newPair(random)
        val current = CodeSealing.newPair(random)
        val keys = CodeKeys(
            PhoneKeyInfo("phone", PhoneKeyKind.UNLOCK, SIZE),
            listOf(kept(older, wrapped = false), kept(current, wrapped = true)),
        )
        val unknown = CodeSealing.newPair(random)
        assertEquals(CodeStanding.CURRENT_PAIR, CodeStanding.of(CodeSealing.seal("0000", current.point, random), keys))
        assertEquals(CodeStanding.OLDER_PAIR, CodeStanding.of(CodeSealing.seal("0000", older.point, random), keys))
        assertEquals(CodeStanding.UNKNOWN, CodeStanding.of(CodeSealing.seal("0000", unknown.point, random), keys))
        assertEquals(CodeStanding.UNKNOWN, CodeStanding.of(legacy.seal("0000"), keys))
        assertEquals(CodeStanding.UNKNOWN, CodeStanding.of(CodeSealing.seal("0000", current.point, random), null))
        assertEquals(CodeNotOpened.OLDER_PAIR, CodeNotOpened.of(CodeStanding.OLDER_PAIR))
        assertInstanceOf(CodeOpening.NotOpened::class.java, runBlocking {
            vault().reveal(legacy.seal("0000"), "PIN", session)
        })
    }

    private fun kept(pair: CodePair, wrapped: Boolean): KeptPair {
        val code = RecoveryCode.random(random)
        val recovery = RecoveryBox.seal(pair.scalar, code, pair.id, random, FEW_ROUNDS)
        val half = WrappedHalf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)).takeIf { wrapped }
        return KeptPair(pair.id, pair.point, recovery, half, codeSeen = false)
    }

    /** A phone that opens with another padding than the one its keys are sealed with. */
    private class OtherPadding(private val inner: PhoneKeys) : PhoneKeys by inner {
        override fun wrapKey(alias: String, secret: ByteArray): ByteArray =
            inner.wrapKey(alias, secret).also { it[0] = (it[0].toInt() xor 1).toByte() }
    }

    /** A phone whose key store refuses, for a moment, as it does with a runtime error. */
    private class Refusing(private val inner: PhoneKeys) : PhoneKeys by inner {
        var refuses = false

        override fun opener(alias: String): Cipher =
            if (refuses) throw ProviderException("Key store busy") else inner.opener(alias)
    }

    private companion object {
        const val FEW_ROUNDS = 1000
        const val SIZE = 2048
    }
}
