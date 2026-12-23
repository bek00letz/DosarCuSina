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
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.rememberScreenSaves

@Suppress("LongMethod")
@Composable
fun ProviderEditSheet(
    provider: Provider?,
    linkTo: Asset?,
    onDismiss: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val saves = rememberScreenSaves()
    val initial = remember(provider) { provider?.let(ProviderDetails::of) }
    var name by remember(provider) { mutableStateOf(provider?.name.orEmpty()) }
    var selectedTrades by remember(provider) {
        mutableStateOf(provider?.trades?.mapNotNull(ProviderTrade::of)?.toSet().orEmpty())
    }
    var phone by remember(provider) { mutableStateOf(provider?.phone.orEmpty()) }
    var email by remember(provider) { mutableStateOf(provider?.email.orEmpty()) }
    var address by remember(provider) { mutableStateOf(provider?.address.orEmpty()) }
    var notes by remember(provider) { mutableStateOf(provider?.notes.orEmpty()) }
    var pickedContact by remember(provider) { mutableStateOf<DSContactValue?>(null) }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val draft = ProviderDetails(
        name = name,
        trades = selectedTrades.map { it.raw },
        phone = phone,
        email = email,
        address = address,
        notes = notes,
        contactIdentifier = pickedContact?.contactIdentifier ?: provider?.contactIdentifier,
    )
    val dirty = if (initial != null) draft.kept != initial.kept else name.isNotBlank() || phone.isNotBlank()
    DSDiscardGuard(hasChanges = dirty && !saves.isSaving)

    fun save() {
        if (name.isBlank()) {
            reveal = reveal.revealed()
            return
        }
        val work = {
            if (provider != null) {
                binder.providers.update(provider, draft, startedFrom = initial)
            } else {
                binder.providers.create(
                    name = name.trim(),
                    trades = selectedTrades.toList(),
                    phone = phone.trim().takeIf { it.isNotEmpty() },
                    email = email.trim().takeIf { it.isNotEmpty() },
                    address = address.trim().takeIf { it.isNotEmpty() },
                    notes = notes.trim().takeIf { it.isNotEmpty() },
                    contactIdentifier = pickedContact?.contactIdentifier,
                    linkedTo = listOfNotNull(linkTo),
                )
            }
        }
        saves.run(SaveKind.ONCE, binder, work) { result ->
            result.onSuccess { onDismiss() }
                .onFailure { errorMessage = SaveFailureWording.message(it, formKept = true) }
        }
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
