package com.ar.dosarcusina.ui.dosar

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
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.RomanianText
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
import com.ar.dosarcusina.ui.capture.InlinePaperCaptureHost
import com.ar.dosarcusina.ui.capture.KeepPhotoChoice
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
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
import com.ar.dosarcusina.ui.ds.LocalToday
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
    val scope = rememberCoroutineScope()
    // The form starts on the day it opened, and keeps that day as the person's draft.
    val opened = LocalToday.current
    val initialDate = remember { opened.day.noon(opened.zone) }
    var draft by remember(asset.id) { mutableStateOf(VisitDraft(date = initialDate)) }
    var picked by remember(asset.id) { mutableStateOf<PickedDocument?>(null) }
    var scannedResult by remember(asset.id) { mutableStateOf<CaptureResult?>(null) }
    var keepsPaperPhoto by remember(asset.id) { mutableStateOf(false) }
    var providerChoice by remember(asset.id) { mutableStateOf<VisitProviderChoice>(VisitProviderChoice.None) }
    var newProviderName by remember(asset.id) { mutableStateOf("") }
    var newProviderTaxId by remember(asset.id) { mutableStateOf("") }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    var readingQuestion by remember { mutableStateOf<LowerReadingQuestion?>(null) }
    val providers = remember(snap) { VisitFormData.providersFor(snap) }

    LaunchedEffect(draft, picked, providerChoice, newProviderName) {
        val namedOk = providerChoice !is VisitProviderChoice.NewNamed || newProviderName.isNotBlank()
        draft = draft.copy(hasProvider = providerChoice !is VisitProviderChoice.None && namedOk)
        onHasChanges(hasVisitChanges(draft, picked))
    }

    val submit: (LowerReadingAnswer?) -> Unit = { lowerAnswer ->
        submitVisit(
            scope, binder, asset, form, draft, picked, scannedResult?.photoIsOnRequest() != true || keepsPaperPhoto,
            providerChoice, newProviderName, newProviderTaxId, lowerAnswer, isSaving,
            { validationMessage = it }, { isSaving = it }, { saveError = it },
            { exampleQuestion = it }, { readingQuestion = it },
            { r -> toasts?.showUndo(title = VisitFormWording.savedToast(form.kind), receipt = r); onSaved() },
        )
    }

    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submit(null) })
    DSReadingPrompt(question = readingQuestion, onDismiss = { readingQuestion = null }, onAnswer = { submit(it) })
    VisitPaperAndForm(
        modifier = modifier, asset = asset, form = form, snap = snap, draft = draft,
        picked = picked, scannedResult = scannedResult, keepsPaperPhoto = keepsPaperPhoto,
        providers = providers, providerChoice = providerChoice,
        newProviderName = newProviderName, newProviderTaxId = newProviderTaxId,
        bannerMessage = validationMessage ?: saveError, isSaving = isSaving,
        onPaperPicked = { doc, read ->
            picked?.deleteTemp(); picked = doc; scannedResult = read
            keepsPaperPhoto = !(read?.photoIsOnRequest() ?: false); draft = applyVisitCapturePrefill(draft, read)
            matchCapturedProvider(read, providers, providerChoice)?.let { m ->
                providerChoice = m.choice
                if (m.newName.isNotEmpty()) newProviderName = m.newName
                if (m.newTaxId.isNotEmpty()) newProviderTaxId = m.newTaxId
            }
        },
        onRemoveDocument = {
            picked?.deleteTemp(); picked = null; scannedResult = null; keepsPaperPhoto = false
            draft = draft.copy(hasPaper = false)
        },
        onKeepsPaperPhotoChange = { keepsPaperPhoto = it }, onDraftChange = { draft = it },
        onProviderChoiceChange = { providerChoice = it }, onNewProviderNameChange = { newProviderName = it },
        onNewProviderTaxIdChange = { newProviderTaxId = it }, onError = { saveError = it }, onSave = { submit(null) },
    )
}

@Suppress("LongParameterList")
@Composable
private fun VisitPaperAndForm(
    modifier: Modifier,
    asset: Asset,
    form: VisitForm,
    snap: com.ar.dosarcusina.store.BinderSnapshot,
    draft: VisitDraft,
    picked: PickedDocument?,
    scannedResult: CaptureResult?,
    keepsPaperPhoto: Boolean,
    providers: List<com.ar.dosarcusina.store.schema.Provider>,
    providerChoice: VisitProviderChoice,
    newProviderName: String,
    newProviderTaxId: String,
    bannerMessage: String?,
    isSaving: Boolean,
    onPaperPicked: (PickedDocument, CaptureResult?) -> Unit,
    onRemoveDocument: () -> Unit,
    onKeepsPaperPhotoChange: (Boolean) -> Unit,
    onDraftChange: (VisitDraft) -> Unit,
    onProviderChoiceChange: (VisitProviderChoice) -> Unit,
    onNewProviderNameChange: (String) -> Unit,
    onNewProviderTaxIdChange: (String) -> Unit,
    onError: (String) -> Unit,
    onSave: () -> Unit,
) {
    InlinePaperCaptureHost(
        title = Word.app("Factură").written(),
        cameraTitle = Word.app("Fotografiază factura").written(),
        lessons = LessonBook.EMPTY,
        ownerId = asset.id,
        onResult = onPaperPicked,
        onError = onError,
    ) { openChooser, isReadingPaper ->
        VisitBodyScaffold(
            modifier, form, asset, draft, picked, scannedResult, keepsPaperPhoto, isReadingPaper,
            remember(asset.pk, snap) { VisitFormData.snapshots(snap, asset) },
            providers,
            remember(asset.pk, draft.date, snap) { VisitFormData.estimateCounterOn(snap, asset, draft.date) },
            providerChoice, newProviderName, newProviderTaxId,
            bannerMessage, isSaving,
            onPickDocument = openChooser,
            onRemoveDocument = onRemoveDocument,
            onKeepsPaperPhotoChange = onKeepsPaperPhotoChange,
            onDraftChange = onDraftChange,
            onProviderChoiceChange = onProviderChoiceChange,
            onNewProviderNameChange = onNewProviderNameChange,
            onNewProviderTaxIdChange = onNewProviderTaxIdChange,
            onSave = onSave,
        )
    }
}

@Suppress("LongParameterList")
private fun submitVisit(
    scope: kotlinx.coroutines.CoroutineScope,
    binder: OpenBinder,
    asset: Asset,
    form: VisitForm,
    draft: VisitDraft,
    picked: PickedDocument?,
    keepAttachedPhoto: Boolean,
    providerChoice: VisitProviderChoice,
    newProviderName: String,
    newProviderTaxId: String,
    lowerAnswer: LowerReadingAnswer?,
    isSaving: Boolean,
    onValidation: (String?) -> Unit,
    onSaving: (Boolean) -> Unit,
    onSaveError: (String?) -> Unit,
    onExample: (ExampleSectionQuestion) -> Unit,
    onLowerReading: (LowerReadingQuestion) -> Unit,
    onSavedDone: (UndoReceipt) -> Unit,
) {
    if (!draft.satisfies(form) || isSaving) {
        if (!draft.satisfies(form)) onValidation(VisitFormWording.requirementHint(form))
        return
    }
    onValidation(null)
    onSaveError(null)
    onSaving(true)
    scope.launch {
        val res = runCatching {
            withContext(Dispatchers.IO) {
                persistVisit(
                    binder, asset, form, draft, picked, keepAttachedPhoto,
                    providerChoice, newProviderName, newProviderTaxId, lowerAnswer,
                )
            }
        }
        onSaving(false)
        res.onSuccess(onSavedDone).onFailure { err ->
            when (err) {
                is ExampleSectionQuestion -> onExample(err)
                is LowerReadingAsked -> onLowerReading(err.question)
                else -> onSaveError(SaveFailureWording.message(err, formKept = true))
            }
        }
    }
}

private data class MatchedVisitProvider(
    val choice: VisitProviderChoice,
    val newName: String = "",
    val newTaxId: String = "",
)

private fun matchCapturedProvider(
    read: CaptureResult?,
    providers: List<com.ar.dosarcusina.store.schema.Provider>,
    currentChoice: VisitProviderChoice,
): MatchedVisitProvider? {
    if (read == null || currentChoice !is VisitProviderChoice.None) return null
    val pName = read.fields.firstOrNull { it.key == CaptureFieldKeys.PROVIDER }?.value?.text?.trim().orEmpty()
    val pTaxId = read.fields.firstOrNull { it.key == CaptureFieldKeys.PROVIDER_TAX_ID }?.value?.text?.trim().orEmpty()
    if (pName.isEmpty() && pTaxId.isEmpty()) return null
    val existing = providers.firstOrNull { p ->
        val sameTax = pTaxId.isNotEmpty() && p.taxID?.let { RomanianText.compact(it) } == RomanianText.compact(pTaxId)
        val sameName = pName.isNotEmpty() && RomanianText.compact(p.name) == RomanianText.compact(pName)
        sameTax || sameName
    }
    return when {
        existing != null -> MatchedVisitProvider(VisitProviderChoice.Existing(existing))
        pName.isNotEmpty() -> MatchedVisitProvider(VisitProviderChoice.NewNamed, pName, pTaxId)
        else -> null
    }
}

@Suppress("LongParameterList")
@Composable
private fun VisitBodyScaffold(
    modifier: Modifier,
    form: VisitForm,
    asset: Asset,
    draft: VisitDraft,
    picked: PickedDocument?,
    scannedResult: CaptureResult?,
    keepsPaperPhoto: Boolean,
    isReadingPaper: Boolean,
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
    onKeepsPaperPhotoChange: (Boolean) -> Unit,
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
                enabled = !isSaving && !isReadingPaper,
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
                if (isReadingPaper) {
                    DSDelayedProgress(label = Word.app("Citesc documentul…").written())
                }
                val scan = scannedResult
                if (picked != null && scan != null && scan.photoIsOnRequest()) {
                    KeepPhotoChoice(
                        keepsPhoto = keepsPaperPhoto,
                        onKeepsPhotoChange = onKeepsPaperPhotoChange,
                        kind = scan.kind,
                    )
                }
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

private fun applyVisitCapturePrefill(draft: VisitDraft, read: CaptureResult?): VisitDraft {
    if (read == null) return draft.copy(hasPaper = true)
    val totalMoney = read.fields.firstOrNull { it.key == CaptureFieldKeys.TOTAL }?.value?.money
    val issueDate = read.fields.firstOrNull { it.key == CaptureFieldKeys.ISSUE_DATE }?.value?.day
    val invoiceNo = read.fields.firstOrNull { it.key == CaptureFieldKeys.INVOICE_NUMBER }?.value?.text
    val odometerValue = read.fields.firstOrNull { it.key == CaptureFieldKeys.ODOMETER }?.value?.let {
        (it as? CaptureValue.Metric)?.value?.toDouble() ?: (it as? CaptureValue.NumberValue)?.value?.toDouble()
    }
    return draft.copy(
        hasPaper = true,
        date = issueDate?.noon(DosarCalendar.zone()) ?: draft.date,
        total = draft.total ?: totalMoney?.amount,
        currency = if (draft.total == null && totalMoney != null) totalMoney.currency else draft.currency,
        reference = draft.reference ?: invoiceNo,
        odometer = draft.odometer ?: odometerValue,
        odometerSource = if (draft.odometer == null && odometerValue != null) {
            ReadingSource.DOCUMENT
        } else {
            draft.odometerSource
        },
    )
}

@Suppress("LongParameterList")
private fun persistVisit(
    binder: OpenBinder,
    asset: Asset,
    form: VisitForm,
    draft: VisitDraft,
    picked: PickedDocument?,
    keepAttachedPhoto: Boolean,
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
            if (keepAttachedPhoto) {
                val now = Instant.now()
                binder.unit.perform(now = now) { step ->
                    PickedFileStorage.insertInStep(
                        step, doc, now, assetPk = asset.pk, historyEntryPk = undoable.value.pk,
                    )
                }
            }
        } finally {
            doc.deleteTemp()
        }
    }
    return undoable.receipt
}
