package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.kind
import com.ar.dosarcusina.store.obligations.recurrence
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.obligations.urgencyRule
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.reminders
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.ui.dosar.CodeNotice
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.dosar.rememberCodeOffer
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSExpiryBadge
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.RepeatWording
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.LocalShellSheets
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.ScreenLock
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.UnnamedLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import java.util.UUID

/**
 * Deadline detail screen (`Termen`), enforcing [RouteLock.DrawnByItsScreen] behind [ScreenLock].
 */
@Composable
fun ObligationScreen(obligationId: UUID) {
    val router = LocalShellRouter.current
    val saves = rememberScreenSaves()
    val (snap, _) = rememberBinderView(holding = saves.holdsWhatItShowed)
    val obligation = remember(snap, obligationId) {
        snap.all(Tables.obligations).firstOrNull { it.id == obligationId }
    }
    val asset = remember(snap, obligation) { obligation?.asset?.let { snap.row(Tables.assets, it) } }
    // The deadline's one lock: its section's; none for the whole household's; one whose section
    // can't be found is locked while anything of the binder is.
    val lock = remember(snap, obligation) { DosarSnapshotQueries.routeLockFor(obligation, snap) }
    RouteLockGate(lock = lock, inSheet = false, onClose = { router.pop() }, unnamed = UnnamedLock.SECTION) {
        ScreenLock(lock) {
            if (obligation == null) {
                MissingObligationContent(onBack = { router.pop() })
            } else {
                ObligationDetailContent(snap = snap, obligation = obligation, asset = asset, saves = saves)
            }
        }
    }
}

@Composable
private fun ObligationDetailContent(snap: BinderSnapshot, obligation: Obligation, asset: Asset?, saves: ScreenSaves) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val sheets = LocalShellSheets.current
    val toastCenter = LocalToastCenter.current
    val context = LocalContext.current
    val zone = LocalToday.current.zone
    val today = LocalToday.current.day
    val usualMinute = remember(graph) { UpcomingSnapshotBuilder.usualReminderMinute(graph.preferences) }

    val kind = remember(snap, obligation) { DeadlineCategory.completionKind(snap, obligation) }
    val facts = remember(snap, obligation, zone) { DeadlinePageFacts.of(snap, obligation, zone) }
    val requirements = remember(snap, obligation) { ObligationRequirements.list(snap, obligation) }
    val dueDay = remember(obligation, zone) { obligation.dueDay(zone) }
    // How exactly its day is known: a month-only one (a first-aid kit) is written, counted and picked as its month.
    val precision = remember(snap, obligation) { DeadlineCategory.duePrecision(snap, obligation) }
    val showReplacement = remember(snap, obligation, kind.shape) { offersReplacement(snap, obligation, kind.shape) }
    // Which sheet is up, kept in the page's saved state so it comes back when Android makes the page
    // again: „Am rezolvat” with the cycle the page showed as it was tapped.
    var activeModal by rememberSaveable { mutableStateOf<ObligationModal?>(null) }
    var completing by rememberSaveable(stateSaver = CompletionRequest.saver) { mutableStateOf(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val runAction: (String, Boolean, () -> UndoReceipt) -> Unit = { msg, endsPage, block ->
        launchUndoableAction(
            saves, binder, toastCenter, msg, block, AppRoute.Obligation(obligation.id).takeIf { endsPage },
        )
    }
    val actions = buildDetailActions(
        obligation = obligation, asset = asset, context = context, toastCenter = toastCenter,
        onModal = { activeModal = it }, onDelete = { confirmDelete = true },
        onTogglePause = { togglePause(binder.obligations, obligation, runAction) },
        onArchive = {
            runAction(Word.app("Mutat în arhivă").written(), true) { binder.obligations.archive(obligation) }
        },
    )
    ObligationModalsHost(
        obligation, activeModal, completing, confirmDelete, dueDay, precision, today, binder.obligations,
        { activeModal = null }, { completing = null }, { confirmDelete = false }, runAction,
    )
    Column(modifier = Modifier.fillMaxSize()) {
        DSTopBar(
            title = obligation.title,
            onBack = { router.pop() },
            trailing = { DSMoreActionsToolbar(actions, enabled = !saves.isSaving) },
        )
        ObligationDetailBody(
            obligation, asset, dueDay, precision, today, usualMinute, facts, requirements, kind.shape, showReplacement,
            onCompleteClick = { completing = CompletionRequest(obligation.id, dueDay) },
            onResumeClick = {
                val msg = Word.app("Am readus %@ în Urmează.", Word.text(obligation.title)).written()
                runAction(msg, false) { binder.obligations.resume(obligation) }
            },
            onAddReplacement = {
                val holder = holderIdForReplacement(snap, asset, kind.shape.replacement)
                sheets?.present(ShellSheet.AddPersonalDocument(holder))
            },
            onOpenAsset = { asset?.let { router.push(AppRoute.Asset(it.id)) } },
        )
    }
}

@Composable
private fun ObligationDetailBody(
    obligation: Obligation,
    asset: Asset?,
    dueDay: CalendarDay,
    precision: DuePrecision,
    today: CalendarDay,
    usualMinute: Int,
    facts: DeadlinePageFacts,
    requirements: List<RequirementStatus>,
    shape: CompletionShape,
    showReplacementCard: Boolean,
    onCompleteClick: () -> Unit,
    onResumeClick: () -> Unit,
    onAddReplacement: () -> Unit,
    onOpenAsset: () -> Unit,
) {
    val isPaused = obligation.status == ObligationStatus.PAUSED
    val isActive = obligation.status == ObligationStatus.ACTIVE
    if (isActive || isPaused) {
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = if (isPaused) Word.app("Pornește din nou").written()
                    else CompletionWording.actionTitle(shape),
                    onClick = if (isPaused) onResumeClick else onCompleteClick,
                )
            },
        ) { padding ->
            ObligationDetailSections(
                padding, obligation, asset, dueDay, precision, today, usualMinute,
                facts, requirements, shape, showReplacementCard, onAddReplacement, onOpenAsset,
            )
        }
    } else {
        ObligationDetailSections(
            PaddingValues(), obligation, asset, dueDay, precision, today, usualMinute,
            facts, requirements, shape, showReplacementCard, onAddReplacement, onOpenAsset,
        )
    }
}

@Composable
private fun ObligationDetailSections(
    padding: PaddingValues,
    obligation: Obligation,
    asset: Asset?,
    dueDay: CalendarDay,
    precision: DuePrecision,
    today: CalendarDay,
    usualMinute: Int,
    facts: DeadlinePageFacts,
    requirements: List<RequirementStatus>,
    shape: CompletionShape,
    showReplacementCard: Boolean,
    onAddReplacement: () -> Unit,
    onOpenAsset: () -> Unit,
) {
    DSCenteredScroll(modifier = Modifier.padding(padding)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            ObligationHeaderCard(obligation, asset, dueDay, precision, today, shape)
            if (showReplacementCard) DocumentReplacementCard(onAddNewDocument = onAddReplacement)
            // How it repeats and when it reminds: while it runs, as on the iPhone.
            if (obligation.status == ObligationStatus.ACTIVE) {
                ObligationScheduleCard(obligation = obligation, precision = precision, usualMinute = usualMinute)
            }
            facts.lastCompletion?.let { LastCompletionCard(it) }
            PolicyAndDocumentsCard(facts = facts)
            ObligationRequirementsCard(items = requirements)
            if (asset != null) LinkedSectionCard(asset = asset, onOpenAsset = onOpenAsset)
        }
    }
}

@Composable
private fun ObligationHeaderCard(
    obligation: Obligation,
    asset: Asset?,
    dueDay: CalendarDay,
    precision: DuePrecision,
    today: CalendarDay,
    shape: CompletionShape,
) {
    val rule = obligation.urgencyRule(LocalToday.current.zone, precision)
    val travelLines = DueWording.travelLines(dueDay, rule, today)
    val snoozedUntil = obligation.snoozedUntil?.takeIf { it > today }
    val note = obligation.notes?.takeIf { it.isNotBlank() && !shape.replacesDocument }
    val place = remember(obligation, asset) { CodePlace.DeadlineNote(obligation, asset) }
    val holdsCode = rememberCodeOffer(place) != null
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            ObligationStatusHeaderBadge(obligation, dueDay, precision, today, rule)
            if (travelLines != null) {
                travelLines.forEach { DSText(it, DSTextStyle.BODY) }
            } else {
                DSText(DueWording.line(obligation.kind, dueDay, today, precision), DSTextStyle.BODY)
            }
            DSText(DueWording.consequence(Consequence.stored(obligation.reminders.consequence)), DSTextStyle.FOOTNOTE)
            if (obligation.status == ObligationStatus.PAUSED) {
                DSNotice(DSNoticeKind.INFO, Word.app("Nu-ți mai amintesc de el până îl pornești din nou.").written())
            }
            snoozedUntil?.let { until ->
                DSNotice(
                    DSNoticeKind.INFO,
                    Word.app("Amânat. Îți amintesc din nou pe %@.", Word.text(DosarFormat.longDay(until))).written(),
                )
            }
            if (note != null || holdsCode) {
                Column {
                    note?.let { DSText(it, DSTextStyle.SUBHEADLINE) }
                    CodeNotice(place, Modifier.padding(top = DSSpace.s))
                }
            }
        }
    }
}

@Composable
private fun ObligationStatusHeaderBadge(
    obligation: Obligation,
    dueDay: CalendarDay,
    precision: DuePrecision,
    today: CalendarDay,
    rule: UrgencyRule,
) {
    val daysRemaining = today.daysTo(dueDay)
    val urgency = rule.urgency(dueDay, today)
    when (obligation.status) {
        ObligationStatus.ACTIVE -> if (obligation.kind == ObligationKind.RENEWAL) {
            DSExpiryBadge(urgency = urgency, daysRemaining = daysRemaining, today = today)
        } else {
            DSDueBadge(urgency, daysRemaining, today = today, due = dueDay, precision = precision)
        }
        ObligationStatus.PAUSED -> DSStatusBadge(DSStatus.SOON, Word.app("Pe pauză").written())
        ObligationStatus.DONE -> DSStatusBadge(DSStatus.DONE, Word.app("Rezolvat").written())
        ObligationStatus.ARCHIVED -> DSStatusBadge(DSStatus.DONE, Word.app("Arhivat").written())
    }
}

@Composable
private fun ObligationScheduleCard(obligation: Obligation, precision: DuePrecision, usualMinute: Int) {
    val spring = obligation.reminderMinuteOfDay?.let { ReminderWording.springForward(it) }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Cum se repetă și când te anunț").written())
        // Notifications turned off say so here, with the way to turn them on.
        ReminderPermissionNotice()
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSText(RepeatWording.sentence(obligation.recurrence), DSTextStyle.BODY)
                DSText(
                    ReminderWording.sentence(
                        obligation.reminders, obligation.reminderMinuteOfDay, usualMinute, precision,
                    ),
                    DSTextStyle.SUBHEADLINE,
                )
                spring?.let { DSText(it, DSTextStyle.FOOTNOTE) }
            }
        }
    }
}

@Composable
private fun LastCompletionCard(last: DeadlinePageFacts.LastCompletion) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Data trecută").written())
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                DSText(last.dateText, DSTextStyle.HEADLINE)
                last.detailText?.let { DSText(it, DSTextStyle.SUBHEADLINE) }
                last.noteText?.let { DSText(it, DSTextStyle.BODY) }
            }
        }
    }
}

@Composable
private fun PolicyAndDocumentsCard(facts: DeadlinePageFacts) {
    if (facts.policyRows.isEmpty() && facts.documents.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = facts.cardTitle)
        DSCard {
            facts.policyRows.forEachIndexed { idx, row ->
                if (idx > 0) DSRowSeparator()
                when {
                    row.phoneNumber != null -> DSActionValueRow(row.label, row.value, DSValueAction.CALL)
                    row.label == Word.app("Număr poliță").written() ->
                        DSActionValueRow(row.label, row.value, DSValueAction.COPY)
                    else -> DSReadOnlyValueRow(row.label, row.value)
                }
            }
            facts.documents.forEachIndexed { idx, doc ->
                if (facts.policyRows.isNotEmpty() || idx > 0) DSRowSeparator()
                DSListRow(title = doc.title, subtitle = doc.subtitle, symbol = DSSymbol.DOCUMENT)
            }
        }
    }
}

@Composable
private fun LinkedSectionCard(asset: Asset, onOpenAsset: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Secțiunea").written())
        DSCard {
            SectionRowGate(asset = asset) {
                DSListRow(
                    title = asset.name,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onOpenAsset),
                )
            }
        }
    }
}
