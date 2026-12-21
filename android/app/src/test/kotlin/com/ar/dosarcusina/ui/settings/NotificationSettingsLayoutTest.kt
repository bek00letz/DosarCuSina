package com.ar.dosarcusina.ui.settings

import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.ui.settings.NotificationSettingsLayout.Block
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Setări's „Notificări”: the big notice only while the app may not notify at all, and one quiet row
 * for each reminder channel turned off in the phone's settings.
 */
class NotificationSettingsLayoutTest {
    private fun channels(notificari: Boolean, termene: Boolean) = ReminderChannels.Allowed(
        appMayNotify = true,
        remindersChannelOn = notificari,
        timeSensitiveChannelOn = termene,
    )

    private fun layout(
        appMayNotify: Boolean = true,
        canAsk: Boolean = false,
        notificationsOn: Boolean = true,
        notificari: Boolean = true,
        termene: Boolean = true,
    ) = NotificationSettingsLayout.of(appMayNotify, canAsk, notificationsOn, channels(notificari, termene))

    @Test
    fun `everything on shows the switch alone`() {
        assertEquals(NotificationSettingsLayout(Block.SWITCH, emptyList()), layout())
    }

    @Test
    fun `the permission off shows the big notice and no channel rows`() {
        assertEquals(
            NotificationSettingsLayout(Block.TURNED_OFF_ON_THE_PHONE, emptyList()),
            layout(appMayNotify = false, notificari = false, termene = false),
        )
        assertEquals(
            NotificationSettingsLayout(Block.ASK, emptyList()),
            layout(appMayNotify = false, canAsk = true, notificari = false),
        )
    }

    @Test
    fun `one channel off keeps the switch and adds that channel's row`() {
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, listOf(ReminderChannels.REMINDERS)),
            layout(notificari = false),
        )
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, listOf(ReminderChannels.TIME_SENSITIVE)),
            layout(termene = false),
        )
    }

    @Test
    fun `both channels off show both rows, Notificari first`() {
        assertEquals(
            NotificationSettingsLayout(
                Block.SWITCH,
                listOf(ReminderChannels.REMINDERS, ReminderChannels.TIME_SENSITIVE),
            ),
            layout(notificari = false, termene = false),
        )
    }

    @Test
    fun `with the app's own switch off, no channel rows`() {
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, emptyList()),
            layout(notificationsOn = false, notificari = false, termene = false),
        )
    }
}
