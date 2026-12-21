package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DayCount
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.ShellRouter
import com.ar.dosarcusina.ui.shell.showUndo
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SNOOZE_PRESET_DAYS = listOf(1, 3, 7, 14)

/**
 * Picks how long to snooze one deadline: quick presets ([SNOOZE_PRESET_DAYS]) or any custom
 * calendar day after today.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnoozeSheet(
    title: String,
    currentSnoozedUntil: CalendarDay?,
    onSnoozeDays: (Int) -> Unit,
    onClearSnooze: (() -> Unit)? = null,
) {
    val today = LocalToday.current.day
    val tomorrow = remember(today) { today.addingDays(1) }
    var customDay by remember(currentSnoozedUntil) { mutableStateOf(currentSnoozedUntil ?: tomorrow) }

    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = title)
        DSPinnedActionScaffold(
            action = {
                val chosenDays = today.daysTo(customDay)
                DSPrimaryButton(
                    title = Word.app("Amână").written(),
                    onClick = { onSnoozeDays(chosenDays) },
                    enabled = chosenDays > 0,
                )
            },
            secondary = onClearSnooze?.let { clear ->
                {
                    DSSecondaryButton(title = Word.app("Nu mai amâna").written(), onClick = clear)
                }
            },
        ) { padding ->
            SnoozeBody(
                padding = padding,
                today = today,
                tomorrow = tomorrow,
                customDay = customDay,
                onCustomDayChange = { customDay = it },
                onSnoozeDays = onSnoozeDays,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnoozeBody(
    padding: androidx.compose.foundation.layout.PaddingValues,
    today: CalendarDay,
    tomorrow: CalendarDay,
    customDay: CalendarDay,
    onCustomDayChange: (CalendarDay) -> Unit,
    onSnoozeDays: (Int) -> Unit,
) {
    DSCenteredScroll(modifier = Modifier.padding(padding)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSCard {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    DSText(Word.app("Amâni până când?").written(), DSTextStyle.HEADLINE)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
                        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
                    ) {
                        SNOOZE_PRESET_DAYS.forEach { days ->
                            val label = DurationWording.inside(DayCount.phrase(days), startsSentence = true)
                            DSCompactButton(title = label, onClick = { onSnoozeDays(days) })
                        }
                    }
                }
            }
            DSCard {
                DSDateField(
                    title = Word.app("Altă zi").written(),
                    day = customDay,
                    onDayChange = { picked -> picked?.let(onCustomDayChange) },
                    minDay = tomorrow,
                    isRequired = true,
                    allowsClearing = false,
                    validator = { day ->
                        if (day <= today) {
                            DSValidation.Invalid(
                                Word.app("Alege o zi de după azi. Data aceasta a trecut deja.").written(),
                            )
                        } else {
                            DSValidation.Valid
                        }
                    },
                )
            }
        }
    }
}

/**
 * Picks a new due day directly (`Schimbă data`) when the deadline moves without completing.
 */
@Composable
fun RescheduleSheet(
    title: String,
    initialDay: CalendarDay,
    onSaveDay: (CalendarDay) -> Unit,
    precision: DuePrecision = DuePrecision.DAY,
) {
    var pickedDay by remember(initialDay) { mutableStateOf(initialDay) }
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = title)
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Salvează").written(),
                    onClick = { onSaveDay(pickedDay) },
                    enabled = pickedDay != initialDay,
                )
            },
        ) { padding ->
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.m),
                ) {
                    DSCard {
                        DSDateField(
                            title = if (precision == DuePrecision.MONTH) {
                                Word.app("Luna").written()
                            } else {
                                Word.app("Când e termenul").written()
                            },
                            day = pickedDay,
                            onDayChange = { day -> day?.let { pickedDay = it } },
                            isRequired = true,
                            allowsClearing = false,
                            precision = precision,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Card shown on a completed deadline whose completion replaced a document (`replacesDocument`),
 * inviting the person to add the new document until a non-replaced successor exists in the binder.
 */
@Composable
fun DocumentReplacementCard(onAddNewDocument: () -> Unit) {
    DSNotice(
        kind = DSNoticeKind.INFO,
        title = CompletionWording.replacementPageNote(),
        actionTitle = Word.app("Adaugă actul nou").written(),
        onAction = onAddNewDocument,
    )
}

/**
 * Checklist card of documents needed for completing a deadline (`Ce-ți trebuie`), showing live
 * presence in the binder.
 */
@Composable
fun ObligationRequirementsCard(items: List<RequirementStatus>) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Ce-ți trebuie").written())
        DSCard {
            items.forEachIndexed { index, item ->
                if (index > 0) DSRowSeparator()
                DSListRow(
                    title = item.title,
                    subtitle = Word.app(if (item.inBinder) "E în dosar" else "Nu e încă în dosar").written(),
                    symbol = if (item.inBinder) DSSymbol.DONE else DSSymbol.UNCHECKED,
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
internal fun ObligationModalsHost(
    obligation: Obligation,
    activeModal: ObligationModal?,
    confirmDelete: Boolean,
    dueDay: CalendarDay,
    precision: DuePrecision,
    today: CalendarDay,
    obligations: ObligationActions,
    onDismissModal: () -> Unit,
    onDismissDelete: () -> Unit,
    onAction: (String, Boolean, suspend () -> UndoReceipt) -> Unit,
) {
    // The cycle the page showed as „Am rezolvat” was tapped, kept while its sheet is up: one closed
    // meanwhile from a reminder or another device files nothing against the next.
    val completing = activeModal == ObligationModal.COMPLETE
    val shownCycle = remember(obligation.id, completing) { dueDay }
    DSSheet(visible = completing, onDismissRequest = onDismissModal) {
        ObligationCompleteSheet(request = CompletionRequest(obligation.id, shownCycle), onDismiss = onDismissModal)
    }
    DSSheet(visible = activeModal == ObligationModal.EDIT, onDismissRequest = onDismissModal) {
        DeadlineEditSheet(obligationId = obligation.id, onDismiss = onDismissModal)
    }
    DSSheet(visible = activeModal == ObligationModal.SNOOZE, onDismissRequest = onDismissModal) {
        val clearAction: (() -> Unit)? = if (obligation.snoozedUntil?.let { it > today } == true) {
            {
                onDismissModal()
                val msg = Word.app("Am readus %@ în Urmează.", Word.text(obligation.title)).written()
                onAction(msg, false) { obligations.clearSnooze(obligation) }
            }
        } else {
            null
        }
        SnoozeSheet(
            title = obligation.title,
            currentSnoozedUntil = obligation.snoozedUntil,
            onSnoozeDays = { days ->
                onDismissModal()
                val msg = Word.app(
                    "Amânat. Îți amintesc din nou pe %@.", Word.text(DosarFormat.longDay(today.addingDays(days))),
                ).written()
                onAction(msg, false) { obligations.snooze(obligation, days) }
            },
            onClearSnooze = clearAction,
        )
    }
    DSSheet(visible = activeModal == ObligationModal.RESCHEDULE, onDismissRequest = onDismissModal) {
        RescheduleSheet(title = obligation.title, initialDay = dueDay, precision = precision, onSaveDay = { day ->
            onDismissModal()
            val msg = DueWording.rescheduled(day, precision)
            onAction(msg, false) { obligations.reschedule(obligation, day) }
        })
    }
    DSDialog(
        visible = confirmDelete,
        title = Word.app("Ștergi „%@”?", Word.text(obligation.title)).written(),
        confirmTitle = Word.app("Șterge").written(),
        onConfirm = {
            onDismissDelete()
            val msg = Word.app("Am șters termenul „%@”.", Word.text(obligation.title)).written()
            onAction(msg, true) { obligations.delete(obligation) }
        },
        onDismissRequest = onDismissDelete,
        role = DSButtonRole.DESTRUCTIVE,
    )
}

@Composable
internal fun MissingObligationContent(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        DSTopBar(title = Word.app("Termen").written(), onBack = onBack)
        DSEmptyState(
            title = Word.app("Termenul nu mai există").written(),
            message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            symbol = DSSymbol.CALENDAR,
            actionTitle = Word.app("Închide").written(),
            onAction = onBack,
        )
    }
}

internal fun launchUndoableAction(
    scope: CoroutineScope,
    toastCenter: DSToastCenter?,
    router: ShellRouter,
    message: String,
    popAfter: Boolean,
    block: suspend () -> UndoReceipt,
) {
    scope.launch {
        val res = withContext(Dispatchers.IO) { runCatching { block() } }
        res.onSuccess { receipt ->
            toastCenter?.showUndo(message, receipt, DSToastTone.DONE)
            if (popAfter) router.pop()
        }.onFailure { err ->
            toastCenter?.show(DSToast(SaveFailureWording.message(err, formKept = false)))
        }
    }
}

@Suppress("LongParameterList")
internal fun buildDetailActions(
    obligation: Obligation,
    asset: Asset?,
    context: android.content.Context,
    toastCenter: DSToastCenter?,
    onModal: (ObligationModal) -> Unit,
    onDelete: () -> Unit,
    onTogglePause: () -> Unit,
    onArchive: () -> Unit,
): List<DSMoreAction> {
    val list = mutableListOf(
        DSMoreAction("edit", Word.app("Editează").written(), DSSymbol.EDIT) { onModal(ObligationModal.EDIT) },
    )
    if (obligation.status == ObligationStatus.ACTIVE) {
        list += DSMoreAction("snooze", Word.app("Amână").written(), DSSymbol.SOON) { onModal(ObligationModal.SNOOZE) }
        list += DSMoreAction("reschedule", Word.app("Schimbă data").written(), DSSymbol.CALENDAR) {
            onModal(ObligationModal.RESCHEDULE)
        }
        list += DSMoreAction("calendar", Word.app("Pune în calendar").written(), DSSymbol.CALENDAR_ADD) {
            if (!CalendarExport.launch(context, obligation, asset?.name)) {
                toastCenter?.show(DSToast(Word.app("Nu am putut deschide").written()))
            }
        }
        list += DSMoreAction("pause", Word.app("Pune pe pauză").written(), DSSymbol.PAUSE, onClick = onTogglePause)
    } else if (obligation.status == ObligationStatus.PAUSED) {
        list += DSMoreAction("resume", Word.app("Pornește din nou").written(), DSSymbol.PLAY, onClick = onTogglePause)
    }
    if (obligation.status != ObligationStatus.ARCHIVED) {
        list += DSMoreAction("archive", Word.app("Mută în arhivă").written(), DSSymbol.FOLDER, onClick = onArchive)
    }
    list += DSMoreAction(
        id = "delete",
        title = Word.app("Șterge termenul").written(),
        symbol = DSSymbol.TRASH,
        role = DSButtonRole.DESTRUCTIVE,
        onClick = onDelete,
    )
    return list
}

internal fun holderIdForReplacement(
    snap: BinderSnapshot,
    asset: Asset?,
    replacement: CompletionShape.Replacement?,
): UUID? = when (replacement?.replaces) {
    is CompletionShape.Replaces.ThisSection -> asset?.parent?.let { snap.row(Tables.assets, it)?.id }
    is CompletionShape.Replaces.HoldersDocument -> asset?.id
    null -> null
}
