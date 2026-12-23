@file:Suppress("MatchingDeclarationName") // HolderDocumentFiling and AddPersonalDocumentFlow live together.

package com.ar.dosarcusina.ui.dosar

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.sections.DocumentFiling
import com.ar.dosarcusina.ui.add.DocumentFieldsAndAttachmentSection
import com.ar.dosarcusina.ui.add.DocumentHolderSection
import com.ar.dosarcusina.ui.add.DocumentTypeSection
import com.ar.dosarcusina.ui.add.DraftPaper
import com.ar.dosarcusina.ui.add.PersonalDocumentDraft
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.add.ReplaceableDocument
import com.ar.dosarcusina.ui.add.rememberDraftPaper
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.OtherAppLauncher
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalLockGate
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.LockGate
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.upcoming.ReminderPermissionExplanation
import com.ar.dosarcusina.ui.upcoming.rememberReminderPermissionGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/** Who handles filing a personal document when no holder was preselected. */
enum class HolderDocumentFiling {
    HOLDERS_OWN,
    CAPTURE_DECIDES,
}

/**
 * Adds a personal document under a holder or standalone. Preserves exact enum + signature imported
 * by `ShellSheetHost`.
 */
@Composable
fun AddPersonalDocumentFlow(
    holderId: UUID?,
    filing: HolderDocumentFiling = HolderDocumentFiling.HOLDERS_OWN,
    onFiled: (documentId: UUID) -> Unit,
) {
    val sheet = LocalScreenSheet.current
    val (snap, _) = rememberBinderView()
    val template = remember(snap) { PersonalDocumentDraft.documentTemplate(snap) }
    if (template == null) {
        Scaffold(topBar = { DSSheetTopBar(title = Word.app("Un document nou").written()) }) { padding ->
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("Categoria Acte lipsește. Închide aplicația și deschide-o din nou.").written(),
                onRetry = { sheet?.close() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }
    var hasChanges by remember { mutableStateOf(false) }
    DSDiscardGuard(hasChanges = hasChanges)
    Scaffold(topBar = { DSSheetTopBar(title = Word.app("Un document nou").written()) }) { padding ->
        AddPersonalDocumentContent(
            holderId = holderId,
            filing = filing,
            template = template,
            modifier = Modifier.fillMaxSize().padding(padding),
            onHasChanges = { hasChanges = it },
            onFiled = { docId ->
                onFiled(docId)
                sheet?.close()
            },
        )
    }
}

/**
 * Closing the replaced document's renewal closes a deadline of its section: a locked one asks first,
 * as closing any locked category's deadline does. False when the person didn't confirm.
 */
private suspend fun mayCloseReplacedRenewal(
    replaceable: ReplaceableDocument?,
    draft: PersonalDocumentDraft,
    lockGate: LockGate,
    unlockSession: UnlockSession,
): Boolean {
    val closesLocked = replaceable != null && draft.closeExistingRenewal &&
        lockGate.isClosed(RouteLock.Section(replaceable.document.id))
    return !closesLocked || unlockSession.confirmClosing(
        Word.app("Confirmă că ești tu ca să bifezi termenul protejat.").written(),
    ) == UnlockResult.SUCCESS
}

/** The file picker for the document's paper: the file picked becomes its paper, one that can't be read says why. */
@Composable
private fun rememberPaperPicker(paper: DraftPaper, onFailure: (String) -> Unit): OtherAppLauncher<Array<String>> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return rememberOtherAppLauncher(OtherAppTask.FILES, ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberOtherAppLauncher
        scope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { PickedFileStorage.prepare(context, uri) } }
            res.onSuccess(paper::put).onFailure { err -> onFailure(SaveFailureWording.message(err, formKept = true)) }
        }
    }
}

/** Whether the form may leave the holder unchosen: capture decides it, or there are people to choose later. */
private fun allowsNoHolder(filing: HolderDocumentFiling, holders: List<Asset>): Boolean =
    filing == HolderDocumentFiling.CAPTURE_DECIDES || holders.isNotEmpty()

/** What the form says of a save that was refused: the example's question, else why it didn't work. */
private fun refused(reason: Throwable): Pair<ExampleSectionQuestion?, String?> =
    if (reason is ExampleSectionQuestion) reason to null
    else null to SaveFailureWording.message(reason, formKept = true)

/** Reusable body shared with [com.ar.dosarcusina.ui.add.ManualAddFlow]. */
@Composable
internal fun AddPersonalDocumentContent(
    holderId: UUID?,
    filing: HolderDocumentFiling,
    template: CategoryTemplate,
    modifier: Modifier = Modifier,
    onHasChanges: (Boolean) -> Unit = {},
    onFiled: (documentId: UUID) -> Unit,
) {
    val binder = LocalOpenBinder.current
    val lockGate = LocalLockGate.current
    val unlockSession = LocalUnlockSession.current
    val (snap, _) = rememberBinderView()
    val scope = rememberCoroutineScope()
    val holders = remember(snap) { PersonalDocumentDraft.holders(snap) }
    val fixedHolder = remember(holderId, holders) { holderId?.let { id -> holders.firstOrNull { it.id == id } } }
    var draft by rememberDraft(holderId) { PersonalDocumentDraft.initial(holderId, snap) }
    val saves = rememberFormSaves<UUID>(holderId)
    val paper = rememberDraftPaper(holderId)
    var revealAttempt by remember { mutableIntStateOf(0) }
    // Face ID asked before the save, for a locked renewal: the button waits for its answer.
    var confirming by remember { mutableStateOf(false) }
    // What the form says after a save (a question, why it failed) comes back with it too.
    var saveError by rememberDraft<String?>(holderId) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(holderId) { null }

    val selectedHolder = fixedHolder ?: draft.holderId?.let { id -> holders.firstOrNull { it.id == id } }
    val replaceable = remember(selectedHolder?.pk, draft.selectedTypeKey, snap) {
        PersonalDocumentDraft.replaceableFor(snap, selectedHolder, draft.selectedTypeKey)
    }
    val picker = rememberPaperPicker(paper) { saveError = it }

    LaunchedEffect(draft, paper.picked) { onHasChanges(draft.hasUnsavedWork(holderId, paper.picked != null)) }

    val permissionGate = rememberReminderPermissionGate()

    saves.Outcome { outcome ->
        when (outcome) {
            is FormOutcome.Saved -> onFiled(outcome.value)
            is FormOutcome.Refused -> refused(outcome.reason).let { (question, failure) ->
                exampleQuestion = question
                saveError = failure
            }
        }
    }

    // Files the document as the form shows it now, with its paper: once, away from the main thread.
    fun file() {
        if (saves.isSaving || confirming) return
        saveError = null
        val shown = draft
        val holder = selectedHolder
        val replacing = replaceable
        confirming = true
        scope.launch {
            val confirmed = mayCloseReplacedRenewal(replacing, shown, lockGate, unlockSession)
            confirming = false
            if (!confirmed || saves.isSaving) return@launch
            val held = paper.hold()
            saves.run(
                binder,
                save = { persistPersonalDocument(binder, snap, template, shown, held.paper, holder, replacing) },
                keep = { it },
                ended = held::ended,
            )
        }
    }

    fun submit() {
        if (!draft.canSave(template)) {
            revealAttempt += 1
            return
        }
        // A document whose expiry reminds (its reminder line shows) explains the notification question first.
        val reminds = PersonalDocumentDraft.expirySummary(draft.values, template, DosarCalendar.today()) != null
        permissionGate.beforeSaving(reminds) { file() }
    }

    ReminderPermissionExplanation(permissionGate)
    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submit() })
    PersonalDocumentScaffold(
        modifier = modifier,
        template = template,
        holders = holders,
        fixedHolder = fixedHolder,
        allowsNoHolder = allowsNoHolder(filing, holders),
        draft = draft,
        replaceable = replaceable,
        revealAttempt = revealAttempt,
        isSaving = saves.isSaving || confirming,
        saveError = saveError,
        onDraftChange = { draft = it },
        onPickFile = { picker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
        picked = paper.picked,
        onRemoveFile = { paper.put(null) },
        onSave = ::submit,
    )
}

@Suppress("LongParameterList")
@Composable
private fun PersonalDocumentScaffold(
    modifier: Modifier,
    template: CategoryTemplate,
    holders: List<Asset>,
    fixedHolder: Asset?,
    allowsNoHolder: Boolean,
    draft: PersonalDocumentDraft,
    replaceable: ReplaceableDocument?,
    revealAttempt: Int,
    isSaving: Boolean,
    saveError: String?,
    picked: PickedDocument?,
    onDraftChange: (PersonalDocumentDraft) -> Unit,
    onPickFile: () -> Unit,
    onRemoveFile: () -> Unit,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează").written(),
                onClick = onSave,
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        DSRevealsValidation(reveal = DSValidationReveal(revealAttempt)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
                    .dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                saveError?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
                DocumentTypeSection(draft = draft, template = template, onDraftChange = onDraftChange)
                DocumentHolderSection(
                    holders = holders,
                    fixedHolder = fixedHolder,
                    allowsNoHolder = allowsNoHolder,
                    draft = draft,
                    onDraftChange = onDraftChange,
                )
                if (draft.hasTypeSelected()) {
                    DocumentFieldsAndAttachmentSection(
                        template = template,
                        draft = draft,
                        replaceable = replaceable,
                        picked = picked,
                        onDraftChange = onDraftChange,
                        onPickFile = onPickFile,
                        onRemoveFile = onRemoveFile,
                    )
                }
            }
        }
    }
}

private fun persistPersonalDocument(
    binder: OpenBinder,
    snap: BinderSnapshot,
    template: CategoryTemplate,
    draft: PersonalDocumentDraft,
    picked: PickedDocument?,
    selectedHolder: Asset?,
    replaceable: ReplaceableDocument?,
): UUID {
    val planned = PersonalDocumentDraft.selectedPlannedObligations(
        binder.assets.plannedObligations(template, draft.values),
    )
    val docName = binder.assets.documentName(draft.values) ?: Word.app("Document").written()
    val newParent = if (selectedHolder == null) PersonalDocumentDraft.buildNewParent(draft, snap) else null
    val document = DocumentFiling.NewDocument(
        name = docName,
        template = template,
        values = draft.values,
        notes = draft.notes.trim().ifEmpty { null },
        obligations = planned,
        parent = selectedHolder,
        newParent = newParent,
    )
    // The renewal's cycle as the form showed it: one closed meanwhile is never closed again.
    val closing = replaceable?.takeIf { draft.closeExistingRenewal }?.renewalObligation?.let { shown ->
        DocumentFiling.Closing(shown, shown.dueDay(DosarCalendar.zone()))
    }
    // The document, its picture and the old one's renewal: one save, all or nothing.
    return DocumentFiling(binder.unit, binder.assets, binder.obligations).file(document, picked?.asPaper(), closing).id
}
