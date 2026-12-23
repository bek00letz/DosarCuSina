package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.AppSearchWording
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.providers.ProviderActions
import com.ar.dosarcusina.store.providers.ProviderDetails
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCancelButton
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSContactField
import com.ar.dosarcusina.ui.ds.DSContactValue
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSMultiChoiceField
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves

@Suppress("LongMethod")
@Composable
fun ProviderEditSheet(
    provider: Provider?,
    linkTo: Asset?,
    onDismiss: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val saves = rememberFormSaves<Unit>(provider?.id, linkTo?.id)
    // The firm as the sheet opened, what the person typed and why a save didn't work stay with the sheet.
    val initial by rememberDraft(provider?.id, linkTo?.id) { provider?.let(ProviderDetails::of) }
    var name by rememberDraft(provider?.id, linkTo?.id) { provider?.name.orEmpty() }
    var selectedTrades by rememberDraft(provider?.id, linkTo?.id) {
        provider?.trades?.mapNotNull(ProviderTrade::of)?.toSet().orEmpty()
    }
    var phone by rememberDraft(provider?.id, linkTo?.id) { provider?.phone.orEmpty() }
    var email by rememberDraft(provider?.id, linkTo?.id) { provider?.email.orEmpty() }
    var address by rememberDraft(provider?.id, linkTo?.id) { provider?.address.orEmpty() }
    var notes by rememberDraft(provider?.id, linkTo?.id) { provider?.notes.orEmpty() }
    var pickedContact by rememberDraft<DSContactValue?>(provider?.id, linkTo?.id) { null }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    var errorMessage by rememberDraft<String?>(provider?.id, linkTo?.id) { null }
    saves.Outcome { outcome ->
        when (outcome) {
            is FormOutcome.Saved -> onDismiss()
            is FormOutcome.Refused -> errorMessage = SaveFailureWording.message(outcome.reason, formKept = true)
        }
    }

    val draft = ProviderDetails(
        name = name,
        trades = selectedTrades.map { it.raw },
        phone = phone,
        email = email,
        address = address,
        notes = notes,
        contactIdentifier = pickedContact?.contactIdentifier ?: provider?.contactIdentifier,
    )
    DSDiscardGuard(hasChanges = hasChanges(initial, draft) && !saves.isSaving)

    fun save() {
        if (name.isBlank()) {
            reveal = reveal.revealed()
            return
        }
        val work = { saveProvider(binder.providers, provider, initial, draft, selectedTrades.toList(), linkTo) }
        saves.run(binder, save = work, keep = {})
    }

    DSRevealsValidation(reveal) {
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Salvează").written(),
                    onClick = ::save,
                    enabled = name.isNotBlank() && !saves.isSaving,
                )
            },
            saving = saves.isSaving,
        ) { clearOfBar ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(clearOfBar)
                    .dsReadableWidth()
                    .padding(DSSpace.m),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                DSSheetTopBar(
                    title = if (provider == null) {
                        Word.app("Persoană nouă").written()
                    } else {
                        Word.app("Editează").written()
                    },
                    trailing = { DSCancelButton() },
                )
                DSCard {
                    DSContactField(
                        title = Word.app("Din agenda telefonului (opțional)").written(),
                        contact = pickedContact,
                        onContactChange = { picked ->
                            pickedContact = picked
                            if (picked != null) {
                                name = picked.name
                                picked.phone?.let { phone = it }
                                picked.email?.let { email = it }
                            }
                        },
                        footnote = Word.app("Aplicația vede doar persoana pe care o alegi.").written(),
                    )
                }
                DSCard {
                    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                        DSTextField(
                            title = Word.app("Nume").written(),
                            value = name,
                            onValueChange = { name = it },
                            placeholder = Word.app("Service Exemplu SRL").written(),
                            validation = if (name.isBlank()) {
                                DSValidation.Invalid(Word.app("Cum se numește").written())
                            } else {
                                DSValidation.Valid
                            },
                        )
                        DSMultiChoiceField(
                            title = Word.app("Ce face").written(),
                            options = ProviderTrade.entries,
                            optionTitle = { AppSearchWording.tradeTitle(it).written() },
                            selection = selectedTrades,
                            onSelectionChange = { selectedTrades = it },
                        )
                    }
                }
                DSCard {
                    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                        DSTextField(
                            title = Word.app("Telefon").written(),
                            value = phone,
                            onValueChange = { phone = it },
                        )
                        DSTextField(
                            title = Word.app("E-mail").written(),
                            value = email,
                            onValueChange = { email = it },
                        )
                        DSTextField(
                            title = Word.app("Adresă").written(),
                            value = address,
                            onValueChange = { address = it },
                        )
                        DSTextField(
                            title = Word.app("Note").written(),
                            value = notes,
                            onValueChange = { notes = it },
                            placeholder = Word.app("Program, prețuri, cum ajungi la el").written(),
                            singleLine = false,
                        )
                    }
                }
                errorMessage?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.status.overdue) }
            }
        }
    }
}

/** Whether the sheet holds anything the person would lose: an edit of what was there, or a new card's name or phone. */
private fun hasChanges(initial: ProviderDetails?, draft: ProviderDetails): Boolean =
    if (initial != null) draft.kept != initial.kept else draft.name.isNotBlank() || !draft.phone.isNullOrBlank()

/** The sheet's one save: the card laid over what is stored now, or a new one linked to [linkTo]. */
@Suppress("LongParameterList") // What the sheet holds, handed to the action as it is.
private fun saveProvider(
    providers: ProviderActions,
    provider: Provider?,
    initial: ProviderDetails?,
    draft: ProviderDetails,
    trades: List<ProviderTrade>,
    linkTo: Asset?,
) {
    if (provider != null) {
        providers.update(provider, draft, startedFrom = initial)
        return
    }
    providers.create(
        name = draft.name.trim(),
        trades = trades,
        phone = draft.phone.typed(),
        email = draft.email.typed(),
        address = draft.address.typed(),
        notes = draft.notes.typed(),
        contactIdentifier = draft.contactIdentifier,
        linkedTo = listOfNotNull(linkTo),
    )
}

/** What was typed, without the spaces around it; none when nothing was. */
private fun String?.typed(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
