package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** A reminder whose moment passed while the phone was off shows once, worded for now. Placeholder data only. */
class MissedRemindersTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    private val id = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val due = CalendarDay(2026, 11, 15)

    private fun deadline(
        status: ObligationStatus = ObligationStatus.ACTIVE,
        cycleKnownSince: Instant? = null,
        snoozedUntil: CalendarDay? = null,
    ) = DeadlineSnapshot(
        id = id,
        status = status,
        dueDay = due,
        snoozedUntil = snoozedUntil,
        reminders = ReminderProfile(leadDays = listOf(7, 1, 0), consequence = Consequence.LEGAL),
        cycleKnownSince = cycleKnownSince,
        title = "RCA",
        sectionName = "VW Golf 2018",
    )

    /** [hour]:00 on [day], where the phone is. */
    private fun at(day: CalendarDay, hour: Int): Instant = day.startOfDay(zone).plusSeconds(hour * 3600L)

    private fun find(
        deadlines: List<DeadlineSnapshot>,
        since: Instant,
        now: Instant,
        shown: Set<ShownMoment> = emptySet(),
        allows: (PlannedReminder) -> Boolean = { true },
    ) = MissedReminders.find(deadlines, since, now, zone, shown = shown, allows = allows)

    @Test
    fun `the leads missed while the phone was off show as one reminder, the latest, worded for now`() {
        val since = at(CalendarDay(2026, 11, 7), 20)
        val now = at(due, 12)
        val missed = find(listOf(deadline()), since, now).single()

        val planned = ReminderPlanner.plan(listOf(deadline()), since, zone).filter { !it.fireAt.isAfter(now) }
        assertEquals(planned.map { it.identifier }.toSet(), missed.passed)
        assertEquals(3, missed.passed.size)
        val reminder = missed.reminder
        assertEquals(planned.maxBy { it.fireAt }.identifier, reminder.identifier)
        assertEquals(now, reminder.fireAt)
        assertEquals(due, reminder.day)
        assertEquals(due, reminder.cycle)
        assertEquals("Azi: RCA", ReminderCopy.describe(reminder, deadline(), zone).title)
    }

    @Test
    fun `a reminder found days later says how things stand that day`() {
        val since = at(CalendarDay(2026, 11, 14), 20)
        val now = at(CalendarDay(2026, 11, 18), 8)
        val missed = find(listOf(deadline()), since, now).single()
        // The due day's reminder and the follow-up the day after both passed: the follow-up is the latest.
        assertEquals(ReminderIdentifiers.make(id, ReminderPlanner.LAPSE_SUFFIX), missed.reminder.identifier)
        assertEquals("Depășit: RCA", ReminderCopy.describe(missed.reminder, deadline(), zone).title)
    }

    @Test
    fun `only moments after the last plan count, so nothing from before comes at once`() {
        val since = at(due, 10)
        val now = at(CalendarDay(2026, 11, 16), 8)
        assertTrue(find(listOf(deadline()), since, now).isEmpty())
        // A clock set back finds nothing either.
        assertTrue(find(listOf(deadline()), since, since.minusSeconds(3600)).isEmpty())
    }

    @Test
    fun `nothing for a closed cycle, an example or a snoozed deadline`() {
        val since = at(CalendarDay(2026, 11, 7), 20)
        val now = at(due, 12)
        assertTrue(find(listOf(deadline(status = ObligationStatus.ARCHIVED)), since, now).isEmpty())
        val example = DeadlineSnapshot(
            id = id,
            status = ObligationStatus.ACTIVE,
            dueDay = due,
            reminders = ReminderProfile(leadDays = listOf(7, 1, 0), consequence = Consequence.LEGAL),
            isExample = true,
        )
        assertTrue(find(listOf(example), since, now).isEmpty())
        assertTrue(find(listOf(deadline(snoozedUntil = CalendarDay(2026, 11, 20))), since, now).isEmpty())
    }

    @Test
    fun `a reminder already shown is never shown again`() {
        val since = at(CalendarDay(2026, 11, 13), 20)
        val now = at(due, 12)
        val planned = ReminderPlanner.plan(listOf(deadline()), since, zone).filter { !it.fireAt.isAfter(now) }
        val shown = planned.map { ShownMoment(it.identifier, it.cycle) }.toSet()
        assertTrue(find(listOf(deadline()), since, now, shown = shown).isEmpty())

        // The due day's shown, the day before's not: that one alone.
        val dueDays = planned.filter { it.day == due }.map { ShownMoment(it.identifier, it.cycle) }.toSet()
        val missed = find(listOf(deadline()), since, now, shown = dueDays).single()
        assertEquals(setOf(ReminderIdentifiers.make(id, "${ReminderIdentifiers.DUE_LEAD}1")), missed.passed)
        // Shown about another cycle, it still counts as missed on this one.
        val otherCycle = shown.map { it.copy(cycle = CalendarDay(2025, 11, 15)) }.toSet()
        assertEquals(1, find(listOf(deadline()), since, now, shown = otherCycle).size)
    }

    @Test
    fun `a moment from before the deadline was known was never planned`() {
        val since = at(CalendarDay(2026, 11, 7), 20)
        val now = at(due, 12)
        val known = at(CalendarDay(2026, 11, 14), 10)
        val missed = find(listOf(deadline(cycleKnownSince = known)), since, now).single()
        assertEquals(setOf(ReminderIdentifiers.make(id, "${ReminderIdentifiers.DUE_LEAD}0")), missed.passed)
    }

    @Test
    fun `a kind of reminder that may not show is left out`() {
        val since = at(CalendarDay(2026, 11, 7), 20)
        val now = at(due, 12)
        // The last days' reminders are time-sensitive; with their kind off, the week's lead is the latest.
        val missed = find(listOf(deadline()), since, now, allows = { !it.isTimeSensitive }).single()
        assertEquals(ReminderIdentifiers.make(id, "${ReminderIdentifiers.DUE_LEAD}7"), missed.reminder.identifier)
        assertTrue(find(listOf(deadline()), since, now, allows = { false }).isEmpty())
    }
}
