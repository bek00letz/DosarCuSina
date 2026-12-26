@file:Suppress("TooManyFunctions") // History entry screen and its modular cards.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryDeletion
import com.ar.dosarcusina.store.history.HistoryEntryShape
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.history.isCompletion
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.obligations.completionKind
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.ServiceItem
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExampleBadge
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStarRating
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.UnnamedLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberChosenValue
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.upcoming.HistoryNoteSheet
import java.util.UUID

private const val BULLET = " · "

/** History entry page: shaped headers, items, providers, interactive stars, note editor, attached docs, deletion. */
@Composable
fun HistoryEntryScreen(entryId: UUID) {
    val router = LocalShellRouter.current
    val saves = rememberScreenSaves()
    val (snap, binderLocks) = rememberBinderView(holding = saves.holdsWhatItShowed)
    val entry = remember(snap, entryId) { snap.all(Tables.history).firstOrNull { it.id == entryId } }
    if (entry == null) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = "", onBack = router::pop)
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            )
        }
        return
    }
    val asset = remember(snap, entry.asset) { entry.asset?.let { snap.row(Tables.assets, it) } }
    // Its section's lock, else its deadline's; one whose section can't be found is locked while
    // anything of the binder is; a household deadline's record is open.
    val lock = remember(snap, entry) { DosarSnapshotQueries.routeLockFor(entry, snap) }
    RouteLockGate(lock, unnamed = UnnamedLock.SECTION) {
        HistoryEntryContent(entry, asset, snap, binderLocks, saves)
    }
}

@Suppress("MaxLineLength")
@Composable
private fun HistoryEntryContent(
    entry: HistoryEntry,
    asset: Asset?,
    snap: BinderSnapshot,
    locks: BinderLocks,
    saves: ScreenSaves,
) {
    val binder = LocalOpenBinder.current
    val router = LocalShellRouter.current
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val shape = remember(snap, entry, templates) { pageShape(snap, entry, asset?.let { templates[it.templateKey] }) }
    val people = remember(snap, entry) { DosarSnapshotQueries.providersOf(snap, entry) }
    val items = remember(snap, entry) { DosarSnapshotQueries.itemsOf(snap, entry) }
    val papers = remember(snap, entry) { DosarSnapshotQueries.attachmentsForEntry(snap, entry) }
    val unit = remember(snap, asset) { asset?.let { HeroMetric.unit(DosarSnapshotQueries.categoryFields(snap, it)) } }
    val cost = remember(snap, entry) { DosarSnapshotQueries.effectiveEntryCost(snap, entry) }
    var editingNote by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(title = asset?.name ?: entry.title, onBack = router::pop)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .dsReadableWidth()
                .padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
        ) {
            HistoryHeaderCard(entry, asset, unit, shape, cost)
            HistoryItemsCard(shape, items)
            HistoryProvidersCard(shape, snap, people, locks) { router.push(AppRoute.Provider(it.id)) }
            HistoryRatingCard(entry, shape, people, saves) { errorMessage = it }
            HistoryNoteSection(remember(snap, entry) { CodePlace.of(entry, snap) }) { editingNote = true }
            HistoryPapersCard(papers) { router.push(AppRoute.Document(it.id)) }
            DSSecondaryButton(
                title = Word.app("Șterge din istoric").written(),
                onClick = { confirmingDelete = true },
                symbol = DSSymbol.TRASH,
                role = DSButtonRole.DESTRUCTIVE,
            )
        }
    }

    HistoryEntryOverlays(
        entry = entry, snap = snap, shape = shape, unit = unit,
        editingNote = editingNote, confirmingDelete = confirmingDelete, errorMessage = errorMessage,
        onDismissNote = { editingNote = false },
        onConfirmDelete = {
            confirmingDelete = false
            saves.run(
                SaveKind.ONCE,
                binder,
                save = { binder.history.delete(entry) },
                ends = AppRoute.HistoryEntry(entry.id),
            ) { result -> result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) } }
        },
        onDismissDelete = { confirmingDelete = false },
        onDismissError = { errorMessage = null },
    )
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun HistoryEntryOverlays(
    entry: HistoryEntry,
    snap: BinderSnapshot,
    shape: HistoryEntryShape,
    unit: MeasurementUnit?,
    editingNote: Boolean,
    confirmingDelete: Boolean,
    errorMessage: String?,
    onDismissNote: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onDismissError: () -> Unit,
) {
    DSSheet(visible = editingNote, onDismissRequest = onDismissNote) {
        HistoryNoteSheet(entryId = entry.id, onSaved = onDismissNote)
    }

    val deletionEffect = remember(snap, entry) { HistoryDeletion.of(snap, entry) }
    DSDialog(
        visible = confirmingDelete,
        title = Word.app("Ștergi „%@” din istoric?", Word.text(entry.title)).written(),
        message = HistoryEntryWording.deletionMessage(deletionEffect, shape, unit),
        confirmTitle = Word.app("Șterge").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = onConfirmDelete,
        onDismissRequest = onDismissDelete,
    )

    errorMessage?.let { msg ->
        DSDialog(
            visible = true,
            title = Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written(),
            message = msg,
            confirmTitle = Word.app("Închide").written(),
            onConfirm = onDismissError,
            onDismissRequest = onDismissError,
        )
    }
}

@Composable
private fun HistoryHeaderCard(
    entry: HistoryEntry,
    asset: Asset?,
    unit: MeasurementUnit?,
    shape: HistoryEntryShape,
    cost: Money?,
) {
    DSCard(padding = DSSpace.l) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSText(entry.title, DSTextStyle.TITLE)
            DSText(
                buildDetailsLine(entry, asset, unit),
                DSTextStyle.SUBHEADLINE,
                color = DS.colors.secondaryLabel,
                numeric = true,
            )
            entry.reference?.trim()?.takeIf { it.isNotEmpty() }?.let { ref ->
                DSText(
                    HistoryEntryWording.referenceWords(shape, ref),
                    DSTextStyle.SUBHEADLINE,
                    color = DS.colors.secondaryLabel,
                    numeric = true,
                )
            }
            cost?.let { DSText(it.formatted(), DSTextStyle.DISPLAY, numeric = true) }
            if (entry.isExample) DSExampleBadge()
        }
    }
}

@Composable
private fun HistoryItemsCard(shape: HistoryEntryShape, items: List<ServiceItem>) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(HistoryEntryWording.itemsHeader(shape), count = items.size)
        DSCard(padding = DSSpace.xs) {
            items.forEachIndexed { idx, item ->
                if (idx > 0) DSRowSeparator()
                val label = listOfNotNull(item.name, item.partBrandOrCode).joinToString(BULLET)
                val itemCost = item.costAmount?.let {
                    Money(it, item.currency).formattedCompact()
                }.orEmpty()
                DSReadOnlyValueRow(
                    label = label,
                    value = itemCost,
                    modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
                )
            }
        }
    }
}

@Composable
private fun HistoryProvidersCard(
    shape: HistoryEntryShape,
    snap: BinderSnapshot,
    people: List<Provider>,
    locks: BinderLocks,
    onOpen: (Provider) -> Unit,
) {
    val header = HistoryEntryWording.providerHeader(shape) ?: return
    if (people.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(header)
        DSCard(padding = DSSpace.xs) {
            people.forEachIndexed { idx, person ->
                if (idx > 0) DSRowSeparator()
                ProviderPocketRow(snap, person, locks) { onOpen(person) }
            }
        }
    }
}

@Composable
private fun HistoryRatingCard(
    entry: HistoryEntry,
    shape: HistoryEntryShape,
    people: List<Provider>,
    saves: ScreenSaves,
    onError: (String) -> Unit,
) {
    if (!shape.asksRating(entry.obligation != null, people.isNotEmpty())) return
    val binder = LocalOpenBinder.current
    // The stars chosen show at once and save in order; a failed save puts the stored ones back.
    val stars = rememberChosenValue(entry.rating)
    val onRate = { chosen: Int? ->
        stars.choose(saves, binder, chosen, save = { binder.history.rate(entry, it) }) {
            onError(SaveFailureWording.message(it, formKept = false))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(HistoryEntryWording.ratingHeader(shape))
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                DSStarRating(rating = stars.shown?.toDouble(), onRate = onRate)
                if (people.isNotEmpty()) {
                    DSText(
                        Word.app("Nota intră în stelele celui care a lucrat.").written(),
                        DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryNoteSection(note: CodePlace.RecordNote, onEdit: () -> Unit) {
    val text = note.text?.takeIf { it.isNotBlank() }
    if (text != null) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            DSSectionHeader(Word.app("Note").written())
            DSCard(padding = DSSpace.xs) {
                DSText(text, DSTextStyle.BODY, modifier = Modifier.padding(DSSpace.m))
                CodeNotice(note, Modifier.padding(start = DSSpace.s, end = DSSpace.s, bottom = DSSpace.s))
                DSRowSeparator()
                DSListRow(
                    title = Word.app("Schimbă nota").written(),
                    symbol = DSSymbol.EDIT,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onEdit),
                )
            }
        }
    } else {
        DSSecondaryButton(
            title = Word.app("Adaugă o notă").written(),
            onClick = onEdit,
            symbol = DSSymbol.EDIT,
        )
    }
}

@Composable
private fun HistoryPapersCard(papers: List<Attachment>, onOpen: (Attachment) -> Unit) {
    if (papers.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Acte").written(), count = papers.size)
        DSCard(padding = DSSpace.xs) {
            papers.forEachIndexed { idx, doc ->
                if (idx > 0) DSRowSeparator()
                AttachmentRow(doc) { onOpen(doc) }
            }
        }
    }
}

private fun pageShape(
    snap: BinderSnapshot,
    entry: HistoryEntry,
    template: CategoryTemplate?,
): HistoryEntryShape {
    val visit = template?.behavior?.visit
    val listsParts = VisitForm.listsParts(template)
    val obligation = entry.obligation?.let { snap.row(Tables.obligations, it) }
    if (entry.isCompletion && obligation != null) {
        val blueprints = template?.keptBlueprints?.items.orEmpty()
        return HistoryEntryShape.completing(obligation.completionKind(blueprints), visit, listsParts)
    }
    return HistoryEntryShape.of(HistoryKind.stored(entry.kindRaw) ?: HistoryKind.NOTE, visit, listsParts)
}

private fun buildDetailsLine(
    entry: HistoryEntry,
    asset: Asset?,
    unit: MeasurementUnit?,
): String = buildList {
    add(DosarFormat.longDay(CalendarDay.of(entry.occurredAt, DosarCalendar.zone())))
    entry.metricReading?.let {
        add(UnitWording.written(it, unit, fewestFractionDigits = 0, mostFractionDigits = 0))
    }
    asset?.let { add(it.name) }
}.joinToString(BULLET)
