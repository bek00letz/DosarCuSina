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
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.upcoming.openChannelSettings

/**
 * Under Setări's „Notificări”, while the „Termene” channel is turned off in the phone's settings:
 * one quiet row that says so, with the way to that channel's page there. It stops only the last
 * reminders of a deadline that matters ([ReminderChannels.Allowed]); nothing shows while it is on.
 */
@Composable
internal fun TimeSensitiveChannelOff() {
    val context = LocalContext.current
    val channels = rememberReminderChannels(context)
    if (channels.timeSensitiveChannelOn) return
    SettingsRowDivider()
    Column(
        modifier = Modifier.padding(vertical = DSSpace.xs),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSText(Word.app("Termene").written(), DSTextStyle.BODY)
        DSText(
            Word.app("Oprite din Configurări").written(),
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
        DSLinkButton(
            title = Word.app("Deschide Configurări").written(),
            onClick = { openChannelSettings(context, ReminderChannels.TIME_SENSITIVE) },
        )
    }
}

/** Which kinds of reminder the phone lets show, read again whenever the app comes back to the front. */
@Composable
private fun rememberReminderChannels(context: Context): ReminderChannels.Allowed {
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
