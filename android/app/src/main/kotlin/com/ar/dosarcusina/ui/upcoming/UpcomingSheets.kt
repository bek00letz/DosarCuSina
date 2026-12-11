package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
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
 * Asks to unlock before [change] is made to [meta]'s deadline, when the lock's one rule says so
 * ([DeadlineChange]): closing a locked category's deadline while it is locked; never snoozing.
 */
internal suspend fun confirmProtectedAction(
    unlockSession: com.ar.dosarcusina.ui.locks.UnlockSession,
    meta: UpcomingRowMeta,
    isUnlocked: Boolean,
    change: DeadlineChange,
): Boolean = !change.asksToUnlock(inLockedCategory = meta.isMasked(isUnlocked)) ||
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
    /** Runs once the one-tap completion has saved; the sheet's own save tells its caller. */
    onSaved: () -> Unit = {},
) {
    // The cycle the row showed, read as it was tapped: a reminder or another device closing it while
    // Face ID is asked files nothing against the next one.
    val request = CompletionRequest.of(meta)
    scope.launch {
        if (!confirmProtectedAction(unlockSession, meta, isUnlocked, DeadlineChange.CLOSE)) return@launch
        if (!meta.isOneTap) {
            onOpenSheet(request)
            return@launch
        }
        val res = withContext(Dispatchers.IO) {
            runCatching { CompletionEntry.completeAtOnce(obligations, meta.obligation, request.cycle) }
        }
        res.onSuccess { receipt ->
            onSaved()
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
    /** Runs once the snooze has saved. */
    onSaved: () -> Unit = {},
) {
    scope.launch {
        val res = withContext(Dispatchers.IO) { runCatching { obligations.snooze(target.obligation, days) } }
        res.onSuccess { receipt ->
            onSaved()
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
