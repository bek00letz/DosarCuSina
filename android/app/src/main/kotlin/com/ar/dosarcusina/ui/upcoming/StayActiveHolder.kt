package com.ar.dosarcusina.ui.upcoming

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.sideeffects.AppStaysActive
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher

/**
 * Whether Android may put the app to sleep ([AppStaysActive]), read when it is first drawn and again
 * whenever the app comes back to the front, and the way to the app's page in the phone's settings.
 * [state] is null until the phone has answered, and then nothing is said.
 */
@Stable
internal class StayActiveHolder(state: AppStaysActive?, private val open: (AppStaysActive.Page) -> Unit) {
    var state: AppStaysActive? by mutableStateOf(state)
        internal set

    /** „Deschide setările aplicației”: the page where the switches are, as [shown] says, else as read now. */
    fun openSettings(shown: AppStaysActive? = null) {
        open((shown ?: state)?.page ?: AppStaysActive.Page.APP_DETAILS)
    }
}

/** The app's [StayActiveHolder]: its switches read now and on every return to the front. */
@Composable
internal fun rememberAppStaysActive(): StayActiveHolder {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var readings by remember { mutableIntStateOf(0) }
    // Started for a result, as the unused-app link asks; coming back reads the switches again.
    val launcher = rememberOtherAppLauncher(
        OtherAppTask.PHONE_SETTINGS,
        ActivityResultContracts.StartActivityForResult(),
    ) {
        readings += 1
    }
    val holder = remember(context) {
        StayActiveHolder(state = null) { page ->
            // The page with the switches, else the app's details page; the failure toast only when neither opens.
            launcher.launchFirst(listOf(AppStaysActive.intent(context, page), AppStaysActive.appDetails(context)))
        }
    }
    LaunchedEffect(context, readings) { holder.state = AppStaysActive.read(context) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) readings += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return holder
}

/**
 * The reminders' explanation asks to let the app stay active, under the notification sentence: what
 * Android does, the switches to change on the app's page (the pause one only where the phone has it),
 * and the way there. Drawn from [state], what the switches were as its sheet opened
 * ([ReminderPermissionGate.stayActiveShown]), so it stays as it is until the sheet closes, whatever
 * the person changes meanwhile; [holder] opens the page.
 */
@Suppress("MaxLineLength")
@Composable
internal fun StayActiveStep(state: AppStaysActive, holder: StayActiveHolder) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSText(
            Word.app("Lasă aplicația activă").written(),
            DSTextStyle.HEADLINE,
            Modifier.semantics { heading() },
        )
        DSText(
            if (state.namesPauseWhenUnused) {
                Word.app(
                    "Android oprește notificările unei aplicații pe care n-o deschizi des. Ca să te anunț la timp, schimbă două lucruri în setările aplicației:",
                )
            } else {
                Word.app(
                    "Android oprește notificările unei aplicații pe care n-o deschizi des. Ca să te anunț la timp, schimbă un lucru în setările aplicației:",
                )
            }.written(),
            DSTextStyle.BODY,
        )
        if (state.namesPauseWhenUnused) {
            DSText(Word.app("Oprește întreruperea aplicației când nu e folosită.").written(), DSTextStyle.BODY)
        }
        DSText(
            when (state.batteryChoice) {
                AppStaysActive.BatteryChoice.UNRESTRICTED -> Word.app("La baterie, alege «Fără restricții».")
                AppStaysActive.BatteryChoice.NOT_OPTIMIZED -> Word.app("La baterie, alege «Neoptimizată».")
            }.written(),
            DSTextStyle.BODY,
        )
        DSLinkButton(
            title = Word.app("Deschide setările aplicației").written(),
            onClick = { holder.openSettings(state) },
        )
    }
}

/**
 * Setări's quiet line while Android may still put the app to sleep and stop its reminders, with the
 * same way to the app's page ([com.ar.dosarcusina.ui.settings.NotificationSettingsLayout] says when).
 */
@Composable
internal fun StayActiveRow(holder: StayActiveHolder) {
    Column(
        modifier = Modifier.padding(vertical = DSSpace.xs),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSText(
            Word.app("Notificările se pot opri dacă Android pune aplicația în repaus.").written(),
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
        DSLinkButton(title = Word.app("Deschide setările aplicației").written(), onClick = holder::openSettings)
    }
}
