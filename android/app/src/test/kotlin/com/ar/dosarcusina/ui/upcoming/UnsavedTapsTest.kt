package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.sideeffects.OutsideActionFailures.Failure
import com.ar.dosarcusina.app.sideeffects.OutsideSurface
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** „Nu s-a salvat” says what the iPhone's says: which tap, where and when, the name hidden while locked. */
class UnsavedTapsTest {
    @TempDir
    lateinit var tempDir: File

    private val zone = ZoneId.of("Europe/Bucharest")
    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val today = CalendarDay(2026, 11, 10)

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

    private fun rows(binder: OpenBinder): Map<UUID, UpcomingRowMeta> {
        binder.refreshSnapshot()
        val snap = binder.snapshot.value
        return UpcomingSnapshotBuilder.build(snap, binder.binderLocks(snap), binder.repairs.state.value, today).rowsById
    }

    @Test
    fun `it says which tap didn't save`() {
        assertEquals("„ITP” nu s-a bifat", UnsavedTapWording.title(DeadlineChange.CLOSE, "ITP"))
        assertEquals("„ITP” nu s-a amânat", UnsavedTapWording.title(DeadlineChange.SNOOZE, "ITP"))
        assertEquals("„ITP” nu s-a bifat", UnsavedTapWording.title(null, "ITP"))
    }

    @Test
    fun `it says where and when`() {
        assertEquals("Din widget, 10\u00A0noiembrie", UnsavedTapWording.detail(OutsideSurface.WIDGET, now, today, zone))
        assertEquals(
            "Din notificare, 10\u00A0noiembrie 2025",
            UnsavedTapWording.detail(OutsideSurface.NOTIFICATION, Instant.parse("2025-11-10T07:00:00Z"), today, zone),
        )
        // Kept before where and when were.
        assertNull(UnsavedTapWording.detail(null, null, today, zone))
        assertNull(UnsavedTapWording.detail(OutsideSurface.WIDGET, null, today, zone))
    }

    @Test
    fun `only taps still about their cycle, newest first, the name hidden while locked`() {
        val binder = openBinder()
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val itp = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
            val rca = binder.obligations.create("RCA", ObligationKind.INSURANCE, due, car)
            val rows = rows(binder)
            val older = Failure(itp.id, due, DeadlineChange.CLOSE, OutsideSurface.WIDGET, now.minusSeconds(3600))
            val newer = Failure(rca.id, due, DeadlineChange.SNOOZE, OutsideSurface.NOTIFICATION, now)
            val otherCycle = Failure(rca.id, due.addingDays(-365), DeadlineChange.CLOSE, OutsideSurface.WIDGET, now)
            val gone = Failure(UUID.randomUUID(), due, DeadlineChange.CLOSE, OutsideSurface.WIDGET, now)

            val taps = UnsavedTapWording.taps(listOf(older, otherCycle, gone, newer), rows)
            assertEquals(listOf(rca.id, itp.id), taps.map { it.failure.obligationId })

            val locked = taps.first().meta.let { it.copy(snapshot = it.snapshot.copy(isSensitive = true)) }
            assertEquals("Un termen protejat", UnsavedTapWording.name(locked, isUnlocked = false))
            assertEquals("RCA", UnsavedTapWording.name(locked, isUnlocked = true))
        } finally {
            runBlocking { binder.close() }
        }
    }
}
