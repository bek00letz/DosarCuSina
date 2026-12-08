package com.ar.dosarcusina.ui.capture

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSAdaptiveStack
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import java.math.BigDecimal

/**
 * "Ce s-a făcut" in the capture review: invoice/receipt line items, tappable to edit or remove,
 * plus adding a new line and clearing all lines.
 */
@Composable
fun CaptureLineItemsEditor(
    lines: List<CaptureLineItem>,
    currency: String,
    onLinesChange: (List<CaptureLineItem>) -> Unit,
    modifier: Modifier = Modifier,
    componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
) {
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var addingNew by remember { mutableStateOf(false) }
    var confirmingRemoveAll by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSText(Word.app("Ce s-a făcut").written(), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
        lines.forEachIndexed { index, line ->
            if (index > 0) DSRowSeparator()
            CaptureLineItemRow(line = line, onClick = { editingIndex = index })
        }
        DSAdaptiveStack(spacing = DSSpace.xs, modifier = Modifier.padding(top = DSSpace.xs)) {
            DSCompactButton(
                title = Word.app("Adaugă un rând").written(),
                symbol = DSSymbol.ADD,
                onClick = { addingNew = true },
            )
            if (lines.size > 1) {
                DSCompactButton(
                    title = Word.app("Elimină toate").written(),
                    symbol = DSSymbol.TRASH,
                    onClick = { confirmingRemoveAll = true },
                )
            }
        }
    }

    CaptureLineItemDialogs(
        lines = lines,
        currency = currency,
        editingIndex = editingIndex,
        addingNew = addingNew,
        confirmingRemoveAll = confirmingRemoveAll,
        componentResolver = componentResolver,
        onLinesChange = onLinesChange,
        onCloseSheet = {
            addingNew = false
            editingIndex = null
        },
        onDismissConfirm = { confirmingRemoveAll = false },
    )
}

@Composable
private fun CaptureLineItemRow(line: CaptureLineItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(onClick = onClick)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DSText(text = line.description, style = DSTextStyle.BODY, modifier = Modifier.weight(1f))
        line.amount?.let { amount ->
            DSText(amount.formattedCompact(), DSTextStyle.BODY, numeric = true)
        }
        DSIcon(DSSymbol.CHEVRON, DS.colors.tertiaryLabel, size = DSIconSize.small)
    }
}

@Suppress("LongParameterList")
@Composable
private fun CaptureLineItemDialogs(
    lines: List<CaptureLineItem>,
    currency: String,
    editingIndex: Int?,
    addingNew: Boolean,
    confirmingRemoveAll: Boolean,
    componentResolver: CaptureComponentResolving,
    onLinesChange: (List<CaptureLineItem>) -> Unit,
    onCloseSheet: () -> Unit,
    onDismissConfirm: () -> Unit,
) {
    DSSheet(visible = addingNew || editingIndex != null, onDismissRequest = onCloseSheet) {
        val currentIdx = editingIndex
        CaptureLineItemSheet(
            line = currentIdx?.let { lines.getOrNull(it) },
            defaultCurrency = currency,
            componentResolver = componentResolver,
            onSave = { saved ->
                val next = lines.toMutableList()
                if (currentIdx != null && currentIdx in next.indices) next[currentIdx] = saved else next.add(saved)
                onLinesChange(next)
                onCloseSheet()
            },
            onRemove = currentIdx?.let { idx ->
                {
                    onLinesChange(lines.filterIndexed { i, _ -> i != idx })
                    onCloseSheet()
                }
            },
            onDismiss = onCloseSheet,
        )
    }

    DSDialog(
        visible = confirmingRemoveAll,
        title = Word.app("Elimini toate rândurile?").written(),
        message = Word.app("Documentul se salvează la fel, doar fără ele.").written(),
        confirmTitle = Word.app("Elimină toate").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            onDismissConfirm()
            onLinesChange(emptyList())
        },
        onDismissRequest = onDismissConfirm,
    )
}

@Composable
private fun CaptureLineItemSheet(
    line: CaptureLineItem?,
    defaultCurrency: String,
    componentResolver: CaptureComponentResolving,
    onSave: (CaptureLineItem) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var description by remember(line) { mutableStateOf(line?.description.orEmpty()) }
    var amount by remember(line) { mutableStateOf<BigDecimal?>(line?.amount?.amount) }
    var currencyCode by remember(line, defaultCurrency) {
        mutableStateOf(line?.amount?.currency ?: defaultCurrency)
    }
    val sheetTitle = if (line == null) Word.app("Rând nou").written() else Word.app("Rândul de pe factură").written()

    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = sheetTitle)
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Salvează").written(),
                    enabled = description.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = description.trim()
                        onSave(
                            CaptureLineItem(
                                description = trimmed,
                                quantity = line?.quantity,
                                amount = amount?.let { Money(it, currencyCode) },
                                componentKey = componentResolver.componentKey(trimmed),
                            ),
                        )
                    },
                )
            },
        ) { innerPadding ->
            CaptureLineItemForm(
                description = description,
                amount = amount,
                currencyCode = currencyCode,
                onDescriptionChange = { description = it },
                onAmountChange = { amount = it },
                onCurrencyChange = { currencyCode = it },
                onRemove = onRemove?.let { remove ->
                    {
                        remove()
                        onDismiss()
                    }
                },
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CaptureLineItemForm(
    description: String,
    amount: BigDecimal?,
    currencyCode: String,
    onDescriptionChange: (String) -> Unit,
    onAmountChange: (BigDecimal?) -> Unit,
    onCurrencyChange: (String) -> Unit,
    onRemove: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.l),
    ) {
        DSTextField(
            title = Word.app("Ce s-a făcut").written(),
            value = description,
            onValueChange = onDescriptionChange,
            placeholder = Word.app("de exemplu Plăcuțe frână față").written(),
            singleLine = false,
        )
        DSMoneyField(
            title = Word.app("Cât a costat").written(),
            amount = amount,
            onAmountChange = onAmountChange,
            currencyCode = currencyCode,
            onCurrencyChange = onCurrencyChange,
        )
        if (onRemove != null) {
            DSSecondaryButton(
                title = Word.app("Elimină rândul").written(),
                symbol = DSSymbol.TRASH,
                role = DSButtonRole.DESTRUCTIVE,
                onClick = onRemove,
            )
        }
    }
}
