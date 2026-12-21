package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.DeadlineCounter
import com.ar.dosarcusina.store.obligations.DeadlineMutations
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.recurrence
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.capture.AttachedPaperSection
import com.ar.dosarcusina.ui.capture.InlinePaperCaptureHost
import com.ar.dosarcusina.ui.capture.applyToCompletionDraft
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadingPrompt
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.UnnamedLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.showUndo
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shaped completion form for one deadline (`Am rezolvat`), driven by its [CompletionKind] and
 * [CompletionShape], for the cycle the person saw ([CompletionRequest.cycle]): one closed meanwhile
 * shows as closed and saves nothing.
 */
@Composable
fun ObligationCompleteSheet(
    request: CompletionRequest,
    onDismiss: () -> Unit,
    onCompleted: (nextDue: CalendarDay?) -> Unit = { onDismiss() },
) {
    val (snap, _) = rememberBinderView()
    val obligation = remember(snap, request.obligationId) {
        snap.all(Tables.obligations).firstOrNull { it.id == request.obligationId }
    }
    if (obligation == null) {
        MissingCompletionTarget(onDismiss = onDismiss)
        return
    }
    // Behind its own section's lock wherever it opens (Urmează is open): when the lock comes back
    // while it is up, it shows the locked state and files nothing. One whose section can't be found
    // is locked while anything of the binder is.
    val lock = remember(snap, obligation) { DosarSnapshotQueries.routeLockFor(obligation, snap) }
    RouteLockGate(lock = lock, inSheet = true, onClose = onDismiss, unnamed = UnnamedLock.SECTION) {
        LoadedCompletionSheet(
            snap = snap,
            obligation = obligation,
            cycle = request.cycle,
            onDismiss = onDismiss,
            onCompleted = onCompleted,
        )
    }
}

@Composable
private fun LoadedCompletionSheet(
    snap: BinderSnapshot,
    obligation: Obligation,
    cycle: CalendarDay,
    onDismiss: () -> Unit,
    onCompleted: (nextDue: CalendarDay?) -> Unit,
) {
    val binder = LocalOpenBinder.current
    val toastCenter = LocalToastCenter.current
    val zone = LocalToday.current.zone
    val today = LocalToday.current.day
    val asset = remember(snap, obligation.asset) { obligation.asset?.let { snap.row(Tables.assets, it) } }
    val kind = remember(snap, obligation) { DeadlineCategory.completionKind(snap, obligation) }
    val dueDay = remember(obligation, zone) { obligation.dueDay(zone) }
    // How exactly its day is known: a month-only one's new end is picked as a month.
    val precision = remember(snap, obligation) { DeadlineCategory.duePrecision(snap, obligation) }
    var draft by remember(obligation.id, dueDay) {
        mutableStateOf(CompletionDraft(kind.shape, dueDay, obligation.recurrence, today, precision = precision))
    }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    var isSaving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    // While a save runs (and after it closed the cycle, as the sheet goes) the moved due day is its own.
    val cycleClosed = !isSaving && (obligation.status != ObligationStatus.ACTIVE || dueDay != cycle)
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    var readingQuestion by remember { mutableStateOf<LowerReadingQuestion?>(null) }
    var pickedPaper by remember(obligation.id) { mutableStateOf<PickedDocument?>(null) }
    var scannedPaper by remember(obligation.id) { mutableStateOf<CaptureResult?>(null) }
    var keepsPaperPhoto by remember(obligation.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val submit: (LowerReadingAnswer?) -> Unit = submit@{ lowerAnswer ->
        // Set before the work starts, so a second tap while it runs files nothing twice.
        if (isSaving) return@submit
        if (!draft.canSave(today)) {
            reveal = reveal.revealed()
        } else {
            isSaving = true
            launchCompletion(
                scope = scope, binder = binder, obligation = obligation,
                draft = draft, pickedPaper = pickedPaper,
                keepAttachedPhoto = scannedPaper?.photoIsOnRequest() != true || keepsPaperPhoto,
                cycle = cycle, lowerAnswer = lowerAnswer,
                zone = zone, toastCenter = toastCenter,
                onSavingChange = { isSaving = it }, onFailure = { failure = it },
                onExample = { exampleQuestion = it }, onLowerReading = { readingQuestion = it },
                onCompleted = onCompleted,
            )
        }
    }

    CompletionPromptsAndCapture(
        title = obligation.title, assetName = asset?.name, assetId = asset?.id, cycleClosed = cycleClosed,
        kind = kind, counter = counterFor(snap, obligation, kind.shape.counter),
        lastCost = lastRecordedCost(snap, obligation), today = today, draft = draft, reveal = reveal,
        isSaving = isSaving, failure = failure, pickedPaper = pickedPaper, scannedPaper = scannedPaper,
        keepsPaperPhoto = keepsPaperPhoto, exampleQuestion = exampleQuestion, readingQuestion = readingQuestion,
        onDraftChange = { draft = it },
        onPaperPicked = { doc, read ->
            pickedPaper?.deleteTemp(); pickedPaper = doc; scannedPaper = read
            keepsPaperPhoto = !(read?.photoIsOnRequest() ?: false); draft = read.applyToCompletionDraft(draft, today)
        },
        onRemovePaper = { pickedPaper?.deleteTemp(); pickedPaper = null; scannedPaper = null; keepsPaperPhoto = false },
        onKeepsPaperPhotoChange = { keepsPaperPhoto = it }, onError = { failure = it },
        onDismissExample = { exampleQuestion = null }, onDismissReading = { readingQuestion = null },
        onSubmit = submit, onDismiss = onDismiss,
    )
}

@Suppress("LongParameterList")
@Composable
private fun CompletionPromptsAndCapture(
    title: String,
    assetName: String?,
    assetId: UUID?,
    cycleClosed: Boolean,
    kind: CompletionKind,
    counter: DeadlineCounter?,
    lastCost: Money?,
    today: CalendarDay,
    draft: CompletionDraft,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    failure: String?,
    pickedPaper: PickedDocument?,
    scannedPaper: CaptureResult?,
    keepsPaperPhoto: Boolean,
    exampleQuestion: ExampleSectionQuestion?,
    readingQuestion: LowerReadingQuestion?,
    onDraftChange: (CompletionDraft) -> Unit,
    onPaperPicked: (PickedDocument, CaptureResult?) -> Unit,
    onRemovePaper: () -> Unit,
    onKeepsPaperPhotoChange: (Boolean) -> Unit,
    onError: (String) -> Unit,
    onDismissExample: () -> Unit,
    onDismissReading: () -> Unit,
    onSubmit: (LowerReadingAnswer?) -> Unit,
    onDismiss: () -> Unit,
) {
    DSDiscardGuard(hasChanges = (draft.hasChanges || pickedPaper != null) && !isSaving)
    DSExamplePrompt(question = exampleQuestion, onDismiss = onDismissExample, onKeep = { onSubmit(null) })
    DSReadingPrompt(question = readingQuestion, onDismiss = onDismissReading, onAnswer = { onSubmit(it) })
    InlinePaperCaptureHost(
        title = Word.app("Document").written(),
        cameraTitle = Word.app("Fotografiază documentul").written(),
        lessons = LessonBook.EMPTY,
        ownerId = assetId,
        onResult = onPaperPicked,
        onError = onError,
    ) { openPaperChooser, isReadingPaper ->
        Column(modifier = Modifier.fillMaxSize()) {
            DSSheetTopBar(title = title)
            if (cycleClosed) ClosedCycleContent(subtitle = assetName, onDismiss = onDismiss)
            else CompletionFormBody(
                draft = draft, onDraftChange = onDraftChange, assetName = assetName, kind = kind,
                counter = counter, lastCost = lastCost, today = today, reveal = reveal,
                isSaving = isSaving, isReadingPaper = isReadingPaper,
                pickedPaper = pickedPaper, scannedPaper = scannedPaper, keepsPaperPhoto = keepsPaperPhoto,
                onPickPaper = openPaperChooser, onRemovePaper = onRemovePaper,
                onKeepsPaperPhotoChange = onKeepsPaperPhotoChange, failure = failure, onSubmit = { onSubmit(null) },
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CompletionFormBody(
    draft: CompletionDraft,
    onDraftChange: (CompletionDraft) -> Unit,
    assetName: String?,
    kind: CompletionKind,
    counter: DeadlineCounter?,
    lastCost: Money?,
    today: CalendarDay,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    isReadingPaper: Boolean,
    pickedPaper: PickedDocument?,
    scannedPaper: CaptureResult?,
    keepsPaperPhoto: Boolean,
    onPickPaper: () -> Unit,
    onRemovePaper: () -> Unit,
    onKeepsPaperPhotoChange: (Boolean) -> Unit,
    failure: String?,
    onSubmit: () -> Unit,
) {
    val nextDue = draft.previewNextDue()
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = CompletionWording.actionTitle(draft.shape),
                onClick = onSubmit,
                enabled = !isSaving && !isReadingPaper && (!draft.shape.asksNewExpiry || draft.canSave(today)),
            )
        },
        note = {
            CompletionWording.nextCycleFootnote(nextDue, draft.precision)?.let { DSText(it, DSTextStyle.FOOTNOTE) }
        },
    ) { padding ->
        DSRevealsValidation(reveal) {
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.m),
                ) {
                    assetName?.takeIf { it.isNotBlank() }?.let { DSText(it, DSTextStyle.SUBHEADLINE) }
                    failure?.let { DSNotice(DSNoticeKind.ERROR, it) }
                    draft.shape.replacement?.let {
                        DSNotice(DSNoticeKind.INFO, CompletionWording.replacementSheetNote(it.replaces))
                    }
                    if (draft.shape.paper != null) {
                        AttachedPaperSection(
                            buttonTitle = CompletionWording.paperTitle(kind),
                            pickedPaper = pickedPaper,
                            scannedPaper = scannedPaper,
                            keepsPaperPhoto = keepsPaperPhoto,
                            isReadingPaper = isReadingPaper,
                            onPickPaper = onPickPaper,
                            onRemovePaper = onRemovePaper,
                            onKeepsPaperPhotoChange = onKeepsPaperPhotoChange,
                        )
                    }
                    CompletionFieldsCard(draft, onDraftChange, counter, lastCost, today)
                    if (isSaving) DSDelayedProgress()
                }
            }
        }
    }
}

@Composable
private fun CompletionFieldsCard(
    draft: CompletionDraft,
    onDraftChange: (CompletionDraft) -> Unit,
    counter: DeadlineCounter?,
    lastCost: Money?,
    today: CalendarDay,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            if (draft.shape.asksDate) {
                DSDateField(
                    title = Word.app("Când").written(),
                    day = draft.doneDay,
                    onDayChange = { picked -> picked?.let { onDraftChange(draft.copy(doneDay = it)) } },
                    maxDay = today,
                    isRequired = true,
                    allowsClearing = false,
                )
            }
            draft.shape.newEnd?.let { newEnd ->
                DSDateField(
                    title = CompletionWording.newEndTitle(newEnd, draft.precision),
                    day = draft.newEndDay,
                    onDayChange = { onDraftChange(draft.copy(newEndDay = it)) },
                    minDay = today.addingDays(1),
                    isRequired = true,
                    allowsClearing = false,
                    validator = { day ->
                        val problem = draft.copy(newEndDay = day).newDayProblem(today)
                        if (problem != null) DSValidation.Invalid(problem) else DSValidation.Valid
                    },
                    precision = draft.precision,
                )
            }
            draft.shape.cost?.let { costKind ->
                DSMoneyField(
                    title = CompletionWording.costTitle(costKind),
                    amount = draft.costAmount,
                    onAmountChange = { onDraftChange(draft.copy(costAmount = it)) },
                    currencyCode = draft.costCurrency,
                    onCurrencyChange = { onDraftChange(draft.copy(costCurrency = it)) },
                    footnote = CompletionWording.lastCostNote(lastCost),
                )
            }
            if (draft.shape.asksReading && counter != null) {
                DSNumberField(
                    title = counter.title,
                    value = draft.counterReading,
                    onValueChange = { onDraftChange(draft.copy(counterReading = it)) },
                    unit = counter.unit,
                )
            }
            DSTextField(
                title = Word.app("Notă").written(),
                value = draft.note,
                onValueChange = { onDraftChange(draft.copy(note = it)) },
                placeholder = Word.app("Fără notă").written(),
                singleLine = false,
            )
        }
    }
}

@Composable
private fun ClosedCycleContent(subtitle: String?, onDismiss: () -> Unit) {
    DSPinnedActionScaffold(
        action = { DSPrimaryButton(title = Word.app("Închide").written(), onClick = onDismiss) },
    ) { padding ->
        DSCenteredScroll(modifier = Modifier.padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                subtitle?.takeIf { it.isNotBlank() }?.let { DSText(it, DSTextStyle.SUBHEADLINE) }
                DSNotice(DSNoticeKind.INFO, CompletionWording.cycleClosedMessage())
            }
        }
    }
}

@Composable
private fun MissingCompletionTarget(onDismiss: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = Word.app("Am rezolvat").written())
        DSEmptyState(
            title = Word.app("Termenul nu mai există").written(),
            message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            symbol = DSSymbol.CALENDAR,
            actionTitle = Word.app("Închide").written(),
            onAction = onDismiss,
        )
    }
}

@Suppress("LongParameterList")
private fun launchCompletion(
    scope: kotlinx.coroutines.CoroutineScope,
    binder: OpenBinder,
    obligation: Obligation,
    draft: CompletionDraft,
    pickedPaper: PickedDocument?,
    keepAttachedPhoto: Boolean,
    cycle: CalendarDay,
    lowerAnswer: LowerReadingAnswer?,
    zone: ZoneId,
    toastCenter: com.ar.dosarcusina.ui.ds.DSToastCenter?,
    onSavingChange: (Boolean) -> Unit,
    onFailure: (String?) -> Unit,
    onExample: (ExampleSectionQuestion) -> Unit,
    onLowerReading: (LowerReadingQuestion) -> Unit,
    onCompleted: (CalendarDay?) -> Unit,
) {
    scope.launch {
        onFailure(null)
        val res = runCompletionSave(
            binder, obligation, draft, pickedPaper, keepAttachedPhoto, cycle, lowerAnswer, zone,
        )
        // Saved, the sheet goes and stays saving until then; refused, it can be tried again.
        if (res.isFailure) onSavingChange(false)
        res.onSuccess { undone ->
            val nextDue = draft.previewNextDue()
            toastCenter?.showUndo(
                CompletionWording.doneToast(obligation.title, nextDue, draft.precision),
                undone.receipt,
                DSToastTone.DONE,
            )
            onCompleted(nextDue)
        }.onFailure { err ->
            when (err) {
                is ExampleSectionQuestion -> onExample(err)
                is LowerReadingAsked -> onLowerReading(err.question)
                is ObligationActionError.CycleClosed -> onFailure(CompletionWording.cycleClosedMessage())
                else -> onFailure(SaveFailureWording.message(err, formKept = true))
            }
        }
    }
}

@Suppress("LongParameterList")
private suspend fun runCompletionSave(
    binder: OpenBinder,
    obligation: Obligation,
    draft: CompletionDraft,
    pickedPaper: PickedDocument?,
    keepAttachedPhoto: Boolean,
    cycle: CalendarDay,
    lowerAnswer: LowerReadingAnswer?,
    zone: ZoneId,
) = withContext(Dispatchers.IO) {
    try {
        runCatching {
            val cost = draft.costAmount?.takeIf { it.signum() > 0 }?.let { Money(it, draft.costCurrency) }
            // The paper is kept in the completion's own step: both are saved or neither, one „Anulează”.
            binder.obligations.complete(
            obligation = obligation,
            on = if (draft.shape.asksDate) draft.doneDay.noon(zone) else null,
            cost = if (draft.shape.cost != null) cost else null,
            metricReading = if (draft.shape.asksReading) draft.counterReading else null,
            note = draft.note.trim().ifEmpty { null },
            lowerReading = lowerAnswer,
            cycle = cycle,
            continuingOn = if (draft.shape.asksNewExpiry) draft.newEndDay else null,
            paper = pickedPaper?.takeIf { keepAttachedPhoto }?.asPaper(),
        )
        }
    } finally {
        pickedPaper?.deleteTemp()
    }
}

private fun counterFor(
    snap: BinderSnapshot,
    obligation: Obligation,
    asks: CompletionShape.Counter?,
): DeadlineCounter? {
    if (asks == null) return null
    val asset = obligation.asset?.let { snap.row(Tables.assets, it) }
    val fields = asset?.let { HeroMetric.categoryFields(snap, it) }.orEmpty()
    return DeadlineMutations.counter(obligation, fields, asks)
}

private fun lastRecordedCost(snap: BinderSnapshot, obligation: Obligation): Money? {
    val last = HistoryActions.history(snap, obligation).maxByOrNull { it.occurredAt }
    val fromHistory = last?.totalCostAmount?.let { amount ->
        Money(amount, last.totalCostCurrency ?: Money.DEFAULT_CURRENCY)
    }
    return fromHistory ?: obligation.estimatedCostAmount?.let { amount ->
        Money(amount, obligation.estimatedCostCurrency ?: Money.DEFAULT_CURRENCY)
    }
}
