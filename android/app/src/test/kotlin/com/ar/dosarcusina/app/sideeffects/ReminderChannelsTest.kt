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
    fun `Setari names each channel as the phone's settings list it`() {
        assertEquals("Notificări", ReminderChannels.name(ReminderChannels.REMINDERS))
        assertEquals("Termene", ReminderChannels.name(ReminderChannels.TIME_SENSITIVE))
    }

    @Test
    fun `each kind of reminder follows its own channel, and the app's permission all of them`() {
        val termeneOff = ReminderChannels.allowed(
            true,
            NotificationManager.IMPORTANCE_DEFAULT,
            NotificationManager.IMPORTANCE_NONE,
        )
        assertTrue(termeneOff.allows(isTimeSensitive = false))
        assertFalse(termeneOff.allows(isTimeSensitive = true))

        val notificariOff = ReminderChannels.allowed(
            true,
            NotificationManager.IMPORTANCE_NONE,
            NotificationManager.IMPORTANCE_HIGH,
        )
        assertFalse(notificariOff.allows(isTimeSensitive = false))
        assertTrue(notificariOff.allows(isTimeSensitive = true))
        assertTrue(notificariOff.appMayNotify)

        val refused = ReminderChannels.allowed(
            false,
            NotificationManager.IMPORTANCE_DEFAULT,
            NotificationManager.IMPORTANCE_HIGH,
        )
        assertFalse(refused.allows(isTimeSensitive = false))
        assertFalse(refused.allows(isTimeSensitive = true))

        // Before the app makes its channels, nothing is turned off.
        assertEquals(ReminderChannels.Allowed.ALL, ReminderChannels.allowed(true, null, null))
        assertEquals(emptyList<String>(), ReminderChannels.Allowed.ALL.channelsOff)
        assertEquals(listOf(ReminderChannels.TIME_SENSITIVE), termeneOff.channelsOff)
        assertEquals(listOf(ReminderChannels.REMINDERS), notificariOff.channelsOff)
    }
}
