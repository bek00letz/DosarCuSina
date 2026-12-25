package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.security.codes.RecoveryStatus
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.attention.AttentionSectionGroup
import com.ar.dosarcusina.core.attention.CalmNote
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.readiness.ReadinessRoute
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.store.security.BinderCodes
import com.ar.dosarcusina.ui.codes.rememberVault
import com.ar.dosarcusina.ui.ds.DSAnimatedVisibility
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSEdge
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SettingsSection
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The Urmează tab root: shows what needs attention now („Acum”), near-term deadlines grouped by
 * section („Curând”), calm notes („Din timp”), counts further out („Mai târziu” / „Amânate”), and
 * the trip readiness card („Pregătește-te”), while masking locked categories until unlocked.
 */
@Composable
fun UpcomingRoot() {
    val binder = LocalOpenBinder.current
    val unlockSession = LocalUnlockSession.current
    val (snap, locks) = rememberBinderView()
    val repairState by binder.repairs.state.collectAsState()
    val today = LocalToday.current.day
    val zone = LocalToday.current.zone
    val vault = rememberVault()
    val recovery by (vault?.recovery?.status ?: NO_RECOVERY).collectAsState()
    val state = remember(snap, locks, repairState, today, zone, recovery) {
        val toNote = vault?.recovery?.waitsToBeNoted(BinderCodes.sealed(snap)) == true
        UpcomingSnapshotBuilder.build(snap, locks, repairState, today, zone, recoveryCodeToNote = toNote)
    }
    LoadedUpcomingRoot(state = state, isUnlocked = unlockSession.isUnlocked, today = today)
}

// Urmează's one holder of state: what is open over it and every row's action.
@Suppress("LongMethod")
@Composable
private fun LoadedUpcomingRoot(
    state: UpcomingState,
    isUnlocked: Boolean,
    today: CalendarDay,
) {
    val binder = LocalOpenBinder.current
    val router = LocalShellRouter.current
    val unlockSession = LocalUnlockSession.current
    val toastCenter = com.ar.dosarcusina.ui.ds.LocalToastCenter.current
    val failedEntries = rememberFailedEntries(state, today)
    val unsavedTaps = rememberUnsavedTaps(state)
    val scope = rememberCoroutineScope()
    val saves = rememberScreenSaves()
    var expandedGroupKeys by remember { mutableStateOf(emptySet<String>()) }
    // „Am rezolvat” open on a row's cycle, kept in the screen's saved state: it comes back open when
    // Android makes the screen again, with what was typed in it.
    var completeTarget by rememberSaveable(stateSaver = CompletionRequest.saver) { mutableStateOf(null) }
    var snoozeTarget by remember { mutableStateOf<UpcomingRowMeta?>(null) }
    var showingNewDeadline by rememberSaveable { mutableStateOf(false) }
    var fullListKind by remember { mutableStateOf<UpcomingListKind?>(null) }
    var exampleQuestion by remember { mutableStateOf<ExampleSectionQuestion?>(null) }
    val unlockAll: () -> Unit = {
        scope.launch { unlockSession.unlock(Word.app("Deschide Dosar cu Șină ca să vezi termenele.").written()) }
    }
    UpcomingRootModals(
        state, isUnlocked, today, completeTarget, snoozeTarget, showingNewDeadline, fullListKind, exampleQuestion,
        { completeTarget = null }, { snoozeTarget = null },
        { target, days ->
            snoozeTarget = null
            snoozeUpcomingRow(saves, binder, toastCenter, target, isUnlocked, today, days)
        },
        { showingNewDeadline = false }, { fullListKind = null }, { exampleQuestion = null },
        { router.push(AppRoute.Obligation(it)) },
    )
    val toolbar = upcomingToolbarActions(
        !isUnlocked && state.lockedCategoriesCount > 0, state.hiddenEntries.isNotEmpty(),
        { showingNewDeadline = true }, unlockAll, { fullListKind = UpcomingListKind.HIDDEN },
    )
    Column(modifier = Modifier.fillMaxSize()) {
        DSTopBar(title = Word.app("Urmează").written(), trailing = { DSMoreActionsToolbar(toolbar) })
        UpcomingRootBody(
            state = state, failedEntries = failedEntries, unsavedTaps = unsavedTaps, isUnlocked = isUnlocked,
            today = today,
            expandedGroupKeys = expandedGroupKeys,
            onToggleGroup = { k ->
                expandedGroupKeys = if (k in expandedGroupKeys) expandedGroupKeys - k else expandedGroupKeys + k
            },
            onUnlock = unlockAll,
            onAddDeadline = {
                if (UPCOMING_OFFERS_NEW_DEADLINE) showingNewDeadline = true else router.open(AppRoute.Intake)
            },
            onOpenObligation = { router.push(AppRoute.Obligation(it)) },
            // A failed reminder or widget tap leaves „Nu s-a salvat” only once its cycle closes, or with a
            // swipe, as on the iPhone (OutsideActionFailures.settle): never by itself on a retry.
            onCompleteRow = { meta ->
                completeUpcomingRow(
                    scope, saves, binder, unlockSession, toastCenter, meta, isUnlocked,
                    { completeTarget = it }, { exampleQuestion = it },
                )
            },
            // „Amână” never asks to unlock, a locked category's deadline included (DeadlineChange, the rule
            // closing reads too): its sheet and toast name it only as „Termen protejat”.
            onSnoozeRow = { meta ->
                scope.launch {
                    val confirmed = confirmProtectedAction(unlockSession, meta, isUnlocked, DeadlineChange.SNOOZE)
                    if (confirmed) snoozeTarget = meta
                }
            },
            onOpenLater = { fullListKind = UpcomingListKind.LATER },
            onOpenHidden = { fullListKind = UpcomingListKind.HIDDEN },
            onOpenCalmNote = { note -> router.push(note.route) },
            onOpenTrip = { router.push(AppRoute.Readiness(ReadinessRoute.Trip(null))) },
        )
    }
}

/**
 * „Nu s-a salvat” drew each deadline's own row with „Am rezolvat” and „Amână”. Switched off: it says
 * which tap didn't save, where and when, and opens the deadline, as on the iPhone ([UnsavedTapsSection]).
 */
private const val UNSAVED_ROWS_OFFER_THEIR_ACTIONS = false

/** Where a calm note in Din timp opens. */
private val CalmNote.route: AppRoute
    get() = when (this) {
        is CalmNote.MissingBill -> AppRoute.Asset(sectionId)
        is CalmNote.Suggestions -> AppRoute.Suggestions
        CalmNote.RecoveryCode -> AppRoute.Settings(SettingsSection.RECOVERY_CODE)
    }

/** Where the binder seals no code with a vault: no recovery code to note. */
private val NO_RECOVERY: StateFlow<RecoveryStatus> = MutableStateFlow(RecoveryStatus.NoCodeYet)

/** Urmează with nothing in it: what to add for it to fill. */
@Composable
private fun UpcomingEmptyState(onAddDeadline: () -> Unit) {
    if (UPCOMING_OFFERS_NEW_DEADLINE) {
        DSEmptyState(
            title = Word.app("Totul e în regulă").written(),
            message = Word.app("Niciun termen. Adaugă unul și îți amintesc la timp.").written(),
            symbol = DSSymbol.DONE,
            actionTitle = Word.app("Adaugă un termen").written(),
            onAction = onAddDeadline,
        )
    } else {
        // As the iOS app's Urmează: anything added (a document, a car, a bill) brings its deadlines.
        DSEmptyState(
            title = Word.app("Totul e în regulă").written(),
            message = Word.app(
                "Adaugă un document, o mașină sau o factură și îți spun din timp ce urmează.",
            ).written(),
            symbol = DSSymbol.DONE,
            actionTitle = Word.app("Adaugă ceva").written(),
            onAction = onAddDeadline,
        )
    }
}

@Composable
private fun UpcomingRootBody(
    state: UpcomingState,
    failedEntries: List<AttentionEntry>,
    unsavedTaps: List<UnsavedTap>,
    isUnlocked: Boolean,
    today: CalendarDay,
    expandedGroupKeys: Set<String>,
    onToggleGroup: (String) -> Unit,
    onUnlock: () -> Unit,
    onAddDeadline: () -> Unit,
    onOpenObligation: (UUID) -> Unit,
    onCompleteRow: (UpcomingRowMeta) -> Unit,
    onSnoozeRow: (UpcomingRowMeta) -> Unit,
    onOpenLater: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenCalmNote: (CalmNote) -> Unit,
    onOpenTrip: () -> Unit,
) {
    val hasUnsaved = if (UNSAVED_ROWS_OFFER_THEIR_ACTIONS) failedEntries.isNotEmpty() else unsavedTaps.isNotEmpty()
    if (state.totalNotArchived == 0 && state.calmNotes.isEmpty() && !hasUnsaved) {
        UpcomingEmptyState(onAddDeadline)
        return
    }
    DSCenteredScroll {
        Column(
            modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            if (!isUnlocked && state.lockedCategoriesCount > 0) {
                DSNotice(
                    kind = DSNoticeKind.INFO,
                    title = UpcomingWording.lockedCategoriesSummary(state.lockedCategoriesCount),
                    actionTitle = Word.app("Deblochează").written(),
                    onAction = onUnlock,
                )
            }
            if (!UNSAVED_ROWS_OFFER_THEIR_ACTIONS && unsavedTaps.isNotEmpty()) {
                UnsavedTapsSection(unsavedTaps, isUnlocked, today, onOpenObligation)
            }
            if (UNSAVED_ROWS_OFFER_THEIR_ACTIONS && failedEntries.isNotEmpty()) {
                FailedOutsideSection(
                    entries = failedEntries,
                    rowsById = state.rowsById,
                    isUnlocked = isUnlocked,
                    today = today,
                    onOpenObligation = onOpenObligation,
                    onCompleteRow = onCompleteRow,
                    onSnoozeRow = onSnoozeRow,
                )
            }
            NowSection(
                state = state,
                isUnlocked = isUnlocked,
                today = today,
                onOpenObligation = onOpenObligation,
                onCompleteRow = onCompleteRow,
                onSnoozeRow = onSnoozeRow,
            )
            SoonSection(
                groups = state.digest.soon,
                rowsById = state.rowsById,
                isUnlocked = isUnlocked,
                today = today,
                expandedGroupKeys = expandedGroupKeys,
                onToggleGroup = onToggleGroup,
                onOpenObligation = onOpenObligation,
                onCompleteRow = onCompleteRow,
            )
            LaterAndHiddenSection(state = state, onOpenLater = onOpenLater, onOpenHidden = onOpenHidden)
            CalmNotesSection(state = state, isUnlocked = isUnlocked, onOpenNote = onOpenCalmNote)
            ReadinessCardSection(onOpenTrip = onOpenTrip)
        }
    }
}

@Composable
private fun NowSection(
    state: UpcomingState,
    isUnlocked: Boolean,
    today: CalendarDay,
    onOpenObligation: (UUID) -> Unit,
    onCompleteRow: (UpcomingRowMeta) -> Unit,
    onSnoozeRow: (UpcomingRowMeta) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(
            title = Word.app("Acum").written(),
            count = state.digest.now.size.takeIf { it > 0 },
        )
        if (state.digest.now.isEmpty()) {
            DSCard {
                DSListRow(
                    title = Word.app("Totul e în regulă").written(),
                    subtitle = Word.app("Nimic de făcut acum").written(),
                    symbol = DSSymbol.DONE,
                )
            }
        } else {
            DSCard {
                state.digest.now.forEachIndexed { idx, entry ->
                    if (idx > 0) DSRowSeparator()
                    val meta = state.rowsById[entry.id]
                    UpcomingDeadlineRow(
                        entry = entry,
                        meta = meta,
                        isUnlocked = isUnlocked,
                        today = today,
                        showSnooze = true,
                        onOpen = { onOpenObligation(entry.id) },
                        onComplete = { meta?.let(onCompleteRow) },
                        onSnooze = { meta?.let(onSnoozeRow) },
                    )
                }
            }
        }
        if (state.digest.overflowCount > 0) {
            DSText(UpcomingWording.overflowHint(state.digest.overflowCount), DSTextStyle.FOOTNOTE)
        }
    }
}

@Composable
private fun SoonSection(
    groups: List<AttentionSectionGroup>,
    rowsById: Map<UUID, UpcomingRowMeta>,
    isUnlocked: Boolean,
    today: CalendarDay,
    expandedGroupKeys: Set<String>,
    onToggleGroup: (String) -> Unit,
    onOpenObligation: (UUID) -> Unit,
    onCompleteRow: (UpcomingRowMeta) -> Unit,
) {
    if (groups.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(
            title = Word.app("Curând").written(),
            count = groups.sumOf { it.entries.size },
        )
        groups.forEach { group ->
            val key = group.id
            val hasMasked = group.entries.any { rowsById[it.id]?.isMasked(isUnlocked) == true }
            val title = LockedWording.place(group.sectionName, group.sectionIsGone, isLocked = hasMasked)
            val expanded = key in expandedGroupKeys
            val firstEntry = group.entries.firstOrNull()
            DSCard {
                DSListRow(
                    title = title,
                    subtitle = Word.app("%lld termene", Word.count(group.entries.size)).written(),
                    trailing = firstEntry?.let { entry ->
                        {
                            if (hasMasked) {
                                DSStatusBadge(DSStatus.SOON, Word.app("Termen protejat").written())
                            } else {
                                DSDueBadge(
                                    entry.urgency, entry.daysRemaining, today = today,
                                    due = entry.deadline.dueDay, precision = entry.deadline.duePrecision,
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickable { onToggleGroup(key) },
                )
                DSAnimatedVisibility(visible = expanded, edge = DSEdge.TOP) {
                    Column {
                        group.entries.forEach { entry ->
                            DSRowSeparator()
                            val meta = rowsById[entry.id]
                            UpcomingDeadlineRow(
                                entry = entry,
                                meta = meta,
                                isUnlocked = isUnlocked,
                                today = today,
                                showSnooze = false,
                                onOpen = { onOpenObligation(entry.id) },
                                onComplete = { meta?.let(onCompleteRow) },
                                onSnooze = {},
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LaterAndHiddenSection(
    state: UpcomingState,
    onOpenLater: () -> Unit,
    onOpenHidden: () -> Unit,
) {
    if (state.digest.later.count == 0 && state.hiddenEntries.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Mai târziu").written())
        DSCard {
            if (state.digest.later.count > 0) {
                DSListRow(
                    title = UpcomingWording.laterTitle(state.digest.later.count),
                    subtitle = UpcomingWording.laterSubtitle(state.digest.later),
                    showsChevron = true,
                    symbol = DSSymbol.CALENDAR,
                    modifier = Modifier.clickable(onClick = onOpenLater),
                )
            }
            if (state.hiddenEntries.isNotEmpty()) {
                if (state.digest.later.count > 0) DSRowSeparator()
                DSListRow(
                    title = UpcomingWording.hiddenCountTitle(state.hiddenEntries.size),
                    subtitle = Word.app("Amânate").written(),
                    showsChevron = true,
                    symbol = DSSymbol.PAUSE,
                    modifier = Modifier.clickable(onClick = onOpenHidden),
                )
            }
        }
    }
}

@Composable
private fun CalmNotesSection(
    state: UpcomingState,
    isUnlocked: Boolean,
    onOpenNote: (CalmNote) -> Unit,
) {
    if (state.calmNotes.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Din timp").written())
        DSCard {
            state.calmNotes.forEachIndexed { idx, note ->
                if (idx > 0) DSRowSeparator()
                val title = UpcomingWording.calmTitle(note, state.sectionNames, isUnlocked)
                DSListRow(
                    title = title,
                    subtitle = UpcomingWording.calmSubtitle(note),
                    showsChevron = true,
                    symbol = DSSymbol.INFO,
                    modifier = Modifier.clickable { onOpenNote(note) },
                )
            }
        }
    }
}

@Composable
private fun ReadinessCardSection(onOpenTrip: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Pregătește-te").written())
        DSCard {
            DSListRow(
                title = Word.app("Pleci din țară").written(),
                subtitle = Word.app("Actele, mașina și animalele, verificate pentru zilele în care pleci.")
                    .written(),
                symbol = DSSymbol.AIRPLANE,
                showsChevron = true,
                modifier = Modifier.clickable(onClick = onOpenTrip),
            )
        }
    }
}

@Composable
private fun UpcomingRootModals(
    state: UpcomingState,
    isUnlocked: Boolean,
    today: CalendarDay,
    completeTarget: CompletionRequest?,
    snoozeTarget: UpcomingRowMeta?,
    showingNewDeadline: Boolean,
    fullListKind: UpcomingListKind?,
    exampleQuestion: ExampleSectionQuestion?,
    onDismissComplete: () -> Unit,
    onDismissSnooze: () -> Unit,
    onSnoozeDays: (UpcomingRowMeta, Int) -> Unit,
    onDismissNewDeadline: () -> Unit,
    onDismissFullList: () -> Unit,
    onDismissExample: () -> Unit,
    onOpenObligation: (UUID) -> Unit,
) {
    DSSheet(visible = completeTarget != null, onDismissRequest = onDismissComplete) {
        completeTarget?.let { request ->
            ObligationCompleteSheet(request = request, onDismiss = onDismissComplete)
        }
    }
    DSSheet(visible = snoozeTarget != null, onDismissRequest = onDismissSnooze) {
        snoozeTarget?.let { target ->
            SnoozeSheet(
                title = target.displayTitle(isUnlocked),
                currentSnoozedUntil = target.obligation.snoozedUntil,
                onSnoozeDays = { days -> onSnoozeDays(target, days) },
            )
        }
    }
    if (UPCOMING_OFFERS_NEW_DEADLINE) {
        DSSheet(visible = showingNewDeadline, onDismissRequest = onDismissNewDeadline) {
            NewDeadlineSheet(onDismiss = onDismissNewDeadline)
        }
    }
    DSSheet(visible = fullListKind != null, onDismissRequest = onDismissFullList) {
        fullListKind?.let { kind ->
            UpcomingFullListSheet(
                kind = kind,
                entries = if (kind == UpcomingListKind.LATER) state.laterEntries else state.hiddenEntries,
                rowsById = state.rowsById,
                isUnlocked = isUnlocked,
                today = today,
                onDismiss = onDismissFullList,
                onOpenObligation = onOpenObligation,
            )
        }
    }
    DSExamplePrompt(question = exampleQuestion, onDismiss = onDismissExample, onKeep = onDismissExample)
}

private fun upcomingToolbarActions(
    showUnlock: Boolean,
    hasHidden: Boolean,
    onAdd: () -> Unit,
    onUnlock: () -> Unit,
    onShowHidden: () -> Unit,
): List<DSMoreAction> {
    val actions = mutableListOf<DSMoreAction>()
    if (UPCOMING_OFFERS_NEW_DEADLINE) {
        actions += DSMoreAction("add", Word.app("Adaugă un termen").written(), DSSymbol.ADD, onClick = onAdd)
    }
    if (showUnlock) {
        actions += DSMoreAction("unlock", Word.app("Deblochează").written(), DSSymbol.LOCK, onClick = onUnlock)
    }
    if (hasHidden) {
        actions += DSMoreAction("hidden", Word.app("Amânate").written(), DSSymbol.SOON, onClick = onShowHidden)
    }
    return actions
}
