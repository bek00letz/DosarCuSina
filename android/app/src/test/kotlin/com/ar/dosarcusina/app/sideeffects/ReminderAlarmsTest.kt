package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.AppSources
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.w3c.dom.Element
import java.io.File
import java.time.Instant

/** Reminders the phone forgot come back, and a shown reminder goes only when iOS's rule says so. */
class ReminderAlarmsTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")
    private val today = CalendarDay.of(now, DosarCalendar.zone())

    private fun entry(id: String, fireAt: Instant) = ScheduledReminderEntry(
        identifier = id,
        obligationId = null,
        cycleIso = null,
        fireAtMillis = fireAt.toEpochMilli(),
        fingerprint = "fp-$id",
    )

    @Test
    fun `an alarm the phone forgot is no longer pending, so the next pass sets it again`() {
        val file = File(tempDir, "scheduled.json")
        val held = mutableSetOf("a", "b")
        val ledger = ScheduledReminderLedger(file, PhoneLog {}, alarmIsSet = { it in held }) { now }
        ledger.record(listOf(entry("a", now.plusSeconds(3600)), entry("b", now.plusSeconds(7200))))
        assertEquals(setOf("a", "b"), ledger.pending().keys)

        // The app stopped from Settings, or the phone restarted: the file stays, the alarms don't.
        held.clear()
        assertTrue(ledger.pending().isEmpty())
        // And the file no longer says they are set.
        held += setOf("a", "b")
        assertTrue(ledger.pending().isEmpty())
    }

    @Test
    fun `a reminder whose moment has passed is not pending, and a restart forgets every alarm`() {
        val file = File(tempDir, "scheduled.json")
        val ledger = ScheduledReminderLedger(file, PhoneLog {}, alarmIsSet = { true }) { now }
        ledger.record(listOf(entry("past", now.minusSeconds(60)), entry("ahead", now.plusSeconds(60))))
        assertEquals(setOf("ahead"), ledger.pending().keys)

        ledger.forgetAll()
        assertTrue(ledger.pending().isEmpty())
    }

    @Test
    fun `the ledger of this phone's alarms never goes to a new phone`() {
        for (rules in listOf("res/xml/data_extraction_rules.xml", "res/xml/backup_rules.xml")) {
            val excludes = AppSources.xml(rules).getElementsByTagName("exclude")
            val excluded = (0 until excludes.length).map { excludes.item(it) as Element }
                .filter { (it.parentNode as Element).tagName != "cloud-backup" }
                .map { it.getAttribute("domain") to it.getAttribute("path") }
            assertTrue("file" to "reminders/${ScheduledReminderLedger.FILE_NAME}" in excluded, rules)
            assertTrue("root" to "files/reminders/${ScheduledReminderLedger.FILE_NAME}" in excluded, rules)
        }
    }

    private fun openGraph(): Pair<AppGraph, OpenBinder> {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            notificationClient = InMemoryNotificationClient(),
        ) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return graph to (state as BinderState.Ready).binder
    }

    @Test
    fun `after the phone forgets its alarms, a pass sets every reminder again`() = runBlocking {
        val (graph, binder) = openGraph()
        val client = graph.notificationClient as InMemoryNotificationClient
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            binder.obligations.create("RCA", ObligationKind.LEGAL, today.addingDays(20), car)
            binder.refreshSnapshot()
            graph.sideEffects.reconcileNow(binder)
            val planned = client.scheduled.keys.toSet()
            assertTrue(planned.isNotEmpty())

            client.alarmsWereForgotten()
            val summary = graph.sideEffects.reconcileNow(binder)
            assertEquals(planned, client.scheduled.keys)
            assertEquals(planned.size, summary.scheduledCount)
        } finally {
            binder.store.close()
        }
    }

    @Test
    fun `with the app lock on, a shown reminder in generic words stays`() = runBlocking {
        val (graph, binder) = openGraph()
        val client = graph.notificationClient as InMemoryNotificationClient
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            binder.obligations.create("RCA", ObligationKind.LEGAL, today.addingDays(20), car)
            binder.refreshSnapshot()
            graph.preferences[PREF_APP_LOCK] = JsonPrimitive(true)
            graph.sideEffects.reconcileNow(binder)
            val fired = client.scheduled.values.first()
            assertTrue(fired.planned.isProtected)

            // The alarm fires, the reminder shows, and the receiver runs a pass right after.
            client.showReminder(fired.planned, fired.message)
            graph.sideEffects.reconcileNow(binder)
            assertEquals(setOf(fired.planned.identifier), client.shown.keys)
        } finally {
            binder.store.close()
        }
    }
}
