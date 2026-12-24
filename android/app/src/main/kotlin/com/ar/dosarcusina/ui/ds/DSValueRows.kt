@file:Suppress("MatchingDeclarationName") // Value rows live together as in iOS DSValueRows & DSSecretValueRow.

package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.wording.Word
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A label and value on one card row, lined up for reading (costs, totals, prices). */
@Composable
fun DSReadOnlyValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    DSAdaptiveStack(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .padding(vertical = DSSpace.xs)
            .semantics(mergeDescendants = true) {},
        spacing = DSSpace.s,
        stackedSpacing = DSSpace.xxs / 2,
    ) {
        DSText(label, DSTextStyle.BODY, color = DS.colors.secondaryLabel)
        DSText(value, DSTextStyle.HEADLINE, numeric = true)
    }
}

/**
 * A value with its buttons (`DSValueWithActions`): side by side when they fit, stacked otherwise,
 * and [below] always full width under the row so notes never push action buttons away.
 */
@Composable
fun DSValueWithActions(
    value: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        DSAdaptiveStack(spacing = DSSpace.s, stackedSpacing = DSSpace.xs) {
            Column { value() }
            DSAdaptiveStack(spacing = DSSpace.xs, stackedSpacing = DSSpace.xs) { actions() }
        }
        below?.invoke()
    }
}

/** What tap action a [DSActionValueRow] performs. */
enum class DSValueAction { COPY, CALL }

/** A value with one labelled button (Copy or Call), matching iOS `DSActionValueRow`. */
@Composable
fun DSActionValueRow(
    title: String,
    value: String,
    action: DSValueAction,
    modifier: Modifier = Modifier,
    copyKind: Clipboard.Kind = Clipboard.Kind.ORDINARY,
    note: String? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val toasts = LocalToastCenter.current
    val colors = DS.colors
    DSValueWithActions(
        modifier = modifier.padding(vertical = DSSpace.xs),
        value = {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
                DSText(title, DSTextStyle.FOOTNOTE, color = colors.secondaryLabel)
                SelectionContainer { DSText(value, DSTextStyle.HEADLINE, numeric = true) }
            }
        },
        actions = {
            val label = Word.app(if (action == DSValueAction.COPY) "Copiază" else "Sună").written()
            val symbol = if (action == DSValueAction.COPY) DSSymbol.COPY else DSSymbol.PHONE
            ValueActionButton(label, symbol) {
                when (action) {
                    DSValueAction.COPY -> {
                        Clipboard.copy(context, value, copyKind)
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        val msg = if (copyKind == Clipboard.Kind.PERSONAL) {
                            Word.app("Copiat. Se șterge singur din memorie într-un minut.").written()
                        } else {
                            Word.app("Copiat").written()
                        }
                        toasts?.show(DSToast(msg))
                    }
                    DSValueAction.CALL -> OtherApps.call(context, toasts, value, copyKind)
                }
            }
        },
        below = if (note != null || badge != null) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                    note?.let { DSText(it, DSTextStyle.SUBHEADLINE, numeric = true) }
                    badge?.invoke()
                }
            }
        } else {
            null
        },
    )
}

/** Result of opening a secret field (`DSSecretValueRow`). */
sealed interface SecretRevealOutcome {
    data class Revealed(val code: String) : SecretRevealOutcome
    data object NotAuthenticated : SecretRevealOutcome
    /** It didn't open: [message] says why, and [action], when there is one, what opens it. */
    data class Failed(val message: String, val action: SecretRowAction? = null) : SecretRevealOutcome
}

/** What a secret row offers under a code that didn't open („Deschide”). */
class SecretRowAction(val title: String, val onClick: () -> Unit)

/**
 * A secret code (PIN, alarm code) shown masked (`SealedText.MASK`), revealed or copied only via
 * [onOpen], hiding after 30 s or when the app leaves the foreground. [onShown] is told once the code was
 * shown or copied; [startsShown] is a code shown at once (one just made, or on a phone with no screen
 * lock), which hides as any other.
 */
@Composable
fun DSSecretValueRow(
    title: String,
    isSet: Boolean,
    onOpen: suspend () -> SecretRevealOutcome,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    onShown: () -> Unit = {},
    startsShown: String? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var shown by remember(startsShown) { mutableStateOf(startsShown) }
    var failure by remember { mutableStateOf<SecretRevealOutcome.Failed?>(null) }
    var isOpening by remember { mutableStateOf(false) }
    var copiedNote by remember { mutableStateOf(false) }

    SecretAutoHideEffects(
        shown = shown,
        copiedNote = copiedNote,
        onClearShown = { shown = null },
        onClearCopied = { copiedNote = false },
    )

    fun openSecret(onRevealed: (String) -> Unit) {
        scope.launch {
            isOpening = true
            when (val outcome = onOpen()) {
                is SecretRevealOutcome.Revealed -> {
                    failure = null
                    onRevealed(outcome.code)
                    onShown()
                }
                SecretRevealOutcome.NotAuthenticated -> Unit
                is SecretRevealOutcome.Failed -> failure = outcome
            }
            isOpening = false
        }
    }

    DSValueWithActions(
        modifier = modifier.padding(vertical = DSSpace.xs),
        value = { SecretValueText(title, shown, isSet) },
        actions = {
            if (isSet) {
                SecretValueActions(
                    isShown = shown != null,
                    isOpening = isOpening,
                    onToggle = { if (shown != null) shown = null else openSecret { shown = it } },
                    onCopy = {
                        openSecret { code ->
                            Clipboard.copy(context, code, Clipboard.Kind.PERSONAL)
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            copiedNote = true
                        }
                    },
                )
            }
        },
        below = { SecretValueBelow(footnote, copiedNote, failure) },
    )
}

@Composable
private fun SecretAutoHideEffects(
    shown: String?,
    copiedNote: Boolean,
    onClearShown: () -> Unit,
    onClearCopied: () -> Unit,
) {
    LaunchedEffect(shown) {
        if (shown != null) {
            delay(SECRET_VISIBLE_MILLIS)
            onClearShown()
        }
    }
    LaunchedEffect(copiedNote) {
        if (copiedNote) {
            delay(COPIED_NOTE_MILLIS)
            onClearCopied()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) onClearShown()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun SecretValueText(title: String, shown: String?, isSet: Boolean) {
    val colors = DS.colors
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
        DSText(title, DSTextStyle.FOOTNOTE, color = colors.secondaryLabel)
        when {
            shown != null -> DSText(
                shown,
                DSTextStyle.HEADLINE,
                numeric = true,
                color = colors.label,
                fontWeight = FontWeight.SemiBold,
            )
            isSet -> DSText(SealedText.MASK, DSTextStyle.HEADLINE, color = colors.label)
            else -> DSText(Word.app("Nescris").written(), DSTextStyle.HEADLINE, color = colors.secondaryLabel)
        }
    }
}

@Composable
private fun SecretValueActions(
    isShown: Boolean,
    isOpening: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    val toggleTitle = Word.app(if (!isShown) "Arată" else "Ascunde").written()
    val toggleSymbol = if (!isShown) DSSymbol.SHOW else DSSymbol.HIDE
    ValueActionButton(toggleTitle, toggleSymbol, enabled = !isOpening, onClick = onToggle)
    ValueActionButton(Word.app("Copiază").written(), DSSymbol.COPY, enabled = !isOpening, onClick = onCopy)
}

@Composable
private fun SecretValueBelow(footnote: String?, copiedNote: Boolean, failure: SecretRevealOutcome.Failed?) {
    val colors = DS.colors
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        footnote?.let { DSText(it, DSTextStyle.FOOTNOTE) }
        DSAnimatedVisibility(visible = copiedNote) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSIcon(DSSymbol.DONE, colors.status.done, size = DSIconSize.small)
                DSText(
                    Word.app("Copiat. Se șterge singur din memorie într-un minut.").written(),
                    DSTextStyle.FOOTNOTE,
                )
            }
        }
        failure?.let { DSText(it.message, DSTextStyle.FOOTNOTE, color = colors.statusText.overdue) }
        failure?.action?.let { DSLinkButton(it.title, it.onClick) }
    }
}

@Composable
private fun ValueActionButton(
    title: String,
    symbol: DSSymbol,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = DSControl.minimumHitTarget),
        shape = DSShapes.control,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DSIcon(symbol, DS.colors.accent, size = DSIconSize.small)
            DSText(
                title,
                DSTextStyle.SUBHEADLINE,
                color = DS.colors.accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

private const val SECRET_VISIBLE_MILLIS = 30_000L
private const val COPIED_NOTE_MILLIS = 4_000L
