package com.ar.dosarcusina.ui.onboarding

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.dosar.AddSectionFlow
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.DSToastHost
import com.ar.dosarcusina.ui.ds.DSToggleField
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.AppLockChoice
import com.ar.dosarcusina.ui.locks.AppLockGate
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalLockGate
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Calm first-run onboarding flow: welcome, optional device lock preference, and choosing between
 * loading example household, adding a first section, or starting with an empty binder.
 * Preserves the exact signature imported by `AppRoot`.
 */
@Composable
fun OnboardingFlow(onFinish: () -> Unit) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val session = LocalUnlockSession.current
    val scope = rememberCoroutineScope()
    val (snap, _) = rememberBinderView()
    val lockGen by binder.locks.choices.generation.collectAsState()
    val lockGate = remember(binder, session) { AppLockGate(binder, session) }
    val toasts = remember(graph.saves) { DSToastCenter(graph.saves.undo) }
    DisposableEffect(graph.saves, toasts) {
        graph.saves.toasts.showing(toasts)
        onDispose { graph.saves.toasts.gone(toasts) }
    }
    lockGate.syncState(snap, lockGen)

    // The switch starts as the lock is kept: on, if a preferences file that can't be read keeps it on.
    var state by remember {
        mutableStateOf(OnboardingState(appLockEnabled = AppLockChoice.isOn(graph.preferences.values.value)))
    }
    var showAddSection by remember { mutableStateOf(false) }

    // One change of the lock at a time, as in Setări: a flip while one is asked or kept does nothing.
    var changingLock by remember { mutableStateOf(false) }
    fun toggleAppLock(enable: Boolean) {
        if (changingLock) return
        changingLock = true
        scope.launch {
            try {
                val choice = AppLockChoice(graph.preferences, session)
                val message = when (val outcome = choice.set(enable, Word.app("Confirmă că ești tu.").written())) {
                    AppLockChoice.Outcome.Kept -> null
                    is AppLockChoice.Outcome.NotConfirmed -> outcome.result?.let {
                        Word.app("Nu te-am recunoscut. Încearcă din nou sau folosește codul telefonului.").written()
                    }
                    is AppLockChoice.Outcome.NotKept -> outcome.message
                }
                // The switch shows the lock as kept, whatever happened.
                state = state.copy(appLockEnabled = choice.isOn, errorMessage = message)
            } finally {
                changingLock = false
            }
        }
    }

    fun loadExamplesAndFinish() {
        if (state.isApplying) return
        state = state.copy(isApplying = true, errorMessage = null)
        scope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { binder.examples.loadExamples() } }
            state = state.copy(isApplying = false)
            res.onSuccess { onFinish() }
                .onFailure { err ->
                    state = state.copy(errorMessage = SaveFailureWording.message(err, formKept = true))
                }
        }
    }

    CompositionLocalProvider(
        LocalLockGate provides lockGate,
        LocalToastCenter provides toasts,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            DSSheet(visible = showAddSection, onDismissRequest = { showAddSection = false }) {
                AddSectionFlow(
                    request = AddSectionRequest(),
                    onAdded = { _, _ ->
                        showAddSection = false
                        onFinish()
                    },
                )
            }

            OnboardingScaffold(
                state = state,
                onBack = { state = state.previous() },
                onNext = { state = state.next() },
                onSkipToFinish = onFinish,
                onToggleAppLock = ::toggleAppLock,
                onLoadExamples = ::loadExamplesAndFinish,
                onAddFirstSection = { showAddSection = true },
            )

            DSToastHost(toasts)
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun OnboardingScaffold(
    state: OnboardingState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onSkipToFinish: () -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onLoadExamples: () -> Unit,
    onAddFirstSection: () -> Unit,
) {
    Scaffold(
        topBar = {
            if (state.canGoBack) {
                DSTopBar(title = "", onBack = onBack)
            }
        },
    ) { padding ->
        when (state.step) {
            OnboardingStep.WELCOME -> WelcomeStep(
                modifier = Modifier.fillMaxSize().padding(padding),
                onContinue = onNext,
            )
            OnboardingStep.PROTECTION -> ProtectionStep(
                appLockEnabled = state.appLockEnabled,
                errorMessage = state.errorMessage,
                modifier = Modifier.fillMaxSize().padding(padding),
                onToggleAppLock = onToggleAppLock,
                onContinue = onNext,
                onSkip = onNext,
            )
            OnboardingStep.START -> StartChoiceStep(
                isApplying = state.isApplying,
                errorMessage = state.errorMessage,
                modifier = Modifier.fillMaxSize().padding(padding),
                onLoadExamples = onLoadExamples,
                onAddFirstSection = onAddFirstSection,
                onStartEmpty = onSkipToFinish,
            )
        }
    }
}

@Composable
private fun WelcomeStep(
    modifier: Modifier,
    onContinue: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = Word.app("Continuă").written(),
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = DSSpace.l, vertical = DSSpace.xl)
                .dsReadableWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DSIcon(symbol = DSSymbol.BINDER, tint = DS.colors.accent, size = DSIconSize.hero)
            Spacer(Modifier.height(DSSpace.l))
            DSText(
                text = Word.app("Dosar").written(),
                style = DSTextStyle.DISPLAY,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(DSSpace.s))
            WelcomeSubtitle()
        }
    }
}

@Composable
private fun ProtectionStep(
    appLockEnabled: Boolean,
    errorMessage: String?,
    modifier: Modifier,
    onToggleAppLock: (Boolean) -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                DSPrimaryButton(
                    title = Word.app("Continuă").written(),
                    onClick = onContinue,
                    modifier = Modifier.fillMaxWidth(),
                )
                DSLinkButton(
                    title = Word.app("Sari peste").written(),
                    onClick = onSkip,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = DSSpace.m, vertical = DSSpace.l)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSText(text = Word.app("Protecție").written(), style = DSTextStyle.TITLE)
            errorMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
            DSCard {
                DSToggleField(
                    title = Word.app("Blochează aplicația").written(),
                    isOn = appLockEnabled,
                    onToggle = onToggleAppLock,
                    footnote = LockedWording.deviceUnlock,
                )
            }
        }
    }
}

@Composable
private fun StartChoiceStep(
    isApplying: Boolean,
    errorMessage: String?,
    modifier: Modifier,
    onLoadExamples: () -> Unit,
    onAddFirstSection: () -> Unit,
    onStartEmpty: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSSecondaryButton(
                title = Word.app("Pornește cu un dosar gol").written(),
                onClick = onStartEmpty,
                enabled = !isApplying,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = DSSpace.m, vertical = DSSpace.l)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSText(text = Word.app("Cum vrei să începi?").written(), style = DSTextStyle.TITLE)
            DSText(
                text = Word.app("Alegi ce vrei să ții în dosar: o mașină, o casă, un animal.").written(),
                style = DSTextStyle.BODY,
                color = DS.colors.secondaryLabel,
            )
            errorMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
            if (isApplying) {
                DSDelayedProgress(modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            DSCard {
                Column {
                    DSListRow(
                        title = Word.app("Vreau să văd cu exemple").written(),
                        subtitle = Word.app(
                            "Exemplele sunt marcate și le ștergi dintr-o atingere, de la capătul dosarului.",
                        ).written(),
                        symbol = DSSymbol.BINDER,
                        tint = DS.colors.accent,
                        showsChevron = !isApplying,
                        modifier = Modifier.clickable(enabled = !isApplying, onClick = onLoadExamples),
                    )
                    DSRowSeparator()
                    DSListRow(
                        title = Word.app("Adaugă primul lucru").written(),
                        subtitle = Word.app(
                            "Ce ai adăugat e deja în dosar. Restul îl adaugi când vrei, din Adaugă.",
                        ).written(),
                        symbol = DSSymbol.ADD_CIRCLE,
                        tint = DS.colors.accent,
                        showsChevron = !isApplying,
                        modifier = Modifier.clickable(enabled = !isApplying, onClick = onAddFirstSection),
                    )
                }
            }
        }
    }
}

@Suppress("MaxLineLength")
@Composable
private fun WelcomeSubtitle() {
    DSText(
        text = Word.app(
            "Pune aici mașina, casa, actele sau pisica. Îți spun din timp când expiră ceva și țin minte cine a reparat ce.",
        ).written(),
        style = DSTextStyle.BODY,
        color = DS.colors.secondaryLabel,
        textAlign = TextAlign.Center,
    )
}
