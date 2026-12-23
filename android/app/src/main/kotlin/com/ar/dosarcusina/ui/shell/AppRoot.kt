package com.ar.dosarcusina.ui.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.LocalActivity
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.codes.RecoveryCodeOffer
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.LocalPickerStay
import com.ar.dosarcusina.ui.ds.PickerStay
import com.ar.dosarcusina.ui.ds.ProvideToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.AppLockChoice
import com.ar.dosarcusina.ui.locks.AppLockGate
import com.ar.dosarcusina.ui.locks.ApplyWindowPrivacy
import com.ar.dosarcusina.ui.locks.AwayTime
import com.ar.dosarcusina.ui.locks.LocalAppCovered
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockCover
import com.ar.dosarcusina.ui.locks.LockWindow
import com.ar.dosarcusina.ui.locks.LockedGateView
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.PrivacyCoverOverlay
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.locks.WindowPrivacyPolicy
import com.ar.dosarcusina.ui.locks.hiddenWhileCovered
import com.ar.dosarcusina.ui.onboarding.OnboardingFlow
import com.ar.dosarcusina.ui.upcoming.ProvideReminderPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    keeper: ShellKeeper,
    unlockSession: UnlockSession = remember { UnlockSession() },
) {
    val navigator = keeper.navigator
    val binderState by graph.binder.collectAsState()
    val preferences by graph.preferences.values.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var phase by remember { mutableStateOf(LockCover.Phase.ACTIVE) }

    DisposableEffect(lifecycle, unlockSession) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    unlockSession.onForegrounded()
                    phase = LockCover.Phase.INACTIVE
                }
                Lifecycle.Event.ON_RESUME -> phase = LockCover.Phase.ACTIVE
                Lifecycle.Event.ON_PAUSE -> phase = LockCover.Phase.INACTIVE
                Lifecycle.Event.ON_STOP -> {
                    unlockSession.onBackgrounded()
                    phase = LockCover.Phase.BACKGROUND
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // In split screen the app never leaves the front while the phone's screen lock is changed in the
    // other half: the lock is read again as soon as the person comes back to the app's window.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, unlockSession) {
        if (windowFocused) unlockSession.onForegrounded()
    }
    val pickerStay = rememberPickerStay(unlockSession)

    val appLockOn = AppLockChoice.isOn(preferences)
    LaunchedEffect(appLockOn, unlockSession.isUnlocked) {
        keeper.appLocked = appLockOn && !unlockSession.isUnlocked
    }

    CompositionLocalProvider(
        LocalAppGraph provides graph,
        LocalUnlockSession provides unlockSession,
        LocalPickerStay provides pickerStay,
    ) {
        Box(Modifier.fillMaxSize().background(DS.colors.background)) {
            when (val state = binderState) {
                BinderState.Opening -> OpeningView()
                is BinderState.CouldNotOpen -> RecoveryView(graph)
                is BinderState.Ready -> ReadyRoot(
                    graph = graph,
                    binder = state.binder,
                    router = keeper.router(state.binder),
                    navigator = navigator,
                    session = unlockSession,
                    appLockOn = appLockOn,
                    phase = phase,
                    preferences = preferences,
                )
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

@Suppress("LongParameterList")
@Composable
private fun ReadyRoot(
    graph: AppGraph,
    binder: OpenBinder,
    router: ShellRouter,
    navigator: AppNavigator,
    session: UnlockSession,
    appLockOn: Boolean,
    phase: LockCover.Phase,
    preferences: kotlinx.serialization.json.JsonObject,
) {
    val activity = LocalActivity.current
    val lockGate = remember(binder, session) { AppLockGate(binder, session) }
    val snap by binder.snapshot.collectAsState()
    val lockGen by binder.locks.choices.generation.collectAsState()
    lockGate.syncState(snap, lockGen)

    val anySectionLocked = remember(snap, lockGen) { lockGate.binderLocks().anySectionLocked }
    val cover = LockCover.decide(
        appLockEnabled = appLockOn,
        anySectionLocked = anySectionLocked,
        isSessionUnlocked = session.isUnlocked,
        phase = phase,
        isAuthenticating = session.isAuthenticating,
        hasScreenLock = session.locksApply,
    )
    val privacyPolicy = WindowPrivacyPolicy.decide(
        sdkInt = Build.VERSION.SDK_INT,
        appLockEnabled = appLockOn,
        anySectionLocked = anySectionLocked,
        isSessionUnlocked = session.isUnlocked,
        isScreenShowingLockedGate = lockGate.isShowingLockedGate,
        hasScreenLock = session.locksApply,
    )
    ApplyWindowPrivacy(activity = activity, policy = privacyPolicy, cover = cover)

    // De verificat: read again whenever the app comes to the front and whenever the inbox changes here.
    FollowIntakeInbox(graph)
    val intake by graph.intake.state.collectAsState()

    val onboardingDone = (preferences[PREF_ONBOARDING_DONE] as? JsonPrimitive)?.booleanOrNull == true
    val hasAssets = snap.all(Tables.assets).isNotEmpty()
    val showOnboarding = !onboardingDone && !hasAssets
    // Opening the app with something new from another app lands on De verificat, once.
    LandOnInbox(graph, navigator, isBusy = { showOnboarding || router.sheets.isBusy })

    // One today for every screen, read again at midnight and when the clock or the time zone changes.
    ProvideToday {
        CompositionLocalProvider(LocalOpenBinder provides binder) {
            // Notification permission, asked after its explanation by any screen that saves a reminder.
            ProvideReminderPermission(graph, binder) {
                Box(Modifier.fillMaxSize()) {
                    // The app stays composed under the lock (iOS draws the lock in a window above it): an open
                    // sheet keeps its words, and a photo, file or contact being picked still arrives.
                    CompositionLocalProvider(LocalAppCovered provides (cover != null)) {
                        Box(Modifier.fillMaxSize().hiddenWhileCovered(cover != null)) {
                            AppContent(router, navigator, lockGate, intake.count, showOnboarding, graph)
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        if (cover == LockCover.LOCK) {
                            LockWindow {
                                LockedGateView(
                                    title = Word.app("Dosar cu Șină e blocat").written(),
                                    message = Word.app("Deschide cu %@.", Word.text(LockedWording.deviceUnlock))
                                        .written(),
                                    reason = Word.app("Deschide Dosar cu Șină.").written(),
                                    session = session,
                                )
                            }
                        }
                        PrivacyCoverOverlay(visible = cover == LockCover.PRIVACY)
                    }
                }
            }
        }
    }
}

/** What the app shows when nothing covers it: the first run's steps, else the shell. */
@Composable
private fun AppContent(
    router: ShellRouter,
    navigator: AppNavigator,
    lockGate: AppLockGate,
    inboxCount: Int,
    showOnboarding: Boolean,
    graph: AppGraph,
) {
    when {
        showOnboarding -> OnboardingFlow(
            onFinish = {
                graph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
            },
        )
        else -> {
            AppShell(
                router = router,
                navigator = navigator,
                lockGate = lockGate,
                inboxCount = inboxCount,
            )
            // After the person saved a code, once the form closed: never over a sheet, the lock or the cover.
            RecoveryCodeOffer(graph.recoveryPrompt, canShow = !router.sheets.isBusy && !LocalAppCovered.current)
        }
    }
}

const val PREF_ONBOARDING_DONE: String = "onboarding.done"
const val PREF_APP_LOCK: String = "security.appLock"
const val PREF_NOTIFICATIONS_ON: String = "notifications.on"

/**
 * Keeps De verificat in step with the share's inbox, as the iPhone app's `IntakeInbox` is: read when
 * the app comes to the front (a share may have arrived while it was away) and whenever the inbox
 * changes in this process ([ShareInbox.changed]: a share, a filing, a dismissal).
 */
@Composable
private fun FollowIntakeInbox(graph: AppGraph) {
    val owner = LocalLifecycleOwner.current
    val changed by ShareInbox.changed.collectAsState()
    LaunchedEffect(changed) { withContext(Dispatchers.IO) { graph.intake.refresh() } }
    val scope = rememberCoroutineScope()
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) scope.launch(Dispatchers.IO) { graph.intake.refresh() }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Lands on De verificat when the app comes back from the background with something new waiting
 * ([InboxLanding]): through the [navigator], so a locked app hands it out only once unlocked, and only
 * when nothing is open over the tabs ([isBusy]).
 */
@Composable
private fun LandOnInbox(graph: AppGraph, navigator: AppNavigator, isBusy: () -> Boolean) {
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val busy by rememberUpdatedState(isBusy)
    DisposableEffect(owner, navigator) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> graph.inboxLanding.didEnterBackground(navigator)
                Lifecycle.Event.ON_RESUME -> scope.launch {
                    withContext(Dispatchers.IO) { graph.intake.refresh() }
                    graph.inboxLanding.didBecomeActive(
                        waiting = { graph.intake.state.value.waiting },
                        navigator = navigator,
                        isBusy = busy,
                    )
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Tells [session] when a picker the app opened starts and answers ([LocalPickerStay]), and when the
 * screen goes off, which is always time away, even in a picker ([AwayTime.screenOff]).
 */
@Composable
private fun rememberPickerStay(session: UnlockSession): PickerStay {
    val context = LocalContext.current
    DisposableEffect(context, session) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) =
                session.onScreenOff(context.getSystemService(PowerManager::class.java)?.isInteractive == true)
        }
        val screenOff = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(context, receiver, screenOff, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return remember(session) {
        object : PickerStay {
            override fun opened() = session.away.pickerOpened()

            override fun answered() = session.away.pickerAnswered()
        }
    }
}
