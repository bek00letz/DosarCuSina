package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.AppSources
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.core.reminders.ShownMoment
import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.w3c.dom.Element
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * A reminder whose moment passed while the phone was off shows once when reminders are planned
 * again, and each kind of reminder follows its own channel. Placeholder data only.
 */
class MissedRemindersPassTest {
    @TempDir
    lateinit var tempDir: File

    private val zone = ZoneId.of("Europe/Bucharest")
    private val due = CalendarDay(2026, 11, 15)
    private val rcaId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val itpId = UUID.fromString("55555555-5555-5555-5555-555555555555")

    private fun deadline(id: UUID, title: String, dueDay: CalendarDay = due, isSensitive: Boolean = false) =
        DeadlineSnapshot(
            id = id,
            status = ObligationStatus.ACTIVE,
            dueDay = dueDay,
            reminders = ReminderProfile(leadDays = listOf(7, 1, 0), consequence = Consequence.LEGAL),
            isSensitive = isSensitive,
            title = title,
            sectionName = "VW Golf 2018",
        )

    private val deadlines = listOf(deadline(rcaId, "RCA"), deadline(itpId, "ITP", due.addingDays(1)))

    private fun at(day: CalendarDay, hour: Int): Instant = day.startOfDay(zone).plusSeconds(hour * 3600L)

    private fun pass(
        client: InMemoryNotificationClient,
        now: Instant,
        deadlines: List<DeadlineSnapshot> = this.deadlines,
        notificationsOn: Boolean = true,
    ) = NotificationReconciler(client).reconcile(deadlines, notificationsOn, appLockOn = false, now = now, zone = zone)

    /** The phone was off: no alarm rang, and it forgot them all as it started. */
    private fun phoneOff(client: InMemoryNotificationClient) = client.alarmsWereForgotten()

    /** The phone stayed on: every alarm up to [until] rang and showed its reminder, which the person then cleared. */
    private fun ring(client: InMemoryNotificationClient, until: Instant) {
        val rang = client.scheduled.values.filter { !it.planned.fireAt.isAfter(until) }
        rang.forEach { client.showReminder(it.planned, it.message) }
        client.cancelPending(rang.map { it.planned.identifier }.toSet())
        client.cancelActive(client.shown.keys.toSet())
    }

    @Test
    fun `reminders missed while the phone was off show once, one per deadline, worded for now`() {
        val client = InMemoryNotificationClient()
        val before = at(CalendarDay(2026, 11, 7), 20)
        assertEquals(0, pass(client, before).missedShownCount)
        assertTrue(client.shown.isEmpty())

        phoneOff(client)
        val starts = at(due, 12)
        val summary = pass(client, starts)
        assertEquals(2, summary.missedShownCount)
        assertEquals(setOf(rcaId, itpId), client.shown.values.map { it.obligationId }.toSet())
        val titles = client.shownMessages.values.map { it.title }.toSet()
        assertEquals(setOf("Azi: RCA", "Mâine: ITP"), titles)

        // The next pass shows nothing again, and what was left is planned as before.
        client.shown.clear()
        client.shownMessages.clear()
        assertEquals(0, pass(client, starts.plusSeconds(60)).missedShownCount)
        assertTrue(client.shown.isEmpty())
        assertTrue(client.scheduled.isNotEmpty())
    }

    @Test
    fun `the first plan after the app arrives shows nothing from before`() {
        val client = InMemoryNotificationClient()
        assertNull(client.lastPass())
        assertEquals(0, pass(client, at(CalendarDay(2026, 11, 20), 12)).missedShownCount)
        assertTrue(client.shown.isEmpty())
    }

    @Test
    fun `a reminder its alarm showed is never shown again`() {
        val client = InMemoryNotificationClient()
        pass(client, at(CalendarDay(2026, 11, 13), 20))
        val rang = client.scheduled.values.filter { it.planned.fireAt <= at(due, 12) }
        assertTrue(rang.isNotEmpty())
        // Each alarm rang and showed, but no pass ran after (the binder couldn't be read then).
        rang.forEach { client.showReminder(it.planned, it.message) }
        client.shown.clear()

        assertEquals(0, pass(client, at(due, 12)).missedShownCount)
        assertTrue(client.shown.isEmpty())
    }

    @Test
    fun `nothing is shown while notifications are off, nor after they are turned on again`() {
        val client = InMemoryNotificationClient()
        pass(client, at(CalendarDay(2026, 11, 7), 20))
        assertEquals(0, pass(client, at(CalendarDay(2026, 11, 9), 12), notificationsOn = false).missedShownCount)
        assertTrue(client.shown.isEmpty())
        // What passed while they were off was never planned, so it isn't missed.
        assertEquals(0, pass(client, at(due, 12)).missedShownCount)
        assertTrue(client.shown.isEmpty())
    }

    @Test
    fun `a locked category's missed reminder names nothing`() {
        val client = InMemoryNotificationClient()
        val locked = listOf(deadline(rcaId, "RCA", isSensitive = true))
        pass(client, at(CalendarDay(2026, 11, 7), 20), locked)
        phoneOff(client)
        pass(client, at(due, 12), locked)
        val message = client.shownMessages.values.single()
        assertEquals("Ai un termen azi", message.title)
        assertFalse(message.body.contains("VW Golf"))
        assertTrue(client.shown.values.single().isProtected)
    }

    @Test
    fun `a closed cycle's missed reminder doesn't show`() {
        val client = InMemoryNotificationClient()
        pass(client, at(CalendarDay(2026, 11, 7), 20))
        phoneOff(client)
        val closed = deadlines.map { if (it.id == rcaId) it.copy(dueDay = CalendarDay(2027, 11, 15)) else it }
        pass(client, at(due, 12), closed)
        assertEquals(setOf(itpId), client.shown.values.map { it.obligationId }.toSet())
    }

    @Test
    fun `with the Notificari channel off, the last days' reminders still come`() {
        val client = InMemoryNotificationClient(remindersChannelOn = false)
        pass(client, at(CalendarDay(2026, 11, 1), 12))
        assertTrue(client.scheduled.isNotEmpty())
        assertTrue(client.scheduled.values.all { it.planned.isTimeSensitive })
    }

    @Test
    fun `with the Termene channel off, its reminders aren't planned and the others still are`() {
        val client = InMemoryNotificationClient()
        pass(client, at(CalendarDay(2026, 11, 1), 12))
        assertTrue(client.scheduled.values.any { it.planned.isTimeSensitive })

        client.timeSensitiveChannelOn = false
        pass(client, at(CalendarDay(2026, 11, 1), 13))
        assertTrue(client.scheduled.isNotEmpty())
        assertTrue(client.scheduled.values.none { it.planned.isTimeSensitive })

        // Turned on again later: what passed while it was off was never planned, so nothing is missed.
        ring(client, at(due, 12))
        client.timeSensitiveChannelOn = true
        assertEquals(0, pass(client, at(due, 12)).missedShownCount)
        assertTrue(client.shown.isEmpty())
    }

    @Test
    fun `a reminder shows only on a channel that lets it`() {
        val client = InMemoryNotificationClient(timeSensitiveChannelOn = false)
        pass(client, at(CalendarDay(2026, 11, 1), 12))
        val planned = client.scheduled.values.first().planned
        client.showReminder(planned.copy(isTimeSensitive = true), client.scheduled.values.first().message)
        assertTrue(client.shown.isEmpty())
        client.showReminder(planned, client.scheduled.values.first().message)
        assertEquals(setOf(planned.identifier), client.shown.keys)
    }

    @Test
    fun `the last pass is kept on the phone, with what was shown since`() {
        val file = File(tempDir, ReminderPassLog.FILE_NAME)
        val log = ReminderPassLog(file, PhoneLog {})
        val first = at(due, 9)
        val moment = ShownMoment("obligation.$rcaId.d0", due)
        log.shown(moment, first)
        assertNull(log.lastPass())

        val termeneOff = ReminderChannels.Allowed(
            appMayNotify = true,
            remindersChannelOn = true,
            timeSensitiveChannelOn = false,
        )
        log.recordPass(first, termeneOff)
        log.shown(moment, first.plusSeconds(60))
        val read = ReminderPassLog(file, PhoneLog {}).lastPass()
        assertEquals(first, read?.at)
        assertEquals(true, read?.reminders)
        assertEquals(false, read?.timeSensitive)
        assertEquals(setOf(moment), read?.shownMoments)

        // A later pass keeps only what was shown after it.
        log.recordPass(first.plusSeconds(120), ReminderChannels.Allowed.ALL)
        assertEquals(emptySet<ShownMoment>(), log.lastPass()?.shownMoments)
    }

    @Test
    fun `when this phone last planned its reminders never goes to a new phone`() {
        for (rules in listOf("res/xml/data_extraction_rules.xml", "res/xml/backup_rules.xml")) {
            val excludes = AppSources.xml(rules).getElementsByTagName("exclude")
            val excluded = (0 until excludes.length).map { excludes.item(it) as Element }
                .filter { (it.parentNode as Element).tagName != "cloud-backup" }
                .map { it.getAttribute("domain") to it.getAttribute("path") }
            assertTrue("root" to "files/reminders/${ReminderPassLog.FILE_NAME}" in excluded, rules)
        }
    }
}
