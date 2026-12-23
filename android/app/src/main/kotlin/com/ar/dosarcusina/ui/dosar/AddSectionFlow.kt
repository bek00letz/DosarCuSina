package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.add.AddSectionDetailsBody
import com.ar.dosarcusina.ui.add.AddSectionDraft
import com.ar.dosarcusina.ui.add.CategoryPickerBody
import com.ar.dosarcusina.ui.add.CustomCategoryForm
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSReadingPrompt
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.upcoming.ReminderPermissionExplanation
import com.ar.dosarcusina.ui.upcoming.rememberReminderPermissionGate
import java.util.UUID

/**
 * Guided section-creation flow: shortlist / full category picker, optional parent picker,
 * template fields with validation, planned deadlines, and inline custom category creation.
 * Preserves the exact signature imported by `ShellSheetHost`.
 */
@Composable
fun AddSectionFlow(request: AddSectionRequest, onAdded: (assetId: UUID, isTopLevel: Boolean) -> Unit) {
    val (snap, _) = rememberBinderView()
    val today = LocalToday.current.day
    val templates = remember(snap) { AddSectionDraft.sortedTemplates(snap) }
    val templatesByKey = remember(templates) { templates.associateBy { it.key } }
    val fixedParent = remember(request.parentId, snap) {
        request.parentId?.let { id -> snap.all(Tables.assets).firstOrNull { it.id == id } }
    }
    var draft by rememberDraft(request.templateKey, request.parentId) {
        val initialTpl = request.templateKey?.let(templatesByKey::get)
        initialTpl?.let { AddSectionDraft().selectingTemplate(it, snap, request.parentId, today) } ?: AddSectionDraft()
    }
    AddSectionFlowBody(
        request = request,
        snap = snap,
        templates = templates,
        templatesByKey = templatesByKey,
        fixedParent = fixedParent,
        draft = draft,
        onDraftChange = { draft = it },
        onAdded = onAdded,
    )
}

@Suppress("LongParameterList")
@Composable
private fun AddSectionFlowBody(
    request: AddSectionRequest,
    snap: BinderSnapshot,
    templates: List<CategoryTemplate>,
    templatesByKey: Map<String, CategoryTemplate>,
    fixedParent: Asset?,
    draft: AddSectionDraft,
    onDraftChange: (AddSectionDraft) -> Unit,
    onAdded: (assetId: UUID, isTopLevel: Boolean) -> Unit,
) {
    val binder = LocalOpenBinder.current
    val sheet = LocalScreenSheet.current
    val today = LocalToday.current.day
    val offers = remember(templates) { AddSectionDraft.offers(templates) }
    // Its own category being made comes back open with the flow, as the flow's draft does.
    var creatingCustom by rememberDraft(request.templateKey, request.parentId) { false }
    var revealAttempt by remember { mutableIntStateOf(0) }
    val saves = rememberFormSaves<Added>(request.templateKey, request.parentId)
    // What the form says after a save (a question, why it failed) comes back with it too.
    var saveError by rememberDraft<String?>(request.templateKey, request.parentId) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(request.templateKey, request.parentId) { null }
    var readingQuestion by rememberDraft<LowerReadingQuestion?>(request.templateKey, request.parentId) { null }
    val isSaving = saves.isSaving
    val selectedTemplate = draft.templateKey?.let(templatesByKey::get)

    val permissionGate = rememberReminderPermissionGate()

    saves.Outcome { outcome ->
        when (outcome) {
            is FormOutcome.Saved -> {
                onAdded(outcome.value.id, outcome.value.isTopLevel)
                sheet?.close()
            }
            is FormOutcome.Refused -> when (val err = outcome.reason) {
                is ExampleSectionQuestion -> exampleQuestion = err
                is LowerReadingAsked -> readingQuestion = err.question
                else -> saveError = SaveFailureWording.message(err, formKept = true)
            }
        }
    }

    // Makes the section as the form shows it now: once, away from the main thread.
    fun create(tpl: CategoryTemplate, resolvedPlanned: List<PlannedObligation>, computedName: String?) {
        if (saves.isSaving) return
        saveError = null
        val shown = draft
        saves.run(
            binder,
            save = { persistNewSection(binder, snap, tpl, shown, fixedParent, resolvedPlanned, computedName) },
            keep = { created -> Added(created.id, isTopLevel = created.parent == null) },
        )
    }

    fun submitCreate() {
        val tpl = selectedTemplate ?: return
        val computedName = binder.assets.documentName(draft.values)
        val resolvedPlanned = draft.resolvedObligations(binder.assets.plannedObligations(tpl, draft.values))
        val needsHolder = fixedParent == null && draft.creatingNewHolder && tpl.behavior.mayBelongTo == Role.HOLDER
        if (!draft.canSave(tpl, resolvedPlanned, computedName, needsHolder)) {
            revealAttempt += 1
            return
        }
        if (isSaving) return
        // A section with deadlines reminds: the first one explains the notification question first.
        permissionGate.beforeSaving(reminds = resolvedPlanned.isNotEmpty()) {
            create(tpl, resolvedPlanned, computedName)
        }
    }

    ReminderPermissionExplanation(permissionGate)
    DSDiscardGuard(hasChanges = selectedTemplate != null && draft.hasUnsavedWork() && !isSaving)
    DSSheet(visible = creatingCustom, onDismissRequest = { creatingCustom = false }) {
        CustomCategoryForm(
            editingKey = null,
            onSaved = { newKey ->
                creatingCustom = false
                val freshSnap = binder.snapshot.value
                freshSnap.all(Tables.templates).firstOrNull { it.key == newKey }?.let { made ->
                    onDraftChange(draft.selectingTemplate(made, freshSnap, request.parentId, today))
                }
            },
        )
    }
    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submitCreate() })
    DSReadingPrompt(question = readingQuestion, onDismiss = { readingQuestion = null }, onAnswer = { submitCreate() })
    AddSectionScaffold(
        selectedTemplate, request.templateKey != null, offers, templatesByKey, draft, snap,
        fixedParent, binder, revealAttempt, isSaving, saveError, onDraftChange,
        onBackToCategories = { onDraftChange(AddSectionDraft(showAllCategories = draft.showAllCategories)) },
        onCreateCustom = { creatingCustom = true },
        onSave = ::submitCreate,
        onClose = { sheet?.close() },
    )
}

/** A section the flow made: where it lands. */
private data class Added(val id: UUID, val isTopLevel: Boolean)

@Suppress("LongParameterList")
@Composable
private fun AddSectionScaffold(
    selectedTemplate: CategoryTemplate?,
    lockedToCategory: Boolean,
    offers: com.ar.dosarcusina.catalog.SectionOffers,
    templatesByKey: Map<String, CategoryTemplate>,
    draft: AddSectionDraft,
    snap: BinderSnapshot,
    fixedParent: Asset?,
    binder: OpenBinder,
    revealAttempt: Int,
    isSaving: Boolean,
    saveError: String?,
    onDraftChange: (AddSectionDraft) -> Unit,
    onBackToCategories: () -> Unit,
    onCreateCustom: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    val today = LocalToday.current.day
    Scaffold(
        topBar = {
            AddSectionTopBar(selectedTemplate, lockedToCategory, onBackToCategories)
        },
    ) { padding ->
        if (selectedTemplate == null) {
            AddSectionCategoryStep(
                offers, templatesByKey, draft, snap, fixedParent, today,
                Modifier.padding(padding), onDraftChange, onCreateCustom, onClose,
            )
        } else {
            val parents = remember(selectedTemplate.key, snap) {
                AddSectionDraft.possibleParents(snap, selectedTemplate)
            }
            val planned = remember(
                selectedTemplate.key,
                draft.values,
                draft.obligationOverrides,
                draft.obligationFirstDates,
            ) {
                draft.resolvedObligations(binder.assets.plannedObligations(selectedTemplate, draft.values))
            }
            AddSectionDetailsBody(
                template = selectedTemplate,
                draft = draft,
                possibleParents = parents,
                fixedParent = fixedParent,
                planned = planned,
                computedDocumentName = binder.assets.documentName(draft.values),
                revealAttempt = revealAttempt,
                isSaving = isSaving,
                saveError = saveError,
                modifier = Modifier.padding(padding),
                onDraftChange = onDraftChange,
                onSave = onSave,
            )
        }
    }
}

@Composable
private fun AddSectionTopBar(
    selectedTemplate: CategoryTemplate?,
    lockedToCategory: Boolean,
    onBackToCategories: () -> Unit,
) {
    if (selectedTemplate == null) {
        DSSheetTopBar(title = Word.app("Ce adaugi?").written())
    } else if (!lockedToCategory) {
        DSTopBar(title = selectedTemplate.name, onBack = onBackToCategories)
    } else {
        DSSheetTopBar(title = selectedTemplate.name)
    }
}

@Suppress("LongParameterList")
@Composable
private fun AddSectionCategoryStep(
    offers: com.ar.dosarcusina.catalog.SectionOffers,
    templatesByKey: Map<String, CategoryTemplate>,
    draft: AddSectionDraft,
    snap: BinderSnapshot,
    fixedParent: Asset?,
    today: com.ar.dosarcusina.core.values.CalendarDay,
    modifier: Modifier,
    onDraftChange: (AddSectionDraft) -> Unit,
    onCreateCustom: () -> Unit,
    onClose: () -> Unit,
) {
    if (templatesByKey.isEmpty()) {
        DSErrorState(
            title = Word.app("Nu mai e aici").written(),
            message = Word.app("Poate a fost ștearsă. Închide și alege alta.").written(),
            onRetry = onClose,
            modifier = modifier.fillMaxSize(),
        )
    } else {
        CategoryPickerBody(
            offers = offers,
            templatesByKey = templatesByKey,
            showAll = draft.showAllCategories,
            modifier = modifier,
            onToggleShowAll = { onDraftChange(draft.copy(showAllCategories = true)) },
            onSelectCategory = { tpl ->
                onDraftChange(draft.selectingTemplate(tpl, snap, fixedParent?.id, today))
            },
            onCreateCustomCategory = onCreateCustom,
        )
    }
}

private fun persistNewSection(
    binder: OpenBinder,
    snap: BinderSnapshot,
    template: CategoryTemplate,
    draft: AddSectionDraft,
    fixedParent: Asset?,
    planned: List<PlannedObligation>,
    computedDocumentName: String?,
): Asset {
    val parentAsset = fixedParent ?: draft.selectedParentId?.let { id ->
        snap.all(Tables.assets).firstOrNull { it.id == id }
    }
    val newParent = if (fixedParent == null) AddSectionDraft.buildNewParent(draft, template, snap) else null
    return binder.assets.create(
        name = draft.effectiveName(template, computedDocumentName),
        template = template,
        values = draft.values,
        notes = draft.notes.trim().ifEmpty { null },
        obligations = planned,
        parent = parentAsset,
        newParent = newParent,
    )
}
