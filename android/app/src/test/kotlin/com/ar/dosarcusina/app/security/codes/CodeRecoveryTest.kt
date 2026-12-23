package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.KeyPrompt
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher

/**
 * The recovery code: shown only after the phone's unlock, kept as written down, opening the codes again
 * once the phone's key is gone, and replaced only when the one before can no longer open them; the pairs
 * before stay for good, and `keys.json` is kept before anything else changes.
 */
class CodeRecoveryTest {
    @TempDir
    lateinit var folder: File

    private val random = SecureRandom()
    private val phoneKeys = SoftwarePhoneKeys()
    private var keyQuestions = 0
    private var keyAnswer: (Cipher) -> KeyAnswer = { KeyAnswer.Authorized(it) }
    private val failures = mutableListOf<String>()

    private val session = UnlockSession(
        prompt = LockPrompt { UnlockResult.SUCCESS },
        monotonicClock = { 0L },
        keyPrompt = KeyPrompt { _, cipher ->
            keyQuestions += 1
            keyAnswer(cipher)
        },
    )

    private fun vault(): CodeVault = CodeVault(
        legacy = KeystoreSecretSealer.ephemeral(),
        phoneKeys = phoneKeys,
        file = KeysFileStore(File(folder, "secrets")) {},
        hasScreenLock = { true },
        log = PersistenceLog { failures += it.step },
        random = random,
        recoveryIterations = FEW_ROUNDS,
    )

    private fun ready(): CodeVault = vault().also { it.prepare(binderHoldsSealedToAPair = false) }

    private fun keysFile() = File(folder, "secrets/keys.json")

    private fun kept(): CodeKeys = checkNotNull(CodeKeys.read(MachineText.parse(keysFile().readText())))

    private suspend fun shown(codes: CodeVault): RecoveryCode =
        (codes.recovery.code("Arată codul de recuperare", session) as RecoveryReveal.Shown).code

    /** The phone takes its key back, as it does with the screen lock, and the app comes back in front. */
    private fun keyGone(codes: CodeVault) {
        phoneKeys.ours().forEach(phoneKeys::lose)
        codes.checkAgain()
    }

    @Test
    fun `the recovery code shows only after the unlock, and is kept as written down only when said so`() =
        runBlocking {
            val codes = vault()
            assertEquals(RecoveryStatus.NoCodeYet, codes.recovery.status.value)
            codes.prepare(binderHoldsSealedToAPair = false)
            assertEquals(RecoveryStatus.Kept(codeSeen = false), codes.recovery.status.value)

            keyAnswer = { KeyAnswer.Refused(UnlockResult.CANCELLED) }
            assertEquals(RecoveryReveal.NotAuthenticated, codes.recovery.code("Arată codul de recuperare", session))
            keyAnswer = { KeyAnswer.Authorized(it) }
            val code = shown(codes)
            assertEquals(2, keyQuestions, "Asked every time")
            assertEquals(RecoveryStatus.Kept(codeSeen = false), codes.recovery.status.value, "Showing isn't seeing")

            assertTrue(codes.recovery.markSeen())
            assertEquals(RecoveryStatus.Kept(codeSeen = true), codes.recovery.status.value)
            val next = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
            assertEquals(RecoveryStatus.Kept(codeSeen = true), next.recovery.status.value, "Kept in keys.json")
            assertEquals(code, shown(next))
            assertFalse(code.toString().contains(code.written))
            assertTrue(failures.isEmpty())
        }

    @Test
    fun `once the phone's key is gone the recovery code opens the codes again, on a new key, as written down`() =
        runBlocking {
            val codes = ready()
            val code = shown(codes)
            val sealed = codes.seal("0000")
            val goneAlias = kept().phoneKey.alias
            keyGone(codes)
            assertEquals(RecoveryStatus.NeedsTheCode, codes.recovery.status.value)
            assertEquals(
                CodeNotOpened.KEY_LOST,
                (codes.recovery.code("Arată codul de recuperare", session) as RecoveryReveal.NotShown).why,
            )

            assertEquals(RecoveryOpening.OPENED, codes.recovery.openWith(code))
            assertEquals(RecoveryStatus.Kept(codeSeen = true), codes.recovery.status.value)
            assertNotEquals(goneAlias, kept().phoneKey.alias)
            assertEquals(setOf(kept().phoneKey.alias), phoneKeys.ours())
            assertEquals("0000", (codes.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
            assertTrue(codes.seal("1111").startsWith(SealedText.V2_PREFIX))
            assertEquals(code, shown(codes), "The same recovery code")
            assertEquals(RecoveryOpening.NOT_NEEDED, codes.recovery.openWith(code))
            val next = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
            assertEquals("0000", (next.reveal(sealed, "PIN", session) as CodeOpening.Opened).code)
        }

    @Test
    fun `a code that isn't the current pair's opens nothing and changes nothing, an older pair's included`() =
        runBlocking {
            val codes = ready()
            val older = shown(codes)
            keyGone(codes)
            val newer = checkNotNull(codes.recovery.newCode())
            keyGone(codes)
            val before = keysFile().readBytes()

            assertEquals(RecoveryOpening.WRONG_CODE, codes.recovery.openWith(older))
            assertEquals(RecoveryOpening.WRONG_CODE, codes.recovery.openWith(RecoveryCode.random(random)))
            assertArrayEquals(before, keysFile().readBytes())
            assertTrue(phoneKeys.ours().isEmpty(), "No key made for a code that didn't open")
            assertEquals(RecoveryStatus.NeedsTheCode, codes.recovery.status.value)
            assertEquals(RecoveryOpening.OPENED, codes.recovery.openWith(newer))
        }

    @Test
    fun `a new code keeps every pair before for good, and their codes open with their own code`() = runBlocking {
        val codes = ready()
        val first = shown(codes)
        val firstSealed = codes.seal("0000")
        assertNull(codes.recovery.newCode(), "Never while the codes open here")
        keyGone(codes)
        val second = checkNotNull(codes.recovery.newCode())
        assertEquals(RecoveryStatus.Kept(codeSeen = false), codes.recovery.status.value)
        assertEquals(second, shown(codes))
        val secondSealed = codes.seal("1111")
        keyGone(codes)
        val third = checkNotNull(codes.recovery.newCode())

        val keys = kept()
        assertEquals(3, keys.pairs.size)
        assertTrue(keys.pairs.dropLast(1).all { it.wrapped == null })
        assertEquals(setOf(keys.phoneKey.alias), phoneKeys.ours(), "The keys before went once these were kept")
        assertEquals(CodeStanding.OLDER_PAIR, CodeStanding.of(firstSealed, keys))
        assertEquals(CodeStanding.OLDER_PAIR, CodeStanding.of(secondSealed, keys))
        assertEquals(
            CodeNotOpened.OLDER_PAIR,
            (codes.reveal(firstSealed, "PIN", session) as CodeOpening.NotOpened).why,
        )
        listOf(first to firstSealed, second to secondSealed).forEach { (code, sealed) ->
            val pair = checkNotNull(codes.recovery.olderPair(code))
            pair.use { assertEquals(CodeSealing.pairIdOf(sealed), it.id) }
        }
        assertNull(codes.recovery.olderPair(third), "The current pair isn't an older one")
    }

    @Test
    fun `a current pair with nothing sealed for the phone seals nothing and asks for the recovery code`() =
        runBlocking {
            ready()
            val written = MachineText.parse(keysFile().readText()).jsonObject
            val pairs = written.getValue("pairs").jsonArray
            val current = JsonObject(pairs.last().jsonObject - "wrapped")
            keysFile().writeText(
                MachineText.json(JsonObject(written + ("pairs" to JsonArray(pairs.dropLast(1) + current)))),
            )
            val codes = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
            assertEquals(RecoveryStatus.NeedsTheCode, codes.recovery.status.value)
            assertFalse(codes.isReady, "Nothing moves to it")
            assertThrows(SecretFieldError.ClosedHere::class.java) { codes.seal("0000") }
        }

    @Test
    fun `keys that don't read get a new code, and the file set aside stays`() = runBlocking {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("{}")
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(RecoveryStatus.Closed(ClosedWhy.LOST), codes.recovery.status.value)
        val unread = File(folder, "secrets").list().orEmpty().filter { it.startsWith("keys.json.unread-") }
        assertEquals(1, unread.size)

        assertTrue(codes.recovery.newCode() != null)
        assertTrue(codes.isReady)
        assertEquals(1, kept().pairs.size)
        assertEquals("{}", File(folder, "secrets/${unread.single()}").readText())
    }

    @Test
    fun `codes gone with their keys get a new code`() = runBlocking {
        val codes = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(RecoveryStatus.Closed(ClosedWhy.LOST), codes.recovery.status.value)
        assertTrue(codes.recovery.newCode() != null)
        assertTrue(codes.isReady)
    }

    @Test
    fun `keys a later build wrote, or that can't be read just now, are never replaced by a new code`() = runBlocking {
        File(folder, "secrets").mkdirs()
        keysFile().writeText("""{"format":2}""")
        val newer = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(RecoveryStatus.Closed(ClosedWhy.NEWER), newer.recovery.status.value)
        assertNull(newer.recovery.newCode())
        assertEquals(RecoveryOpening.NOT_NEEDED, newer.recovery.openWith(RecoveryCode.random(random)))
        assertEquals("""{"format":2}""", keysFile().readText())
        assertTrue(phoneKeys.ours().isEmpty())

        assertTrue(keysFile().delete())
        assertTrue(keysFile().mkdir(), "A file of keys the phone doesn't give")
        val notNow = vault().also { it.prepare(binderHoldsSealedToAPair = true) }
        assertEquals(RecoveryStatus.Closed(ClosedWhy.NOT_NOW), notNow.recovery.status.value)
        assertNull(notNow.recovery.newCode())
        assertTrue(phoneKeys.ours().isEmpty())
    }

    @Test
    fun `keys that can't be kept change nothing, the codes and the phone's keys stay as they were`() =
        runBlocking {
            val codes = ready()
            val code = shown(codes)
            keyGone(codes)
            val before = keysFile().readBytes()
            assertTrue(File(folder, "secrets/keys.json.new").mkdir(), "The phone refuses the new file")

            assertEquals(RecoveryOpening.TRY_AGAIN, codes.recovery.openWith(code))
            assertNull(codes.recovery.newCode())
            assertEquals(RecoveryStatus.NeedsTheCode, codes.recovery.status.value)
            assertArrayEquals(before, keysFile().readBytes())
            assertTrue(phoneKeys.ours().isEmpty(), "The keys made for them went with them")
            assertThrows(SecretFieldError.ClosedHere::class.java) { codes.seal("0000") }
            assertEquals(listOf("codes.openWithRecoveryCode", "codes.makeNewPair"), failures)
        }

    private companion object {
        const val FEW_ROUNDS = 1000
    }

    @Test
    fun `the note in Urmează waits while a code is sealed to the current pair and its code isn't noted`() =
        runBlocking {
            val codes = ready()
            val current = codes.seal("0000")
            assertFalse(codes.recovery.waitsToBeNoted(emptySequence()), "No code sealed to it")
            assertFalse(codes.recovery.waitsToBeNoted(sequenceOf(SealedText.PREFIX + "AAAA")), "Only the form before")
            assertTrue(codes.recovery.waitsToBeNoted(sequenceOf(current)))
            assertTrue(codes.recovery.markSeen())
            assertFalse(codes.recovery.waitsToBeNoted(sequenceOf(current)), "Noted")

            keyGone(codes)
            assertFalse(codes.recovery.waitsToBeNoted(sequenceOf(current)), "Opens only with the code now")
            checkNotNull(codes.recovery.newCode())
            assertFalse(codes.recovery.waitsToBeNoted(sequenceOf(current)), "Sealed to the pair before the new code")
            assertTrue(codes.recovery.waitsToBeNoted(sequenceOf(current, codes.seal("0000"))))
        }

    @Test
    fun `while the phone's key is gone the current recovery code comes first, an older one after it`() =
        runBlocking {
            val codes = ready()
            val firstSealed = codes.seal("0000")
            keyGone(codes)
            val second = checkNotNull(codes.recovery.newCode())
            val secondSealed = codes.seal("0000")
            keyGone(codes)
            for (sealed in listOf(firstSealed, secondSealed)) {
                val opening = codes.reveal(sealed, "PIN", session) as CodeOpening.NotOpened
                assertEquals(CodeNotOpened.KEY_LOST, opening.why)
            }
            assertEquals(RecoveryOpening.OPENED, codes.recovery.openWith(second))
            assertEquals(
                CodeNotOpened.OLDER_PAIR,
                (codes.reveal(firstSealed, "PIN", session) as CodeOpening.NotOpened).why,
            )
        }

}
