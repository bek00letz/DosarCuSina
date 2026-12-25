package com.ar.dosarcusina.ui.dosar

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.LessonBook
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
import com.ar.dosarcusina.ui.add.DraftPaper
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.add.VisitDetailsAndProviderSection
import com.ar.dosarcusina.ui.add.VisitFormData
import com.ar.dosarcusina.ui.add.VisitFormWording
import com.ar.dosarcusina.ui.add.VisitPaperSection
import com.ar.dosarcusina.ui.add.VisitProviderChoice
import com.ar.dosarcusina.ui.add.VisitWorkSection
import com.ar.dosarcusina.ui.add.rememberDraftPaper
import com.ar.dosarcusina.ui.capture.InlinePaperCaptureHost
import com.ar.dosarcusina.ui.capture.KeepPhotoChoice
import com.ar.dosarcusina.ui.capture.PaperRead
import com.ar.dosarcusina.ui.capture.rememberPaperReading
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.VisitKept
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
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
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.FormSaves
import com.ar.dosarcusina.ui.shell.FormWork
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.undoToast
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
    val saves = rememberFormSaves<Unit>(asset.id)
    val paper = rememberDraftPaper(asset.id)
    // The form starts on the day it opened, and keeps that day as the person's draft.
    val opened = LocalToday.current
    val initialDate = rememberDraft { opened.day.noon(opened.zone) }.value
    var draft by rememberDraft(asset.id) { VisitDraft(date = initialDate) }
    // The invoice being read is kept with the form, as its paper is.
    val reading = rememberPaperReading(asset.id)
    var provider by rememberDraft(asset.id) { VisitProviderTyped() }
    // What the form says after a save (a question, why it failed) comes back with it too.
    var validationMessage by rememberDraft<String?>(asset.id) { null }
    var saveError by rememberDraft<String?>(asset.id) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(asset.id) { null }
    var readingQuestion by rememberDraft<LowerReadingQuestion?>(asset.id) { null }
    val providers = remember(snap) { VisitFormData.providersFor(snap) }
    val shown = VisitKept.of(draft, provider, paper.kept)
    // Against the form as it opened: what the discard guard asks about and the draft keeps.
    val blank by rememberDraft(asset.id) { shown }
    val kept = rememberVisitDraft(asset, shown, hasChanges = shown != blank, paper) { back ->
        // A paper still being read was for what the draft replaces.
        reading.stop()
        draft = back.draft
        provider = back.provider.puttingBack(providers)
    }

    LaunchedEffect(draft, paper.picked, provider) {
        draft = draft.copy(hasProvider = provider.isNamed, hasPaper = paper.picked != null)
    }
    LaunchedEffect(shown != blank) { onHasChanges(shown != blank) }

    saves.Outcome { outcome ->
        when (val refused = (outcome as? FormOutcome.Refused)?.reason) {
            null -> onSaved()
            is ExampleSectionQuestion -> exampleQuestion = refused
            is LowerReadingAsked -> readingQuestion = refused.question
            else -> saveError = SaveFailureWording.message(refused, formKept = true)
        }
    }
    val submit: (LowerReadingAnswer?) -> Unit = { lowerAnswer ->
        validationMessage = VisitFormWording.requirementHint(form).takeUnless { draft.satisfies(form) }
        if (validationMessage == null && !saves.isSaving) {
            saveError = null
            submitVisit(saves, paper, kept, binder, asset, form, draft, provider, lowerAnswer)
        }
    }

    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submit(null) })
    DSReadingPrompt(question = readingQuestion, onDismiss = { readingQuestion = null }, onAnswer = { submit(it) })
    VisitPaperAndForm(
        modifier = modifier, asset = asset, form = form, snap = snap, draft = draft, kept = kept, reading = reading,
        paper = paper, providers = providers, provider = provider,
        bannerMessage = validationMessage ?: saveError, isSaving = saves.isSaving,
        onPaperPicked = { doc, read ->
            paper.attach(doc, read)
            draft = applyVisitCapturePrefill(draft, read)
            matchCapturedProvider(read, providers, provider.choice)?.let { provider = provider.taking(it) }
        },
        onDraftChange = { draft = it },
        onProviderChange = { provider = it }, onError = { saveError = it }, onSave = { submit(null) },
    )
}

/** The visit's draft for this section, kept as the person fills it; an example's keeps none. */
@Composable
private fun rememberVisitDraft(
    asset: Asset,
    shown: VisitKept,
    hasChanges: Boolean,
    paper: DraftPaper,
    onPutBack: (VisitKept) -> Unit,
): FormDraft<VisitKept> {
    val key = FormDrafts.Key(FormDrafts.Form.VISIT, asset.id).takeUnless { asset.isExample }
    val kept = rememberFormDraft(key, VisitKept.codec)
    KeepsDraft(
        kept,
        FormDraft.Shown(
            value = shown,
            hasChanges = hasChanges,
            kept = { it.kept() },
            putBack = {
                paper.putBack(it.paper)
                onPutBack(it)
            },
            paper = paper.picked?.takeIf { paper.keepsFile },
            takePaper = paper::put,
            hadPaper = { it.paper != null },
        ),
    )
    return kept
}

@Suppress("LongParameterList")
@Composable
private fun VisitPaperAndForm(
    modifier: Modifier,
    asset: Asset,
    form: VisitForm,
    snap: com.ar.dosarcusina.store.BinderSnapshot,
    draft: VisitDraft,
    kept: FormDraft<*>,
    reading: FormWork<PaperRead>,
    paper: DraftPaper,
    providers: List<com.ar.dosarcusina.store.schema.Provider>,
    provider: VisitProviderTyped,
    bannerMessage: String?,
    isSaving: Boolean,
    onPaperPicked: (PickedDocument, CaptureResult?) -> Unit,
    onDraftChange: (VisitDraft) -> Unit,
    onProviderChange: (VisitProviderTyped) -> Unit,
    onError: (String) -> Unit,
    onSave: () -> Unit,
) {
    InlinePaperCaptureHost(
        title = Word.app("Factură").written(),
        cameraTitle = Word.app("Fotografiază factura").written(),
        reading = reading,
        lessons = LessonBook.EMPTY,
        ownerId = asset.id,
        onResult = onPaperPicked,
        onError = onError,
    ) { openChooser, isReadingPaper ->
        VisitBodyScaffold(
            modifier, form, asset, draft, kept, paper, isReadingPaper,
            remember(asset.pk, snap) { VisitFormData.snapshots(snap, asset) },
            providers,
            remember(asset.pk, draft.date, snap) { VisitFormData.estimateCounterOn(snap, asset, draft.date) },
            provider.choice, provider.newName, provider.newTaxId,
            bannerMessage, isSaving,
            onPickDocument = openChooser,
            onDraftChange = onDraftChange,
            onProviderChoiceChange = { onProviderChange(provider.copy(choice = it)) },
            onNewProviderNameChange = { onProviderChange(provider.copy(newName = it)) },
            onNewProviderTaxIdChange = { onProviderChange(provider.copy(newTaxId = it)) },
            onSave = onSave,
        )
    }
}

/** Who did the visit, as the form has it: a firm chosen, or one typed with its tax ID. */
internal data class VisitProviderTyped(
    val choice: VisitProviderChoice = VisitProviderChoice.None,
    val newName: String = "",
    val newTaxId: String = "",
) {
    /** Whether it says who: a firm chosen, or a name typed. */
    val isNamed: Boolean
        get() = when (choice) {
            VisitProviderChoice.None -> false
            is VisitProviderChoice.Existing -> true
            VisitProviderChoice.NewNamed -> newName.isNotBlank()
        }

    /** What the paper read of who did it, over what was typed: a name or tax ID it didn't read stays. */
    fun taking(read: VisitProviderTyped) = VisitProviderTyped(
        read.choice,
        read.newName.ifEmpty { newName },
        read.newTaxId.ifEmpty { newTaxId },
    )
}

/** Files the visit as the form shows it now, with its paper: once, away from the main thread. */
@Suppress("LongParameterList")
private fun submitVisit(
    saves: FormSaves<Unit>,
    paper: DraftPaper,
    kept: FormDraft<*>,
    binder: OpenBinder,
    asset: Asset,
    form: VisitForm,
    draft: VisitDraft,
    provider: VisitProviderTyped,
    lowerAnswer: LowerReadingAnswer?,
) {
    // A second tap while it runs files nothing twice, and leaves its paper with the save that runs.
    if (saves.isSaving) return
    val keepsFile = paper.keepsFile
    val held = paper.hold()
    saves.run(
        binder,
        save = { persistVisit(binder, asset, form, draft, held.paper, keepsFile, provider, lowerAnswer) },
        toast = { receipt -> undoToast(VisitFormWording.savedToast(form.kind), receipt) },
        keep = {},
        ended = { saved ->
            held.ended(saved)
            if (saved) kept.finish()
        },
    )
}

private fun matchCapturedProvider(
    read: CaptureResult?,
    providers: List<com.ar.dosarcusina.store.schema.Provider>,
    currentChoice: VisitProviderChoice,
): VisitProviderTyped? {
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
        existing != null -> VisitProviderTyped(VisitProviderChoice.Existing(existing))
        pName.isNotEmpty() -> VisitProviderTyped(VisitProviderChoice.NewNamed, pName, pTaxId)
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
    kept: FormDraft<*>,
    paper: DraftPaper,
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
                enabled = !isSaving && !isReadingPaper && !kept.isPuttingPaperBack,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        FormDraftColumn(
            draft = kept,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
                .dsReadableWidth(),
        ) {
            bannerMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
            if (VisitShape.Field.PAPER in form.fields) {
                VisitPaperSection(paper.picked, onPickDocument = onPickDocument, onRemoveDocument = paper::takeOff)
                if (isReadingPaper) {
                    DSDelayedProgress(label = Word.app("Citesc documentul…").written())
                }
                val readPaper = paper.read
                if (paper.picked != null && readPaper != null && readPaper.photoIsOnRequest) {
                    KeepPhotoChoice(
                        keepsPhoto = paper.keepsPhoto,
                        onKeepsPhotoChange = { paper.keepsPhoto = it },
                        kind = readPaper.kind,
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

/** The visit and its invoice in one step: both are saved or neither, one „Anulează”. */
@Suppress("LongParameterList")
internal fun persistVisit(
    binder: OpenBinder,
    asset: Asset,
    form: VisitForm,
    draft: VisitDraft,
    picked: PickedDocument?,
    keepAttachedPhoto: Boolean,
    provider: VisitProviderTyped,
    lowerReading: LowerReadingAnswer?,
): UndoReceipt {
    val who = VisitFormData.resolveProviderWho(
        provider.choice, provider.newName, provider.newTaxId, form.shape.providerTrade,
    )
    val filing = draft.filing(asset, form, who)
    return binder.history.file(filing, lowerReading, paper = picked?.takeIf { keepAttachedPhoto }?.asPaper()).receipt
}
