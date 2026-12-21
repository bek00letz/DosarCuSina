package com.ar.dosarcusina.ui.upcoming

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.sideeffects.AppStaysActive
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ASKED
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import com.ar.dosarcusina.ui.shell.PREF_STAY_ACTIVE_SHOWN
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Whether the app may show reminders, in the app's own terms, as the iPhone app's
 * `ReminderAuthorization`: allowed, refused, or not decided yet (the system can still ask).
 */
enum class ReminderAuthorization {
    NOT_DETERMINED,
    DENIED,
    AUTHORIZED,
    ;

    companion object {
        /**
         * Android's answer in those terms: allowed when the phone lets the app notify; otherwise not
         * decided while the system still asks (Android 13 and later) and the app hasn't asked yet, and
         * refused once it has (only the phone's settings change it then, as on the iPhone).
         */
        fun of(notificationsEnabled: Boolean, systemAsks: Boolean, asked: Boolean): ReminderAuthorization = when {
            notificationsEnabled -> AUTHORIZED
            systemAsks && !asked -> NOT_DETERMINED
            else -> DENIED
        }
    }
}

/**
 * Notification permission, asked in context, as the iPhone app's `ReminderPermission`: the first
 * time the person saves something that reminds, the app explains in one sentence, then the system
 * asks ([ReminderPermissionGate]). That explanation's „Continuă” and Settings' „Pornește
 * notificările” are the person's own request ([ask]), and the only places that ask; plain saves
 * never do. [status] is read again each time the app comes back to the front (after the system's
 * question closes, and after the person returns from the phone's settings).
 */
@Stable
class ReminderPermission(
    private val notificationsEnabled: () -> Boolean,
    private val asked: () -> Boolean,
    private val systemAsks: Boolean,
    /** Marks the question asked and has the system ask it. */
    private val askTheSystem: () -> Unit,
    /** Android's version, which says whether the stay-active step has a sheet of its own ([ExplanationStep]). */
    private val sdk: Int,
    /** The stay-active step's own sheet was shown on this phone. */
    private val stayActiveShown: () -> Boolean,
    /** Keeps on this phone that the stay-active step's own sheet was shown. */
    private val keepStayActiveShown: () -> Unit,
) {
    var status: ReminderAuthorization by mutableStateOf(current())
        private set

    /** Whether a save that reminds should be preceded by the short explanation. */
    val needsExplanation: Boolean get() = status == ReminderAuthorization.NOT_DETERMINED

    /** Reads the permission again. */
    fun refresh() {
        status = current()
    }

    /** The person asked for notifications: the system asks while they haven't decided. */
    fun ask() {
        refresh()
        if (needsExplanation) askTheSystem()
    }

    /**
     * What a save that reminds shows first, if anything ([ExplanationStep.of]); the stay-active
     * step's own sheet is kept as shown as it opens, so it opens once.
     */
    internal fun stepBeforeSaving(staysActive: AppStaysActive?): ExplanationStep? {
        refresh()
        val step = ExplanationStep.of(needsExplanation, sdk, stayActiveShown(), staysActive)
        if (step == ExplanationStep.STAY_ACTIVE) keepStayActiveShown()
        return step
    }

    private fun current(): ReminderAuthorization =
        ReminderAuthorization.of(notificationsEnabled(), systemAsks, asked())
}

/**
 * What the first save that reminds shows before it saves. Android 13 and later ask about
 * notifications, so the explanation comes before the system's question, with the stay-active step
 * under it while a switch holds the app back. Android 12 never asks about notifications but can put
 * an unused app to sleep, so there the stay-active step has a small sheet of its own, at the same
 * moment, once, while a switch holds the app back. Android 11 has nothing to say there: Setări's
 * line is enough.
 */
enum class ExplanationStep {
    /** The notification sentence, then the stay-active step when a switch holds the app back. */
    NOTIFICATIONS,

    /** The stay-active step alone. */
    STAY_ACTIVE,
    ;

    companion object {
        /** Android 12 (12 and 12L): no notification question, but unused apps are put to sleep. */
        private val ANDROID_12 = 31..32

        fun of(
            needsNotificationExplanation: Boolean,
            sdk: Int,
            stayActiveShown: Boolean,
            staysActive: AppStaysActive?,
        ): ExplanationStep? = when {
            needsNotificationExplanation -> NOTIFICATIONS
            sdk in ANDROID_12 && !stayActiveShown && staysActive?.mayBePutToSleep == true -> STAY_ACTIVE
            else -> null
        }
    }
}

/** The app's [ReminderPermission], provided by [ProvideReminderPermission]; none outside the app (the gallery). */
val LocalReminderPermission = staticCompositionLocalOf<ReminderPermission?> { null }

/**
 * Provides the one [ReminderPermission] for the open binder, with the system's question registered
 * here, above every screen, so it is answered even when the save that asked closes its sheet. Its
 * answer reads the permission again and plans the reminders at once.
 */
@Composable
fun ProvideReminderPermission(graph: AppGraph, binder: OpenBinder, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val question = remember { SystemQuestion() }
    val made = remember(graph, context) {
        ReminderPermission(
            notificationsEnabled = { ReminderChannels.appMayNotify(context) },
            asked = { (graph.preferences[PREF_NOTIFICATIONS_ASKED] as? JsonPrimitive)?.booleanOrNull == true },
            systemAsks = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
            askTheSystem = {
                // Kept before the question, so an answer lost with the screen still counts as asked.
                graph.preferences[PREF_NOTIFICATIONS_ASKED] = JsonPrimitive(true)
                question.ask()
            },
            sdk = Build.VERSION.SDK_INT,
            stayActiveShown = {
                (graph.preferences[PREF_STAY_ACTIVE_SHOWN] as? JsonPrimitive)?.booleanOrNull == true
            },
            keepStayActiveShown = { graph.preferences[PREF_STAY_ACTIVE_SHOWN] = JsonPrimitive(true) },
        )
    }
    val launcher = rememberOtherAppLauncher(OtherAppTask.PERMISSION, ActivityResultContracts.RequestPermission()) {
        made.refresh()
        scope.launch { graph.sideEffects.reconcileNow(binder) }
    }
    SideEffect {
        question.ask = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    DisposableEffect(lifecycle, made) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) made.refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    CompositionLocalProvider(LocalReminderPermission provides made, content = content)
}

/** The system's question, registered with the activity by [ProvideReminderPermission]. */
private class SystemQuestion {
    var ask: () -> Unit = {}
}

/**
 * A screen's save that reminds, held for the explanation while the person hasn't decided about
 * notifications, as the iPhone app's `reminderPermissionGate`, or for the stay-active step's own
 * sheet on Android 12 ([ExplanationStep]). Draw it with [ReminderPermissionExplanation] on the same
 * screen.
 */
@Stable
class ReminderPermissionGate internal constructor(
    private val permission: ReminderPermission?,
    /** Whether Android may put the app to sleep, read before any save so nothing pops in. */
    internal val stayActive: StayActiveHolder? = null,
) {
    internal var waiting: (() -> Unit)? by mutableStateOf(null)
        private set

    /** What the held save shows first. */
    internal var step: ExplanationStep? by mutableStateOf(null)
        private set

    /**
     * The switches as they were when the held save's sheet opened, when the stay-active step shows in
     * it; null when it doesn't. Kept for the sheet's lifetime, so the step neither appears nor goes
     * while it is open (coming back from the phone's settings reads them again only for Setări's line).
     */
    internal var stayActiveShown: AppStaysActive? by mutableStateOf(null)
        private set

    /**
     * Runs [save] at once when there is nothing to show first ([ReminderPermission.stepBeforeSaving]),
     * or when the save [reminds] of nothing; otherwise first shows the step, then saves and, after
     * the explanation, the system asks.
     */
    fun beforeSaving(reminds: Boolean = true, save: () -> Unit) {
        val known = permission
        if (!reminds || known == null) return save()
        val switches = stayActive?.state
        val first = known.stepBeforeSaving(switches) ?: return save()
        step = first
        stayActiveShown = switches?.takeIf { it.mayBePutToSleep }
        waiting = save
    }

    /** „Continuă”: the save runs, then the system asks while the person hasn't decided. */
    internal fun proceed() {
        val save = waiting ?: return
        waiting = null
        save()
        permission?.ask()
    }
}

/** The screen's [ReminderPermissionGate], over the app's [ReminderPermission]. */
@Composable
fun rememberReminderPermissionGate(): ReminderPermissionGate {
    val permission = LocalReminderPermission.current
    val stayActive = rememberAppStaysActive()
    return remember(permission, stayActive) { ReminderPermissionGate(permission, stayActive) }
}

/**
 * What [gate] shows while it holds a save ([ExplanationStep]). The explanation: the one sentence
 * before the system asks about notifications, and in the same step the request to let the app stay
 * active while Android may put it to sleep ([StayActiveStep], decided as the sheet opens and held
 * until it closes, so nothing appears or goes while it is open). On Android 12 the stay-active step
 * alone, in a small sheet. Its only way on is „Continuă” (on the iPhone it can't be swiped away):
 * closing it any other way continues too. It must be answered before a route lands.
 */
@Composable
fun ReminderPermissionExplanation(gate: ReminderPermissionGate) {
    DSSheet(visible = gate.waiting != null, onDismissRequest = gate::proceed, keepsRoutesWaiting = true) {
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Continuă").written(),
                    onClick = gate::proceed,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) { padding ->
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(DSSpace.xl),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.l),
                ) {
                    val stayActive = gate.stayActive
                    val shown = gate.stayActiveShown
                    if (gate.step != ExplanationStep.STAY_ACTIVE) {
                        NotificationsExplanation(shown, stayActive)
                    } else if (shown != null && stayActive != null) {
                        StayActiveStep(shown, stayActive)
                    }
                }
            }
        }
    }
}

/** The explanation before the system asks about notifications, with the stay-active step under it. */
@Suppress("MaxLineLength")
@Composable
private fun NotificationsExplanation(shown: AppStaysActive?, stayActive: StayActiveHolder?) {
    DSIcon(DSSymbol.REMINDERS, DS.colors.accent, size = DSIconSize.hero)
    DSText(
        Word.app("Te anunț pe telefon").written(),
        DSTextStyle.TITLE,
        Modifier.semantics { heading() },
    )
    DSText(
        Word.app(
            "Ca să-ți amintesc la timp, iPhone-ul te întreabă acum o singură dată dacă am voie să-ți trimit notificări. Alege „Permite”.",
        ).written(),
        DSTextStyle.BODY,
    )
    if (shown != null && stayActive != null) StayActiveStep(shown, stayActive)
    DSText(
        Word.app("Poți schimba oricând din Setări.").written(),
        DSTextStyle.FOOTNOTE,
        color = DS.colors.secondaryLabel,
    )
}

/**
 * Shown where reminders are set up while notifications are off, as the iPhone app's
 * `ReminderPermissionNotice`: refused in the phone's settings (opened from here), or turned off with
 * the app's own „Notificări”, which it turns back on right there. Nothing while undecided: the
 * explanation before the first save asks then.
 */
@Suppress("MaxLineLength")
@Composable
fun ReminderPermissionNotice(modifier: Modifier = Modifier) {
    val permission = LocalReminderPermission.current ?: return
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    val prefs by graph.preferences.values.collectAsState()
    val notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true
    when (ReminderPermissionNoticeKind.of(permission.status, notificationsOn)) {
        ReminderPermissionNoticeKind.TURNED_OFF_IN_THE_APP -> DSNotice(
            kind = DSNoticeKind.INFO,
            title = Word.app("Notificările sunt oprite").written(),
            modifier = modifier,
            message = Word.app("Le-ai oprit din Setări, pe acest telefon. Termenele rămân oricum aici, în Urmează.")
                .written(),
            actionTitle = Word.app("Pornește-le").written(),
            onAction = { graph.preferences[PREF_NOTIFICATIONS_ON] = JsonPrimitive(true) },
        )
        ReminderPermissionNoticeKind.REFUSED_ON_THE_PHONE -> DSNotice(
            kind = DSNoticeKind.WARNING,
            title = Word.app("Notificările sunt oprite").written(),
            modifier = modifier,
            message = Word.app(
                "Ca să te anunț, pornește-le din Setări › Dosar cu Șină › Notificări. Termenele rămân oricum aici, în Urmează.",
            ).written(),
            actionTitle = Word.app("Deschide Setările").written(),
            onAction = { openNotificationSettings(context, toasts) },
        )
        null -> Unit
    }
}

/** Which notice [ReminderPermissionNotice] shows, if any: the iPhone app's two cases, in its order. */
enum class ReminderPermissionNoticeKind {
    /** Allowed on the phone, turned off with the app's „Notificări”. */
    TURNED_OFF_IN_THE_APP,

    /** Refused on the phone. */
    REFUSED_ON_THE_PHONE,
    ;

    companion object {
        fun of(status: ReminderAuthorization, notificationsOn: Boolean): ReminderPermissionNoticeKind? = when {
            status == ReminderAuthorization.AUTHORIZED && !notificationsOn -> TURNED_OFF_IN_THE_APP
            status == ReminderAuthorization.DENIED -> REFUSED_ON_THE_PHONE
            else -> null
        }
    }
}

/**
 * The phone's notification settings for this app, where a refused permission is turned on again;
 * the app's own settings page where a phone has no such page.
 */
fun openNotificationSettings(context: Context, toasts: DSToastCenter?) {
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    OtherApps.open(context, toasts, OtherAppTask.PHONE_SETTINGS, notifications, app)
}

/**
 * Opens the phone's settings page of one of the app's notification channels ([ReminderChannels]); the
 * app's notification settings, then its settings page, where a phone has no such page.
 */
fun openChannelSettings(context: Context, toasts: DSToastCenter?, channelId: String) {
    val channel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
    }
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    OtherApps.open(context, toasts, OtherAppTask.PHONE_SETTINGS, channel, notifications, app)
}
