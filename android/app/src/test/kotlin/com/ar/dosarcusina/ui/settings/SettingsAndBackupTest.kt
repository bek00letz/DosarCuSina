package com.ar.dosarcusina.ui.settings

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.ArchiveEncryption
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.repairs.DataRepairGroup
import com.ar.dosarcusina.store.schema.IssuerLesson
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.concurrent.Executor

class SettingsAndBackupTest {
    @TempDir
    lateinit var tempDir: File

    private val places by lazy { AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache")) }

    private fun openBinder(): Pair<AppGraph, OpenBinder> {
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = Executor { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            clock = { Instant.parse("2026-06-15T09:00:00Z") },
        )
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return graph to (state as BinderState.Ready).binder
    }

    @Test
    fun `a copy made for saving stays an hour for the person's choice, then goes at launch`(@TempDir dir: File) {
        val now = Instant.parse("2026-12-14T10:00:00Z")
        fun export(name: String, minutesAgo: Long) = File(dir, name).apply {
            writeText("x")
            setLastModified(now.minusSeconds(minutesAgo * 60).toEpochMilli())
        }
        fun exportFolder(name: String, minutesAgo: Long) = File(dir, name).apply {
            mkdirs()
            File(this, "DosarCuSina-2026-12-14.dosar").writeText("x")
            setLastModified(now.minusSeconds(minutesAgo * 60).toEpochMilli())
        }
        val waiting = exportFolder("export-a", minutesAgo = 59)
        val left = exportFolder("export-b", minutesAgo = 61)
        val leftByAnEarlierVersion = export("export-d.dosar", minutesAgo = 61)
        val staged = export("import-c.dosar", minutesAgo = 600)
        BackupLeftovers.removeLeftoverExports(dir, now)
        assertTrue(waiting.exists(), "a choice may still come back for it")
        assertFalse(left.exists(), "the copy goes with its folder")
        assertFalse(leftByAnEarlierVersion.exists())
        assertTrue(staged.exists(), "only copies made to leave the phone")
    }

    @Test
    fun `what a backup step of an earlier run left goes at launch, and nothing else`(@TempDir dir: File) {
        val now = Instant.parse("2026-12-14T10:00:00Z")
        val backups = File(dir, "backups").apply { mkdirs() }
        val kept = File(dir, "kept-copies").apply { mkdirs() }
        fun file(folder: File, name: String) = File(folder, name).apply { writeText("x") }
        val staged = file(backups, "import-a.dosar")
        val read = File(backups, "import-b.files").apply { mkdirs() }
        file(read, "page.jpg")
        val unfinished = file(backups, ".c.partial")
        val unfinishedCopy = file(kept, ".d.partial")
        val keptCopy = file(kept, "dosar-siguranta-20261214-100000-abcd.dosar")
        val waiting = File(backups, "export-e").apply { mkdirs() }
        file(waiting, "DosarCuSina-2026-12-14.dosar")
        waiting.setLastModified(now.minusSeconds(60).toEpochMilli())
        val other = file(backups, "notes.txt")

        BackupLeftovers.removeLeftovers(backups, kept, now)

        assertFalse(staged.exists(), "a backup being brought in is read only by the run that copied it")
        assertFalse(read.exists(), "with the folder its documents' files were read into")
        assertFalse(unfinished.exists(), "a backup whose writing stopped part way is no backup")
        assertFalse(unfinishedCopy.exists(), "nor a copy kept before replacing that stopped part way")
        assertTrue(keptCopy.exists(), "a finished kept copy stays")
        assertTrue(waiting.exists(), "a copy made for saving waits its hour")
        assertTrue(other.exists(), "only what backups write")
    }

    @Test
    fun `a copy made for saving or sending goes with the folder of its own`(@TempDir dir: File) {
        val folder = File(dir, "export-a").apply { mkdirs() }
        val copy = File(folder, "DosarCuSina-2026-12-14.dosar").apply { writeText("x") }
        BackupOperations.discardExport(copy)
        assertFalse(folder.exists())
        val alone = File(dir, "DosarCuSina-2026-12-14.dosar").apply { writeText("x") }
        BackupOperations.discardExport(alone)
        assertFalse(alone.exists())
        assertTrue(dir.exists(), "only the copy's own folder goes")
    }

    @Test
    fun `a backup to put back is copied in whole, and a file not handed over leaves nothing`() {
        val bytes = ByteArray(3 * ShareInbox.CHUNK_LENGTH + 17) { (it % 251).toByte() }
        val staged = runBlocking { BackupOperations.stageBackup(places) { bytes.inputStream() } }.getOrThrow()
        assertEquals(places.backups, staged.parentFile)
        assertTrue(staged.readBytes().contentEquals(bytes))
        staged.delete()

        val missing = runBlocking { BackupOperations.stageBackup(places) { null } }
        assertTrue(missing.isFailure)
        assertEquals(emptyList<File>(), places.backups.listFiles().orEmpty().toList())
    }

    @Test
    fun `a firm learned of in a category that isn't there stays protected, and still counts`() {
        val (_, binder) = openBinder()
        binder.unit.perform { step ->
            step.insert(
                IssuerLesson(
                    issuerKey = "cui:RO123",
                    issuerName = "ENGIE Romania S.A.",
                    fieldKey = "total",
                    label = "Total de plată",
                    categoryKey = "o-categorie-care-nu-exista",
                ),
            )
            step.insert(
                IssuerLesson(
                    issuerKey = "cui:RO123",
                    issuerName = "ENGIE Romania S.A.",
                    fieldKey = "monthlyPrice",
                    label = "Suma datorată",
                    categoryKey = "subscription",
                ),
            )
        }
        val snapshot = runBlocking { binder.store.reading(BinderSnapshot::read) }
        val issuer = IssuerLessonsHelper.issuers(snapshot, binder.locks).single()
        assertTrue(issuer.isProtected, "One of its lessons comes from a category that can't be found")
        assertEquals(listOf("Suma datorată", "Total de plată"), issuer.lessons.map { it.label })
        assertEquals(1, IssuerLessonsHelper.issuerCount(snapshot))
    }

    @Test
    fun `backup password rule enforces length and matching repeat`() {
        assertFalse(BackupPasswordRule("", "").isReady)
        assertFalse(BackupPasswordRule("short", "short").isReady)
        assertNotNull(BackupPasswordRule("short", "short").passwordValidation.message)
        assertFalse(BackupPasswordRule("abcdefgh", "abcdefgi").isReady)
        assertNotNull(BackupPasswordRule("abcdefgh", "abcdefgi").repeatValidation.message)
        val valid = BackupPasswordRule("parola12", "parola12")
        assertTrue(valid.isReady)
        assertNull(valid.passwordValidation.message)
        assertNull(valid.repeatValidation.message)
        assertEquals(8, ArchiveEncryption.MINIMUM_PASSWORD_LENGTH)
    }

    @Test
    fun `encrypted backup inspection handles missing wrong and valid passwords and replace keeps safety copy`() =
        runBlocking {
            val (_, binder) = openBinder()
            try {
                binder.examples.loadExamples()
                val day = Instant.parse("2026-06-15T09:00:00Z")
                val exported = BackupOperations.exportToBackupsCache(binder, places, "parola12", day).getOrThrow()
                // Sent or saved under the name the person sees, in a folder of its own.
                assertEquals("DosarCuSina-2026-06-15.dosar", exported.name)
                assertEquals(places.backups, exported.parentFile?.parentFile)

                val firstAttempt = BackupOperations.inspectWithService(binder, exported, password = null)
                val lockedFirst = assertInstanceOf(
                    BackupOperations.InspectOutcome.NeedsPassword::class.java,
                    firstAttempt,
                )
                assertEquals(BackupOperations.PasswordAsked.FIRST, lockedFirst.locked.asked)

                val blankAttempt = BackupOperations.inspectWithService(binder, exported, password = "")
                val lockedBlank = assertInstanceOf(
                    BackupOperations.InspectOutcome.NeedsPassword::class.java,
                    blankAttempt,
                )
                assertEquals(BackupOperations.PasswordAsked.NOTHING_TYPED, lockedBlank.locked.asked)

                val wrongAttempt = BackupOperations.inspectWithService(binder, exported, password = "wrongpass")
                val lockedWrong = assertInstanceOf(
                    BackupOperations.InspectOutcome.NeedsPassword::class.java,
                    wrongAttempt,
                )
                assertEquals(BackupOperations.PasswordAsked.WRONG, lockedWrong.locked.asked)

                val rightAttempt = BackupOperations.inspectWithService(binder, exported, password = "parola12")
                val ready = assertInstanceOf(BackupOperations.InspectOutcome.Ready::class.java, rightAttempt)
                assertTrue(BackupWording.summary(ready.pending.summary).isNotBlank())

                val imported = BackupOperations.importPending(
                    binder = binder,
                    places = places,
                    pending = ready.pending,
                    mode = ArchiveImportMode.REPLACE,
                    keepSafetyCopy = true,
                ).getOrThrow()
                assertTrue(BackupWording.result(imported).isNotBlank())
                assertEquals(1, KeptCopies.list(places.keptCopies).size)
            } finally {
                binder.close()
            }
        }

    @Test
    fun `kept copies trims older safety backups above limit`() {
        val (_, binder) = openBinder()
        try {
            repeat(5) { idx ->
                KeptCopies.saveSafetyCopy(
                    binder = binder,
                    folder = places.keptCopies,
                    now = Instant.parse("2026-06-1${idx}T09:00:00Z"),
                )
            }
            assertEquals(KeptCopies.MAX_KEPT, KeptCopies.list(places.keptCopies).size)
        } finally {
            runBlocking { binder.close() }
        }
    }

    @Test
    fun `lowering a category lock requires biometric confirmation`() = runBlocking {
        val (_, binder) = openBinder()
        try {
            val tpl = binder.snapshot.value.all(Tables.templates).first()
            binder.templates.setSensitive(tpl, isSensitive = true)
            assertTrue(binder.locks.isSensitive(tpl))

            val deniedSession = UnlockSession(LockPrompt { UnlockResult.CANCELLED })
            assertNull(deniedSession.confirmLowering("Confirmă că ești tu."))
            assertThrows(LockLowering.Needed::class.java) {
                binder.templates.setSensitive(tpl, isSensitive = false, lowering = null)
            }
            assertTrue(binder.locks.isSensitive(tpl))

            val approvedSession = UnlockSession(LockPrompt.Direct)
            val lowering = approvedSession.confirmLowering("Confirmă că ești tu.")
            assertNotNull(lowering)
            binder.templates.setSensitive(tpl, isSensitive = false, lowering = lowering)
            assertFalse(binder.locks.isSensitive(tpl))
        } finally {
            binder.close()
        }
    }

    @Test
    fun `settings status and repair group wordings are android neutral and complete`() {
        val status = SettingsStatus.protection(
            appLock = false,
            lockedCategories = 2,
            unlockName = LockedWording.deviceUnlock,
            needsChoosingAgain = false,
        )
        assertTrue(status.contains("Codul telefonului"))
        assertFalse(status.contains("Face ID"))
        assertFalse(status.contains("iPhone"))

        for (group in DataRepairGroup.entries) {
            assertTrue(DataRepairWording.groupTitle(group).isNotBlank(), "Empty title for $group")
        }
    }
}
