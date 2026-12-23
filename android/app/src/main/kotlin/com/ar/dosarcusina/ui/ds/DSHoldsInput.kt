package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager

/**
 * A form that is saving ([holding]): what it saves was read at the tap, so nothing typed or chosen
 * after it would be kept. While it holds, the keyboard closes and no field takes a tap or a scroll;
 * once the save has failed it takes them again, with everything as it was. Nothing changes how it
 * looks: the form's main button says it is busy ([DSPrimaryButton]'s `enabled`, with
 * [DSDelayedProgress] in the pinned bar once the wait is long enough to notice). Drawn by
 * [DSPinnedActionScaffold]'s `saving`, the one way a form says it is saving.
 */
@Composable
internal fun DSHoldsInput(holding: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(holding) { if (holding) focus.clearFocus() }
    val held = if (holding) {
        Modifier.pointerInput(Unit) {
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

