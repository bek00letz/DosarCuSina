package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.UUID

class ReminderCopyTest {
    private val zone = ZoneId.of("Europe/Bucharest")

    private fun sampleReminder(
        id: UUID,
        dueDay: CalendarDay,
        fireDay: CalendarDay,
        purpose: ReminderPurpose = ReminderPurpose.LEAD,
        isProtected: Boolean = false,
    ): PlannedReminder {
        val instant = fireDay.startOfDay(zone).plusSeconds(9 * 3600L)
        return PlannedReminder(
            identifier = "obligation.${id.toString().lowercase()}.lead",
            purpose = purpose,
            obligationId = id,
            cycle = dueDay,
            day = fireDay,
            fireAt = instant,
            trigger = TriggerParts.of(instant, zone),
            isProtected = isProtected,
        )
    }

    @Test
    fun `sensitive reminder hides title and section name across due and travel leads`() {
        val id = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val due = CalendarDay(2026, 11, 15)
        val deadline = DeadlineSnapshot(
            id = id,
            status = ObligationStatus.ACTIVE,
            dueDay = due,
            reminders = ReminderProfile(graceDays = 0, leadDays = listOf(7), consequence = Consequence.LEGAL),
            isSensitive = true,
            title = "Asigurare secretă",
            sectionName = "Ion Popescu",
        )
        val message = ReminderCopy.describe(sampleReminder(id, due, due, isProtected = true), deadline, zone)
        assertEquals("Ai un termen azi", message.title)
        assertEquals("Deschide Dosar cu Șină pentru detalii.", message.body)
        assertFalse(message.title.contains("Asigurare"))
        assertFalse(message.body.contains("Ion Popescu"))
        assertEquals("dosarcusina://obligation/$id", message.routePath)

        val passport = deadline.copy(
            reminders = ReminderProfile(
                graceDays = 0,
                leadDays = listOf(30),
                consequence = Consequence.LEGAL,
                travelMarginDays = 180,
            ),
            title = "Pașaport",
        )
        val travel = ReminderCopy.describe(
            sampleReminder(id, due, passport.urgencyRule.travelCutoff(due)!!, ReminderPurpose.TRAVEL_LEAD, true),
            passport,
            zone,
        )
        assertEquals("Azi e ultima zi în care un act e bun de călătorit", travel.title)
        assertEquals("Deschide Dosar cu Șină pentru detalii.", travel.body)
    }

    @Test
    fun `open reminder matches Romanian duration, grace, travel, and continue wording`() {
        val id = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val due = CalendarDay(2026, 11, 15)
        val deadline = DeadlineSnapshot(
            id = id,
            status = ObligationStatus.ACTIVE,
            dueDay = due,
            reminders = ReminderProfile(graceDays = 3, leadDays = listOf(7, 1, 0), consequence = Consequence.COMFORT),
            isSensitive = false,
            title = "ITP",
            sectionName = "VW Golf 2018",
        )

        val sevenDaysBefore = ReminderCopy.describe(
            sampleReminder(id, due, due.addingDays(-7)),
            deadline,
            zone,
        )
        assertEquals("În 7 zile: ITP", sevenDaysBefore.title)
        assertEquals("VW Golf 2018 · până pe 15\u00A0noiembrie", sevenDaysBefore.body)

        val withinGrace = ReminderCopy.describe(
            sampleReminder(id, due, due.addingDays(1), ReminderPurpose.FOLLOW_UP),
            deadline,
            zone,
        )
        assertEquals("Încă de făcut: ITP", withinGrace.title)

        val cont = PlannedReminder(
            identifier = ReminderPlanner.CONTINUE_IDENTIFIER,
            purpose = ReminderPurpose.CONTINUE,
            obligationId = null,
            cycle = null,
            day = due,
            fireAt = due.startOfDay(zone),
            trigger = TriggerParts.of(due.startOfDay(zone), zone),
        )
        val contMsg = ReminderCopy.describe(cont, null, zone)
        assertTrue(contMsg.title.contains("Deschide"))
        assertEquals("dosarcusina://upcoming", contMsg.routePath)
    }
}
