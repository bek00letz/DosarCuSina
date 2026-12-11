package com.ar.dosarcusina.core.reminders

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReminderActionsTest {
    @Test
    fun `a reminder's snooze moves its deadline three days, as on the iPhone`() {
        assertEquals(3, ReminderActions.SNOOZE_DAYS)
    }

    @Test
    fun `the snooze button names the days it moves`() {
        val days = Regex("\\d+").findAll(ReminderActions.snoozeTitle).map { it.value.toInt() }.toList()
        assertEquals(listOf(ReminderActions.SNOOZE_DAYS), days)
        assertTrue(ReminderActions.snoozeTitle.startsWith("Amână"))
    }
}
