package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.history.HistoryItemSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.history.VisitShape
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStarRating
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle

@Composable
internal fun VisitPaperSection(
    picked: PickedDocument?,
    onPickDocument: () -> Unit,
    onRemoveDocument: () -> Unit,
) {
    DSSectionHeader(title = Word.app("Factură").written())
    DSCard {
        if (picked == null) {
            DSCompactButton(
                title = Word.app("Atașează factura").written(),
                onClick = onPickDocument,
                symbol = DSSymbol.DOCUMENT,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSText(text = picked.displayName, style = DSTextStyle.BODY, modifier = Modifier.weight(1f))
                DSLinkButton(
                    title = Word.app("Scoate poza").written(),
                    onClick = onRemoveDocument,
                    role = DSButtonRole.DESTRUCTIVE,
                )
            }
        }
    }
}

@Composable
internal fun VisitWorkSection(
    form: VisitForm,
    draft: VisitDraft,
    snapshots: List<HistoryItemSnapshot>,
    onDraftChange: (VisitDraft) -> Unit,
) {
    DSSectionHeader(title = VisitFormWording.workHeader(form.kind))
    DSText(
        text = VisitFormWording.workInstruction(form.kind, form.hasChecklist),
        style = DSTextStyle.FOOTNOTE,
        color = DS.colors.secondaryLabel,
    )
    if (form.hasChecklist) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                for (item in form.components) {
                    val isTicked = item.key in draft.ticked
                    val part = draft.parts[item.key] ?: VisitDraft.Part()
                    DSCheckRow(
                        title = item.name,
                        isOn = isTicked,
                        subtitle = VisitFormWording.lastDoneSubtitle(item.key, snapshots),
                        onToggle = { onDraftChange(draft.toggling(item.key)) },
                        detail = if (isTicked) {
                            {
                                VisitChecklistDetail(
                                    asksBrand = form.shape.asksBrand,
                                    currency = draft.currency,
                                    part = part,
                                    onPartChange = { nextPart ->
                                        onDraftChange(draft.copy(parts = draft.parts + (item.key to nextPart)))
                                    },
                                    onCurrencyChange = { onDraftChange(draft.copy(currency = it)) },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
    VisitExtraRowsCard(draft = draft, hasChecklist = form.hasChecklist, onDraftChange = onDraftChange)
}

@Composable
private fun VisitChecklistDetail(
    asksBrand: Boolean,
    currency: String,
    part: VisitDraft.Part,
    onPartChange: (VisitDraft.Part) -> Unit,
    onCurrencyChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSMoneyField(
            title = Word.app("Preț").written(),
            amount = part.cost,
            onAmountChange = { onPartChange(part.copy(cost = it)) },
            currencyCode = currency,
            onCurrencyChange = onCurrencyChange,
        )
        if (asksBrand) {
            DSTextField(
                title = Word.app("Marcă sau cod").written(),
                value = part.brand,
                onValueChange = { onPartChange(part.copy(brand = it)) },
            )
        }
    }
}

@Composable
private fun VisitExtraRowsCard(
    draft: VisitDraft,
    hasChecklist: Boolean,
    onDraftChange: (VisitDraft) -> Unit,
) {
    if (hasChecklist) {
        DSSectionHeader(title = Word.app("Altceva").written())
    }
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            draft.extras.forEachIndexed { index, extra ->
                DSTextField(
                    title = Word.app("Ce s-a lucrat").written(),
                    value = extra.name,
                    onValueChange = { text ->
                        val next = draft.extras.toMutableList()
                        next[index] = extra.copy(name = text)
                        onDraftChange(draft.copy(extras = next))
                    },
                    placeholder = Word.app("de exemplu Plăcuțe frână față").written(),
                )
                DSMoneyField(
                    title = Word.app("Preț").written(),
                    amount = extra.cost,
                    onAmountChange = { price ->
                        val next = draft.extras.toMutableList()
                        next[index] = extra.copy(cost = price)
                        onDraftChange(draft.copy(extras = next))
                    },
                    currencyCode = draft.currency,
                    onCurrencyChange = { onDraftChange(draft.copy(currency = it)) },
                )
            }
            DSCompactButton(
                title = Word.app("Adaugă un rând").written(),
                onClick = { onDraftChange(draft.copy(extras = draft.extras + VisitDraft.Extra(""))) },
                symbol = DSSymbol.ADD,
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
internal fun VisitDetailsAndProviderSection(
    form: VisitForm,
    asset: Asset,
    draft: VisitDraft,
    estimate: Double?,
    unit: MeasurementUnit?,
    providers: List<Provider>,
    providerChoice: VisitProviderChoice,
    newProviderName: String,
    newProviderTaxId: String,
    onDraftChange: (VisitDraft) -> Unit,
    onProviderChoiceChange: (VisitProviderChoice) -> Unit,
    onNewProviderNameChange: (String) -> Unit,
    onNewProviderTaxIdChange: (String) -> Unit,
) {
    val visitDay = DosarCalendar.day(draft.date)
    val warrantyDay = form.warrantyField?.key?.let { key ->
        (asset.keptValues.value[key] as? FieldValue.Day)?.value
    }
    if (VisitShape.Field.NOTE in form.fields) {
        DSTextField(
            title = Word.app("Notă").written(),
            value = draft.note,
            onValueChange = { onDraftChange(draft.copy(note = it)) },
            placeholder = Word.app("Ce s-a făcut și cât a costat, dacă a costat.").written(),
            singleLine = false,
        )
    }
    DSDateField(
        title = Word.app("Data").written(),
        day = visitDay,
        onDayChange = { chosen ->
            val day: CalendarDay = chosen ?: return@DSDateField
            onDraftChange(draft.copy(date = day.noon(DosarCalendar.zone())))
        },
        footnote = VisitFormWording.warrantyFootnote(warrantyDay, visitDay),
    )
    if (VisitShape.Field.COUNTER in form.fields) {
        DSNumberField(
            title = form.counterField?.label ?: Word.app("Kilometraj").written(),
            value = draft.odometer,
            onValueChange = { onDraftChange(draft.copy(odometer = it)) },
            unit = unit,
            placeholder = estimate,
            footnote = VisitFormWording.counterFootnote(unit, estimate != null),
        )
    }
    if (VisitShape.Field.COST in form.fields) {
        DSMoneyField(
            title = VisitFormWording.costLabel(form.kind),
            amount = draft.total,
            onAmountChange = { onDraftChange(draft.copy(total = it)) },
            currencyCode = draft.currency,
            onCurrencyChange = { onDraftChange(draft.copy(currency = it)) },
            footnote = VisitFormWording.sumFootnote(form, draft.partsSum, draft.currency),
        )
    }
    if (VisitShape.Field.PROVIDER in form.fields) {
        VisitProviderCard(
            providers = providers,
            choice = providerChoice,
            newName = newProviderName,
            newTaxId = newProviderTaxId,
            rating = draft.rating,
            onChoiceChange = onProviderChoiceChange,
            onNewNameChange = onNewProviderNameChange,
            onNewTaxIdChange = onNewProviderTaxIdChange,
            onRatingChange = { onDraftChange(draft.copy(rating = it)) },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun VisitProviderCard(
    providers: List<Provider>,
    choice: VisitProviderChoice,
    newName: String,
    newTaxId: String,
    rating: Int?,
    onChoiceChange: (VisitProviderChoice) -> Unit,
    onNewNameChange: (String) -> Unit,
    onNewTaxIdChange: (String) -> Unit,
    onRatingChange: (Int?) -> Unit,
) {
    val options = buildList {
        add(VisitProviderChoice.None)
        providers.forEach { add(VisitProviderChoice.Existing(it)) }
        add(VisitProviderChoice.NewNamed)
    }
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSChoiceField(
                title = Word.app("Cine a lucrat").written(),
                options = options,
                optionTitle = { opt ->
                    when (opt) {
                        VisitProviderChoice.None -> Word.app("Niciuna").written()
                        is VisitProviderChoice.Existing -> opt.provider.name
                        VisitProviderChoice.NewNamed -> Word.app("Altcineva").written()
                    }
                },
                selection = choice,
                onChoose = { next -> if (next != null) onChoiceChange(next) },
            )
            val showsRating = choice is VisitProviderChoice.Existing ||
                (choice is VisitProviderChoice.NewNamed && newName.isNotBlank())
            if (choice is VisitProviderChoice.NewNamed) {
                DSTextField(title = Word.app("Nume").written(), value = newName, onValueChange = onNewNameChange)
                DSTextField(
                    title = Word.app("CUI furnizor").written(),
                    value = newTaxId,
                    onValueChange = onNewTaxIdChange,
                )
            }
            if (showsRating) {
                DSText(
                    text = Word.app("Cum a lucrat?").written(),
                    style = DSTextStyle.FOOTNOTE,
                    color = DS.colors.secondaryLabel,
                )
                DSStarRating(rating = rating?.toDouble(), onRate = onRatingChange)
            }
        }
    }
}
