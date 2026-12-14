package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.CategorySwitches
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSRadius
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTemplateTint
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToggleField

private val ICON_TARGET_SIZE = 48.dp
private val SWATCH_TARGET_SIZE = 48.dp
private val SWATCH_CIRCLE_SIZE = 30.dp
private val SELECTED_RING_WIDTH = 2.dp
private const val TINT_ALPHA_FILL = 0.16f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryAppearanceSection(
    draft: CustomCategoryDraft,
    showsTintPicker: Boolean,
    onDraftChange: (CustomCategoryDraft) -> Unit,
) {
    val colors = DS.colors
    val tintColor = DSTemplateTint.color(draft.tintRaw, colors)
    DSSectionHeader(title = Word.app("Simbol").written())
    DSCard {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
        ) {
            for (symbol in CustomCategoryDraft.SYMBOLS) {
                val selected = symbol.systemName == draft.symbolSystemName
                SymbolCell(
                    symbol = symbol,
                    selected = selected,
                    tintColor = tintColor,
                    onClick = { onDraftChange(draft.copy(symbolSystemName = symbol.systemName)) },
                )
            }
        }
        if (showsTintPicker) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = DSSpace.m),
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
                verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
            ) {
                for (tint in CustomCategoryDraft.TINTS) {
                    TintSwatchCell(
                        swatchColor = DSTemplateTint.color(tint, colors),
                        selected = tint == draft.tintRaw,
                        onClick = { onDraftChange(draft.copy(tintRaw = tint)) },
                    )
                }
            }
        }
    }
}

/**
 * What TalkBack says for a symbol: its name, as the iPhone's form says it (VoiceOver reads the
 * symbol's own name, „car”, „pawprint”): `CustomCategoryWording.spokenName(ofSymbol:)`.
 */
internal fun spokenName(symbol: DSSymbol): String =
    symbol.systemName.replace(".fill", "").replace(".", " ")

@Composable
private fun SymbolCell(
    symbol: DSSymbol,
    selected: Boolean,
    tintColor: Color,
    onClick: () -> Unit,
) {
    val colors = DS.colors
    val shape = RoundedCornerShape(DSRadius.control)
    Box(
        modifier = Modifier
            .size(ICON_TARGET_SIZE)
            .clip(shape)
            .background(if (selected) tintColor.copy(alpha = TINT_ALPHA_FILL) else colors.surfaceRaised)
            .then(if (selected) Modifier.border(SELECTED_RING_WIDTH, tintColor, shape) else Modifier)
            .selectable(selected = selected, role = SemanticsRole.RadioButton, onClick = onClick)
            .semantics { contentDescription = spokenName(symbol) },
        contentAlignment = Alignment.Center,
    ) {
        DSIcon(symbol = symbol, tint = if (selected) tintColor else colors.secondaryLabel)
    }
}

@Composable
private fun TintSwatchCell(
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = DS.colors
    Box(
        modifier = Modifier
            .size(SWATCH_TARGET_SIZE)
            .clip(CircleShape)
            .then(if (selected) Modifier.border(SELECTED_RING_WIDTH, colors.label, CircleShape) else Modifier)
            .selectable(selected = selected, role = SemanticsRole.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(SWATCH_CIRCLE_SIZE)
                .clip(CircleShape)
                .background(swatchColor),
        )
    }
}

@Composable
internal fun CategorySwitchesSection(
    draft: CustomCategoryDraft,
    onDraftChange: (CustomCategoryDraft) -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSToggleField(
                title = Word.app("Are acte").written(),
                isOn = draft.hasDocuments,
                onToggle = { onDraftChange(draft.copy(hasDocuments = it)) },
            )
            DSToggleField(
                title = Word.app("Are facturi și contracte").written(),
                isOn = draft.hasBills,
                onToggle = { onDraftChange(draft.copy(hasBills = it)) },
            )
            DSToggleField(
                title = Word.app("Are revizii sau lucrări").written(),
                isOn = draft.hasService,
                onToggle = { onDraftChange(draft.copy(hasService = it)) },
            )
            if (draft.hasService) {
                ServiceCadenceFields(draft = draft, onDraftChange = onDraftChange)
            }
            DSChoiceField(
                title = Word.app("Ține de").written(),
                options = CustomCategoryDraft.BELONGING_CHOICES,
                optionTitle = CustomCategoryWording::belongingLabel,
                selection = draft.belongsTo,
                onChoose = { onDraftChange(draft.copy(belongsTo = it)) },
                allowsNone = true,
            )
            DSChoiceField(
                title = Word.app("Pe ecranul Dosar").written(),
                options = BoxGrouping.entries,
                optionTitle = CustomCategoryWording::groupingLabel,
                selection = draft.grouping,
                onChoose = { next -> if (next != null) onDraftChange(draft.copy(grouping = next)) },
            )
        }
    }
}

@Composable
private fun ServiceCadenceFields(
    draft: CustomCategoryDraft,
    onDraftChange: (CustomCategoryDraft) -> Unit,
) {
    DSChoiceField(
        title = Word.app("Cum se repetă").written(),
        options = CategorySwitches.Counter.entries,
        optionTitle = CustomCategoryWording::counterLabel,
        selection = draft.serviceCounter,
        onChoose = { next -> if (next != null) onDraftChange(draft.withCounter(next)) },
    )
    DSNumberField(
        title = CustomCategoryWording.everyQuestion(draft.serviceCounter),
        value = draft.serviceEvery.toDouble(),
        onValueChange = { next ->
            val max = when (draft.serviceCounter) {
                CategorySwitches.Counter.TIME -> CustomCategoryDraft.MAX_MONTHS
                CategorySwitches.Counter.KILOMETRES -> CustomCategoryDraft.MAX_KM
                CategorySwitches.Counter.ENGINE_HOURS -> CustomCategoryDraft.MAX_HOURS
            }
            val rounded = (next ?: draft.serviceCounter.defaultEvery.toDouble()).toInt()
                .coerceIn(CustomCategoryDraft.MIN_EVERY, max)
            onDraftChange(draft.copy(serviceEvery = rounded))
        },
        unit = null,
        fractionDigits = 0..0,
    )
}

@Composable
internal fun CategoryCustomFieldsSection(
    draft: CustomCategoryDraft,
    onDraftChange: (CustomCategoryDraft) -> Unit,
) {
    DSSectionHeader(title = Word.app("Date importante").written())
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            for (field in draft.customFields) {
                CustomFieldRow(
                    field = field,
                    onUpdate = { next -> onDraftChange(draft.updateCustomField(field.id) { next }) },
                    onRemove = { onDraftChange(draft.removeCustomField(field.id)) },
                )
            }
            DSCompactButton(
                title = Word.app("Adaugă").written(),
                onClick = { onDraftChange(draft.addCustomField()) },
                symbol = DSSymbol.ADD,
            )
        }
    }
}

@Composable
private fun CustomFieldRow(
    field: CustomFieldDraft,
    onUpdate: (CustomFieldDraft) -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DSText(
                text = Word.app("Nume").written(),
                style = DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
            DSLinkButton(
                title = Word.app("Șterge").written(),
                onClick = onRemove,
                role = DSButtonRole.DESTRUCTIVE,
            )
        }
        DSTextField(
            title = Word.app("Cum se numește").written(),
            value = field.label,
            onValueChange = { onUpdate(field.copy(label = it)) },
        )
        DSChoiceField(
            title = Word.app("Tip").written(),
            options = CustomFieldKind.entries,
            optionTitle = { it.title() },
            selection = field.kind,
            onChoose = { next -> if (next != null) onUpdate(field.copy(kind = next)) },
        )
    }
}
