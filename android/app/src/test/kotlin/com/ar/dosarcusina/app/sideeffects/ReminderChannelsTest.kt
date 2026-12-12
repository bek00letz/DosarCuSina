package com.ar.dosarcusina.app.sideeffects

import android.app.NotificationManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The iPhone's interruption levels as Android's channels, and when reminders count as on. */
class ReminderChannelsTest {
    @Test
    fun `a time-sensitive reminder goes on a channel of its own`() {
        assertEquals(ReminderChannels.TIME_SENSITIVE, ReminderChannels.forReminder(isTimeSensitive = true))
        assertEquals(ReminderChannels.REMINDERS, ReminderChannels.forReminder(isTimeSensitive = false))
        assertNotEquals(ReminderChannels.REMINDERS, ReminderChannels.TIME_SENSITIVE)
    }

    @Test
    fun `reminders are off when the app may not notify or their channel is turned off`() {
        assertTrue(ReminderChannels.remindersOn(true, NotificationManager.IMPORTANCE_DEFAULT))
        assertTrue(ReminderChannels.remindersOn(true, null))
        assertFalse(ReminderChannels.remindersOn(true, NotificationManager.IMPORTANCE_NONE))
        assertFalse(ReminderChannels.remindersOn(false, NotificationManager.IMPORTANCE_DEFAULT))
    }
}
