package com.ar.dosarcusina.core.urgency

import com.ar.dosarcusina.core.attention.DueDate
import com.ar.dosarcusina.core.reminders.ReminderCopy
import com.ar.dosarcusina.core.reminders.ReminderPlanner
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.NameBasedId
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.WhenWording
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * A deadline known only by its month (a car's kit and extinguisher, „EXP 05/2028”), as the iOS app's
 * `KitAndExtinguisherTests`: kept as the month's last day, reminded a week before the month starts and
 * on its first day, late only once the month is over, and written as „mai 2028”. Every value is a
 * placeholder.
 */
class DuePrecisionTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    private val now = Instant.parse("2026-12-20T10:00:00Z")

    private fun day(text: String) = requireNotNull(CalendarDay.parse(text))

    private fun monthOnly(due: String, title: String = "Trusă medicală") = DeadlineSnapshot(
        id = UUID.randomUUID(),
        status = ObligationStatus.ACTIVE,
        dueDay = day(due),
        reminders = ReminderProfile(leadDays = listOf(7, 0), consequence = Consequence.LEGAL)
            .reading(DuePrecision.MONTH),
        title = title,
        sectionName = "VW Golf 2018",
    )

    @ParameterizedTest
    @CsvSource(
        "2028-05-12, 2028-05-31",
        "2027-02-03, 2027-02-28",
        "2028-02-10, 2028-02-29",
        "2027-04-01, 2027-04-30",
        "2027-12-31, 2027-12-31",
    )
    fun `a month is kept as its last day and reminded from its first`(picked: String, stored: String) {
        assertEquals(day(stored), DuePrecision.MONTH.storedDay(day(picked)))
        assertEquals(day(picked), DuePrecision.DAY.storedDay(day(picked)), "A day stays the day it is")
        assertEquals(1, DuePrecision.MONTH.reminderAnchor(day(stored)).day)
        assertTrue(DuePrecision.MONTH.isSame(day(picked), day(stored)))
    }

    @ParameterizedTest
    @CsvSource(
        "2026-12-01, 2026-12-31, true",
        "2026-12-31, 2026-12-31, true",
        "2026-12-31, 2026-12-03, true",
        "2026-12-31, 2027-01-31, true",
        "2026-12-01, 2026-11-30, false",
        "2027-01-01, 2026-12-31, false",
    )
    fun `a month is ahead until its last day, a day only after today`(today: String, picked: String, isAhead: Boolean) {
        assertEquals(isAhead, DuePrecision.MONTH.isAhead(day(picked), day(today)))
        assertEquals(day(picked) > day(today), DuePrecision.DAY.isAhead(day(picked), day(today)))
    }

    @Test
    fun `an unknown stored precision reads as a day`() {
        assertEquals(DuePrecision.MONTH, DuePrecision.stored("month"))
        assertEquals(DuePrecision.DAY, DuePrecision.stored("fortnight"))
        assertEquals(DuePrecision.DAY, DuePrecision.stored(null))
    }

    @ParameterizedTest
    @CsvSource(
        // A 28-day month, a 30-day one, a 31-day one and a leap February.
        "2027-02-28, 2027-01-25, 2027-02-01, 2027-03-01",
        "2027-04-30, 2027-03-25, 2027-04-01, 2027-05-01",
        "2027-05-31, 2027-04-24, 2027-05-01, 2027-06-01",
        "2028-02-29, 2028-01-25, 2028-02-01, 2028-03-01",
    )
    fun `reminders come a week before the month and as it starts`(
        due: String,
        weekBefore: String,
        firstDay: String,
        dayAfter: String,
    ) {
        val item = monthOnly(due)
        val days = ReminderPlanner.plan(listOf(item), now, zone).mapNotNull { it.day }.toSet()
        val expected = mutableSetOf(day(weekBefore), day(firstDay))
        if (item.reminders.followUpAfterLapse) expected += day(dayAfter)
        assertEquals(expected, days)

        val rule = item.reminders.urgencyRule
        val dueDay = day(due)
        assertNotEquals(AttentionUrgency.SOON, rule.urgency(dueDay, day(weekBefore).addingDays(-1)))
        val fromItsFirstReminder = rule.urgency(dueDay, day(weekBefore))
        assertEquals(AttentionUrgency.SOON, fromItsFirstReminder, "It needs the person from its first reminder")
        assertEquals(AttentionUrgency.SOON, rule.urgency(dueDay, day(firstDay)))
        assertEquals(AttentionUrgency.TODAY, rule.urgency(dueDay, dueDay), "Good through its last day")
        val late = rule.urgency(dueDay, day(dayAfter))
        val isLate = late == AttentionUrgency.OVERDUE || late == AttentionUrgency.WITHIN_GRACE
        assertTrue(isLate, "Late only once the month is over")
    }

    @Test
    fun `a day typed before reminds from its own month, never later`() {
        // Typed as 12 May before the month was declared: kept, reminded from 1 May.
        val item = monthOnly("2028-05-12")
        val days = ReminderPlanner.plan(listOf(item), now, zone).mapNotNull { it.day }.toSet()
        assertTrue(day("2028-04-24") in days && day("2028-05-01") in days)
        assertEquals(day("2028-05-12"), item.dueDay)
    }

    @Test
    fun `a reminder says the month, never the day kept for it`() {
        val due = day("2027-02-28")
        val title = "Trusă medicală"
        assertEquals("Luna aceasta: Trusă medicală", ReminderCopy.monthTitle(title, due, day("2027-02-01")))
        assertEquals("Luna viitoare: Trusă medicală", ReminderCopy.monthTitle(title, due, day("2027-01-25")))
        // Across a year's end, and once the month has gone by.
        val january = day("2028-01-31")
        assertEquals("Luna viitoare: Trusă medicală", ReminderCopy.monthTitle(title, january, day("2027-12-25")))
        assertEquals("Luna aceasta: Trusă medicală", ReminderCopy.monthTitle(title, due, day("2027-03-02")))
        assertEquals("În februarie 2027: Trusă medicală", ReminderCopy.monthTitle(title, due, day("2026-12-20")))
        val body = ReminderCopy.dueBody(due, DuePrecision.MONTH, "VW Golf 2018")
        assertTrue(body.contains("până la sfârșitul lui februarie 2027"), body)
        assertFalse(body.contains("28 februarie"), body)
    }

    @Test
    fun `every wording writes the month and year`() {
        val due = day("2028-05-31")
        val today = day("2026-12-20")
        assertEquals("mai 2028", DosarFormat.day(due, DuePrecision.MONTH))
        assertEquals("mai 2028", DosarFormat.longDay(due, DuePrecision.MONTH))
        assertEquals("mai 2028", DosarFormat.dayMonth(due, DuePrecision.MONTH))
        assertEquals("mai 2028", DueWording.date(DueDate.of(due, today, DuePrecision.MONTH)))
        val line = DueWording.line(ObligationKind.LEGAL, due, today, DuePrecision.MONTH)
        assertTrue(line.endsWith(" · mai 2028"), line)
        assertEquals("în mai 2028", WhenWording.phrase(AttentionUrgency.LATER, 528, today, due, DuePrecision.MONTH))
        val standalone = WhenWording.standalone(AttentionUrgency.LATER, 528, today, due, DuePrecision.MONTH)
        assertEquals("În mai 2028", standalone)
        assertEquals("azi", WhenWording.phrase(AttentionUrgency.TODAY, 0, today, due, DuePrecision.MONTH))
        val late = WhenWording.phrase(AttentionUrgency.OVERDUE, -3, today, due, DuePrecision.MONTH)
        assertTrue(late.startsWith("depășit"), "Late, it counts the days")
        // A deadline known by its day keeps every wording it had.
        assertEquals(DosarFormat.day(due), DosarFormat.day(due, DuePrecision.DAY))
        assertEquals(
            WhenWording.phrase(AttentionUrgency.LATER, 9, today),
            WhenWording.phrase(AttentionUrgency.LATER, 9, today, due, DuePrecision.DAY),
        )
    }

    @Test
    fun `a name-based id is the iOS app's own`() {
        // Worked out as iOS's NameBasedID.make: SHA-256 of the space and parts, version 5's layout.
        val kit = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val made = NameBasedId.make("kit-extinguisher", listOf(kit.toString().lowercase()))
        assertEquals(UUID.fromString("dd6df0e2-8ae6-53a3-b941-ac4df76dc567"), made)
        assertEquals(made, NameBasedId.make("kit-extinguisher", listOf(kit.toString())))
        assertNotEquals(made, NameBasedId.make("kit-extinguisher", listOf(UUID.randomUUID().toString())))
    }
}
