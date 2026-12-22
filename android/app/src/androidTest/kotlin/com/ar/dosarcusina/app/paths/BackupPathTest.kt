package com.ar.dosarcusina.app.paths

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.settings.BackupOperations
import com.ar.dosarcusina.ui.settings.BackupOperations.InspectOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A backup's path as Setări › Copie de siguranță takes it: the binder written to a `.dosar` (with a
 * password, sealed as it passes, and without one), read back, and brought in again.
 */
@RunWith(AndroidJUnit4::class)
class BackupPathTest {
    @Test
    fun aBackupWithAPasswordComesBackWhole() = runBlocking<Unit> {
        val binder = OnThePhone.binder()
        val (car, deadline) = OnThePhone.carWithDeadline(binder, "ITP", inDays = 40)
        val places = OnThePhone.graph.places
        val file = BackupOperations.exportToBackupsCache(binder, places, PASSWORD).getOrThrow()

        val asked = BackupOperations.inspectWithService(binder, file, null)
        assertTrue(asked.toString(), asked is InspectOutcome.NeedsPassword)
        val wrong = BackupOperations.inspectWithService(binder, file, "alta-parola")
        assertEquals(
            wrong.toString(),
            BackupOperations.PasswordAsked.WRONG,
            (wrong as InspectOutcome.NeedsPassword).locked.asked,
        )
        val ready = BackupOperations.inspectWithService(binder, file, PASSWORD)
        assertTrue(ready.toString(), ready is InspectOutcome.Ready)
        val pending = (ready as InspectOutcome.Ready).pending
        assertTrue(pending.summary.toString(), pending.summary.counts.assets >= 1)
        assertTrue(pending.summary.toString(), pending.summary.counts.obligations >= 1)

        binder.assets.delete(car)
        binder.refreshSnapshot()
        assertNull(binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == car.id })

        BackupOperations.importPending(binder, places, pending, ArchiveImportMode.REPLACE).getOrThrow()
        val restored = binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == car.id }
        assertNotNull("The car came back from the backup", restored)
        assertEquals("VW Golf 2018", restored?.name)
        assertNotNull("Its deadline came back too", OnThePhone.deadline(binder, deadline.id))
        binder.assets.delete(checkNotNull(restored))
    }

    @Test
    fun aBackupWithoutAPasswordComesBack() = runBlocking<Unit> {
        val binder = OnThePhone.binder()
        val (car, _) = OnThePhone.carWithDeadline(binder, "Rovinietă", inDays = 20)
        val places = OnThePhone.graph.places
        val file = BackupOperations.exportToBackupsCache(binder, places, null).getOrThrow()

        val ready = BackupOperations.inspectWithService(binder, file, null)
        assertTrue(ready.toString(), ready is InspectOutcome.Ready)
        val pending = (ready as InspectOutcome.Ready).pending
        assertTrue(pending.summary.toString(), pending.summary.counts.assets >= 1)

        BackupOperations.importPending(binder, places, pending, ArchiveImportMode.MERGE).getOrThrow()
        val kept = binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == car.id }
        assertNotNull("The car is still in the binder", kept)
        binder.assets.delete(checkNotNull(kept))
    }

    private companion object {
        /** A placeholder, typed as a person would. */
        const val PASSWORD = "parola-exemplu"
    }
}
