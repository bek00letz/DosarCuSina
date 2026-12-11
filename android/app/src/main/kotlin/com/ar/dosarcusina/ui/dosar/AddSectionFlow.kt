package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.values.DosarCalendar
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
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.upcoming.ReminderPermissionExplanation
import com.ar.dosarcusina.ui.upcoming.rememberReminderPermissionGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Guided section-creation flow: shortlist / full category picker, optional parent picker,
 * template fields with validation, planned deadlines, and inline custom category creation.
 * Preserves the exact signature imported by `ShellSheetHost`.
 */
@Composable
fun AddSectionFlow(request: AddSectionRequest, onAdded: (assetId: UUID, isTopLevel: Boolean) -> Unit) {
    val (snap, _) = rememberBinderView()
    val today = DosarCalendar.today()
    val templates = remember(snap) { AddSectionDraft.sortedTemplates(snap) }
    val templatesByKey = remember(templates) { templates.associateBy { it.key } }
    val fixedParent = remember(request.parentId, snap) {
        request.parentId?.let { id -> snap.all(Tables.assets).firstOrNull { it.id == id } }
    }
    var draft by remember(request.templateKey, request.parentId) {
        val initialTpl = request.templateKey?.let(templatesByKey::get)
        mutableStateOf(
            initialTpl?.let { AddSectionDraft().selectingTemplate(it, snap, request.parentId, today) }
                ?: AddSectionDraft(),
        )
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
    val scope = rememberCoroutineScope()
    val today = DosarCalendar.today()
    val offers = remember(templates) { AddSectionDraft.offers(templates) }
    var creatingCustom by remember { mutableStateOf(false) }
    var revealAttempt by remember { mutableIntStateOf(0) }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    var readingQuestion by remember { mutableStateOf<LowerReadingQuestion?>(null) }
    val selectedTemplate = draft.templateKey?.let(templatesByKey::get)

    val permissionGate = rememberReminderPermissionGate()

    fun create(tpl: CategoryTemplate, resolvedPlanned: List<PlannedObligation>, computedName: String?) {
        if (isSaving) return
        isSaving = true
        saveError = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    persistNewSection(binder, snap, tpl, draft, fixedParent, resolvedPlanned, computedName)
                }
            }
            isSaving = false
            result.onSuccess { created ->
                onAdded(created.id, created.parent == null)
                sheet?.close()
            }.onFailure { err ->
                when (err) {
                    is ExampleSectionQuestion -> exampleQuestion = err
                    is LowerReadingAsked -> readingQuestion = err.question
                    else -> saveError = SaveFailureWording.message(err, formKept = true)
                }
            }
        }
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
    val today = DosarCalendar.today()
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
