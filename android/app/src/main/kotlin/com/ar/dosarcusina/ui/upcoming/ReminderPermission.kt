package com.ar.dosarcusina.ui.upcoming

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ASKED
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

    private fun current(): ReminderAuthorization =
        ReminderAuthorization.of(notificationsEnabled(), systemAsks, asked())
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
            notificationsEnabled = { NotificationManagerCompat.from(context).areNotificationsEnabled() },
            asked = { (graph.preferences[PREF_NOTIFICATIONS_ASKED] as? JsonPrimitive)?.booleanOrNull == true },
            systemAsks = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
            askTheSystem = {
                // Kept before the question, so an answer lost with the screen still counts as asked.
                graph.preferences[PREF_NOTIFICATIONS_ASKED] = JsonPrimitive(true)
                question.ask()
            },
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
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
 * notifications, as the iPhone app's `reminderPermissionGate`. Draw its explanation with
 * [ReminderPermissionExplanation] on the same screen.
 */
@Stable
class ReminderPermissionGate internal constructor(private val permission: ReminderPermission?) {
    internal var waiting: (() -> Unit)? by mutableStateOf(null)
        private set

    /**
     * Runs [save] at once when the person has decided about notifications, or when the save
     * [reminds] of nothing; otherwise first shows the explanation, then saves and the system asks.
     */
    fun beforeSaving(reminds: Boolean = true, save: () -> Unit) {
        val known = permission
        if (!reminds || known == null) return save()
        known.refresh()
        if (known.needsExplanation) waiting = save else save()
    }

    /** „Continuă”: the save runs, then the system asks. */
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
    return remember(permission) { ReminderPermissionGate(permission) }
}

/**
 * The one sentence before the system asks about notifications, while [gate] holds a save. Its only
 * way on is „Continuă” (on the iPhone it can't be swiped away): closing it any other way continues
 * too. It must be answered before a route lands.
 */
@Suppress("MaxLineLength")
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
                    DSText(
                        Word.app("Poți schimba oricând din Setări.").written(),
                        DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                }
            }
        }
    }
}
