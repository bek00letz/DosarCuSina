package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * A reminder's or widget's tap that didn't save stays under „Nu s-a salvat” until the retry from
 * Urmează has saved: the row's actions say so only once the store kept the change.
 */
class UpcomingRetryTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val today = CalendarDay.of(now, DosarCalendar.zone())

    private fun openBinder(): OpenBinder {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
        ) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return (state as BinderState.Ready).binder
    }

    /** An ITP due in two days on a placeholder car, and its row in Urmează. */
    private fun itpRow(binder: OpenBinder): UpcomingRowMeta {
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
        val created = binder.obligations.create("ITP", ObligationKind.LEGAL, today.addingDays(2), car)
        return row(binder, created.id)
    }

    private fun row(binder: OpenBinder, id: UUID): UpcomingRowMeta {
        binder.refreshSnapshot()
        val snap = binder.snapshot.value
        val state = UpcomingSnapshotBuilder.build(snap, binder.binderLocks(snap), binder.repairs.state.value, today)
        return state.rowsById.getValue(id)
    }

    @Test
    fun `a snooze from Urmeaza says it saved only once it did`() = runBlocking {
        val binder = openBinder()
        try {
            val row = itpRow(binder)
            var saved = 0
            coroutineScope { snoozeUpcomingRow(this, binder.obligations, null, row, true, today, 3) { saved += 1 } }
            assertEquals(1, saved)

            // The deadline was archived meanwhile: the retry can't save, and says nothing saved.
            binder.obligations.archive(row.obligation)
            coroutineScope { snoozeUpcomingRow(this, binder.obligations, null, row, true, today, 3) { saved += 1 } }
            assertEquals(1, saved)
        } finally {
            binder.store.close()
        }
    }

    @Test
    fun `a one-tap completion from Urmeaza says it saved only once it did`() = runBlocking {
        val binder = openBinder()
        try {
            val row = itpRow(binder).copy(isOneTap = true)
            val session = UnlockSession()
            var firstSaved = 0
            var retrySaved = 0
            coroutineScope {
                completeUpcomingRow(this, binder.obligations, session, null, row, true, {}, {}) { firstSaved += 1 }
            }
            assertEquals(1, firstSaved)
            // The cycle the row showed is closed now: tapping the same row again saves nothing.
            coroutineScope {
                completeUpcomingRow(this, binder.obligations, session, null, row, true, {}, {}) { retrySaved += 1 }
            }
            assertEquals(0, retrySaved)
        } finally {
            binder.store.close()
        }
    }

    @Test
    fun `in Urmeaza snoozing a locked deadline never asks to unlock, closing it does`() = runBlocking {
        val binder = openBinder()
        try {
            val row = itpRow(binder)
            val locked = row.copy(snapshot = row.snapshot.copy(isSensitive = true))
            var asked = 0
            val refusing = UnlockSession(
                LockPrompt {
                    asked += 1
                    UnlockResult.CANCELLED
                },
            )
            assertTrue(confirmProtectedAction(refusing, locked, isUnlocked = false, DeadlineChange.SNOOZE))
            assertEquals(0, asked)

            assertFalse(confirmProtectedAction(refusing, locked, isUnlocked = false, DeadlineChange.CLOSE))
            assertEquals(1, asked)
            // An open category, or the session already open, asks nothing either way.
            assertTrue(confirmProtectedAction(refusing, row, isUnlocked = false, DeadlineChange.CLOSE))
            assertTrue(confirmProtectedAction(refusing, locked, isUnlocked = true, DeadlineChange.CLOSE))
            assertEquals(1, asked)
        } finally {
            binder.store.close()
        }
    }
}
