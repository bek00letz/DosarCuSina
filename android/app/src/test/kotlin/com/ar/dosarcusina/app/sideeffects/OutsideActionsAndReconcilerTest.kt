package com.ar.dosarcusina.app.sideeffects

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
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
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.widgets.WidgetCompletion
import com.ar.dosarcusina.core.widgets.WidgetFeed
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

class OutsideActionsAndReconcilerTest {
    @TempDir
    lateinit var tempDir: File

    private val fixedInstant = Instant.parse("2026-11-10T07:00:00Z")
    private val today = CalendarDay.of(fixedInstant, DosarCalendar.zone())

    private fun openGraph(name: String): Pair<AppGraph, OpenBinder> {
        val root = File(tempDir, name)
        val places = AppPlaces.under(File(root, "files"), File(root, "cache"))
        val client = InMemoryNotificationClient()
        var widgetRefreshes = 0
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            notificationClient = client,
            widgetUpdater = WidgetUpdater { widgetRefreshes += 1 },
        ) { fixedInstant }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return graph to (state as BinderState.Ready).binder
    }

    @Test
    fun `completing open obligation outside the app advances cycle and ignores stale cycle`() = runBlocking {
        val (graph, binder) = openGraph("open")
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val created = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()

            val first = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(created.id, due),
                OutsideSurface.WIDGET,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Applied, first)

            val reloaded = binder.snapshot.value.all(Tables.obligations).first { it.id == created.id }
            assertEquals(ObligationStatus.DONE, reloaded.status)

            val stale = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(created.id, due),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.AlreadyClosed, stale)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a locked category refuses silent completion and requests open route`() = runBlocking {
        val (graph, binder) = openGraph("locked")
        try {
            val idTemplate = binder.snapshot.value.all(Tables.templates).byKey()
                .getValue(BuiltInTemplates.Key.DOCUMENTS)
            val doc = binder.assets.create("Ion Popescu", idTemplate, FieldValues())
            binder.unit.perform(now = fixedInstant) { step ->
                step.update(binder.locks.setLock(idTemplate, locked = true, lowering = null, now = fixedInstant))
            }
            val due = today.addingDays(1)
            val obligation = binder.obligations.create("Reînnoire buletin", ObligationKind.LEGAL, due, doc)
            binder.refreshSnapshot()

            val lockedOutcome = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(obligation.id, due),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(
                OutsideOutcome.OpenApp(AppRoute.Completion(obligation.id, due)),
                lockedOutcome,
            )
            val stillOpen = binder.snapshot.value.all(Tables.obligations).first { it.id == obligation.id }
            assertEquals(ObligationStatus.ACTIVE, stillOpen.status)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `snoozing a locked category's deadline from a reminder goes through where it is`() = runBlocking {
        val (graph, binder) = openGraph("snooze-locked")
        try {
            val idTemplate = binder.snapshot.value.all(Tables.templates).byKey()
                .getValue(BuiltInTemplates.Key.DOCUMENTS)
            val doc = binder.assets.create("Ion Popescu", idTemplate, FieldValues())
            binder.unit.perform(now = fixedInstant) { step ->
                step.update(binder.locks.setLock(idTemplate, locked = true, lowering = null, now = fixedInstant))
            }
            val due = today.addingDays(1)
            val obligation = binder.obligations.create("Reînnoire buletin", ObligationKind.LEGAL, due, doc)
            binder.refreshSnapshot()

            // „Amână” asks nothing (DeadlineChange): no app opened, the deadline snoozed in place.
            val snoozed = graph.outsideEngine.perform(
                binder,
                OutsideAction.Snooze(obligation.id, due, days = 3),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Applied, snoozed)
            val row = binder.snapshot.value.all(Tables.obligations).first { it.id == obligation.id }
            assertEquals(today.addingDays(3), row.snoozedUntil)
            assertEquals(ObligationStatus.ACTIVE, row.status)

            // With the whole app locked too.
            graph.preferences[PREF_APP_LOCK] = JsonPrimitive(true)
            val underAppLock = graph.outsideEngine.perform(
                binder,
                OutsideAction.Snooze(obligation.id, due, days = 3),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Applied, underAppLock)

            // Closing it still opens the app to unlock first.
            val closing = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(obligation.id, due),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.OpenApp(AppRoute.Completion(obligation.id, due)), closing)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `an old reminder's snooze changes nothing on the next cycle`() = runBlocking {
        val (graph, binder) = openGraph("snooze-stale")
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val created = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()
            val stale = graph.outsideEngine.perform(
                binder,
                OutsideAction.Snooze(created.id, due.addingDays(-365), days = 3),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.AlreadyClosed, stale)
            assertNull(binder.snapshot.value.all(Tables.obligations).first { it.id == created.id }.snoozedUntil)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a failed tap is forgotten once its cycle closes on the deadline's page`() = runBlocking {
        val (graph, binder) = openGraph("failure-cycle")
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val created = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()
            graph.outsideFailures.record(OutsideAction.Complete(created.id, due), OutsideSurface.WIDGET, fixedInstant)
            graph.sideEffects.reconcileNow(binder)
            assertEquals(listOf(created.id), graph.outsideFailures.failures.value.map { it.obligationId })

            // Closed from its own page, not from Urmează's retry: the failure goes with its cycle.
            binder.obligations.complete(created, cycle = due)
            binder.refreshSnapshot()
            graph.sideEffects.reconcileNow(binder)
            assertTrue(graph.outsideFailures.failures.value.isEmpty())
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a failed tap stays through a retry that saves, until its cycle closes`() = runBlocking {
        val (graph, binder) = openGraph("failure-retry")
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val created = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()
            val snooze = OutsideAction.Snooze(created.id, due, days = 3)
            graph.outsideFailures.record(snooze, OutsideSurface.NOTIFICATION, fixedInstant)

            // As on the iPhone, saving it again doesn't take the note away: only its cycle closing does.
            val retried = graph.outsideEngine.perform(
                binder,
                OutsideAction.Snooze(created.id, due, days = 3),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Applied, retried)
            graph.sideEffects.reconcileNow(binder)
            assertEquals(listOf(created.id), graph.outsideFailures.failures.value.map { it.obligationId })

            val closed = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(created.id, due),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Applied, closed)
            graph.sideEffects.reconcileNow(binder)
            assertTrue(graph.outsideFailures.failures.value.isEmpty())

            // „Ascunde” takes one away by itself.
            graph.outsideFailures.record(OutsideAction.Complete(created.id, due), OutsideSurface.WIDGET, fixedInstant)
            graph.outsideFailures.dismiss(created.id)
            assertTrue(graph.outsideFailures.failures.value.isEmpty())
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a widget's Gata for a deadline locked since waits in Urmeaza`() = runBlocking {
        val (graph, binder) = openGraph("widget-locked")
        try {
            val idTemplate = binder.snapshot.value.all(Tables.templates).byKey()
                .getValue(BuiltInTemplates.Key.DOCUMENTS)
            val doc = binder.assets.create("Ion Popescu", idTemplate, FieldValues())
            val due = today.addingDays(1)
            val obligation = binder.obligations.create("Reînnoire buletin", ObligationKind.LEGAL, due, doc)
            binder.unit.perform(now = fixedInstant) { step ->
                step.update(binder.locks.setLock(idTemplate, locked = true, lowering = null, now = fixedInstant))
            }
            binder.refreshSnapshot()
            val outcome = graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(obligation.id, due),
                OutsideSurface.WIDGET,
                fixedInstant,
            )
            assertInstanceOf(OutsideOutcome.OpenApp::class.java, outcome)
            val failure = graph.outsideFailures.failures.value.single()
            assertEquals(obligation.id, failure.obligationId)
            assertEquals(OutsideSurface.WIDGET, failure.surface)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a reminder's tap for a deadline locked since waits in Urmeaza too`() = runBlocking {
        val (graph, binder) = openGraph("notification-locked")
        try {
            val idTemplate = binder.snapshot.value.all(Tables.templates).byKey()
                .getValue(BuiltInTemplates.Key.DOCUMENTS)
            val doc = binder.assets.create("Ion Popescu", idTemplate, FieldValues())
            val due = today.addingDays(1)
            val obligation = binder.obligations.create("Reînnoire buletin", ObligationKind.LEGAL, due, doc)
            binder.unit.perform(now = fixedInstant) { step ->
                step.update(binder.locks.setLock(idTemplate, locked = true, lowering = null, now = fixedInstant))
            }
            binder.refreshSnapshot()
            graph.outsideEngine.perform(
                binder,
                OutsideAction.Complete(obligation.id, due),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            val failure = graph.outsideFailures.failures.value.single()
            assertEquals(obligation.id, failure.obligationId)
            assertEquals(OutsideSurface.NOTIFICATION, failure.surface)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a reminder's tap while the binder can't be opened is kept for Urmeaza`() {
        val (graph, binder) = openGraph("unavailable")
        try {
            val id = java.util.UUID.randomUUID()
            val outcome = graph.outsideEngine.performOrKeep(
                null,
                OutsideAction.Snooze(id, today, days = 3),
                OutsideSurface.NOTIFICATION,
                fixedInstant,
            )
            assertEquals(OutsideOutcome.Failed(id), outcome)
            val failure = graph.outsideFailures.failures.value.single()
            assertEquals(id, failure.obligationId)
            assertEquals(OutsideSurface.NOTIFICATION, failure.surface)
            assertEquals(fixedInstant, failure.failedAt)
        } finally {
            runBlocking { binder.close() }
        }
    }

    @Test
    fun `a widget's Gata applied later is dated when it was tapped`() = runBlocking {
        val (graph, binder) = openGraph("widget-late")
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(2)
            val obligation = binder.obligations.create("Rovinieta", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()
            val tappedAt = fixedInstant.minusSeconds(2 * 86_400L)
            graph.widgetQueue.enqueue(WidgetCompletion(obligation.id, due, requestedAt = tappedAt))
            graph.sideEffects.reconcileNow(binder)

            assertTrue(graph.widgetQueue.all().isEmpty())
            val entry = binder.snapshot.value.all(Tables.history).single { it.cycleDueDayISO == due.isoString }
            assertEquals(tappedAt, entry.occurredAt)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a widget's Gata that couldn't be saved stays to be tried again`() = runBlocking {
        val (graph, binder) = openGraph("widget-kept")
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
        val due = today.addingDays(2)
        val obligation = binder.obligations.create("Rovinieta", ObligationKind.LEGAL, due, car)
        binder.refreshSnapshot()
        val tap = WidgetCompletion(obligation.id, due, requestedAt = fixedInstant)
        graph.widgetQueue.enqueue(tap)
        try {
            // The store refuses what the tap saves (a full disk, say): the tap fails.
            binder.store.reading { database ->
                database.useWriterConnection {
                    it.executeSQL(
                        "CREATE TRIGGER fullDisk BEFORE INSERT ON HistoryEntry BEGIN SELECT RAISE(ABORT, 'full'); END",
                    )
                }
            }
            graph.sideEffects.reconcileNow(binder)

            assertEquals(listOf(tap), graph.widgetQueue.all())
            assertEquals(obligation.id, graph.outsideFailures.failures.value.single().obligationId)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `a widget tap left a month unapplied is dropped`() {
        val (graph, binder) = openGraph("widget-old")
        try {
            val id = java.util.UUID.randomUUID()
            val monthAgo = fixedInstant.minusSeconds(31 * 86_400L)
            graph.widgetQueue.enqueue(WidgetCompletion(id, today, requestedAt = monthAgo))
            graph.widgetQueue.enqueue(WidgetCompletion(id, today.addingDays(1), requestedAt = fixedInstant))
            graph.widgetQueue.remove(emptyList(), fixedInstant)
            assertEquals(listOf(today.addingDays(1)), graph.widgetQueue.all().map { it.dueDay })
        } finally {
            runBlocking { binder.close() }
        }
    }

    @Test
    fun `coordinator schedules, writes the widget feed, drains the queue, names under the app lock`() = runBlocking {
        val (graph, binder) = openGraph("coordinator")
        val client = graph.notificationClient as InMemoryNotificationClient
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val due = today.addingDays(5)
            val obligation = binder.obligations.create("RCA", ObligationKind.LEGAL, due, car)
            binder.refreshSnapshot()
            graph.sideEffects.reconcileNow(binder)

            assertTrue(client.scheduled.isNotEmpty())
            val feedFile = File(graph.places.widgets, WidgetFeed.FILE_NAME)
            assertTrue(feedFile.exists())
            val feed = WidgetFeed.decode(feedFile.readText())
            assertNotNull(feed)
            assertEquals(listOf(obligation.id), feed!!.items.map { it.obligationId })
            assertEquals("RCA", feed.items.single().title)

            // The app lock alone protects nothing outside the app, as on the iPhone.
            graph.preferences[PREF_APP_LOCK] = JsonPrimitive(true)
            graph.sideEffects.reconcileNow(binder)
            assertTrue(client.scheduled.values.none { it.planned.isProtected })
            assertTrue(client.scheduled.values.all { it.message.title.contains("RCA") })

            graph.preferences[PREF_APP_LOCK] = JsonPrimitive(false)
            graph.widgetQueue.enqueue(WidgetCompletion(obligation.id, due))
            graph.sideEffects.reconcileNow(binder)
            assertTrue(graph.widgetQueue.all().isEmpty())
            val updated = binder.snapshot.value.all(Tables.obligations).first { it.id == obligation.id }
            assertEquals(ObligationStatus.DONE, updated.status)

            graph.preferences[PREF_NOTIFICATIONS_ON] = JsonPrimitive(false)
            graph.sideEffects.reconcileNow(binder)
            assertTrue(client.scheduled.isEmpty())
            assertFalse(WidgetStateMeta.read(graph.places.widgets, graph.log).appLockOn)
        } finally {
            binder.close()
        }
    }

    @Test
    fun `under the app lock alone a reminder names its deadline and closes in place, a locked category doesn't`() =
        runBlocking {
            val (graph, binder) = openGraph("app-lock-outside")
            val client = graph.notificationClient as InMemoryNotificationClient
            try {
                val vehicle = binder.snapshot.value.all(Tables.templates).byKey()
                    .getValue(BuiltInTemplates.Key.VEHICLE)
                val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
                val due = today.addingDays(5)
                val rca = binder.obligations.create("RCA", ObligationKind.LEGAL, due, car)
                val itp = binder.obligations.create("ITP", ObligationKind.LEGAL, due, car)
                binder.refreshSnapshot()
                graph.preferences[PREF_APP_LOCK] = JsonPrimitive(true)
                graph.sideEffects.reconcileNow(binder)

                val rcaReminders = client.scheduled.values.filter { it.planned.obligationId == rca.id }
                assertTrue(rcaReminders.isNotEmpty())
                assertTrue(rcaReminders.none { it.planned.isProtected })
                assertTrue(rcaReminders.all { it.message.title.contains("RCA") })
                val closed = graph.outsideEngine.perform(
                    binder,
                    OutsideAction.Complete(rca.id, due),
                    OutsideSurface.NOTIFICATION,
                    fixedInstant,
                )
                assertEquals(OutsideOutcome.Applied, closed)
                val row = binder.snapshot.value.all(Tables.obligations).first { it.id == rca.id }
                assertEquals(ObligationStatus.DONE, row.status)

                // A locked category still reminds in generic words and opens the app to close.
                binder.unit.perform(now = fixedInstant) { step ->
                    step.update(binder.locks.setLock(vehicle, locked = true, lowering = null, now = fixedInstant))
                }
                binder.refreshSnapshot()
                graph.sideEffects.reconcileNow(binder)
                val itpReminders = client.scheduled.values.filter { it.planned.obligationId == itp.id }
                assertTrue(itpReminders.isNotEmpty())
                assertTrue(itpReminders.all { it.planned.isProtected })
                assertTrue(itpReminders.none { it.message.title.contains("ITP") })
                val opened = graph.outsideEngine.perform(
                    binder,
                    OutsideAction.Complete(itp.id, due),
                    OutsideSurface.NOTIFICATION,
                    fixedInstant,
                )
                assertEquals(OutsideOutcome.OpenApp(AppRoute.Completion(itp.id, due)), opened)
            } finally {
                binder.close()
            }
        }
}
