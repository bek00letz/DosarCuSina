package com.ar.dosarcusina.app.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.dsAnimateContentSize

/**
 * The share's one screen, as the iPhone app's `ShareConfirmationView`: a symbol, what happened and
 * what to do next ([ShareConfirmation]), and one button pinned at the bottom: „Renunță” while it
 * copies, „Închide” after. It stays until the person closes it.
 */
@Composable
fun ShareConfirmationScreen(
    phase: ShareConfirmation.Phase,
    isStopping: Boolean,
    onClose: () -> Unit,
    onStop: () -> Unit,
) {
    val confirmation = ShareConfirmation.from(phase)
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(phase) {
        when (phase) {
            is ShareConfirmation.Phase.Saved -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            is ShareConfirmation.Phase.Failed,
            ShareConfirmation.Phase.Unsupported,
            ShareConfirmation.Phase.Unopenable,
            ->
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
            ShareConfirmation.Phase.Working -> Unit
        }
    }
    Box(Modifier.fillMaxSize().background(DS.colors.background).safeDrawingPadding()) {
        DSPinnedActionScaffold(
            action = {
                when (confirmation.action) {
                    ShareConfirmation.Action.CANCEL ->
                        DSSecondaryButton(confirmation.action.title, onStop, enabled = !isStopping)
                    ShareConfirmation.Action.CLOSE -> DSPrimaryButton(confirmation.action.title, onClose)
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(DSSpace.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ConfirmationContent(phase, confirmation)
            }
        }
    }
}

@Composable
private fun ConfirmationContent(phase: ShareConfirmation.Phase, confirmation: ShareConfirmation) {
    Column(
        modifier = Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().dsAnimateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        Box(Modifier.heightIn(min = SYMBOL_HEIGHT), contentAlignment = Alignment.Center) {
            when (phase) {
                // Only shows if copying takes a moment; the title already says what's happening.
                ShareConfirmation.Phase.Working -> DSDelayedProgress(label = null)
                is ShareConfirmation.Phase.Saved -> DSIcon(DSSymbol.DONE, DS.colors.status.done, size = DSIconSize.hero)
                else -> DSIcon(DSSymbol.OVERDUE, DS.colors.status.soon, size = DSIconSize.hero)
            }
        }
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
        ) {
            DSText(
                confirmation.title,
                DSTextStyle.TITLE,
                Modifier.semantics { heading() },
                textAlign = TextAlign.Center,
            )
            // While copying there is nothing to say yet; the line keeps its place.
            DSText(
                confirmation.message ?: " ",
                DSTextStyle.BODY,
                color = DS.colors.secondaryLabel,
                textAlign = TextAlign.Center,
            )
            // What didn't arrive of the same share, and what to do: one confirmation, read with the rest.
            confirmation.note?.let {
                DSText(
                    it,
                    DSTextStyle.BODY,
                    Modifier.padding(top = DSSpace.s),
                    color = DS.colors.secondaryLabel,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private val CONTENT_WIDTH = 480.dp
private val SYMBOL_HEIGHT = 56.dp
