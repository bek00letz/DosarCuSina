package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics

/**
 * A row with one action under a swipe from its trailing edge, as the iPhone app's `.swipeActions`
 * with one button: „Ascunde” takes a note away. The swipe goes all the way and acts; TalkBack offers
 * the same action by name, so it never needs the gesture. [content] puts the modifier it is given on
 * the row TalkBack stops at (the clickable row itself), so the action is offered where TalkBack is:
 * an action on the swipe's own node would sit on a node TalkBack never focuses.
 */
@Composable
fun DSSwipeAction(
    title: String,
    symbol: DSSymbol,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (actionModifier: Modifier) -> Unit,
) {
    val colors = DS.colors
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        onDismiss = { value -> if (value == SwipeToDismissBoxValue.EndToStart) onAction() },
        backgroundContent = {
            Row(
                modifier = Modifier.fillMaxSize().background(colors.fill).padding(horizontal = DSSpace.m),
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xs, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSIcon(symbol, colors.label, size = DSIconSize.small)
                DSText(title, DSTextStyle.SUBHEADLINE)
            }
        },
    ) {
        // The row covers what is under it until it is swiped.
        val action = Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction(title) {
                    onAction()
                    true
                },
            )
        }
        Box(Modifier.background(colors.surface)) { content(action) }
    }
}
