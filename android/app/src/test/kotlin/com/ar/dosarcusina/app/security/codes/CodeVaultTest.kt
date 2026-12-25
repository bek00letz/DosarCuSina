package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.KeyPrompt
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.SecretReveal
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
        assertThrows(SecretFieldError.ClosedHere::class.java) { again.seal("0000") }
    }

    @Test
    fun `keys that can't be read are set aside and no pair is made in their place`() {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("{}")
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertFalse(codes.isReady)
        assertTrue(phoneKeys.ours().isEmpty())
        assertTrue(File(folder, "secrets").list().orEmpty().any { it.startsWith("keys.json.unread-") })
        assertThrows(SecretFieldError.ClosedHere::class.java) { codes.seal("0000") }
    }

    @Test
    fun `keys a later build wrote stay as they are, and nothing is sealed or made in their place`() {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("""{"format":2}""")
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertThrows(SecretFieldError.Newer::class.java) { codes.seal("0000") }
        assertEquals("""{"format":2}""", keysFile().readText())
        assertTrue(phoneKeys.ours().isEmpty())
        val elsewhere = CodeSealing.newPair(random).use { CodeSealing.seal("0000", it.point, random) }
        val opening = runBlocking { codes.reveal(elsewhere, "PIN", session) }
        assertEquals(CodeNotOpened.CLOSED_HERE, (opening as CodeOpening.NotOpened).why)
    }

    @Test
    fun `keys the phone doesn't give just now are read again when a code is to open`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        assertTrue(keysFile().setReadable(false))
        val codes = try {
            vault().also { it.prepare(binderHoldsSealedToAPair = true) }.also { closed ->
                assertThrows(SecretFieldError.KeyUnavailable::class.java) { closed.seal("1111") }
                val notYet = closed.reveal(sealed, "PIN", session)
                assertEquals(CodeNotOpened.TRY_AGAIN, (notYet as CodeOpening.NotOpened).why)
            }
        } finally {
            keysFile().setReadable(true)
        }
        assertEquals("0000", (codes.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
        assertTrue(codes.seal("1111").startsWith(SealedText.V2_PREFIX))
    }

    @Test
    fun `a code asked for after readying the keys stopped short says to try again`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        val stopped = vault(Stops(phoneKeys))
        assertThrows(IllegalStateException::class.java) { stopped.prepare(binderHoldsSealedToAPair = true) }
        val opening = stopped.reveal(sealed, "PIN", session)
        assertEquals(CodeNotOpened.TRY_AGAIN, (opening as CodeOpening.NotOpened).why)
    }

    @Test
    fun `a code asked for while the keys are being read waits for them`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        val codes = vault()
        val opening = async(Dispatchers.Default) { codes.reveal(sealed, "PIN", session) }
        codes.prepare(binderHoldsSealedToAPair = true)
        assertEquals("0000", (opening.await() as CodeOpening.Opened).code)
    }

    @Test
    fun `a screen lock taken away while the app runs takes the key with it, and no code is sealed to it`() {
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
        assertTrue(codes.isReady)
        screenLock = false
        // The phone lets go of a key its unlock opened once the unlock is gone.
        phoneKeys.ours().forEach(phoneKeys::lose)
        codes.checkAgain()
        assertFalse(codes.isReady)
        assertThrows(SecretFieldError.ClosedHere::class.java) { codes.seal("0000") }
    }

    @Test
    fun `a key replaced while a code opened says to try again, never that it is lost`() = runBlocking {
        screenLock = false
        val moving = MovesWhileOpening(phoneKeys)
        val codes = vault(moving).also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        screenLock = true
        moving.during = { codes.checkAgain() }
        val opening = codes.reveal(sealed, "PIN", session)
        assertEquals(CodeNotOpened.TRY_AGAIN, (opening as CodeOpening.NotOpened).why)
        assertTrue(codes.isReady)
        assertEquals("0000", (codes.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
    }

    @Test
    fun `a backup's codes the phone's keys don't give just now stop the backup`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        assertTrue(keysFile().setReadable(false))
        try {
            val closed = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
            assertEquals(BackupCodes.TryAgain, closed.backups.open(listOf(sealed), BACKUP, session))
            assertEquals(0, keyQuestions)
        } finally {
            keysFile().setReadable(true)
        }
    }

    @Test
    fun `a backup's codes whose phone key is gone travel as kept, and the backup asks its own question`() =
        runBlocking {
            val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
            val sealed = codes.seal("0000")
            phoneKeys.ours().forEach(phoneKeys::lose)
            val opened = codes.backups.open(listOf(sealed), BACKUP, session) as BackupCodes.Opened
            assertTrue(opened.codes.isEmpty())
            assertFalse(opened.asked)
            assertEquals(0, keyQuestions)
            assertFalse(codes.isReady, "Only the recovery code opens the pair now")
        }

    @Test
    fun `a backup asked for after readying the keys stopped short stops`() = runBlocking {
        val sealed = vault().also { it.prepare(binderHoldsSealedToAPair = false) }.seal("0000")
        val stopped = vault(Stops(phoneKeys))
        assertThrows(IllegalStateException::class.java) { stopped.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(BackupCodes.TryAgain, stopped.backups.open(listOf(sealed), BACKUP, session))
    }

    @Test
    fun `a key replaced while a backup's codes opened stops the backup, never that it is lost`() = runBlocking {
        screenLock = false
        val moving = MovesWhileOpening(phoneKeys)
        val codes = vault(moving).also { it.prepare(binderHoldsSealedToAPair = false) }
        val sealed = codes.seal("0000")
        screenLock = true
        moving.during = { codes.checkAgain() }
        assertEquals(BackupCodes.TryAgain, codes.backups.open(listOf(sealed), BACKUP, session))
        assertTrue(codes.isReady)
        val again = codes.backups.open(listOf(sealed), BACKUP, session) as BackupCodes.Opened
        assertEquals(mapOf(sealed to "0000"), again.codes)
    }

    @Test
    fun `a code of the form before stops the backup while its key isn't given, and stays out once it opens no more`() =
        runBlocking {
            val before = legacy.seal("0000")
            val notNow = object : SecretSealer {
                override fun seal(plain: String): String = legacy.seal(plain)

                override fun open(sealed: String): String = throw SecretFieldError.KeyUnavailable()
            }
            val waiting = CodeVault(
                legacy = notNow,
                phoneKeys = phoneKeys,
                file = KeysFileStore(File(folder, "secrets")) {},
                hasScreenLock = { screenLock },
                log = PersistenceLog { failures += it.step },
                random = random,
                recoveryIterations = FEW_ROUNDS,
            ).also { it.prepare(binderHoldsSealedToAPair = false) }
            assertEquals(BackupCodes.TryAgain, waiting.backups.open(listOf(before), BACKUP, session))
            val elsewhere = KeystoreSecretSealer.ephemeral().seal("1111")
            val codes = vault().also { it.prepare(binderHoldsSealedToAPair = false) }
            val opened = codes.backups.open(listOf(before, elsewhere), BACKUP, session) as BackupCodes.Opened
            assertEquals(mapOf(before to "0000"), opened.codes)
            assertFalse(opened.asked)
            assertEquals(0, keyQuestions)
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
        assertThrows(SecretFieldError.ClosedHere::class.java) { codes.seal("0000") }
        val next = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertFalse(next.isReady)
        assertThrows(SecretFieldError.ClosedHere::class.java) { next.seal("0000") }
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
        codes.checkAgain()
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
        val opening = runBlocking {
            vault().also { it.prepare(binderHoldsSealedToAPair = false) }.reveal(legacy.seal("0000"), "PIN", session)
        }
        assertEquals(CodeNotOpened.UNKNOWN, (opening as CodeOpening.NotOpened).why)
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

    /** A phone whose pair moves to a new key ([during]) just as a code's key is asked for, once. */
    private class MovesWhileOpening(private val inner: PhoneKeys) : PhoneKeys by inner {
        var during: (() -> Unit)? = null

        override fun opener(key: PhoneKeyInfo): Cipher {
            val step = during
            during = null
            step?.invoke()
            return inner.opener(key)
        }
    }

    /** A phone whose key store refuses, for a moment, as it does with a runtime error. */
    private class Refusing(private val inner: PhoneKeys) : PhoneKeys by inner {
        var refuses = false

        override fun opener(key: PhoneKeyInfo): Cipher =
            if (refuses) throw ProviderException("Key store busy") else inner.opener(key)
    }

    /** A phone whose key store stops with a runtime error the vault doesn't expect. */
    private class Stops(private val inner: PhoneKeys) : PhoneKeys by inner {
        override fun opener(key: PhoneKeyInfo): Cipher = error("The key store stopped")
    }

    private companion object {
        const val BACKUP = "Fă o copie de siguranță a dosarului."
        const val FEW_ROUNDS = 1000
        const val SIZE = 2048
    }
}
