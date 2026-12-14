package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AIReadingMode
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.EncryptedAIKeyStore
import com.ar.dosarcusina.app.ai.JvmAesGcmCipher
import com.ar.dosarcusina.app.ai.KeyBlobStorage
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.Executor

/**
 * What a new phone does with what a transfer brought that only the old phone's Keystore opens: a sealed
 * code says it was kept on another phone and to write it again (iOS `SecretReveal`,
 * `aCodeFromAnotherPhoneSaysWhatToDo`); an AI key reads as no key, so the settings ask for it again.
 */
class SecretRevealTest {
    @TempDir
    lateinit var tempRoot: File

    private val session = UnlockSession(LockPrompt.Direct, monotonicClock = { 0L })

    /** The words Android says for a code from another phone (shared/strings/android-differs.json). */
    @Suppress("MaxLineLength") // The String Catalog's key stays one literal for UiWordsTest.
    private val fromAnotherPhone = Word.app(
        "Codul a fost scris pe alt dispozitiv. Deschide aplicația pe el, apoi încearcă din nou aici peste câteva minute. Dacă tot nu se deschide, pornește Parole în iCloud pe ambele, din Configurări.",
    ).written()

    @Test
    fun `a code sealed on another phone says so and what to do`() = runBlocking {
        val sealed = KeystoreSecretSealer.ephemeral().seal("0000")
        val outcome = SecretReveal(session, KeystoreSecretSealer.ephemeral()).open(sealed, "PIN")
        assertEquals(SecretRevealOutcome.Failed(fromAnotherPhone), outcome)
        assertTrue(fromAnotherPhone.contains("alt telefon") && fromAnotherPhone.contains("Editează"))
    }

    @Test
    fun `a key store that fails another way says the same, never a save's words`() = runBlocking {
        val broken = object : SecretSealer {
            override fun seal(plain: String): String = error("unused")
            override fun open(sealed: String): String = throw IllegalStateException("keystore")
        }
        assertEquals(SecretRevealOutcome.Failed(fromAnotherPhone), SecretReveal(session, broken).open("x", "PIN"))
    }

    @Test
    fun `the code opens only after a fresh unlock`() = runBlocking {
        val sealer = KeystoreSecretSealer.ephemeral()
        val sealed = sealer.seal("0000")
        assertEquals(SecretRevealOutcome.Revealed("0000"), SecretReveal(session, sealer).open(sealed, "PIN"))

        val refused = UnlockSession(LockPrompt { UnlockResult.CANCELLED }, monotonicClock = { 0L })
        assertEquals(SecretRevealOutcome.NotAuthenticated, SecretReveal(refused, sealer).open(sealed, "PIN"))
    }

    @Test
    fun `an AI key from another phone reads as no key, and reading with AI stays off until one is added`() {
        val blobs = HashMap<String, ByteArray>()
        val storage = object : KeyBlobStorage {
            override fun read(account: String): ByteArray? = blobs[account]
            override fun write(account: String, blob: ByteArray): Boolean {
                blobs[account] = blob
                return true
            }
            override fun delete(account: String) {
                blobs.remove(account)
            }
        }
        EncryptedAIKeyStore(storage, JvmAesGcmCipher()).save("test-key-0000", AIProvider.GEMINI)
        val here = EncryptedAIKeyStore(storage, JvmAesGcmCipher())
        assertNull(here.key(AIProvider.GEMINI))

        val prefs = PhonePreferences(File(tempRoot, "prefs.json"), Executor { it.run() }, PhoneLog {})
        val settings = AISettingsStore(prefs, here).apply {
            provider = AIProvider.GEMINI
            readingMode = AIReadingMode.ON_DEMAND
        }
        assertEquals(AIReadingMode.OFF, settings.readingMode)
        assertTrue(settings.saveKey("test-key-0000", AIProvider.GEMINI))
        assertEquals("test-key-0000", settings.key(AIProvider.GEMINI))
    }
}
