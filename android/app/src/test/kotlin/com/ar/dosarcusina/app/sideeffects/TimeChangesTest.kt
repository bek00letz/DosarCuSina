package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.DatabaseBuilders
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** A pass at midnight where the phone is, as iOS's `timeChanges`. */
class TimeChangesTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `the next midnight is where the phone is now`() {
        val now = Instant.parse("2026-11-10T21:30:00Z")
        val bucharest = TimeChanges.nextMidnight(now, ZoneId.of("Europe/Bucharest"))
        assertEquals(Instant.parse("2026-11-10T22:00:00Z"), bucharest)
        val newYork = TimeChanges.nextMidnight(now, ZoneId.of("America/New_York"))
        assertEquals(Instant.parse("2026-11-11T05:00:00Z"), newYork)
    }

    @Test
    fun `every pass sets the next midnight's pass`() = runBlocking {
        val now = Instant.parse("2026-11-10T07:00:00Z")
        val set = mutableListOf<Instant>()
        val graph = AppGraph(
            places = AppPlaces.under(File(dir, "files"), File(dir, "cache")),
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            midnightAlarm = MidnightAlarm { set += it },
        ) { now }
        val binder = (graph.open() as BinderState.Ready).binder
        try {
            graph.sideEffects.reconcileNow(binder)
            assertEquals(TimeChanges.nextMidnight(now, DosarCalendar.zone()), set.last())
        } finally {
            binder.store.close()
        }
    }
}
