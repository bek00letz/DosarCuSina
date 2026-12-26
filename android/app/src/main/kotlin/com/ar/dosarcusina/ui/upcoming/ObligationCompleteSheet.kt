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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.core.urgency.DuePrecision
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
import com.ar.dosarcusina.ui.add.DraftPaper
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.add.rememberDraftPaper
import com.ar.dosarcusina.ui.capture.AttachedPaperSection
import com.ar.dosarcusina.ui.capture.InlinePaperCaptureHost
import com.ar.dosarcusina.ui.capture.PaperRead
import com.ar.dosarcusina.ui.capture.applyToCompletionDraft
import com.ar.dosarcusina.ui.capture.rememberPaperReading
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.drafts.CompletionKept
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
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
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.FormSaves
import com.ar.dosarcusina.ui.shell.FormWork
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.UnnamedLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.undoToast
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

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
    val saves = rememberFormSaves<CompletionSaved>(obligation.id, cycle)
    val paper = rememberDraftPaper(obligation.id, cycle)
    // The paper being read is kept with the form, as its paper is.
    val reading = rememberPaperReading(obligation.id, cycle)
    val zone = LocalToday.current.zone
    val today = LocalToday.current.day
    val asset = remember(snap, obligation.asset) { obligation.asset?.let { snap.row(Tables.assets, it) } }
    val kind = remember(snap, obligation) { DeadlineCategory.completionKind(snap, obligation) }
    val dueDay = remember(obligation, zone) { obligation.dueDay(zone) }
    // How exactly its day is known: a month-only one's new end is picked as a month.
    val precision = remember(snap, obligation) { DeadlineCategory.duePrecision(snap, obligation) }
    var draft by rememberDraft(obligation.id, dueDay) {
        CompletionDraft(kind.shape, dueDay, obligation.recurrence, today, precision = precision)
    }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    // What the form says after a save (a question, why it failed) comes back with it too.
    var failure by rememberDraft<String?>(obligation.id, cycle) { null }
    // While a save runs (and after it closed the cycle, as the sheet goes) the moved due day is its own.
    val cycleClosed = !saves.isSaving && (obligation.status != ObligationStatus.ACTIVE || dueDay != cycle)
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(obligation.id, cycle) { null }
    var readingQuestion by rememberDraft<LowerReadingQuestion?>(obligation.id, cycle) { null }
    val kept = rememberCompletionDraft(obligation, cycle, draft, paper) { back ->
        // A paper read, or still being read, was for what the draft replaces.
        reading.stop()
        draft = back.puttingBack(draft)
    }

    saves.Outcome { outcome ->
        when (outcome) {
            is FormOutcome.Saved -> onCompleted(outcome.value.nextDue)
            is FormOutcome.Refused -> when (val err = outcome.reason) {
                is ExampleSectionQuestion -> exampleQuestion = err
                is LowerReadingAsked -> readingQuestion = err.question
                is ObligationActionError.CycleClosed -> failure = CompletionWording.cycleClosedMessage()
                else -> failure = SaveFailureWording.message(err, formKept = true)
            }
        }
    }
    val submit: (LowerReadingAnswer?) -> Unit = { lowerAnswer ->
        if (!draft.canSave(today)) {
            reveal = reveal.revealed()
        } else if (!saves.isSaving) {
            failure = null
            startCompletion(saves, paper, kept, binder, obligation, draft, cycle, lowerAnswer, zone)
        }
    }

    CompletionPromptsAndCapture(
        title = obligation.title, assetName = asset?.name, assetId = asset?.id, cycleClosed = cycleClosed,
        kind = kind, counter = counterFor(snap, obligation, kind.shape.counter),
        lastCost = lastRecordedCost(snap, obligation), today = today, draft = draft, kept = kept, reveal = reveal,
        isSaving = saves.isSaving, failure = failure, paper = paper,
        exampleQuestion = exampleQuestion, readingQuestion = readingQuestion,
        reading = reading, onDraftChange = { draft = it },
        onPaperPicked = { doc, read ->
            paper.attach(doc, read)
            draft = read.applyToCompletionDraft(draft, today)
        },
        onError = { failure = it },
        onDismissExample = { exampleQuestion = null }, onDismissReading = { readingQuestion = null },
        onSubmit = submit, onDismiss = onDismiss,
    )
}

/** The sheet's draft for this cycle, kept as the person fills it; an example's keeps none. */
@Composable
private fun rememberCompletionDraft(
    obligation: Obligation,
    cycle: CalendarDay,
    draft: CompletionDraft,
    paper: DraftPaper,
    onPutBack: (CompletionKept) -> Unit,
): FormDraft<CompletionKept> {
    val key = FormDrafts.Key(FormDrafts.Form.COMPLETION, obligation.id, cycle).takeUnless { obligation.isExample }
    val kept = rememberFormDraft(key, CompletionKept.codec)
    KeepsDraft(
        kept,
        FormDraft.Shown(
            value = CompletionKept.of(draft, paper.kept),
            hasChanges = draft.hasChanges || paper.picked != null,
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
    kept: FormDraft<*>,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    failure: String?,
    paper: DraftPaper,
    exampleQuestion: ExampleSectionQuestion?,
    readingQuestion: LowerReadingQuestion?,
    reading: FormWork<PaperRead>,
    onDraftChange: (CompletionDraft) -> Unit,
    onPaperPicked: (PickedDocument, CaptureResult?) -> Unit,
    onError: (String) -> Unit,
    onDismissExample: () -> Unit,
    onDismissReading: () -> Unit,
    onSubmit: (LowerReadingAnswer?) -> Unit,
    onDismiss: () -> Unit,
) {
    DSDiscardGuard(hasChanges = (draft.hasChanges || paper.picked != null) && !isSaving)
    DSExamplePrompt(question = exampleQuestion, onDismiss = onDismissExample, onKeep = { onSubmit(null) })
    DSReadingPrompt(question = readingQuestion, onDismiss = onDismissReading, onAnswer = { onSubmit(it) })
    InlinePaperCaptureHost(
        title = Word.app("Document").written(),
        cameraTitle = Word.app("Fotografiază documentul").written(),
        reading = reading,
        lessons = LessonBook.EMPTY,
        ownerId = assetId,
        onResult = onPaperPicked,
        onError = onError,
    ) { openPaperChooser, isReadingPaper ->
        Column(modifier = Modifier.fillMaxSize()) {
            DSSheetTopBar(title = title)
            if (cycleClosed) ClosedCycleContent(subtitle = assetName, onDismiss = onDismiss)
            else CompletionFormBody(
                draft = draft, onDraftChange = onDraftChange, kept = kept, assetName = assetName, kind = kind,
                counter = counter, lastCost = lastCost, today = today, reveal = reveal,
                isSaving = isSaving, isReadingPaper = isReadingPaper,
                paper = paper, onPickPaper = openPaperChooser, failure = failure, onSubmit = { onSubmit(null) },
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CompletionFormBody(
    draft: CompletionDraft,
    onDraftChange: (CompletionDraft) -> Unit,
    kept: FormDraft<*>,
    assetName: String?,
    kind: CompletionKind,
    counter: DeadlineCounter?,
    lastCost: Money?,
    today: CalendarDay,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    isReadingPaper: Boolean,
    paper: DraftPaper,
    onPickPaper: () -> Unit,
    failure: String?,
    onSubmit: () -> Unit,
) {
    val nextDue = draft.previewNextDue()
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = CompletionWording.actionTitle(draft.shape),
                onClick = onSubmit,
                enabled = !isSaving && !isReadingPaper && !kept.isPuttingPaperBack &&
                    (!draft.shape.asksNewExpiry || draft.canSave(today)),
            )
        },
        note = {
            CompletionWording.nextCycleFootnote(nextDue, draft.precision)?.let { DSText(it, DSTextStyle.FOOTNOTE) }
        },
    ) { padding ->
        DSRevealsValidation(reveal) {
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                FormDraftColumn(kept, Modifier.fillMaxWidth().padding(DSSpace.m)) {
                    assetName?.takeIf { it.isNotBlank() }?.let { DSText(it, DSTextStyle.SUBHEADLINE) }
                    failure?.let { DSNotice(DSNoticeKind.ERROR, it) }
                    draft.shape.replacement?.let {
                        DSNotice(DSNoticeKind.INFO, CompletionWording.replacementSheetNote(it.replaces))
                    }
                    if (draft.shape.paper != null) {
                        AttachedPaperSection(
                            buttonTitle = CompletionWording.paperTitle(kind),
                            paper = paper,
                            isReadingPaper = isReadingPaper,
                            onPickPaper = onPickPaper,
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
                    // This month is still ahead until it is over (DuePrecision.isAhead).
                    minDay = if (draft.precision == DuePrecision.MONTH) today else today.addingDays(1),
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

/** What a closed deadline's sheet needs of its save: when the next cycle is due, if it repeats. */
private data class CompletionSaved(val nextDue: CalendarDay?)

/**
 * Closes the cycle as the sheet shows it now, with its paper, once, away from the main thread: saved,
 * the sheet goes and stays saving until then; refused, it can be tried again with its paper.
 */
@Suppress("LongParameterList")
private fun startCompletion(
    saves: FormSaves<CompletionSaved>,
    paper: DraftPaper,
    kept: FormDraft<*>,
    binder: OpenBinder,
    obligation: Obligation,
    draft: CompletionDraft,
    cycle: CalendarDay,
    lowerAnswer: LowerReadingAnswer?,
    zone: ZoneId,
) {
    // A second tap while it runs files nothing twice, and leaves its paper with the save that runs.
    if (saves.isSaving) return
    val nextDue = draft.previewNextDue()
    val keepsFile = paper.keepsFile
    val held = paper.hold()
    val picked = held.paper
    saves.run(
        binder,
        save = {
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
                paper = picked?.takeIf { keepsFile }?.asPaper(),
            )
        },
        toast = { undone ->
            undoToast(CompletionWording.doneToast(obligation.title, nextDue, draft.precision), undone.receipt)
        },
        keep = { CompletionSaved(nextDue) },
        ended = { saved ->
            held.ended(saved)
            if (saved) kept.finish()
        },
    )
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
