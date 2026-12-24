package com.ar.dosarcusina.app

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.archive.ArchiveImportResult
import com.ar.dosarcusina.core.readiness.ReadinessScenario
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.dosar.BinderBoxBuilder
import com.ar.dosarcusina.ui.ds.DSColors
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.readiness.ReadinessBinderMapper
import com.ar.dosarcusina.ui.readiness.render
import com.ar.dosarcusina.ui.settings.BackupOperations
import com.ar.dosarcusina.ui.settings.BackupWording
import com.ar.dosarcusina.ui.upcoming.UpcomingSnapshotBuilder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

/**
 * End-to-end JVM integration across Wave B1-B4 models over [AppGraph]: examples, Dosar boxes,
 * Urmează deadlines with lock masking, SearchIndexer, Readiness checklists, and `.dosar` round-trip.
 */
class WaveBIntegrationTest {
    @TempDir
    lateinit var tempDir: File

    private val fixedInstant: Instant = Instant.parse("2026-06-15T09:00:00Z")

    private fun openBinder(name: String): Pair<AppPlaces, OpenBinder> {
        val root = File(tempDir, name)
        val places = AppPlaces.under(File(root, "files"), File(root, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) { fixedInstant }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return places to (state as BinderState.Ready).binder
    }

    @Test
    fun `example binder flows cleanly through Dosar, Urmeaza, Cauta, Readiness and Backup`() = runBlocking {
        val (sourcePlaces, source) = openBinder("source")
        val (targetPlaces, target) = openBinder("target")
        try {
            source.examples.loadExamples()
            source.refreshSnapshot()
            verifyLoadedSurfaces(source)
            verifyLockToggle(source)
            verifyBackupRoundTrip(source, sourcePlaces, target, targetPlaces)
        } finally {
            source.close()
            target.close()
        }
    }

    private suspend fun verifyLoadedSurfaces(source: OpenBinder) {
        val snap = source.snapshot.value
        val locks = source.binderLocks(snap)
        val zone = DosarCalendar.zone()
        val today = CalendarDay.of(fixedInstant, zone)

        val grid = BinderBoxBuilder.build(snap, locks, emptyList(), DSColors.Light, today, zone)
        assertTrue(grid.boxes.any { it.isExample }, "Dosar grid renders example boxes")

        val upcoming = UpcomingSnapshotBuilder.build(snap, locks, source.repairs.state.value, today, zone)
        assertTrue(upcoming.rowsById.isNotEmpty(), "Urmează collects example deadlines")

        val searchResults = source.search.rebuild().search("golf")
        assertTrue(searchResults.isNotEmpty(), "Caută indexes loaded example vehicles")

        val readinessAssets = ReadinessBinderMapper.map(snap, locks, zone)
        val vehicles = readinessAssets.filter { it.templateKey == "vehicle" }
        assertTrue(vehicles.isNotEmpty())
        val saleChecklist = ReadinessBinderMapper.engine().checklist(
            ReadinessScenario.Sale(vehicles.first().id),
            readinessAssets,
            today,
        )
        assertTrue(saleChecklist.groups.all { it.title.render().isNotBlank() })
    }

    private suspend fun verifyLockToggle(source: OpenBinder) {
        val snap = source.snapshot.value
        val templates = snap.all(Tables.templates).byKey()
        val zone = DosarCalendar.zone()
        val today = CalendarDay.of(fixedInstant, zone)
        val lockedVehicle = templates.getValue("vehicle")
        source.unit.perform { step ->
            step.update(source.locks.setLock(lockedVehicle, locked = true, lowering = null, now = fixedInstant))
        }
        source.refreshSnapshot()
        val lockedUpcoming = UpcomingSnapshotBuilder.build(
            source.snapshot.value,
            source.binderLocks(source.snapshot.value),
            source.repairs.state.value,
            today,
            zone,
        )
        assertTrue(lockedUpcoming.lockedCategoriesCount >= 1)
        assertTrue(LockedWording.section.isNotBlank())

        val confirmation = object : LockLowering.Confirmation() {
            override suspend fun confirmed(reason: String): Boolean = true
        }
        val lowering = confirmation.confirmLowering("test")!!
        source.unit.perform { step ->
            step.update(source.locks.setLock(lockedVehicle, locked = false, lowering = lowering, now = fixedInstant))
        }
    }

    private suspend fun verifyBackupRoundTrip(
        source: OpenBinder,
        sourcePlaces: AppPlaces,
        target: OpenBinder,
        targetPlaces: AppPlaces,
    ) {
        val exported = BackupOperations.exportToBackupsCache(source, sourcePlaces, "parola12").getOrThrow()
        val inspected = BackupOperations.inspectWithService(target, exported, password = "parola12")
        val ready = assertInstanceOf(BackupOperations.InspectOutcome.Ready::class.java, inspected)
        val imported = BackupOperations.importPending(
            binder = target,
            places = targetPlaces,
            pending = ready.pending,
            mode = ArchiveImportMode.REPLACE,
            keepSafetyCopy = false,
        ).getOrThrow()
        assertTrue(imported.inserted > 0)
        target.refreshSnapshot()
        assertEquals(
            source.snapshot.value.all(Tables.assets).size,
            target.snapshot.value.all(Tables.assets).size,
        )
    }

    @Test
    fun `Android wording overrides iCloud path in BackupWording`() {
        val warning = BackupWording.replaceWarning()
        assertTrue(warning.contains("Setări › Copie de siguranță"))
        assertFalse(warning.contains("iCloud"))
    }

    @Test
    fun `the backup's words count the codes that go and those that didn't come in`() {
        assertFalse(BackupWording.replaceWarning(codesGoing = 0).contains("coduri"))
        assertTrue(BackupWording.replaceWarning(codesGoing = 2).endsWith("rămân doar în copia păstrată acum."))
        assertTrue(BackupWording.replaceWarning(codesGoing = 2).contains("2 coduri"))
        val result = BackupWording.result(ArchiveImportResult(inserted = 1, codesNotBack = 3))
        assertTrue(result.contains("3 coduri din copie nu au intrat în dosar"))
        assertFalse(BackupWording.result(ArchiveImportResult(inserted = 1)).contains("coduri"))
    }

    @Test
    fun `the password sheet says how many codes are closed on this phone, and nothing when none are`() {
        assertNull(BackupWording.closedHere(0))
        assertTrue(BackupWording.closedHere(1)!!.startsWith("Un cod e închis pe acest telefon"))
        val two = BackupWording.closedHere(2)!!
        assertTrue(two.startsWith("2 coduri sunt închise"))
        assertTrue(two.endsWith("din Setări › Protecție."))
    }
}
