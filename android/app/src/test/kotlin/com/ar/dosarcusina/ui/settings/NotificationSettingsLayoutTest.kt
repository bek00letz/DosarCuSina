package com.ar.dosarcusina.ui.settings

import com.ar.dosarcusina.app.sideeffects.AppStaysActive
import com.ar.dosarcusina.app.sideeffects.AppStaysActive.Switch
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
        staysActive: AppStaysActive? = ACTIVE,
    ) = NotificationSettingsLayout.of(appMayNotify, canAsk, notificationsOn, channels(notificari, termene), staysActive)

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

    @Test
    fun `either switch still on adds the quiet line while reminders are on`() {
        for (restricting in listOf(
            AppStaysActive(Switch.RESTRICTS, Switch.LETS_IT_STAY),
            AppStaysActive(Switch.LETS_IT_STAY, Switch.RESTRICTS),
            AppStaysActive(Switch.RESTRICTS, Switch.RESTRICTS),
            AppStaysActive(Switch.ABSENT, Switch.RESTRICTS),
        )) {
            assertEquals(
                NotificationSettingsLayout(Block.SWITCH, emptyList(), mayBePutToSleep = true),
                layout(staysActive = restricting),
                "$restricting",
            )
        }
    }

    @Test
    fun `the line comes after the channel rows, under the same rule`() {
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, listOf(ReminderChannels.REMINDERS), mayBePutToSleep = true),
            layout(notificari = false, staysActive = SLEEPS),
        )
    }

    @Test
    fun `no line while reminders are off, before the phone answers, or once both switches let it stay`() {
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, emptyList()),
            layout(notificationsOn = false, staysActive = SLEEPS),
        )
        assertEquals(
            NotificationSettingsLayout(Block.TURNED_OFF_ON_THE_PHONE, emptyList()),
            layout(appMayNotify = false, staysActive = SLEEPS),
        )
        assertEquals(
            NotificationSettingsLayout(Block.ASK, emptyList()),
            layout(appMayNotify = false, canAsk = true, staysActive = SLEEPS),
        )
        assertEquals(NotificationSettingsLayout(Block.SWITCH, emptyList()), layout(staysActive = null))
        assertEquals(NotificationSettingsLayout(Block.SWITCH, emptyList()), layout(staysActive = ACTIVE))
        assertEquals(
            NotificationSettingsLayout(Block.SWITCH, emptyList()),
            layout(staysActive = AppStaysActive(Switch.ABSENT, Switch.LETS_IT_STAY)),
        )
    }

    private companion object {
        val ACTIVE = AppStaysActive(Switch.LETS_IT_STAY, Switch.LETS_IT_STAY)
        val SLEEPS = AppStaysActive(Switch.RESTRICTS, Switch.RESTRICTS)
    }
}
