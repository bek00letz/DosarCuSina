package com.ar.dosarcusina.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.sideeffects.AppStaysActive
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.upcoming.openChannelSettings

/**
 * What Setări's „Notificări” shows above the reminder time, by one rule: the big notice only while
 * the app may not notify at all (still to ask, or refused on the phone); otherwise the app's own
 * switch, and under it, while that switch is on, one quiet row for each reminder channel turned off
 * in the phone's settings, since each stops only its own kind ([ReminderChannels.Allowed]), and one
 * quiet line while Android may still put the app to sleep and stop its reminders ([AppStaysActive]).
 */
internal data class NotificationSettingsLayout(
    val block: Block,
    val channelsOff: List<String>,
    val mayBePutToSleep: Boolean = false,
) {
    enum class Block {
        /** The app's „Notificări” switch: the phone lets the app notify. */
        SWITCH,

        /** „Pornește notificările”: the system can still ask. */
        ASK,

        /** „Notificările sunt oprite”, with the way to the phone's settings: refused there. */
        TURNED_OFF_ON_THE_PHONE,
    }

    companion object {
        fun of(
            appMayNotify: Boolean,
            canAsk: Boolean,
            notificationsOn: Boolean,
            channels: ReminderChannels.Allowed,
            /** Null until the phone has answered: nothing is said then. */
            staysActive: AppStaysActive?,
        ): NotificationSettingsLayout {
            val remindersOn = appMayNotify && notificationsOn
            return NotificationSettingsLayout(
                block = when {
                    appMayNotify -> Block.SWITCH
                    canAsk -> Block.ASK
                    else -> Block.TURNED_OFF_ON_THE_PHONE
                },
                channelsOff = if (remindersOn) channels.channelsOff else emptyList(),
                mayBePutToSleep = remindersOn && staysActive?.mayBePutToSleep == true,
            )
        }
    }
}

/**
 * One of the app's reminder channels, turned off in the phone's settings: its name, that it is off
 * there, and the way to its page.
 */
@Composable
internal fun ChannelOffRow(channelId: String) {
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    Column(
        modifier = Modifier.padding(vertical = DSSpace.xs),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSText(ReminderChannels.name(channelId), DSTextStyle.BODY)
        DSText(
            Word.app("Oprite din Configurări").written(),
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
        DSLinkButton(
            title = Word.app("Deschide Configurări").written(),
            onClick = { openChannelSettings(context, toasts, channelId) },
        )
    }
}

/** Which kinds of reminder the phone lets show, read again whenever the app comes back to the front. */
@Composable
internal fun rememberReminderChannels(context: Context): ReminderChannels.Allowed {
    val lifecycleOwner = LocalLifecycleOwner.current
    var allowed by remember(context) { mutableStateOf(ReminderChannels.allowed(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = ReminderChannels.allowed(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return allowed
}
