package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.reminders.ReminderPurpose
import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.UUID

/**
 * A reminder's words are written as its alarm fires, from the deadline as it is then: a rename or
 * a lock since it was scheduled shows, and nothing it was scheduled with does.
 */
class ReminderAtFireTimeTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    private val id = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val due = CalendarDay(2026, 11, 15)
    private val fireDay = CalendarDay(2026, 11, 13)

    private val alarm = ReminderAlarm(
        identifier = "obligation.$id.d2",
        purpose = ReminderPurpose.LEAD,
        obligationId = id,
        cycle = due,
        fireAt = fireDay.startOfDay(zone).plusSeconds(9 * 3600L),
        isTimeSensitive = false,
        wasProtected = false,
        closesInTheApp = false,
    )

    private val deadline = DeadlineSnapshot(
        id = id,
        status = ObligationStatus.ACTIVE,
        dueDay = due,
        reminders = ReminderProfile(graceDays = 0, leadDays = listOf(2), consequence = Consequence.LEGAL),
        title = "ITP",
        sectionName = "VW Golf 2018",
    )

    @Test
    fun `a deadline renamed since the alarm was scheduled reminds by its new name`() {
        val renamed = deadline.copy(title = "Inspecția tehnică")
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(renamed), false, zone, alarm.fireAt)!!
        assertTrue(message.title.contains("Inspecția tehnică"))
        assertFalse(planned.isProtected)
    }

    @Test
    fun `a category locked since the alarm was scheduled reminds without a name`() {
        val locked = deadline.copy(isSensitive = true)
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(locked), false, zone, alarm.fireAt)!!
        assertTrue(planned.isProtected)
        assertFalse(message.title.contains("ITP"))
        assertFalse(message.body.contains("VW Golf 2018"))
        assertEquals("Ai un termen în 2 zile", message.title)
    }

    @Test
    fun `the app lock alone keeps the reminder's name, as on the iPhone`() {
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(deadline), true, zone, alarm.fireAt)!!
        assertFalse(planned.isProtected)
        assertTrue(message.title.contains("ITP"))
    }

    @Test
    fun `a binder that can't be read gives only a locked category's words`() {
        val (planned, message) = ReminderAtFireTime.reminder(alarm, null, false, zone, alarm.fireAt)!!
        assertTrue(planned.isProtected)
        assertTrue(planned.closesInTheApp)
        assertEquals("Ai un termen în 2 zile", message.title)
        assertEquals("Deschide Dosar cu Șină pentru detalii.", message.body)
        assertEquals("dosarcusina://obligation/$id", message.routePath)
    }

    @Test
    fun `a closed, moved or removed deadline shows nothing`() {
        val moved = deadline.copy(dueDay = CalendarDay(2027, 11, 15))
        val closed = deadline.copy(status = ObligationStatus.DONE)
        val example = deadline.copy(isExample = true)
        for (now in listOf(listOf(moved), listOf(closed), listOf(example), emptyList())) {
            assertNull(ReminderAtFireTime.reminder(alarm, now, false, zone, alarm.fireAt))
        }
    }

    /** The due day's own reminder, planned for 23:45 on it. */
    private val lateEvening = alarm.copy(fireAt = due.startOfDay(zone).plusSeconds(23 * 3600L + 45 * 60))

    /** 00:30 the next day, when the battery saver let it show. */
    private val afterMidnight = due.addingDays(1).startOfDay(zone).plusSeconds(30 * 60L)

    @Test
    fun `a reminder held past midnight is worded by the day it shows, not the one it was planned for`() {
        val planned = lateEvening.fireAt
        val (onTime, said) = ReminderAtFireTime.reminder(lateEvening, listOf(deadline), false, zone, planned)!!
        assertEquals("Azi: ITP", said.title)
        assertEquals(due, onTime.day)

        val (late, saidLate) = ReminderAtFireTime.reminder(lateEvening, listOf(deadline), false, zone, afterMidnight)!!
        assertEquals("Depășit: ITP", saidLate.title)
        assertEquals(due.addingDays(1), late.day)
        assertEquals(afterMidnight, late.fireAt)
    }

    @Test
    fun `a locked category's late reminder, and one whose binder can't be read, count from the day they show`() {
        val locked = deadline.copy(isSensitive = true)
        val early = alarm.copy(fireAt = due.addingDays(-1).startOfDay(zone).plusSeconds(23 * 3600L + 45 * 60))
        val shown = due.startOfDay(zone).plusSeconds(30 * 60L)
        val (_, lockedWords) = ReminderAtFireTime.reminder(early, listOf(locked), false, zone, shown)!!
        val (_, unreadWords) = ReminderAtFireTime.reminder(early, null, false, zone, shown)!!
        val (_, onTime) = ReminderAtFireTime.reminder(early, null, false, zone, early.fireAt)!!
        assertEquals(lockedWords.title, unreadWords.title)
        assertFalse(lockedWords.title == onTime.title, "${lockedWords.title} / ${onTime.title}")
    }

    @Test
    fun `a clock set back never words a reminder as of a day before the one it was planned for`() {
        val setBack = lateEvening.fireAt.minusSeconds(3 * 24 * 3600L)
        val (planned, message) = ReminderAtFireTime.reminder(lateEvening, listOf(deadline), false, zone, setBack)!!
        assertEquals("Azi: ITP", message.title)
        assertEquals(lateEvening.fireAt, planned.fireAt)
    }

    @Test
    fun `a binder that can't be read says a month-only or travel deadline's day as a locked one read in time does`() {
        val kit = deadline.copy(
            dueDay = CalendarDay(2026, 12, 31),
            reminders = ReminderProfile(
                graceDays = 0,
                leadDays = listOf(30),
                consequence = Consequence.LEGAL,
                duePrecision = DuePrecision.MONTH,
            ),
            isSensitive = true,
        )
        val passport = deadline.copy(
            dueDay = CalendarDay(2027, 5, 15),
            reminders = ReminderProfile(
                graceDays = 0,
                leadDays = listOf(0),
                consequence = Consequence.LEGAL,
                travelMarginDays = 180,
            ),
            isSensitive = true,
        )
        for (locked in listOf(kit, passport)) {
            // What the alarm carries, as the plan set it.
            val carried = alarm.copy(
                cycle = locked.dueDay,
                duePrecision = locked.duePrecision,
                travelCutoff = locked.urgencyRule.travelCutoff(locked.dueDay),
            )
            val (_, read) = ReminderAtFireTime.reminder(carried, listOf(locked), false, zone, alarm.fireAt)!!
            val (_, unread) = ReminderAtFireTime.reminder(carried, null, false, zone, alarm.fireAt)!!
            assertEquals(read.title, unread.title)
        }
        val (_, kitWords) = ReminderAtFireTime.reminder(
            alarm.copy(cycle = kit.dueDay, duePrecision = DuePrecision.MONTH),
            null,
            false,
            zone,
            alarm.fireAt,
        )!!
        assertEquals("Ai un termen luna viitoare", kitWords.title)
    }
}
