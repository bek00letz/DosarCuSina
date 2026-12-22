@file:Suppress("TooManyFunctions") // Shared query helpers over BinderSnapshot across Dosar screens.

package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.search.SearchText
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.DocumentSections
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.locks.isLocked
import com.ar.dosarcusina.store.locks.lock
import com.ar.dosarcusina.store.obligations.completion
import com.ar.dosarcusina.store.obligations.cycleReminders
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.duePrecision
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.HouseholdReadings
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.ServiceItem
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.store.sections.SectionPlaces
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.groupsSections
import com.ar.dosarcusina.ui.shell.RouteLock
import java.time.ZoneId
import java.util.UUID

/** Query helpers over an immutable [BinderSnapshot] for Dosar, Section, Document, History and Agenda screens. */
object DosarSnapshotQueries {
    /** Templates deduplicated by key in home order, matching `SectionPlaces.categories`. */
    fun templatesByKey(snap: BinderSnapshot): Map<String, CategoryTemplate> =
        SectionPlaces.categories(snap)

    /** Resolves a section's template or falls back to its built-in definition if available. */
    fun categoryFields(snap: BinderSnapshot, asset: Asset): List<FieldDefinition> {
        val stored = templatesByKey(snap)[asset.templateKey]?.keptSections?.items
        if (!stored.isNullOrEmpty()) return stored.flatMap { it.fields }
        return Catalog.builtIn.definition(asset.templateKey)?.sections?.flatMap { it.fields }.orEmpty()
    }

    fun assetById(snap: BinderSnapshot, id: UUID): Asset? =
        snap.all(Tables.assets).firstOrNull { it.id == id }

    fun childrenOf(snap: BinderSnapshot, asset: Asset): List<Asset> =
        snap.all(Tables.assets).filter { it.parent == asset.pk }

    fun descendantIds(snap: BinderSnapshot, root: Asset): Set<UUID> {
        val childrenByParent = snap.all(Tables.assets).filter { it.parent != null }.groupBy { it.parent }
        val result = HashSet<UUID>()
        val queue = ArrayDeque<Long>()
        queue.add(root.pk)
        while (queue.isNotEmpty()) {
            val pk = queue.removeFirst()
            for (child in childrenByParent[pk].orEmpty()) {
                if (result.add(child.id)) queue.add(child.pk)
            }
        }
        return result
    }

    /** Active & non-archived deadlines mapped to core [DeadlineSnapshot] using [BinderLocks]. */
    fun deadlines(
        snap: BinderSnapshot,
        locks: BinderLocks,
        zone: ZoneId = DosarCalendar.zone(),
    ): List<DeadlineSnapshot> {
        val assets = snap.all(Tables.assets).associateBy { it.pk }
        val byKey = templatesByKey(snap)
        return snap.all(Tables.obligations)
            .filter { it.status != ObligationStatus.ARCHIVED }
            .map { obligation ->
                val asset = obligation.asset?.let(assets::get)
                val template = asset?.let { byKey[it.templateKey] }
                val blueprints = template?.keptBlueprints?.items.orEmpty()
                val shape = obligation.completion(blueprints)
                val sensitive = locks.isLocked(obligation, asset)
                DeadlineSnapshot(
                    id = obligation.id,
                    status = obligation.status,
                    dueDay = obligation.dueDay(zone),
                    snoozedUntil = obligation.snoozedUntil,
                    reminders = obligation.cycleReminders(zone, obligation.duePrecision(blueprints)),
                    reminderMinuteOfDay = obligation.reminderMinuteOfDay,
                    isSensitive = sensitive,
                    isExample = obligation.isExample,
                    cycleKnownSince = obligation.cycleKnownAt,
                    closesInTheApp = !shape.closesOutsideTheApp,
                    title = obligation.title,
                    estimatedCost = obligation.estimatedCostAmount?.let {
                        Money(it, obligation.estimatedCostCurrency ?: Money.DEFAULT_CURRENCY)
                    },
                    sectionId = asset?.id,
                    sectionName = asset?.name,
                    sectionIsGone = obligation.lock(asset) == RecordLock.UnknownSection,
                    symbol = asset?.symbolOverride ?: template?.symbol ?: "checklist",
                    tint = asset?.tintOverrideRaw ?: template?.tintRaw ?: "gray",
                    kind = obligation.kindRaw,
                )
            }
    }

    fun obligationsOf(snap: BinderSnapshot, asset: Asset, zone: ZoneId = DosarCalendar.zone()): List<Obligation> =
        snap.all(Tables.obligations)
            .filter { it.asset == asset.pk && it.status != ObligationStatus.ARCHIVED }
            .sortedWith(
                compareBy<Obligation> { it.status == ObligationStatus.DONE }
                    .thenBy { it.dueDay(zone) },
            )

    fun documentSections(snap: BinderSnapshot): DocumentSections = DocumentSections(
        assets = snap.all(Tables.assets),
        obligations = snap.all(Tables.obligations),
        entries = snap.all(Tables.history),
        items = snap.all(Tables.items),
        readings = snap.all(Tables.readings),
    )

    fun routeLockFor(attachment: Attachment, snap: BinderSnapshot, locks: BinderLocks): RouteLock =
        locks.lock(attachment, documentSections(snap)).route

    /**
     * The lock a deadline's page and its sheets are behind ([lock]): its section's; none for a deadline
     * of the whole household's; [RouteLock.UnknownSection] for one whose section can't be found, or
     * one that isn't here any more.
     */
    fun routeLockFor(obligation: Obligation?, snap: BinderSnapshot): RouteLock =
        obligation?.lock(obligation.asset?.let { snap.row(Tables.assets, it) })?.route ?: RouteLock.UnknownSection

    /** The lock a record's page in Istoric and its sheets are behind ([lock]): its section's, else its deadline's. */
    fun routeLockFor(entry: HistoryEntry, snap: BinderSnapshot): RouteLock {
        val deadline = entry.obligation?.let { snap.row(Tables.obligations, it) }
        return entry.lock(
            entry.asset?.let { snap.row(Tables.assets, it) },
            deadline,
            deadline?.asset?.let { snap.row(Tables.assets, it) },
        ).route
    }

    /** A record's lock ([RecordLock]) as the route it is drawn behind. */
    private val RecordLock.route: RouteLock
        get() = when (this) {
            RecordLock.Open -> RouteLock.Open
            is RecordLock.Section -> RouteLock.Section(id)
            RecordLock.UnknownSection -> RouteLock.UnknownSection
        }

    fun routeLockForCategory(templateKey: String, locks: BinderLocks): RouteLock =
        if (locks.isLocked(templateKey)) RouteLock.UnknownSection else RouteLock.Open

    fun pagesOf(snap: BinderSnapshot, attachment: Attachment): List<AttachmentPage> =
        snap.all(Tables.pages)
            .filter { it.attachment == attachment.pk }
            .sortedBy { it.index }

    fun historyOf(snap: BinderSnapshot, asset: Asset): List<HistoryEntry> =
        snap.all(Tables.history)
            .filter { it.asset == asset.pk }
            .sortedByDescending { it.occurredAt }

    fun itemsOf(snap: BinderSnapshot, entry: HistoryEntry): List<ServiceItem> =
        snap.all(Tables.items)
            .filter { it.entry == entry.pk }
            .sortedBy { it.name }

    fun providersOf(snap: BinderSnapshot, entry: HistoryEntry): List<Provider> {
        val providersByPk = snap.all(Tables.providers).associateBy { it.pk }
        return snap.linked(Tables.entryProviders, entry.pk)
            .mapNotNull(providersByPk::get)
            .sortedBy { it.name }
    }

    /** Providers linked to [asset] directly or via any history entry on [asset]. */
    fun providersForSection(snap: BinderSnapshot, asset: Asset): List<Provider> {
        val directPks = snap.linkedTo(Tables.providerAssets, asset.pk).toSet()
        val historyPks = historyOf(snap, asset).flatMap { snap.linked(Tables.entryProviders, it.pk) }.toSet()
        val wanted = directPks + historyPks
        return snap.all(Tables.providers)
            .filter { it.pk in wanted }
            .sortedBy { it.name }
    }

    fun jobsForProvider(snap: BinderSnapshot, provider: Provider): List<HistoryEntry> {
        val pks = snap.linkedTo(Tables.entryProviders, provider.pk).toSet()
        return snap.all(Tables.history)
            .filter { it.pk in pks }
            .sortedByDescending { it.occurredAt }
    }

    fun sectionsForProvider(snap: BinderSnapshot, provider: Provider): List<Asset> {
        val pks = snap.linked(Tables.providerAssets, provider.pk).toSet()
        return snap.all(Tables.assets)
            .filter { it.pk in pks }
            .sortedBy { it.name }
    }

    fun providerRating(snap: BinderSnapshot, provider: Provider): Double? {
        val jobRatings = jobsForProvider(snap, provider).mapNotNull { it.rating }
        return if (jobRatings.isNotEmpty()) jobRatings.average() else provider.manualRating?.toDouble()
    }

    fun attachmentsForEntry(snap: BinderSnapshot, entry: HistoryEntry): List<Attachment> =
        snap.all(Tables.attachments)
            .filter { it.historyEntry == entry.pk }
            .sortedByDescending { it.createdAt }

    fun toCategoryInfo(template: CategoryTemplate): BinderLayout.CategoryInfo = BinderLayout.CategoryInfo(
        key = template.key,
        name = template.name,
        homeOrder = template.homeOrder,
        isOnHome = template.isOnHome,
        behavior = template.behavior,
        groupsSections = template.groupsSections,
        createdAt = template.createdAt,
    )

    fun toSectionInfo(asset: Asset): BinderLayout.SectionInfo = BinderLayout.SectionInfo(
        id = asset.id,
        templateKey = asset.templateKey,
        isTopLevel = asset.parent == null,
        createdAt = asset.createdAt,
    )

    fun latestCounterReading(snap: BinderSnapshot, asset: Asset): Pair<MeasurementLog, MeasurementUnit?>? {
        val fields = categoryFields(snap, asset)
        val unit = HeroMetric.unit(fields) ?: return null
        val latest = HouseholdReadings.counters(snap, asset.pk, unit).flatten().lastOrNull() ?: return null
        return latest to unit
    }

    /** Last logged service/component occurrence on [asset] matching [componentKey]. */
    fun lastComponentOccurrence(
        snap: BinderSnapshot,
        asset: Asset,
        componentKey: String,
    ): ComponentOccurrence? {
        val itemsByEntry = snap.all(Tables.items).filter { it.componentKey == componentKey && it.entry != null }
            .groupBy { it.entry!! }
        val entries = historyOf(snap, asset)
        val currentMetric = HeroMetric.value(asset.keptValues.value, categoryFields(snap, asset))
        for (entry in entries) {
            val matchingItem = itemsByEntry[entry.pk]?.firstOrNull() ?: continue
            val metricSince = if (currentMetric != null && entry.metricReading != null) {
                (currentMetric - entry.metricReading!!).takeIf { it >= 0 }
            } else {
                null
            }
            val cost = matchingItem.costAmount?.let {
                Money(it, matchingItem.currency)
            }
            return ComponentOccurrence(
                componentKey = componentKey,
                date = entry.occurredAt,
                metricSince = metricSince,
                cost = cost,
            )
        }
        return null
    }

    fun matchesQuery(
        provider: Provider,
        sections: List<Asset>,
        query: String,
        tradeTitle: (String) -> String,
    ): Boolean {
        val normalized = SearchText.normalize(query)
        if (normalized.isEmpty()) return true
        val haystack = buildList {
            add(provider.name)
            provider.notes?.let(::add)
            provider.phone?.let(::add)
            provider.trades.map(tradeTitle).forEach(::add)
            sections.forEach { add(it.name) }
        }
        return haystack.any { normalized in SearchText.normalize(it) }
    }

    fun effectiveEntryCost(snap: BinderSnapshot, entry: HistoryEntry): Money? {
        val amount = entry.totalCostAmount
        if (amount != null) {
            return Money(amount, entry.totalCostCurrency ?: Money.DEFAULT_CURRENCY)
        }
        val items = itemsOf(snap, entry)
        val firstCurrency = items.firstOrNull()?.currency ?: Money.DEFAULT_CURRENCY
        val summed = items.mapNotNull { item ->
            item.costAmount?.takeIf { item.currency == firstCurrency }
        }
        return if (summed.isEmpty()) null else Money(summed.reduce { acc, v -> acc.add(v) }, firstCurrency)
    }

    fun assetIsSensitive(snap: BinderSnapshot, asset: Asset, locks: BinderLocks): Boolean =
        locks.isLocked(asset.templateKey) || (asset.templateKey !in templatesByKey(snap) && locks.anySectionLocked)
}

data class ComponentOccurrence(
    val componentKey: String,
    val date: java.time.Instant,
    val metricSince: Double?,
    val cost: Money?,
)

val FieldValue.dayValue: CalendarDay? get() = (this as? FieldValue.Day)?.value

val FieldValue.moneyValue: Money? get() = (this as? FieldValue.Amount)?.value

fun CategoryTemplate?.orderedPockets(): List<SectionPocket> {
    val raw = this?.pocketsRaw?.mapNotNull(SectionPocket::of).orEmpty()
    return if (raw.isEmpty()) SectionPocket.STANDARD else SectionPocket.ordered(raw)
}
