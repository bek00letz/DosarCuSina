package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.ArchiveFileSource
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.archive.CodeCarrying
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.security.BinderCodes
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.KeyPrompt
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.settings.BackupOperations
import com.ar.dosarcusina.ui.settings.KeptCopies
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import javax.crypto.Cipher

/**
 * The codes in a backup, on this phone: a backup with a password carries them opened, the phone's unlock
 * asked once for all of them before anything is written; one without a password asks nothing for them
 * and opens none; the copy kept before „Înlocuiește tot” carries them sealed as they are. A backup
 * brought in seals its codes as this phone seals any, and takes the place only of a code no key here
 * opens, never of one waiting on the recovery code.
 */
class CodesInBackupsTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val random = SecureRandom()
    private val legacy = KeystoreSecretSealer.ephemeral()
    private val phoneKeys = SoftwarePhoneKeys()
    private var keyQuestions = 0
    private var keyAnswer: (Cipher) -> KeyAnswer = { KeyAnswer.Authorized(it) }

    private val places by lazy { AppPlaces.under(File(folder, "files"), File(folder, "cache")) }

    // Made once JUnit has given the test its folder.
    private val vault by lazy { vault(File(folder, "secrets")) }

    private fun vault(keys: File, onPhone: PhoneKeys = phoneKeys) = CodeVault(
        legacy = legacy,
        phoneKeys = onPhone,
        file = KeysFileStore(keys) {},
        hasScreenLock = { true },
        log = PersistenceLog {},
        random = random,
        recoveryIterations = FEW_ROUNDS,
    )

    private val session = UnlockSession(
        prompt = LockPrompt { UnlockResult.SUCCESS },
        monotonicClock = { 0L },
        keyPrompt = KeyPrompt { _, cipher ->
            keyQuestions += 1
            keyAnswer(cipher)
        },
    )

    private fun withBinder(test: suspend (OpenBinder) -> Unit) = runBlocking {
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, vault) { now }
        val binder = (graph.open() as BinderState.Ready).binder
        vault.prepare(binderHoldsSealedToAPair = false)
        try {
            test(binder)
        } finally {
            binder.close()
        }
    }

    /** An electronic identity card with its PIN and an alarm code under Date importante. */
    private fun card(binder: OpenBinder): Asset {
        val documents = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.DOCUMENTS)
        val values = FieldValues(
            mapOf(
                "document.type" to FieldValue.Text("documentType.idCard"),
                "document.variant" to FieldValue.Text("documentVariant.idCard.electronic"),
                "document.pinAuthentication" to FieldValue.Text(PIN),
            ),
        )
        val card = binder.assets.create("Carte de identitate", documents, values)
        binder.assets.setCustomFacts(card, listOf(CustomFact(UUID.randomUUID(), "Cod alarmă", PIN, isSecret = true)))
        binder.refreshSnapshot()
        return card
    }

    private fun codesOf(binder: OpenBinder, card: Asset): List<String> =
        BinderCodes.sealedIn(binder.snapshot.value.all(Tables.assets).single { it.id == card.id }).toList()

    private fun exports(): List<File> = places.backups.listFiles().orEmpty().filter {
        it.name.startsWith("export-")
    }

    private fun secretsIn(binder: OpenBinder, file: File, password: String?): Int? =
        ArchiveFileSource(file).use { binder.archiveService.inspect(it, password) }.counts.secrets

    @Test
    fun `a backup with a password opens every code with one unlock, asked before anything is written`() =
        withBinder { binder ->
            val card = card(binder)
            assertTrue(codesOf(binder, card).all { it.startsWith(SealedText.V2_PREFIX) })
            var confirmed = 0
            val carrying = BackupOperations.carrying(
                binder,
                PASSWORD,
                open = { codes ->
                    assertTrue(exports().isEmpty(), "Nothing of the backup is written before the unlock")
                    vault.backups.open(codes, "Fă o copie de siguranță a dosarului.", session)
                },
                confirm = {
                    confirmed += 1
                    true
                },
            )
            val opened = assertInstanceOf(CodeCarrying.Opened::class.java, carrying)
            assertEquals(setOf(PIN), opened.opened.values.toSet())
            assertEquals(2, opened.opened.size)
            assertEquals(1, keyQuestions, "One unlock for every code")
            assertEquals(0, confirmed, "The unlock stands for the backup's own question")
            val file = BackupOperations.exportToBackupsCache(binder, places, PASSWORD, codes = opened).getOrThrow()
            assertEquals(2, secretsIn(binder, file, PASSWORD))
        }

    @Test
    fun `a cancelled unlock makes no backup and leaves nothing behind`() = withBinder { binder ->
        card(binder)
        keyAnswer = { KeyAnswer.Refused(UnlockResult.CANCELLED) }
        var confirmed = 0
        val carrying = BackupOperations.carrying(
            binder,
            PASSWORD,
            open = { codes -> vault.backups.open(codes, "Fă o copie de siguranță a dosarului.", session) },
            confirm = {
                confirmed += 1
                true
            },
        )
        assertNull(carrying)
        assertEquals(1, keyQuestions)
        assertEquals(0, confirmed)
        assertTrue(places.backups.listFiles().orEmpty().isEmpty(), "No file, and nothing in the backups folder")
    }

    @Test
    fun `a backup without a password never asks for the codes and opens none`() = withBinder { binder ->
        card(binder)
        var confirmed = 0
        val carrying = BackupOperations.carrying(
            binder,
            password = null,
            open = { error("A backup without a password opens no code") },
            confirm = {
                confirmed += 1
                true
            },
        )
        assertEquals(CodeCarrying.LeftOut, carrying)
        assertEquals(1, confirmed, "Only the backup's own question")
        assertEquals(0, keyQuestions)
        val file = BackupOperations.exportToBackupsCache(binder, places, password = null).getOrThrow()
        assertNull(secretsIn(binder, file, password = null))
    }

    @Test
    fun `the copy kept before replacing carries the codes sealed as they are, and they come back`() =
        withBinder { binder ->
            val card = card(binder)
            val before = codesOf(binder, card).toSet()
            val kept = KeptCopies.saveSafetyCopy(binder, places.keptCopies, now)
            assertEquals(2, secretsIn(binder, kept, password = null))
            assertEquals(0, keyQuestions, "Nothing is opened for a copy that stays on the phone")
            val staged = BackupOperations.copyIntoStaging(places) { kept.copyTo(it, overwrite = true) }.getOrThrow()
            val pending = (BackupOperations.inspectWithService(binder, staged, password = null)
                as BackupOperations.InspectOutcome.Ready).pending
            val result = BackupOperations.importPending(
                binder,
                places,
                pending,
                ArchiveImportMode.REPLACE,
                keepSafetyCopy = false,
            ).getOrThrow()
            assertEquals(0, result.codesNotBack)
            assertEquals(before, codesOf(binder, card).toSet())
        }

    @Test
    fun `a code waiting on the recovery code is still the phone's, and opens with it`() = withBinder { binder ->
        val card = card(binder)
        val sealed = codesOf(binder, card).first()
        phoneKeys.ours().forEach(phoneKeys::lose)
        vault.checkAgain()
        assertTrue(vault.backups.opensHere(sealed), "Its pair is kept: the recovery code opens it")
        val opening = vault.backups.open(listOf(sealed), "Fă o copie de siguranță a dosarului.", session)
        val opened = assertInstanceOf(BackupCodes.Opened::class.java, opening)
        assertTrue(opened.codes.isEmpty())
        assertFalse(opened.asked, "Nothing is asked for a pair only the recovery code opens")
        assertNull(SealerPhoneCodes(vault).seal(PIN), "No code is sealed to it meanwhile")
    }

    @Test
    fun `codes only the recovery code opens are counted as closed here, and none while the keys open them`() =
        withBinder { binder ->
            card(binder)
            assertEquals(0, BackupOperations.codesClosedHere(binder))
            phoneKeys.ours().forEach(phoneKeys::lose)
            vault.checkAgain()
            assertEquals(2, BackupOperations.codesClosedHere(binder), "The card's PIN and the alarm code")
        }

    @Test
    fun `only a code no key here opens counts as gone`() = withBinder { binder ->
        val card = card(binder)
        val ours = codesOf(binder, card)
        val elsewhere = vault(File(folder, "elsewhere"), SoftwarePhoneKeys())
        elsewhere.prepare(binderHoldsSealedToAPair = false)
        val codes = SealerPhoneCodes(vault)
        assertTrue(ours.all(codes::opens))
        assertFalse(codes.opens(elsewhere.seal(PIN)), "Another phone's pair")
        assertTrue(codes.opens(legacy.seal(PIN)), "The form before, by its key here")
        assertFalse(codes.opens(KeystoreSecretSealer.ephemeral().seal(PIN)), "The form before, by another key")
        assertTrue(checkNotNull(codes.seal(PIN)).startsWith(SealedText.V2_PREFIX), "Sealed to the current pair")
    }

    private companion object {
        const val PIN = "0000"
        const val PASSWORD = "parola-de-proba"
        const val FEW_ROUNDS = 1000
    }
}
