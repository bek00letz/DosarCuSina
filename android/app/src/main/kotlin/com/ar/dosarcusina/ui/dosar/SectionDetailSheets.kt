@file:Suppress("TooManyFunctions") // Edit section, move section, key facts editor, secret rows, and full pocket lists.

package com.ar.dosarcusina.ui.dosar

import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.MoveTarget
import com.ar.dosarcusina.store.sections.SectionPlaces
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.codes.CodeValueRow
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.SectionEditKept
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCancelButton
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSMultiChoiceField
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadingPrompt
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecretField
import com.ar.dosarcusina.ui.ds.DSSecretKind
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToggleField
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.handled
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast
import java.util.UUID

private const val TYPE_TOGGLE = "toggle"
private const val TYPE_DATE = "date"
private const val TYPE_MONEY = "money"
private const val TYPE_NUMBER = "number"
private const val TYPE_METRIC = "metric"
private const val TYPE_YEAR = "year"

@Suppress("MaxLineLength")
@Composable
fun KeyFactsRowsList(
    rows: List<FactRow>,
    copyKind: Clipboard.Kind,
    onEditFact: (FactRow) -> Unit,
    /** Drawn right under each row: the notice about a code in it. */
    under: @Composable (FactRow) -> Unit = {},
) {
    rows.forEachIndexed { idx, row ->
        if (idx > 0) DSRowSeparator()
        if (row.isSecret) {
            CodeValueRow(
                title = row.label,
                sealed = row.sealed,
                reason = Word.app("Cod secret").written(),
                modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
            )
        } else {
            val action = if (row.isCallable) DSValueAction.CALL else DSValueAction.COPY
            DSActionValueRow(
                title = row.label,
                value = row.text,
                action = action,
                copyKind = if (row.isSensitive) Clipboard.Kind.PERSONAL else copyKind,
                modifier = Modifier
                    .then(if (row.isCustom) Modifier.clickable { onEditFact(row) } else Modifier)
                    .padding(horizontal = DSSpace.m, vertical = DSSpace.s),
            )
        }
        under(row)
    }
}

@Suppress("MaxLineLength")
@Composable
fun SecretFieldsCard(asset: Asset, fields: List<FieldDefinition>, onEdit: () -> Unit) {
    val secretFields = remember(fields) { fields.filter { it.isSecret && it.applies(asset.keptValues.value) } }
    if (secretFields.isEmpty()) return
    val values = asset.keptValues.value
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Coduri PIN").written())
        DSCard(padding = DSSpace.s) {
            secretFields.forEachIndexed { idx, field ->
                if (idx > 0) DSRowSeparator()
                val raw = values[field.key]?.textValue
                CodeValueRow(
                    title = field.label,
                    sealed = raw,
                    reason = field.label,
                    footnote = if (raw.isNullOrEmpty()) {
                        Word.app("Detaliile le completezi oricând din pagina secțiunii, cu Editează.").written()
                    } else {
                        null
                    },
                    modifier = Modifier.clickable { if (raw.isNullOrEmpty()) onEdit() },
                )
            }
        }
    }
}

@Composable
fun AssetEditSheet(
    asset: Asset,
    template: CategoryTemplate?,
    snap: BinderSnapshot,
    onDismiss: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val saves = rememberScreenSaves()
    val edits = rememberFormSaves<Unit>(asset.id)
    val context = LocalContext.current
    // The edit keeps the section as it opened, the person's draft and what the sheet said after a save.
    val edit by rememberDraft(asset.id) { SectionEditDraft(asset) }
    val sections = remember(template, snap, asset) { template?.keptSections?.items ?: emptyList() }
    val kept = rememberSectionEditDraft(asset, template, edit)
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    var readingPrompt by rememberDraft<LowerReadingQuestion?>(asset.id) { null }
    var examplePrompt by rememberDraft<ExampleSectionQuestion?>(asset.id) { null }
    var errorMessage by rememberDraft<String?>(asset.id) { null }
    val isSaving = saves.isSaving || edits.isSaving
    edits.Outcome { outcome ->
        val err = (outcome as? FormOutcome.Refused)?.reason ?: return@Outcome onDismiss()
        when (err) {
            is LowerReadingAsked -> readingPrompt = err.question
            is ExampleSectionQuestion -> examplePrompt = err
            else -> errorMessage = SaveFailureWording.message(err, formKept = true)
        }
    }

    val photoPicker = rememberOtherAppLauncher(OtherAppTask.PHOTOS, ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberOtherAppLauncher
        // The picked photo is read away from the main thread too, as the step's first part.
        setPhoto(saves, binder, asset, { DocumentMedia.readPickedPhoto(context, uri) }) { errorMessage = it }
    }

    val currentValues = edit.current
    DSDiscardGuard(hasChanges = !isSaving && edit.hasChanges)
    /** Saves the edit; [adopting] makes the example the person's own first, when they said so. */
    fun save(lowerAnswer: LowerReadingAnswer? = null, adopting: UUID? = null) {
        // Nothing is saved without a name: the sheet shows where it is missing.
        if (edit.name.isBlank()) return run { reveal = reveal.revealed() }
        val trimmedName = edit.name.trim()
        val trimmedNotes = edit.notes.trim().takeIf { it.isNotEmpty() }
        val start = edit.start
        edits.run(binder, save = {
            adopting?.let(binder.examples::adopt)
            binder.assets.update(
                asset = asset, name = trimmedName, values = currentValues,
                notes = trimmedNotes, startedFrom = start, lowerReading = lowerAnswer,
            )
        }, keep = {}, ended = { saved -> if (saved) kept.finish() })
    }
    DSRevealsValidation(reveal) {
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    Word.app("Salvează").written(),
                    onClick = { save() },
                    enabled = edit.name.isNotBlank() && !isSaving,
                )
            },
            saving = isSaving,
        ) { clearOfBar ->
            AssetEditFormBody(
                clearOfBar = clearOfBar,
                kept,
                edit.name, edit.notes, asset.photoData != null, sections, edit.values, currentValues, errorMessage,
                { edit.name = it }, { edit.notes = it },
                { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                { setPhoto(saves, binder, asset, { null }) { errorMessage = it } },
            )
        }
    }
    DSReadingPrompt(readingPrompt, onDismiss = { readingPrompt = null }) { ans -> readingPrompt = null; save(ans) }
    DSExamplePrompt(examplePrompt, onDismiss = { examplePrompt = null }) {
        val adopting = examplePrompt?.sectionId
        examplePrompt = null
        save(adopting = adopting)
    }
}

/** The edit's draft, a document's or a section's, kept as the person fills it; an example's keeps none. */
@Composable
private fun rememberSectionEditDraft(
    asset: Asset,
    template: CategoryTemplate?,
    edit: SectionEditDraft,
): FormDraft<SectionEditKept> {
    val isDocument = template?.behavior?.role == Role.PERSONAL_DOCUMENT
    val form = if (isDocument) FormDrafts.Form.DOCUMENT_EDIT else FormDrafts.Form.SECTION_EDIT
    val fields = remember(template) { template?.keptSections?.items.orEmpty().flatMap { it.fields } }
    val kept = rememberFormDraft(FormDrafts.Key(form, asset.id).takeUnless { asset.isExample }, SectionEditKept.codec)
    KeepsDraft(
        kept,
        FormDraft.Shown(edit.shown, edit.hasChanges, { it.kept(fields) }, putBack = { edit.putBack(it, fields) }),
    )
    return kept
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun AssetEditFormBody(
    clearOfBar: PaddingValues,
    kept: FormDraft<*>,
    name: String,
    notes: String,
    hasPhoto: Boolean,
    sections: List<FieldSection>,
    valueMap: MutableMap<String, FieldValue>,
    currentValues: FieldValues,
    errorMessage: String?,
    onNameChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(clearOfBar)
            .dsReadableWidth()
            .padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSSheetTopBar(title = Word.app("Editează").written(), trailing = { DSCancelButton() })
        FormDraftColumn(kept) {
            AssetIdentityEditCard(name, hasPhoto, onNameChange, onPickPhoto, onRemovePhoto)
            for (section in sections) {
                val applicable = section.fields.filter { it.applies(currentValues) }
                if (applicable.isEmpty()) continue
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                    DSSectionHeader(section.title)
                    DSCard {
                        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                            for (field in applicable) {
                                DynamicFieldInput(field, valueMap[field.key]) { updated ->
                                    if (updated == null) valueMap.remove(field.key) else valueMap[field.key] = updated
                                }
                            }
                        }
                    }
                }
            }
            DSCard {
                DSTextField(
                    title = Word.app("Note").written(),
                    value = notes,
                    onValueChange = onNotesChange,
                    placeholder = Word.app("Orice vrei să ții minte").written(),
                    singleLine = false,
                )
            }
            errorMessage?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.status.overdue) }
        }
    }
}

@Composable
private fun AssetIdentityEditCard(
    name: String,
    hasPhoto: Boolean,
    onNameChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            DSTextField(
                title = Word.app("Nume").written(),
                value = name,
                onValueChange = onNameChange,
                validation = if (name.isBlank()) {
                    DSValidation.Invalid(Word.app("Cum se numește").written())
                } else {
                    DSValidation.Valid
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                val photoLabel = if (hasPhoto) {
                    Word.app("Schimbă poza").written()
                } else {
                    Word.app("Alege o poză").written()
                }
                DSLinkButton(title = photoLabel, onClick = onPickPhoto)
                if (hasPhoto) {
                    DSLinkButton(
                        title = Word.app("Scoate poza").written(),
                        role = DSButtonRole.DESTRUCTIVE,
                        onClick = onRemovePhoto,
                    )
                }
            }
        }
    }
}

@Composable
private fun DynamicFieldInput(field: FieldDefinition, value: FieldValue?, onChange: (FieldValue?) -> Unit) {
    when (field.type) {
        FieldDefinition.CHOICE, FieldDefinition.MULTI_CHOICE -> DynamicChoiceInput(field, value, onChange)
        TYPE_TOGGLE -> DSToggleField(
            title = field.label,
            isOn = (value as? FieldValue.Toggle)?.value ?: false,
            onToggle = { onChange(FieldValue.Toggle(it)) },
            footnote = field.footnote,
        )
        TYPE_DATE -> DSDateField(
            title = field.label,
            day = (value as? FieldValue.Day)?.value,
            onDayChange = { onChange(it?.let(FieldValue::Day)) },
            footnote = field.footnote,
        )
        TYPE_MONEY -> DSMoneyField(
            title = field.label,
            amount = (value as? FieldValue.Amount)?.value?.amount,
            onAmountChange = { amt ->
                val cur = (value as? FieldValue.Amount)?.value?.currency ?: Money.DEFAULT_CURRENCY
                onChange(amt?.let { FieldValue.Amount(Money(it, cur)) })
            },
            currencyCode = (value as? FieldValue.Amount)?.value?.currency ?: Money.DEFAULT_CURRENCY,
            onCurrencyChange = { cur ->
                val amt = (value as? FieldValue.Amount)?.value?.amount ?: return@DSMoneyField
                onChange(FieldValue.Amount(Money(amt, cur)))
            },
            footnote = field.footnote,
        )
        TYPE_NUMBER, TYPE_METRIC, TYPE_YEAR -> DSNumberField(
            title = field.label,
            value = (value as? FieldValue.Number)?.value,
            onValueChange = { onChange(it?.let(FieldValue::Number)) },
            unit = field.unit?.let(MeasurementUnit::of),
            groupsDigits = field.type != TYPE_YEAR,
            footnote = field.footnote,
        )
        FieldDefinition.SECRET -> DSSecretField(
            title = field.label,
            value = (value as? FieldValue.Text)?.value.orEmpty(),
            onValueChange = { onChange(it.takeIf { s -> s.isNotEmpty() }?.let(FieldValue::Text)) },
            footnote = field.footnote,
            kind = DSSecretKind.PIN,
        )
        else -> DSTextField(
            title = field.label,
            value = (value as? FieldValue.Text)?.value.orEmpty(),
            onValueChange = { onChange(it.takeIf { s -> s.isNotEmpty() }?.let(FieldValue::Text)) },
            placeholder = field.placeholder,
            footnote = field.footnote,
            type = field.type,
        )
    }
}

@Composable
private fun DynamicChoiceInput(field: FieldDefinition, value: FieldValue?, onChange: (FieldValue?) -> Unit) {
    val options = field.options.orEmpty()
    if (field.type == FieldDefinition.CHOICE) {
        val selected = (value as? FieldValue.Text)?.value?.let { key -> options.firstOrNull { it.key == key } }
        DSChoiceField(
            title = field.label,
            options = options,
            optionTitle = { it.label },
            selection = selected,
            onChoose = { onChange(it?.let { opt -> FieldValue.Text(opt.key) }) },
            allowsNone = true,
            footnote = field.footnote,
        )
    } else {
        val keys = (value as? FieldValue.Choices)?.value.orEmpty().toSet()
        val selected = options.filter { it.key in keys }.toSet()
        DSMultiChoiceField(
            title = field.label,
            options = options,
            optionTitle = { it.label },
            selection = selected,
            onSelectionChange = { set ->
                val chosen = set.map { it.key }
                onChange(if (chosen.isEmpty()) null else FieldValue.Choices(chosen))
            },
            footnote = field.footnote,
        )
    }
}

@Composable
fun MoveAssetSheet(asset: Asset, snap: BinderSnapshot, onDismiss: () -> Unit) {
    val binder = LocalOpenBinder.current
    val saves = rememberFormSaves<Unit>(asset.id)
    val destinations = remember(snap, asset) { SectionPlaces.moveDestinations(snap, asset) }
    val offersNewMember = remember(snap, asset) { SectionPlaces.offersNewMember(snap, asset) }
    val offersStandalone = remember(snap, asset) { SectionPlaces.offersStandalone(snap, asset) }
    var selectedTarget by rememberDraft<MoveTarget?>(asset.id) { null }
    var newMemberName by rememberDraft(asset.id) { "" }
    var renameDoc by rememberDraft(asset.id) { true }
    var errorMessage by rememberDraft<String?>(asset.id) { null }
    saves.Outcome { it.handled({ onDismiss() }) { err -> errorMessage = err } }
    val canConfirm = selectedTarget != null && (selectedTarget !is MoveTarget.NewMember || newMemberName.isNotBlank())

    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = Word.app("Mută aici").written(),
                enabled = canConfirm && !saves.isSaving,
                onClick = {
                    executeMove(
                        snap = snap,
                        asset = asset,
                        chosen = selectedTarget,
                        newMemberName = newMemberName,
                        renameDoc = renameDoc,
                        destinations = destinations,
                    ) { target, renamed ->
                        saves.run(
                            binder,
                            save = { binder.assets.move(asset, target, renamed) },
                            toast = { receipt -> undoToast(Word.app("Acte mutate").written(), receipt) },
                            keep = {},
                        )
                    }
                },
            )
        },
        saving = saves.isSaving,
    ) { clearOfBar ->
        MoveAssetBody(
            clearOfBar = clearOfBar,
            destinations = destinations,
            offersNewMember = offersNewMember,
            offersStandalone = offersStandalone,
            selectedTarget = selectedTarget,
            newMemberName = newMemberName,
            renameDoc = renameDoc,
            errorMessage = errorMessage,
            onSelect = { selectedTarget = it },
            onNewMemberNameChange = { newMemberName = it },
            onRenameToggle = { renameDoc = it },
        )
    }
}

@Suppress("LongParameterList")
private fun executeMove(
    snap: BinderSnapshot,
    asset: Asset,
    chosen: MoveTarget?,
    newMemberName: String,
    renameDoc: Boolean,
    destinations: List<Asset>,
    onRun: (MoveTarget, String?) -> Unit,
) {
    chosen ?: return
    val finalTarget = if (chosen is MoveTarget.NewMember) MoveTarget.NewMember(newMemberName.trim()) else chosen
    val targetName = when (finalTarget) {
        is MoveTarget.ToSection -> destinations.firstOrNull { it.id == finalTarget.id }?.name
        is MoveTarget.NewMember -> finalTarget.name
        MoveTarget.Standalone -> null
    }
    val renamed = if (renameDoc && targetName != null) SectionPlaces.renamedForHolder(snap, asset, targetName) else null
    onRun(finalTarget, renamed)
}

@Suppress("LongParameterList")
@Composable
private fun MoveAssetBody(
    clearOfBar: PaddingValues,
    destinations: List<Asset>,
    offersNewMember: Boolean,
    offersStandalone: Boolean,
    selectedTarget: MoveTarget?,
    newMemberName: String,
    renameDoc: Boolean,
    errorMessage: String?,
    onSelect: (MoveTarget) -> Unit,
    onNewMemberNameChange: (String) -> Unit,
    onRenameToggle: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(clearOfBar).dsReadableWidth().padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSSheetTopBar(title = Word.app("Mută la…").written(), trailing = { DSCancelButton() })
        if (destinations.isEmpty() && !offersNewMember && !offersStandalone) {
            DSErrorState(
                title = Word.app("Nu ai unde să-l muți").written(),
                message = Word.app("Mai adaugă una de același fel în Dosar, apoi îl poți muta acolo.").written(),
            )
            return
        }
        DSCard(padding = DSSpace.xs) {
            destinations.forEachIndexed { idx, dest ->
                if (idx > 0) DSRowSeparator()
                val target = MoveTarget.ToSection(dest.id)
                DSCheckRow(dest.name, selectedTarget == target, { onSelect(target) }, isRadio = true)
            }
            if (offersNewMember) {
                if (destinations.isNotEmpty()) DSRowSeparator()
                DSCheckRow(
                    Word.app("O persoană nouă").written(),
                    selectedTarget is MoveTarget.NewMember,
                    { onSelect(MoveTarget.NewMember("")) },
                    isRadio = true,
                )
            }
            if (offersStandalone) {
                if (destinations.isNotEmpty() || offersNewMember) DSRowSeparator()
                DSCheckRow(
                    Word.app("Unde e păstrat").written(),
                    selectedTarget == MoveTarget.Standalone,
                    { onSelect(MoveTarget.Standalone) },
                    isRadio = true,
                )
            }
        }
        if (selectedTarget is MoveTarget.NewMember) {
            DSCard {
                DSTextField(
                    title = Word.app("Nume și prenume").written(),
                    value = newMemberName,
                    onValueChange = onNewMemberNameChange,
                    placeholder = Word.app("Numele persoanei").written(),
                )
            }
        }
        if (selectedTarget is MoveTarget.ToSection || selectedTarget is MoveTarget.NewMember) {
            DSToggleField(title = Word.app("Schimbă și numele").written(), isOn = renameDoc, onToggle = onRenameToggle)
        }
        errorMessage?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.status.overdue) }
    }
}

@Suppress("MaxLineLength")
@Composable
fun KeyFactEditorSheet(asset: Asset, editingFactId: UUID?, onDismiss: () -> Unit) {
    val binder = LocalOpenBinder.current
    val saves = rememberFormSaves<Unit>(asset.id, editingFactId)
    // The rows as the sheet opened, and the one being written (a code included), stay in memory with it:
    // the save lays the person's change over the rows stored then, never over ones they didn't see.
    val opened by rememberDraft(asset.id, editingFactId) { asset.keptFacts.items }
    val existing = editingFactId?.let { id -> opened.firstOrNull { it.id == id } }
    val draft by rememberDraft(asset.id, editingFactId) { KeyFactDraft(existing) }
    var errorMessage by rememberDraft<String?>(asset.id, editingFactId) { null }
    saves.Outcome { it.handled({ onDismiss() }) { err -> errorMessage = err } }

    /** Keeps [updated] as the section's rows, over the rows as opened, said as [title] with „Anulează”. */
    fun keep(updated: List<CustomFact>, title: String) {
        saves.run(
            binder,
            save = { binder.assets.setCustomFacts(asset, updated, startedFrom = opened) },
            toast = { receipt -> undoToast(title, receipt) },
            keep = {},
        )
    }

    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează").written(),
                enabled = draft.canSave && !saves.isSaving,
                onClick = {
                    val made = draft.made()
                    val updated = existing?.let { row -> opened.map { if (it.id == row.id) made else it } }
                        ?: (opened + made)
                    keep(updated, Word.app("Date importante").written())
                },
            )
        },
        saving = saves.isSaving,
    ) { clearOfBar ->
        KeyFactEditorBody(
            clearOfBar = clearOfBar,
            label = draft.label,
            value = draft.value,
            isSecret = draft.isSecret,
            isSensitive = draft.isSensitive,
            canDelete = existing != null,
            errorMessage = errorMessage,
            onLabelChange = draft::rename,
            onValueChange = { draft.value = it },
            onSecretToggle = draft::chooseSecret,
            onSensitiveToggle = { draft.isSensitive = it },
            onDelete = { keep(opened.filterNot { it.id == existing?.id }, Word.app("Șterge rândul").written()) },
        )
    }
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun KeyFactEditorBody(
    clearOfBar: PaddingValues,
    label: String,
    value: String,
    isSecret: Boolean,
    isSensitive: Boolean,
    canDelete: Boolean,
    errorMessage: String?,
    onLabelChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onSecretToggle: (Boolean) -> Unit,
    onSensitiveToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(clearOfBar).dsReadableWidth().padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSSheetTopBar(title = Word.app("Date importante").written(), trailing = { DSCancelButton() })
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                DSTextField(
                    title = Word.app("Ce este").written(),
                    value = label,
                    onValueChange = onLabelChange,
                    placeholder = Word.app("Număr contract, cod alarmă, parolă Wi-Fi").written(),
                )
                if (isSecret) {
                    DSSecretField(
                        title = Word.app("Codul").written(),
                        value = value,
                        onValueChange = onValueChange,
                        footnote = Word.app("Îl vezi sau îl copiezi doar după Face ID.").written(),
                        kind = DSSecretKind.CODE,
                    )
                } else {
                    DSTextField(title = Word.app("Valoarea").written(), value = value, onValueChange = onValueChange)
                }
                DSToggleField(
                    title = Word.app("Cod secret").written(),
                    isOn = isSecret,
                    onToggle = onSecretToggle,
                    footnote = CodeKeepingWording.whatASecretRowIs,
                )
                if (!isSecret) {
                    DSToggleField(title = Word.app("Nu arăta în căutare").written(), isOn = isSensitive, onToggle = onSensitiveToggle)
                }
            }
        }
        if (canDelete) {
            DSLinkButton(title = Word.app("Șterge rândul").written(), role = DSButtonRole.DESTRUCTIVE, onClick = onDelete)
        }
        errorMessage?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.status.overdue) }
    }
}

@Composable
fun PocketFullListSheet(
    pocket: PagePocket,
    asset: Asset,
    snap: BinderSnapshot,
    locks: BinderLocks,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.colors.background)
            .verticalScroll(rememberScrollState())
            .dsReadableWidth()
            .padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSSheetTopBar(title = pocket.title(), cancelTitle = Word.app("Închide").written())
        when (pocket) {
            is PagePocket.Category -> PocketChildrenFullCard(pocket, asset, snap, onDismiss)
            is PagePocket.Listed -> when (pocket.pocket) {
                SectionPocket.UPCOMING -> PocketUpcomingFullCard(asset, snap, onDismiss)
                SectionPocket.DOCUMENTS -> PocketDocumentsFullCards(asset, snap, onDismiss)
                SectionPocket.HISTORY -> PocketHistoryFullCard(asset, snap, onDismiss)
                SectionPocket.PEOPLE -> PocketPeopleFullCard(asset, snap, locks, onDismiss)
                else -> PocketChildrenFullCard(pocket, asset, snap, onDismiss)
            }
        }
    }
}

@Composable
private fun PocketUpcomingFullCard(asset: Asset, snap: BinderSnapshot, onDismiss: () -> Unit) {
    val router = LocalShellRouter.current
    val today = LocalToday.current.day
    val items = DosarSnapshotQueries.obligationsOf(snap, asset)
    DSCard(padding = DSSpace.xs) {
        items.forEachIndexed { idx, ob ->
            if (idx > 0) DSRowSeparator()
            ObligationPocketRow(ob, snap, today) {
                onDismiss()
                router.push(AppRoute.Obligation(ob.id))
            }
        }
    }
}

@Composable
private fun PocketDocumentsFullCards(asset: Asset, snap: BinderSnapshot, onDismiss: () -> Unit) {
    val router = LocalShellRouter.current
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val personal = SectionPapers.personal(snap, asset, templates)
    val active = SectionPapers.listed(snap, asset)
    val archived = SectionPapers.archived(snap, asset)
    if (personal.isNotEmpty() || active.isNotEmpty()) {
        DSCard(padding = DSSpace.xs) {
            var drawn = 0
            for (doc in personal) {
                if (drawn > 0) DSRowSeparator()
                SectionRowGate(asset = doc) {
                    PersonalDocumentRow(snap, doc) { onDismiss(); router.push(AppRoute.Asset(doc.id)) }
                }
                drawn += 1
            }
            for (att in active) {
                if (drawn > 0) DSRowSeparator()
                AttachmentRow(att) { onDismiss(); router.push(AppRoute.Document(att.id)) }
                drawn += 1
            }
        }
    }
    if (archived.isNotEmpty()) {
        DSSectionHeader(Word.app("Arhivate").written(), count = archived.size)
        DSCard(padding = DSSpace.xs) {
            archived.forEachIndexed { idx, att ->
                if (idx > 0) DSRowSeparator()
                AttachmentRow(att) { onDismiss(); router.push(AppRoute.Document(att.id)) }
            }
        }
    }
}

@Composable
private fun PocketHistoryFullCard(asset: Asset, snap: BinderSnapshot, onDismiss: () -> Unit) {
    val router = LocalShellRouter.current
    val entries = DosarSnapshotQueries.historyOf(snap, asset)
    DSCard(padding = DSSpace.xs) {
        entries.forEachIndexed { idx, entry ->
            if (idx > 0) DSRowSeparator()
            HistoryPocketRow(snap, entry) { onDismiss(); router.push(AppRoute.HistoryEntry(entry.id)) }
        }
    }
}

@Composable
private fun PocketPeopleFullCard(asset: Asset, snap: BinderSnapshot, locks: BinderLocks, onDismiss: () -> Unit) {
    val router = LocalShellRouter.current
    val providers = DosarSnapshotQueries.providersForSection(snap, asset)
    DSCard(padding = DSSpace.xs) {
        providers.forEachIndexed { idx, p ->
            if (idx > 0) DSRowSeparator()
            ProviderPocketRow(snap, p, locks) { onDismiss(); router.push(AppRoute.Provider(p.id)) }
        }
    }
}

@Composable
private fun PocketChildrenFullCard(pocket: PagePocket, asset: Asset, snap: BinderSnapshot, onDismiss: () -> Unit) {
    val router = LocalShellRouter.current
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val children = ChildrenPocket.contents(snap, asset, pocket, templates).children
    val fields = children.firstOrNull()?.let { DosarSnapshotQueries.categoryFields(snap, it) }.orEmpty()
    DSCard(padding = DSSpace.xs) {
        children.forEachIndexed { idx, child ->
            if (idx > 0) DSRowSeparator()
            SectionRowGate(asset = child) {
                ChildAssetRow(child, fields) { onDismiss(); router.push(AppRoute.Asset(child.id)) }
            }
        }
    }
}

/**
 * A section's photo set from what [photo] gives (the photo the person picked, read as the step
 * starts), or taken away with none: saved at once, away from the main thread, through the sheet's
 * saves in the order the person chose ([SaveKind.IN_ORDER]). The edit's „Salvează” has its own save,
 * which lays only what the person changed in the form over what is stored then, so whichever ends
 * first, the other keeps it.
 */
private fun setPhoto(
    saves: ScreenSaves,
    binder: OpenBinder,
    asset: Asset,
    photo: () -> StoredFile?,
    onError: (String) -> Unit,
) {
    saves.run(SaveKind.IN_ORDER, binder, save = { binder.assets.setPhoto(asset, photo()) }) { result ->
        result.onFailure { onError(SaveFailureWording.message(it, formKept = true)) }
    }
}
