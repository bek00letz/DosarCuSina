package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.reminders.ReminderPurpose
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
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(renamed), false, zone)!!
        assertTrue(message.title.contains("Inspecția tehnică"))
        assertFalse(planned.isProtected)
    }

    @Test
    fun `a category locked since the alarm was scheduled reminds without a name`() {
        val locked = deadline.copy(isSensitive = true)
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(locked), false, zone)!!
        assertTrue(planned.isProtected)
        assertFalse(message.title.contains("ITP"))
        assertFalse(message.body.contains("VW Golf 2018"))
        assertEquals("Ai un termen în 2 zile", message.title)
    }

    @Test
    fun `the app lock alone keeps the reminder's name, as on the iPhone`() {
        val (planned, message) = ReminderAtFireTime.reminder(alarm, listOf(deadline), true, zone)!!
        assertFalse(planned.isProtected)
        assertTrue(message.title.contains("ITP"))
    }

    @Test
    fun `a binder that can't be read gives only a locked category's words`() {
        val (planned, message) = ReminderAtFireTime.reminder(alarm, null, false, zone)!!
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
            assertNull(ReminderAtFireTime.reminder(alarm, now, false, zone))
        }
    }
}
