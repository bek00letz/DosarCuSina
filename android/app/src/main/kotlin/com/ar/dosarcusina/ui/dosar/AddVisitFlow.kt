package com.ar.dosarcusina.ui.dosar

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.history.VisitShape
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.add.VisitDetailsAndProviderSection
import com.ar.dosarcusina.ui.add.VisitFormData
import com.ar.dosarcusina.ui.add.VisitFormWording
import com.ar.dosarcusina.ui.add.VisitPaperSection
import com.ar.dosarcusina.ui.add.VisitProviderChoice
import com.ar.dosarcusina.ui.add.VisitWorkSection
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadingPrompt
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.showUndo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/**
 * Logs a service/doctor/vet/job/repair visit for [assetId], shaped by [VisitForm].
 * Preserves the exact signature imported by `ShellStacks` and `ShellSheetHost`.
 */
@Composable
fun AddVisitFlow(assetId: UUID) {
    val (snap, _) = rememberBinderView()
    val sheet = LocalScreenSheet.current
    val asset = snap.all(Tables.assets).firstOrNull { it.id == assetId }
    val template = asset?.let { a -> snap.all(Tables.templates).firstOrNull { it.key == a.templateKey } }
    val form = template?.let(VisitForm::of)
    if (asset == null || form == null) {
        Scaffold(topBar = { DSSheetTopBar(title = Word.app("Vizită").written()) }) { padding ->
            DSErrorState(
                title = Word.app("Aici nu se notează vizite").written(),
                message = Word.app("Secțiunea aleasă nu mai există. Alege alta.").written(),
                onRetry = { sheet?.close() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }

    var hasChanges by remember { mutableStateOf(false) }
    DSDiscardGuard(hasChanges = hasChanges)
    Scaffold(topBar = { DSSheetTopBar(title = VisitFormWording.screenTitle(form.kind)) }) { padding ->
        AddVisitContent(
            asset = asset,
            form = form,
            modifier = Modifier.fillMaxSize().padding(padding),
            onHasChanges = { hasChanges = it },
            onSaved = { sheet?.close() },
        )
    }
}

/** Reusable visit body shared with [com.ar.dosarcusina.ui.add.ManualAddFlow]. */
@Composable
internal fun AddVisitContent(
    asset: Asset,
    form: VisitForm,
    modifier: Modifier = Modifier,
    onHasChanges: (Boolean) -> Unit = {},
    onSaved: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val (snap, _) = rememberBinderView()
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initialDate = remember { DosarCalendar.today().noon(DosarCalendar.zone()) }
    var draft by remember(asset.id) { mutableStateOf(VisitDraft(date = initialDate)) }
    var picked by remember(asset.id) { mutableStateOf<PickedDocument?>(null) }
    var providerChoice by remember(asset.id) { mutableStateOf<VisitProviderChoice>(VisitProviderChoice.None) }
    var newProviderName by remember(asset.id) { mutableStateOf("") }
    var newProviderTaxId by remember(asset.id) { mutableStateOf("") }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    var readingQuestion by remember { mutableStateOf<LowerReadingQuestion?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { PickedFileStorage.prepare(context, uri) } }
                .onSuccess { doc ->
                    picked?.deleteTemp()
                    picked = doc
                    draft = draft.copy(hasPaper = true)
                }
                .onFailure { saveError = SaveFailureWording.message(it, formKept = true) }
        }
    }

    LaunchedEffect(draft, picked, providerChoice, newProviderName) {
        val namedOk = providerChoice !is VisitProviderChoice.NewNamed || newProviderName.isNotBlank()
        val providerSet = providerChoice !is VisitProviderChoice.None && namedOk
        draft = draft.copy(hasProvider = providerSet)
        onHasChanges(hasVisitChanges(draft, picked))
    }

    fun submit(lowerReading: LowerReadingAnswer? = null) {
        if (!draft.satisfies(form) || isSaving) {
            if (!draft.satisfies(form)) validationMessage = VisitFormWording.requirementHint(form)
            return
        }
        validationMessage = null
        saveError = null
        isSaving = true
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    persistVisit(
                        binder, asset, form, draft, picked,
                        providerChoice, newProviderName, newProviderTaxId, lowerReading,
                    )
                }
            }
            isSaving = false
            res.onSuccess { receipt ->
                toasts?.showUndo(title = VisitFormWording.savedToast(form.kind), receipt = receipt)
                onSaved()
            }.onFailure { err ->
                when (err) {
                    is ExampleSectionQuestion -> exampleQuestion = err
                    is LowerReadingAsked -> readingQuestion = err.question
                    else -> saveError = SaveFailureWording.message(err, formKept = true)
                }
            }
        }
    }

    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submit() })
    DSReadingPrompt(question = readingQuestion, onDismiss = { readingQuestion = null }, onAnswer = { submit(it) })
    VisitBodyScaffold(
        modifier, form, asset, draft, picked,
        remember(asset.pk, snap) { VisitFormData.snapshots(snap, asset) },
        remember(snap) { VisitFormData.providersFor(snap) },
        remember(asset.pk, draft.date, snap) { VisitFormData.estimateCounterOn(snap, asset, draft.date) },
        providerChoice, newProviderName, newProviderTaxId,
        validationMessage ?: saveError, isSaving,
        onPickDocument = { picker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
        onRemoveDocument = {
            picked?.deleteTemp()
            picked = null
            draft = draft.copy(hasPaper = false)
        },
        onDraftChange = { draft = it },
        onProviderChoiceChange = { providerChoice = it },
        onNewProviderNameChange = { newProviderName = it },
        onNewProviderTaxIdChange = { newProviderTaxId = it },
        onSave = { submit() },
    )
}

@Suppress("LongParameterList")
@Composable
private fun VisitBodyScaffold(
    modifier: Modifier,
    form: VisitForm,
    asset: Asset,
    draft: VisitDraft,
    picked: PickedDocument?,
    snapshots: List<com.ar.dosarcusina.core.history.HistoryItemSnapshot>,
    providers: List<com.ar.dosarcusina.store.schema.Provider>,
    estimatePair: Pair<Double?, com.ar.dosarcusina.core.values.MeasurementUnit?>,
    providerChoice: VisitProviderChoice,
    newProviderName: String,
    newProviderTaxId: String,
    bannerMessage: String?,
    isSaving: Boolean,
    onPickDocument: () -> Unit,
    onRemoveDocument: () -> Unit,
    onDraftChange: (VisitDraft) -> Unit,
    onProviderChoiceChange: (VisitProviderChoice) -> Unit,
    onNewProviderNameChange: (String) -> Unit,
    onNewProviderTaxIdChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = VisitFormWording.saveButtonTitle(form.kind),
                onClick = onSave,
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            bannerMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
            if (VisitShape.Field.PAPER in form.fields) {
                VisitPaperSection(picked = picked, onPickDocument = onPickDocument, onRemoveDocument = onRemoveDocument)
            }
            if (VisitShape.Field.WORK in form.fields) {
                VisitWorkSection(form = form, draft = draft, snapshots = snapshots, onDraftChange = onDraftChange)
            }
            VisitDetailsAndProviderSection(
                form = form,
                asset = asset,
                draft = draft,
                estimate = estimatePair.first,
                unit = estimatePair.second,
                providers = providers,
                providerChoice = providerChoice,
                newProviderName = newProviderName,
                newProviderTaxId = newProviderTaxId,
                onDraftChange = onDraftChange,
                onProviderChoiceChange = onProviderChoiceChange,
                onNewProviderNameChange = onNewProviderNameChange,
                onNewProviderTaxIdChange = onNewProviderTaxIdChange,
            )
        }
    }
}

private fun hasVisitChanges(draft: VisitDraft, picked: PickedDocument?): Boolean =
    draft.ticked.isNotEmpty() ||
        draft.extras.isNotEmpty() ||
        draft.note.isNotBlank() ||
        draft.total != null ||
        draft.odometer != null ||
        picked != null

@Suppress("LongParameterList")
private fun persistVisit(
    binder: OpenBinder,
    asset: Asset,
    form: VisitForm,
    draft: VisitDraft,
    picked: PickedDocument?,
    providerChoice: VisitProviderChoice,
    newProviderName: String,
    newProviderTaxId: String,
    lowerReading: LowerReadingAnswer?,
): UndoReceipt {
    val who = VisitFormData.resolveProviderWho(
        providerChoice, newProviderName, newProviderTaxId, form.shape.providerTrade,
    )
    val filing = draft.filing(asset, form, who)
    val undoable = binder.history.file(filing, lowerReading = lowerReading)
    picked?.let { doc ->
        try {
            val now = Instant.now()
            binder.unit.perform(now = now) { step ->
                PickedFileStorage.insertInStep(
                    step, doc, now, assetPk = asset.pk, historyEntryPk = undoable.value.pk,
                )
            }
        } finally {
            doc.deleteTemp()
        }
    }
    return undoable.receipt
}
