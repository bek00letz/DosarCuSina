@file:Suppress("TooManyFunctions") // Section pockets renderer matching SectionPageLayout and SectionPockets.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.obligations.urgencyRule
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.documentDay
import com.ar.dosarcusina.store.schema.keptComponents
import com.ar.dosarcusina.store.schema.validUntil
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSRowValue
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSeeAllRow
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import java.time.Instant
import java.util.UUID

private const val POCKET_LIMIT = 3

/**
 * A page's pockets. [noticesNote] when the page doesn't draw the section's own note (a document's page): a
 * code in it is then said in Date importante, where it would be kept ([CodeNotice]).
 */
@Suppress("LongParameterList")
@Composable
fun SectionPocketList(
    asset: Asset,
    template: CategoryTemplate?,
    snap: BinderSnapshot,
    locks: BinderLocks,
    pockets: List<SectionPocket>,
    revealed: Set<PagePocket>,
    onAddition: (PocketAddition) -> Unit,
    onSeeAll: (PagePocket) -> Unit,
    onEditFact: (FactRow) -> Unit,
    noticesNote: Boolean = false,
) {
    val holdsNoteNotice = rememberCodeOffer(CodePlace.SectionNote(asset)) != null && noticesNote
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val contents = remember(snap, asset, template, templates, holdsNoteNotice) {
        PocketContents(snap, asset, template, templates, holdsNoteNotice)
    }
    val layout = remember(contents, pockets, revealed) { contents.layout(pockets, revealed) }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xl)) {
        for (pocket in layout.shown) {
            PocketCard(
                pocket = pocket,
                contents = contents,
                locks = locks,
                noticesNote = noticesNote,
                onAdd = { contents.addition(pocket)?.let(onAddition) },
                onSeeAll = { onSeeAll(pocket) },
                onEditFact = onEditFact,
            )
        }
        if (layout.additions.isNotEmpty()) {
            SectionAddMenuCard(layout.additions, onAddition)
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun PocketCard(
    pocket: PagePocket,
    contents: PocketContents,
    locks: BinderLocks,
    noticesNote: Boolean,
    onAdd: () -> Unit,
    onSeeAll: () -> Unit,
    onEditFact: (FactRow) -> Unit,
) {
    val snap = contents.snap
    val asset = contents.asset
    val template = contents.template
    val templates = contents.templates
    val visit = template?.behavior?.visit ?: VisitKind.NONE
    val paperNouns = CategoryPaperNouns.forCategory(template?.behavior?.role)
    val emptyText = when (pocket) {
        is PagePocket.Listed -> PocketWording.emptyLine(pocket.pocket, visit, paperNouns)
        is PagePocket.Category -> PocketWording.categoryEmpty(pocket.name)
    }
    val count: Int? = when (pocket) {
        is PagePocket.Listed -> when (pocket.pocket) {
            SectionPocket.UPCOMING -> DosarSnapshotQueries.obligationsOf(snap, asset).size.takeIf { it > 0 }
            SectionPocket.DOCUMENTS -> {
                val docCount = SectionPapers.personal(snap, asset, templates).size +
                    SectionPapers.listed(snap, asset).size
                docCount.takeIf { it > 0 }
            }
            SectionPocket.HISTORY -> DosarSnapshotQueries.historyOf(snap, asset).size.takeIf { it > 0 }
            SectionPocket.PEOPLE -> DosarSnapshotQueries.providersForSection(snap, asset).size.takeIf { it > 0 }
            else -> null
        }
        is PagePocket.Category ->
            ChildrenPocket.contents(snap, asset, pocket, templates).children.size.takeIf { it > 0 }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(pocket.title(), count = count)
        DSCard(padding = DSSpace.xs) {
            when (pocket) {
                is PagePocket.Listed -> when (pocket.pocket) {
                    SectionPocket.UPCOMING -> UpcomingPocketBody(asset, snap, emptyText, onSeeAll)
                    SectionPocket.TENANTS, SectionPocket.PRODUCTS, SectionPocket.SUBSCRIPTIONS, SectionPocket.PLANTS ->
                        ChildrenPocketBody(snap, asset, pocket, templates, emptyText, onSeeAll)
                    SectionPocket.DOCUMENTS -> DocumentsPocketBody(snap, asset, templates, emptyText, onSeeAll)
                    SectionPocket.HISTORY -> HistoryPocketBody(snap, asset, template, emptyText, onSeeAll)
                    SectionPocket.PEOPLE -> PeoplePocketBody(snap, asset, locks, emptyText, onSeeAll)
                    SectionPocket.MONEY -> MoneyPocketBody(snap, asset, emptyText)
                    SectionPocket.KEY_FACTS ->
                        KeyFactsPocketBody(contents, locks, noticesNote, emptyText, onEditFact)
                }
                is PagePocket.Category -> ChildrenPocketBody(snap, asset, pocket, templates, emptyText, onSeeAll)
            }
            if (pocket !is PagePocket.Listed || pocket.pocket != SectionPocket.MONEY) {
                contents.addition(pocket)?.let { add ->
                    DSRowSeparator()
                    DSListRow(
                        title = add.title(),
                        symbol = add.symbol(),
                        tint = DS.colors.accent,
                        modifier = Modifier.clickable(onClick = onAdd),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpcomingPocketBody(asset: Asset, snap: BinderSnapshot, emptyText: String, onSeeAll: () -> Unit) {
    val router = LocalShellRouter.current
    val items = remember(snap, asset) { DosarSnapshotQueries.obligationsOf(snap, asset) }
    val today = LocalToday.current.day
    if (items.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    items.take(POCKET_LIMIT).forEachIndexed { idx, obligation ->
        if (idx > 0) DSRowSeparator()
        ObligationPocketRow(obligation, snap, today) { router.push(AppRoute.Obligation(obligation.id)) }
    }
    if (items.size > POCKET_LIMIT) {
        DSRowSeparator()
        DSSeeAllRow(count = items.size, modifier = Modifier.clickable(onClick = onSeeAll))
    }
}

@Composable
private fun ChildrenPocketBody(
    snap: BinderSnapshot,
    asset: Asset,
    pocket: PagePocket,
    templates: Map<String, CategoryTemplate>,
    emptyText: String,
    onSeeAll: () -> Unit,
) {
    val router = LocalShellRouter.current
    val contents = remember(snap, asset, pocket, templates) {
        ChildrenPocket.contents(snap, asset, pocket, templates)
    }
    if (contents.children.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    val fields = contents.children.firstOrNull()?.let { DosarSnapshotQueries.categoryFields(snap, it) }.orEmpty()
    contents.children.take(POCKET_LIMIT).forEachIndexed { idx, child ->
        if (idx > 0) DSRowSeparator()
        SectionRowGate(asset = child) {
            ChildAssetRow(child, fields) { router.push(AppRoute.Asset(child.id)) }
        }
    }
    if (contents.children.size > POCKET_LIMIT) {
        DSRowSeparator()
        DSSeeAllRow(count = contents.children.size, modifier = Modifier.clickable(onClick = onSeeAll))
    }
}

@Composable
private fun DocumentsPocketBody(
    snap: BinderSnapshot,
    asset: Asset,
    templates: Map<String, CategoryTemplate>,
    emptyText: String,
    onSeeAll: () -> Unit,
) {
    val router = LocalShellRouter.current
    val personal = remember(snap, asset, templates) { SectionPapers.personal(snap, asset, templates) }
    val listed = remember(snap, asset) { SectionPapers.listed(snap, asset) }
    val archived = remember(snap, asset) { SectionPapers.archived(snap, asset) }
    val total = personal.size + listed.size
    if (total == 0 && archived.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    var drawn = 0
    for (doc in personal.take(POCKET_LIMIT)) {
        if (drawn > 0) DSRowSeparator()
        SectionRowGate(asset = doc) { PersonalDocumentRow(snap, doc) { router.push(AppRoute.Asset(doc.id)) } }
        drawn += 1
    }
    val remaining = (POCKET_LIMIT - drawn).coerceAtLeast(0)
    for (att in listed.take(remaining)) {
        if (drawn > 0) DSRowSeparator()
        AttachmentRow(att) { router.push(AppRoute.Document(att.id)) }
        drawn += 1
    }
    if (total > POCKET_LIMIT || archived.isNotEmpty()) {
        DSRowSeparator()
        DSSeeAllRow(
            count = if (total > POCKET_LIMIT) total else archived.size,
            title = if (total > POCKET_LIMIT) Word.app("Vezi tot").written() else Word.app("Arhivate").written(),
            modifier = Modifier.clickable(onClick = onSeeAll),
        )
    }
}

@Composable
private fun HistoryPocketBody(
    snap: BinderSnapshot,
    asset: Asset,
    template: CategoryTemplate?,
    emptyText: String,
    onSeeAll: () -> Unit,
) {
    val router = LocalShellRouter.current
    val entries = remember(snap, asset) { DosarSnapshotQueries.historyOf(snap, asset) }
    val components = remember(template) { template?.keptComponents?.items.orEmpty() }
    val unit = remember(snap, asset) { HeroMetric.unit(DosarSnapshotQueries.categoryFields(snap, asset)) }
    if (entries.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    entries.take(POCKET_LIMIT).forEachIndexed { idx, entry ->
        if (idx > 0) DSRowSeparator()
        HistoryPocketRow(snap, entry) { router.push(AppRoute.HistoryEntry(entry.id)) }
    }
    for (comp in components.take(POCKET_LIMIT)) {
        val occ = DosarSnapshotQueries.lastComponentOccurrence(snap, asset, comp.key) ?: continue
        DSRowSeparator()
        DSListRow(
            title = comp.name,
            subtitle = SectionWording.componentDetail(occ.metricSince, unit, occ.date, occ.cost),
        )
    }
    if (entries.size > POCKET_LIMIT) {
        DSRowSeparator()
        DSSeeAllRow(count = entries.size, modifier = Modifier.clickable(onClick = onSeeAll))
    }
}

@Composable
private fun PeoplePocketBody(
    snap: BinderSnapshot,
    asset: Asset,
    locks: BinderLocks,
    emptyText: String,
    onSeeAll: () -> Unit,
) {
    val router = LocalShellRouter.current
    val providers = remember(snap, asset) { DosarSnapshotQueries.providersForSection(snap, asset) }
    if (providers.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    providers.take(POCKET_LIMIT).forEachIndexed { idx, provider ->
        if (idx > 0) DSRowSeparator()
        ProviderPocketRow(snap, provider, locks) { router.push(AppRoute.Provider(provider.id)) }
    }
    if (providers.size > POCKET_LIMIT) {
        DSRowSeparator()
        DSSeeAllRow(count = providers.size, modifier = Modifier.clickable(onClick = onSeeAll))
    }
}

@Composable
private fun MoneyPocketBody(snap: BinderSnapshot, asset: Asset, emptyText: String) {
    val fields = remember(snap, asset) { DosarSnapshotQueries.categoryFields(snap, asset) }
    // Read again when the day changes: what a year's money comes to counts from today.
    val today = LocalToday.current
    val rows = remember(snap, asset, fields, today) { MoneyPocket.facts(snap, asset, fields, Instant.now()) }
    if (rows.isEmpty()) {
        PocketEmptyRow(emptyText)
        return
    }
    rows.forEachIndexed { idx, row ->
        if (idx > 0) DSRowSeparator()
        DSReadOnlyValueRow(
            label = row.label,
            value = row.valueText,
            modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
        )
    }
}

@Composable
private fun KeyFactsPocketBody(
    contents: PocketContents,
    locks: BinderLocks,
    noticesNote: Boolean,
    emptyText: String,
    onEditFact: (FactRow) -> Unit,
) {
    val asset = contents.asset
    val template = contents.template
    val rows = remember(contents) { DocumentPageFacts.keyFactRows(contents.snap, asset, template) }
    val isLockedCategory = locks.isLocked(asset.templateKey)
    val copyKind = DocumentPageFacts.copyKind(
        isPersonalDocument = template?.behavior?.role == Role.PERSONAL_DOCUMENT,
        isLockedCategory = isLockedCategory,
    )
    val aroundNotice = Modifier.padding(horizontal = DSSpace.s, vertical = DSSpace.xs)
    if (rows.isNotEmpty()) {
        KeyFactsRowsList(rows, copyKind, onEditFact) { row ->
            // By its row, so a notice that leaves never passes its words to the next row's.
            row.customId()?.let { id -> key(id) { CodeNotice(CodePlace.Row(asset, id), aroundNotice) } }
        }
    } else if (!contents.holdsNoteNotice) {
        PocketEmptyRow(emptyText)
    }
    if (noticesNote) CodeNotice(CodePlace.SectionNote(asset), aroundNotice)
}

/** The id of a row of the person's own; none for a field's, which isn't one. */
private fun FactRow.customId(): UUID? =
    if (isCustom) runCatching { UUID.fromString(id) }.getOrNull() else null

@Composable
private fun SectionAddMenuCard(additions: List<PocketAddition>, onAdd: (PocketAddition) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(PocketWording.title(SectionPocket.UPCOMING).take(0).let { Word.app("Adaugă…").written() })
        DSCard(padding = DSSpace.xs) {
            additions.forEachIndexed { idx, item ->
                if (idx > 0) DSRowSeparator()
                DSListRow(
                    title = item.title(),
                    subtitle = if (item is PocketAddition.Child && item.pocket is PagePocket.Category) {
                        null
                    } else {
                        item.pocket().title()
                    },
                    symbol = item.symbol(),
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable { onAdd(item) },
                )
            }
        }
    }
}

@Composable
fun ObligationPocketRow(
    obligation: Obligation,
    snap: BinderSnapshot,
    today: com.ar.dosarcusina.core.values.CalendarDay,
    onClick: () -> Unit,
) {
    val due = obligation.dueDay(LocalToday.current.zone)
    // How exactly its day is known: a month-only one is written and counted as its month.
    val precision = remember(snap, obligation) { DeadlineCategory.duePrecision(snap, obligation) }
    val rule = obligation.urgencyRule(LocalToday.current.zone, precision)
    val isDone = obligation.status == ObligationStatus.DONE
    DSListRow(
        title = obligation.title,
        subtitle = DosarFormat.day(due, precision),
        showsChevron = true,
        modifier = Modifier.clickable(onClick = onClick),
        trailing = if (!isDone) {
            { DSDueBadge(rule.urgency(due, today), today.daysTo(due), today = today, due = due, precision = precision) }
        } else {
            null
        },
    )
}

@Composable
fun AttachmentRow(attachment: Attachment, onClick: () -> Unit) {
    val kind = DocumentKind.stored(attachment.kindRaw)
    val title = attachment.title?.takeIf { it.isNotBlank() } ?: PocketWording.documentKindTitle(kind)
    val today = LocalToday.current.day
    val subtitle = attachment.validUntil?.let { PocketWording.validity(it, today) }
        ?: attachment.documentDay?.let { PocketWording.dated(it) }
    DSListRow(
        title = title,
        subtitle = subtitle,
        symbol = PocketWording.documentKindSymbol(kind),
        showsChevron = true,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
fun HistoryPocketRow(snap: BinderSnapshot, entry: HistoryEntry, onClick: () -> Unit) {
    val cost = remember(snap, entry) { DosarSnapshotQueries.effectiveEntryCost(snap, entry) }
    val subtitle = DosarFormat.day(
        com.ar.dosarcusina.core.values.CalendarDay.of(entry.occurredAt, LocalToday.current.zone),
    )
    DSListRow(
        title = entry.title,
        subtitle = subtitle,
        showsChevron = true,
        modifier = Modifier.clickable(onClick = onClick),
        trailing = cost?.let { c -> { DSRowValue(c.formattedCompact()) } },
    )
}

@Composable
private fun PocketEmptyRow(text: String) {
    DSText(
        text = text,
        style = DSTextStyle.SUBHEADLINE,
        color = DS.colors.secondaryLabel,
        modifier = Modifier
            .fillMaxWidth()
            .padding(DSSpace.m),
    )
}
