@file:Suppress("MatchingDeclarationName") // DSMultiChoiceField and DSToggleField live together.

package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.shell.DSSheet

/**
 * Pick any number of options, shown as chips that wrap onto new lines, as the iOS app's
 * `DSMultiChoiceField`: up to [MENU_LIMIT] options show as toggleable chips; beyond it, chosen
 * chips are shown with a remove tap plus „Adaugă” opening [DSChoiceList] in a [DSSheet].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> DSMultiChoiceField(
    title: String,
    options: List<T>,
    optionTitle: (T) -> String,
    selection: Set<T>,
    onSelectionChange: (Set<T>) -> Unit,
    modifier: Modifier = Modifier,
    footnote: String? = null,
) {
    val isLong = options.size > MENU_LIMIT
    var isAdding by remember { mutableStateOf(false) }
    val colors = DS.colors

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSText(title, DSTextStyle.SUBHEADLINE, color = colors.secondaryLabel)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
        ) {
            if (isLong) {
                LongMultiChoiceChips(options, optionTitle, selection, onSelectionChange) { isAdding = true }
            } else {
                ShortMultiChoiceChips(options, optionTitle, selection, onSelectionChange)
            }
        }
        footnote?.let { DSText(it, DSTextStyle.FOOTNOTE) }
    }

    if (isLong) {
        DSSheet(visible = isAdding, onDismissRequest = { isAdding = false }) {
            DSChoiceList(
                title = title,
                options = options.filter { it !in selection },
                optionTitle = optionTitle,
                selection = null,
                onChoose = { chosen ->
                    isAdding = false
                    if (chosen != null) onSelectionChange(selection + chosen)
                },
            )
        }
    }
}

@Composable
private fun <T> LongMultiChoiceChips(
    options: List<T>,
    optionTitle: (T) -> String,
    selection: Set<T>,
    onSelectionChange: (Set<T>) -> Unit,
    onOpenPicker: () -> Unit,
) {
    val colors = DS.colors
    val haptics = LocalHapticFeedback.current
    options.filter { it in selection }.forEach { option ->
        FilterChip(
            selected = true,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onSelectionChange(selection - option)
            },
            label = { DSText(optionTitle(option), DSTextStyle.SUBHEADLINE) },
            trailingIcon = { DSIcon(DSSymbol.CLOSE, colors.accent, size = DSIconSize.small) },
            shape = DSShapes.control,
        )
    }
    FilterChip(
        selected = false,
        onClick = onOpenPicker,
        label = { DSText(Word.app("Adaugă").written(), DSTextStyle.SUBHEADLINE, color = colors.accent) },
        leadingIcon = { DSIcon(DSSymbol.ADD, colors.accent, size = DSIconSize.small) },
        shape = DSShapes.control,
    )
}

@Composable
private fun <T> ShortMultiChoiceChips(
    options: List<T>,
    optionTitle: (T) -> String,
    selection: Set<T>,
    onSelectionChange: (Set<T>) -> Unit,
) {
    val colors = DS.colors
    val haptics = LocalHapticFeedback.current
    options.forEach { option ->
        val isSelected = option in selection
        FilterChip(
            selected = isSelected,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onSelectionChange(if (isSelected) selection - option else selection + option)
            },
            label = { DSText(optionTitle(option), DSTextStyle.SUBHEADLINE) },
            leadingIcon = if (isSelected) {
                { DSIcon(DSSymbol.DONE, colors.accent, size = DSIconSize.small) }
            } else {
                null
            },
            shape = DSShapes.control,
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = colors.accent.copy(alpha = DSTint.FILL),
            ),
        )
    }
}

/** An on/off setting with an optional explanation underneath, as the iOS app's `DSToggleField`. */
@Composable
fun DSToggleField(
    title: String,
    isOn: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    symbol: DSSymbol? = null,
    footnote: String? = null,
) {
    val colors = DS.colors
    val haptics = LocalHapticFeedback.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DSControl.minimumHitTarget)
                .background(colors.fill, DSShapes.control)
                .toggleable(value = isOn, role = Role.Switch) { next ->
                    haptics.performHapticFeedback(
                        if (next) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                    )
                    onToggle(next)
                }
                .padding(horizontal = DSSpace.s, vertical = DSSpace.xs)
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            symbol?.let { DSIcon(it, colors.accent) }
            DSText(title, DSTextStyle.BODY, Modifier.weight(1f))
            Switch(
                checked = isOn,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
            )
        }
        footnote?.let {
            DSText(it, DSTextStyle.FOOTNOTE, Modifier.padding(horizontal = DSSpace.xxs))
        }
    }
}
