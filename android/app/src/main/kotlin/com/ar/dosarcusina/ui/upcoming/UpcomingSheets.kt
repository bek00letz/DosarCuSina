package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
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
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.deadlines.defaultProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReminderTimeField
import com.ar.dosarcusina.ui.ds.DSRepeatField
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.RepeatChoice
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.showUndo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Full list modal sheet for „Mai târziu” or „Amânate” (snoozed and paused deadlines).
 */
@Composable
internal fun UpcomingFullListSheet(
    kind: UpcomingListKind,
    entries: List<AttentionEntry>,
    rowsById: Map<UUID, UpcomingRowMeta>,
    isUnlocked: Boolean,
    today: CalendarDay,
    onDismiss: () -> Unit,
    onOpenObligation: (UUID) -> Unit,
) {
    val sheetTitle = if (kind == UpcomingListKind.LATER) {
        Word.app("Mai târziu").written()
    } else {
        Word.app("Amânate").written()
    }
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = sheetTitle)
        if (entries.isEmpty()) {
            DSEmptyState(
                title = Word.app("Nimic amânat sau pe pauză.").written(),
                message = Word.app("Totul e în regulă").written(),
                symbol = DSSymbol.CALENDAR,
                actionTitle = Word.app("Închide").written(),
                onAction = onDismiss,
            )
        } else {
            DSCenteredScroll {
                Column(modifier = Modifier.fillMaxWidth().padding(DSSpace.m)) {
                    DSCard {
                        entries.forEachIndexed { idx, entry ->
                            if (idx > 0) DSRowSeparator()
                            FullListRow(
                                entry = entry, meta = rowsById[entry.id], isUnlocked = isUnlocked, today = today,
                                onClick = { onDismiss(); onOpenObligation(entry.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullListRow(
    entry: AttentionEntry,
    meta: UpcomingRowMeta?,
    isUnlocked: Boolean,
    today: CalendarDay,
    onClick: () -> Unit,
) {
    val masked = meta?.isMasked(isUnlocked) == true
    val title = meta?.displayTitle(isUnlocked) ?: entry.deadline.title
    val sectionLabel = meta?.displaySectionName(isUnlocked)
    val detail = if (masked) {
        null
    } else {
        listOfNotNull(sectionLabel, meta?.displaySubtitle(isUnlocked, today)).joinToString(" · ").ifEmpty { null }
    }
    DSListRow(
        title = title,
        subtitle = detail,
        showsChevron = true,
        trailing = {
            when {
                masked -> DSStatusBadge(DSStatus.SOON, Word.app("Termen protejat").written())
                meta?.obligation?.status == ObligationStatus.PAUSED ->
                    DSStatusBadge(DSStatus.SOON, Word.app("Pe pauză").written())
                meta?.obligation?.snoozedUntil?.let { it > today } == true -> {
                    val until = meta.obligation.snoozedUntil ?: today
                    val text = Word.app("Până pe %@", Word.text(DosarFormat.dayMonth(until))).written()
                    DSStatusBadge(DSStatus.DONE, text)
                }
                else -> DSDueBadge(entry.urgency, entry.daysRemaining, today = today)
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/**
 * Whether Urmează offers „Adaugă un termen” ([NewDeadlineSheet]). Off: the iOS app's Urmează has no such
 * entry, and a deadline is added from its section (the deadline form, `DeadlineForm`), the one path that
 * stands behind the section's lock. This sheet listed every section by name, locked ones included, and
 * wrote into them; it is kept switched off, as a way back, until the owner decides to remove it.
 */
internal const val UPCOMING_OFFERS_NEW_DEADLINE = false

/**
 * Sheet creating a new personal or household deadline from Urmează via [ObligationActions.create].
 * Switched off ([UPCOMING_OFFERS_NEW_DEADLINE]).
 */
@Composable
internal fun NewDeadlineSheet(onDismiss: () -> Unit) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val toastCenter = LocalToastCenter.current
    val (snap, _) = rememberBinderView()
    val today = remember { DosarCalendar.today() }
    val usualMinute = remember(graph) { UpcomingSnapshotBuilder.usualReminderMinute(graph.preferences) }
    val assets = remember(snap) { snap.all(Tables.assets).sortedBy { it.name } }

    var title by remember { mutableStateOf("") }
    var importance by remember { mutableStateOf(DeadlineChoice.Importance.REMINDER) }
    var dueDay by remember { mutableStateOf<CalendarDay?>(today) }
    var selectedAsset by remember { mutableStateOf<Asset?>(null) }
    var repeatChoice by remember { mutableStateOf(RepeatChoice.NEVER) }
    var reminderMinuteOfDay by remember { mutableStateOf<Int?>(null) }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    var isSaving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    val scope = rememberCoroutineScope()

    val hasChanges = title.isNotBlank() || selectedAsset != null ||
        repeatChoice != RepeatChoice.NEVER || reminderMinuteOfDay != null || dueDay != today

    val save: () -> Unit = save@{
        // Set before the work starts, so a second tap while it runs adds nothing twice.
        if (isSaving) return@save
        val chosenDay = dueDay
        if (title.isBlank() || chosenDay == null) {
            reveal = reveal.revealed()
        } else {
            isSaving = true
            scope.launch {
                failure = null
                val res = createNewDeadline(
                    binder.obligations, title, importance, chosenDay, selectedAsset, repeatChoice, reminderMinuteOfDay,
                )
                isSaving = false
                res.onSuccess {
                    toastCenter?.show(newDeadlineToast(title, importance, reminderMinuteOfDay, usualMinute))
                    onDismiss()
                }.onFailure { err ->
                    if (err is ExampleSectionQuestion) exampleQuestion = err
                    else failure = SaveFailureWording.message(err, formKept = true)
                }
            }
        }
    }

    NewDeadlineContent(
        hasChanges = hasChanges && !isSaving, exampleQuestion = exampleQuestion,
        onDismissExample = { exampleQuestion = null }, title = title, onTitleChange = { title = it },
        importance = importance, onImportanceChange = { importance = it },
        dueDay = dueDay, onDueDayChange = { dueDay = it }, assets = assets,
        selectedAsset = selectedAsset, onAssetChange = { selectedAsset = it },
        repeatChoice = repeatChoice, onRepeatChange = { repeatChoice = it },
        reminderMinuteOfDay = reminderMinuteOfDay, onMinuteChange = { reminderMinuteOfDay = it },
        usualMinute = usualMinute, reveal = reveal, isSaving = isSaving, failure = failure, onSave = save,
    )
}

/** The toast after a new deadline: its name and how it will remind. */
private fun newDeadlineToast(
    title: String,
    importance: DeadlineChoice.Importance,
    reminderMinuteOfDay: Int?,
    usualMinute: Int,
): DSToast {
    val summary = ReminderWording.sentence(DeadlineChoice.reminders(importance), reminderMinuteOfDay, usualMinute)
    val msg = Word.app("Am adăugat termenul „%@”. %@", Word.text(title.trim()), Word.text(summary)).written()
    return DSToast(msg, tone = DSToastTone.DONE)
}

@Composable
private fun NewDeadlineContent(
    hasChanges: Boolean,
    exampleQuestion: ExampleSectionQuestion?,
    onDismissExample: () -> Unit,
    title: String,
    onTitleChange: (String) -> Unit,
    importance: DeadlineChoice.Importance,
    onImportanceChange: (DeadlineChoice.Importance) -> Unit,
    dueDay: CalendarDay?,
    onDueDayChange: (CalendarDay?) -> Unit,
    assets: List<Asset>,
    selectedAsset: Asset?,
    onAssetChange: (Asset?) -> Unit,
    repeatChoice: RepeatChoice,
    onRepeatChange: (RepeatChoice) -> Unit,
    reminderMinuteOfDay: Int?,
    onMinuteChange: (Int?) -> Unit,
    usualMinute: Int,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    failure: String?,
    onSave: () -> Unit,
) {
    DSDiscardGuard(hasChanges = hasChanges)
    DSExamplePrompt(question = exampleQuestion, onDismiss = onDismissExample, onKeep = onSave)
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = Word.app("Adaugă un termen").written())
        NewDeadlineFormBody(
            title, onTitleChange, importance, onImportanceChange, dueDay, onDueDayChange,
            assets, selectedAsset, onAssetChange, repeatChoice, onRepeatChange,
            reminderMinuteOfDay, onMinuteChange, usualMinute, reveal, isSaving, failure, onSave,
        )
    }
}

@Composable
private fun NewDeadlineFormBody(
    title: String,
    onTitleChange: (String) -> Unit,
    importance: DeadlineChoice.Importance,
    onImportanceChange: (DeadlineChoice.Importance) -> Unit,
    dueDay: CalendarDay?,
    onDueDayChange: (CalendarDay?) -> Unit,
    assets: List<Asset>,
    selectedAsset: Asset?,
    onAssetChange: (Asset?) -> Unit,
    repeatChoice: RepeatChoice,
    onRepeatChange: (RepeatChoice) -> Unit,
    reminderMinuteOfDay: Int?,
    onMinuteChange: (Int?) -> Unit,
    usualMinute: Int,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    failure: String?,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(title = Word.app("Salvează").written(), onClick = onSave, enabled = !isSaving)
        },
    ) { padding ->
        DSRevealsValidation(reveal) {
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.m),
                ) {
                    failure?.let { DSNotice(DSNoticeKind.ERROR, it) }
                    NewDeadlineCoreCard(
                        title, onTitleChange, importance, onImportanceChange,
                        dueDay, onDueDayChange, assets, selectedAsset, onAssetChange,
                    )
                    NewDeadlineScheduleCard(
                        repeatChoice, onRepeatChange, reminderMinuteOfDay, onMinuteChange, usualMinute,
                    )
                    if (isSaving) DSDelayedProgress()
                }
            }
        }
    }
}

@Composable
private fun NewDeadlineCoreCard(
    title: String,
    onTitleChange: (String) -> Unit,
    importance: DeadlineChoice.Importance,
    onImportanceChange: (DeadlineChoice.Importance) -> Unit,
    dueDay: CalendarDay?,
    onDueDayChange: (CalendarDay?) -> Unit,
    assets: List<Asset>,
    selectedAsset: Asset?,
    onAssetChange: (Asset?) -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            DSTextField(
                title = Word.app("Ce termen").written(),
                value = title,
                onValueChange = onTitleChange,
                validation = if (title.isBlank()) {
                    DSValidation.Invalid(Word.app("Scrie ce trebuie făcut, apoi salvează.").written())
                } else {
                    DSValidation.Valid
                },
            )
            DSChoiceField(
                title = Word.app("Cât de important e").written(),
                options = DeadlineChoice.Importance.entries,
                optionTitle = ::deadlineImportanceTitle,
                selection = importance,
                onChoose = { picked -> picked?.let(onImportanceChange) },
                footnote = DueWording.consequence(importance.kind.defaultProfile.consequence),
            )
            DSDateField(
                title = Word.app("Când e termenul").written(),
                day = dueDay,
                onDayChange = onDueDayChange,
                isRequired = true,
                allowsClearing = false,
            )
            if (assets.isNotEmpty()) {
                val assetOptions: List<Asset?> = listOf(null) + assets
                DSChoiceField(
                    title = Word.app("Secțiunea").written(),
                    options = assetOptions,
                    optionTitle = { it?.name ?: Word.app("Pentru toată casa").written() },
                    selection = selectedAsset,
                    onChoose = { picked -> onAssetChange(picked) },
                )
            }
        }
    }
}

@Composable
private fun NewDeadlineScheduleCard(
    repeatChoice: RepeatChoice,
    onRepeatChange: (RepeatChoice) -> Unit,
    reminderMinuteOfDay: Int?,
    onMinuteChange: (Int?) -> Unit,
    usualMinute: Int,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            DSRepeatField(choice = repeatChoice, onChoiceChange = onRepeatChange)
            DSReminderTimeField(
                minuteOfDay = reminderMinuteOfDay,
                onMinuteChange = onMinuteChange,
                usualMinuteOfDay = usualMinute,
                startsCollapsed = true,
            )
        }
    }
}

private suspend fun createNewDeadline(
    obligations: ObligationActions,
    title: String,
    importance: DeadlineChoice.Importance,
    dueDay: CalendarDay,
    asset: Asset?,
    repeatChoice: RepeatChoice,
    reminderMinuteOfDay: Int?,
): Result<Obligation> = withContext(Dispatchers.IO) {
    runCatching {
        obligations.create(
            title = title.trim(),
            kind = importance.kind,
            dueDay = dueDay,
            asset = asset,
            recurrence = repeatChoice.rule,
            reminders = DeadlineChoice.reminders(importance),
            reminderMinuteOfDay = reminderMinuteOfDay,
        )
    }
}

internal suspend fun confirmProtectedAction(
    unlockSession: com.ar.dosarcusina.ui.locks.UnlockSession,
    meta: UpcomingRowMeta,
    isUnlocked: Boolean,
): Boolean = !meta.isMasked(isUnlocked) ||
    unlockSession.confirmAction(
        Word.app("Confirmă că ești tu ca să bifezi termenul protejat.").written(),
    ) == com.ar.dosarcusina.ui.locks.UnlockResult.SUCCESS

internal fun completeUpcomingRow(
    scope: kotlinx.coroutines.CoroutineScope,
    obligations: ObligationActions,
    unlockSession: com.ar.dosarcusina.ui.locks.UnlockSession,
    toastCenter: com.ar.dosarcusina.ui.ds.DSToastCenter?,
    meta: UpcomingRowMeta,
    isUnlocked: Boolean,
    onOpenSheet: (CompletionRequest) -> Unit,
    onExampleQuestion: (ExampleSectionQuestion) -> Unit,
) {
    // The cycle the row showed, read as it was tapped: a reminder or another device closing it while
    // Face ID is asked files nothing against the next one.
    val request = CompletionRequest.of(meta)
    scope.launch {
        if (!confirmProtectedAction(unlockSession, meta, isUnlocked)) return@launch
        if (!meta.isOneTap) {
            onOpenSheet(request)
            return@launch
        }
        val res = withContext(Dispatchers.IO) {
            runCatching { CompletionEntry.completeAtOnce(obligations, meta.obligation, request.cycle) }
        }
        res.onSuccess { receipt ->
            toastCenter?.showUndo(
                CompletionWording.doneToast(meta.obligation.title, null),
                receipt,
                DSToastTone.DONE,
            )
        }.onFailure { err ->
            if (err is ExampleSectionQuestion) onExampleQuestion(err)
            else toastCenter?.show(DSToast(SaveFailureWording.message(err, formKept = false)))
        }
    }
}

internal fun snoozeUpcomingRow(
    scope: kotlinx.coroutines.CoroutineScope,
    obligations: ObligationActions,
    toastCenter: com.ar.dosarcusina.ui.ds.DSToastCenter?,
    target: UpcomingRowMeta,
    isUnlocked: Boolean,
    today: CalendarDay,
    days: Int,
) {
    scope.launch {
        val res = withContext(Dispatchers.IO) { runCatching { obligations.snooze(target.obligation, days) } }
        res.onSuccess { receipt ->
            val until = DosarFormat.longDay(today.addingDays(days))
            val msg = Word.app(
                "Am amânat %@. Îți amintesc %@.",
                Word.text(target.displayTitle(isUnlocked)),
                Word.text(until),
            ).written()
            toastCenter?.showUndo(msg, receipt, DSToastTone.DONE)
        }.onFailure { err ->
            toastCenter?.show(DSToast(SaveFailureWording.message(err, formKept = false)))
        }
    }
}
