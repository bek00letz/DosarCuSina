package com.ar.dosarcusina.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.AppLockGate
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedGateView
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.onboarding.OnboardingFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Root composable of the Android app: observes [AppGraph.binder], shows [DSDelayedProgress] while
 * opening, [DSErrorState] with recovery when opening fails, [OnboardingFlow] on the first empty
 * run, or [AppShell] behind [AppLockGate] & optional app lock.
 */
@Composable
fun AppRoot(
    graph: AppGraph,
    navigator: AppNavigator,
    onLockChanged: (Boolean) -> Unit = {},
) {
    val binderState by graph.binder.collectAsState()
    val preferences by graph.preferences.values.collectAsState()
    val session = remember { UnlockSession() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> session.onBackgrounded()
                Lifecycle.Event.ON_START -> session.onForegrounded()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val appLockOn = (preferences[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
    LaunchedEffect(appLockOn, session.isUnlocked) {
        onLockChanged(appLockOn && !session.isUnlocked)
    }

    CompositionLocalProvider(
        LocalAppGraph provides graph,
        LocalUnlockSession provides session,
    ) {
        Box(Modifier.fillMaxSize().background(DS.colors.background)) {
            when (val state = binderState) {
                BinderState.Opening -> OpeningView()
                is BinderState.CouldNotOpen -> RecoveryView(graph)
                is BinderState.Ready -> ReadyRoot(graph, state.binder, navigator, session, appLockOn, preferences)
            }
        }
    }
}

@Composable
private fun OpeningView() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        DSDelayedProgress(label = Word.app("Se deschide dosarul…").written())
    }
}

@Composable
@Suppress("MaxLineLength") // Long Romanian String Catalog keys must remain single literals for UiWordsTest.
private fun RecoveryView(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    var confirmingFresh by remember { mutableStateOf(false) }

    DSCenteredScroll {
        Column(
            modifier = Modifier.dsReadableWidth().padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DSErrorState(
                title = Word.app("Dosarul nu se deschide").written(),
                message = Word.app(
                    "Încearcă din nou. Dacă tot nu merge, poți porni cu un dosar gol și pune înapoi o copie de siguranță din Setări.",
                ).written(),
                onRetry = { scope.launch { graph.retryOpening() } },
            )
            DSSecondaryButton(
                Word.app("Pornește cu un dosar gol").written(),
                onClick = { confirmingFresh = true },
                role = DSButtonRole.DESTRUCTIVE,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    DSDialog(
        visible = confirmingFresh,
        title = Word.app("Pornești cu un dosar gol?").written(),
        message = Word.app(
            "Dosarul de acum nu se șterge: rămâne deoparte pe telefon, neatins. Aplicația pornește goală; dacă ai o copie de siguranță, o pui înapoi din Setări.",
        ).written(),
        confirmTitle = Word.app("Pornește cu un dosar gol").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            confirmingFresh = false
            scope.launch { graph.resetBinder() }
        },
        onDismissRequest = { confirmingFresh = false },
    )
}

@Composable
private fun ReadyRoot(
    graph: AppGraph,
    binder: OpenBinder,
    navigator: AppNavigator,
    session: UnlockSession,
    appLockOn: Boolean,
    preferences: kotlinx.serialization.json.JsonObject,
) {
    val router = remember(binder) { ShellRouter() }
    val lockGate = remember(binder, session) { AppLockGate(binder, session) }
    val snap by binder.snapshot.collectAsState()
    val lockGen by binder.locks.choices.generation.collectAsState()
    lockGate.syncState(snap, lockGen)

    val onboardingDone = (preferences[PREF_ONBOARDING_DONE] as? JsonPrimitive)?.booleanOrNull == true
    val hasAssets = snap.all(Tables.assets).isNotEmpty()
    val showOnboarding = !onboardingDone && !hasAssets

    CompositionLocalProvider(LocalOpenBinder provides binder) {
        when {
            appLockOn && !session.isUnlocked -> LockedGateView(
                title = Word.app("Dosar cu Șină e blocat").written(),
                message = Word.app("Deschide cu %@.", Word.text(LockedWording.deviceUnlock)).written(),
                reason = Word.app("Deschide Dosar cu Șină.").written(),
                session = session,
            )
            showOnboarding -> OnboardingFlow(
                onFinish = {
                    graph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
                },
            )
            else -> AppShell(
                router = router,
                navigator = navigator,
                lockGate = lockGate,
            )
        }
    }
}

const val PREF_ONBOARDING_DONE: String = "onboarding.done"
const val PREF_APP_LOCK: String = "security.appLock"
const val PREF_NOTIFICATIONS_ON: String = "notifications.on"
