package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * A form that is saving ([holding]): what it saves was read at the tap, so nothing typed or chosen
 * after it would be kept. While it holds, nothing reaches the form's fields:
 * - the keyboard closes and focus leaves them;
 * - a tap or a scroll is taken before it reaches them;
 * - a hardware keyboard's Tab can't move focus back in;
 * - TalkBack finds nothing in the form to act on.
 *
 * Its look doesn't change. The form's main button, outside it, says it is busy ([DSPrimaryButton]'s
 * `enabled`, with [DSDelayedProgress] in the pinned bar once the wait is long enough to notice), and
 * TalkBack stays on that button, the one just pressed. Once the save has failed, the form takes all of
 * it again with everything as it was: what was typed is the form's own state, never this one's.
 * Drawn by [DSPinnedActionScaffold]'s `saving`, the one way a form says it is saving.
 */
@Composable
internal fun DSHoldsInput(holding: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(holding) { if (holding) focus.clearFocus() }
    val held = if (holding) {
        Modifier
            .focusProperties { onEnter = { cancelFocusChange() } }
            .focusGroup()
            .clearAndSetSemantics {}
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
    } else {
        Modifier
    }
    Box(modifier.then(held)) { content() }
}
