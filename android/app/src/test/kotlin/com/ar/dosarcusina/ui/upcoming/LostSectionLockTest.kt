package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.attention.AttentionSectionGroup
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.shell.RouteLock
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
 * A deadline whose section is gone but whose id still names it reads as locked while anything of the
 * binder is, on every surface (Urmează, reminders and the widget, its page and its sheets); one of the
 * whole household's, which names no section, stays open. The iOS app's `LockedSectionsEverywhereTests`.
 */
class LostSectionLockTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val today = CalendarDay.of(now, DosarCalendar.zone())
    private val gone = UUID.fromString("00000000-0000-4000-8000-0000000000c1")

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

    /** A deadline of the whole household's, and one that lost its section (its id still names it). */
    private fun deadlines(binder: OpenBinder): Pair<Obligation, Obligation> {
        val chore = binder.obligations.create("Gunoi", ObligationKind.MAINTENANCE, today.addingDays(2), null)
        val made = binder.obligations.create("RCA", ObligationKind.LEGAL, today.addingDays(3), null)
        // As a backup brings it from a phone where its section was deleted: no link, the id of what held it.
        binder.unit.perform { step ->
            step.update(requireNotNull(step.row(Tables.obligations, made.pk)).copy(assetID = gone))
        }
        binder.refreshSnapshot()
        val lost = binder.snapshot.value.row(Tables.obligations, made.pk)
        assertEquals(gone, lost?.assetID, "A save keeps the id of what is no longer here")
        return chore to requireNotNull(lost)
    }

    /** Locks the cars, so something of the binder is locked. */
    private fun lockSomething(binder: OpenBinder) {
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        binder.templates.setSensitive(vehicle, true)
        binder.refreshSnapshot()
    }

    @Test
    fun `a deadline that lost its section is locked everywhere, the household's stays open`() = runBlocking {
        val binder = openBinder()
        try {
            val (chore, lost) = deadlines(binder)
            lockSomething(binder)
            val snap = binder.snapshot.value
            val locks = binder.binderLocks(snap)
            assertTrue(locks.anySectionLocked)

            val outside = DosarSnapshotQueries.deadlines(snap, locks).associateBy { it.id }
            assertTrue(outside.getValue(lost.id).isSensitive, "Reminders and the widget keep it locked")
            assertFalse(outside.getValue(chore.id).isSensitive, "The household's deadline names nothing to lock")

            val upcoming = UpcomingSnapshotBuilder.build(snap, locks, binder.repairs.state.value, today).rowsById
            assertTrue(upcoming.getValue(lost.id).snapshot.isSensitive, "Urmează asks to unlock before closing it")
            assertFalse(upcoming.getValue(chore.id).snapshot.isSensitive)

            assertEquals(RouteLock.UnknownSection, DosarSnapshotQueries.routeLockFor(lost, snap), "Its page and sheets")
            assertEquals(RouteLock.Open, DosarSnapshotQueries.routeLockFor(chore, snap))
            assertEquals(RouteLock.UnknownSection, DosarSnapshotQueries.routeLockFor(null, snap), "Not here any more")
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a deadline that lost its section is listed apart from the household's, and says so`() = runBlocking {
        val binder = openBinder()
        try {
            // Both a month away, so Urmează lists them under Curând, in their groups.
            val chore = binder.obligations.create("Curățenie", ObligationKind.MAINTENANCE, today.addingDays(20), null)
            val made = binder.obligations.create("Revizie", ObligationKind.MAINTENANCE, today.addingDays(25), null)
            binder.unit.perform { step ->
                step.update(requireNotNull(step.row(Tables.obligations, made.pk)).copy(assetID = gone))
            }
            binder.refreshSnapshot()
            val snap = binder.snapshot.value
            val locks = binder.binderLocks(snap)

            val outside = DosarSnapshotQueries.deadlines(snap, locks).associateBy { it.id }
            assertTrue(outside.getValue(made.id).sectionIsGone, "Reminders and the widget read the same answer")
            assertFalse(outside.getValue(chore.id).sectionIsGone)

            val state = UpcomingSnapshotBuilder.build(snap, locks, binder.repairs.state.value, today)
            val lostGroup = state.digest.soon.single { made.id in it.entries.map(AttentionEntry::id) }
            val household = state.digest.soon.single { chore.id in it.entries.map(AttentionEntry::id) }
            assertTrue(lostGroup.sectionIsGone)
            assertEquals(listOf(made.id), lostGroup.entries.map(AttentionEntry::id), "Never with the household's")
            assertFalse(household.sectionIsGone)
            fun header(group: AttentionSectionGroup) =
                LockedWording.place(group.sectionName, group.sectionIsGone, isLocked = false)
            fun row(id: UUID) = state.rowsById.getValue(id).displaySectionName(isUnlocked = true)
            assertEquals("Rămase fără secțiune", header(lostGroup))
            assertEquals("Pentru toată casa", header(household))
            assertEquals("Rămase fără secțiune", row(made.id))
            assertEquals("Pentru toată casa", row(chore.id))

            lockSomething(binder)
            val locked = binder.snapshot.value
            val rows = UpcomingSnapshotBuilder
                .build(locked, binder.binderLocks(locked), binder.repairs.state.value, today)
                .rowsById
            assertEquals("Secțiune protejată", rows.getValue(made.id).displaySectionName(isUnlocked = false))
            assertEquals("Pentru toată casa", rows.getValue(chore.id).displaySectionName(isUnlocked = false))
        } finally {
            binder.close()
        }
    }
}
