package com.ar.dosarcusina.store.locks

import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.ServiceItem
import java.util.UUID

/**
 * Whether [section]'s category is locked on this phone (the one answer,
 * [CategoryLocks.isSensitive]), given its category's record when the caller has it: the iOS app's
 * `Asset.isSensitive(template:)`.
 */
fun CategoryLocks.isSensitive(section: Asset, template: CategoryTemplate?): Boolean =
    isSensitive(section.templateKey, template)

/** The same answer, from the categories by key: the iOS app's `Asset.isSensitive(among:)`. */
fun CategoryLocks.isSensitive(section: Asset, among: Map<String, CategoryTemplate>): Boolean =
    isSensitive(section.templateKey, among)

/**
 * Whether the deadline [deadline] is locked on this phone, read now: its section's answer. A
 * deadline of the whole household ([isTheHouseholds]) has no lock; one whose section can't be found
 * is locked (locks fail closed; [BinderLocks.isLocked] narrows that to while anything of the binder
 * is). What closing it asks, never a copy kept from earlier.
 */
fun CategoryLocks.isSensitive(
    deadline: Obligation,
    sections: Map<Long, Asset>,
    among: Map<String, CategoryTemplate>,
): Boolean {
    val section = deadline.asset?.let(sections::get)
    return when {
        deadline.isTheHouseholds -> false
        section == null -> true
        else -> isSensitive(section, among)
    }
}

/**
 * Whether [this] is a deadline of the whole household's, which no section holds (a household rule's,
 * a chore of the whole home): one with no section that names none by its id either, never one that
 * has only lost its section ([com.ar.dosarcusina.store.ParentLinks]: its id still names it). The iOS
 * app's `Obligation.isTheHouseholds`.
 */
val Obligation.isTheHouseholds: Boolean get() = asset == null && assetID == null

/**
 * The lock a deadline's page, its sheets and every surface that names it are behind, given its
 * [section] (the row its link names, none when it has no link): its section's; none for a deadline
 * of the whole household's ([isTheHouseholds]); [RecordLock.UnknownSection] for one whose section
 * can't be found, whose own lock can't be known, so it is locked while anything of the binder is
 * (locks fail closed). The iOS app's `Obligation.lock`.
 */
fun Obligation.lock(section: Asset?): RecordLock = when {
    section != null -> RecordLock.Section(section.id)
    isTheHouseholds -> RecordLock.Open
    else -> RecordLock.UnknownSection
}

/**
 * The lock a record in Istoric is behind, given its [section] and its [deadline] with the deadline's
 * section ([deadlineSection]): its section's; [RecordLock.UnknownSection] for one whose section
 * can't be found (its id still names it, or its link names a row that isn't given); with none, its
 * deadline's (a household deadline's completion is open); open for a record of the whole household's
 * with no deadline. The iOS app's `HistoryEntry.lock`.
 */
fun HistoryEntry.lock(section: Asset?, deadline: Obligation?, deadlineSection: Asset?): RecordLock = when {
    section != null -> RecordLock.Section(section.id)
    asset != null || assetID != null -> RecordLock.UnknownSection
    deadline != null -> deadline.lock(deadlineSection)
    else -> RecordLock.Open
}

/** Whether [deadline] is locked on this phone, by its lock ([lock]), its section given as [section]. */
fun BinderLocks.isLocked(deadline: Obligation, section: Asset?): Boolean = isLocked(deadline.lock(section), section)

/**
 * Whether [entry] is locked on this phone, by its lock ([lock]): its own section ([section]), else its
 * [deadline]'s ([deadlineSection]).
 */
fun BinderLocks.isLocked(
    entry: HistoryEntry,
    section: Asset?,
    deadline: Obligation?,
    deadlineSection: Asset?,
): Boolean {
    val lock = entry.lock(section, deadline, deadlineSection)
    return isLocked(lock, section ?: deadlineSection)
}

/**
 * The lock a record's page (a deadline, a record in Istoric, a document) is drawn behind: the pure
 * part of the iOS app's `RouteLock`, which the app's routes take on.
 */
sealed interface RecordLock {
    /** Nothing of a section: a deadline, a record or a paper of the whole household's. */
    data object Open : RecordLock

    /** Behind the lock of the section [id]. */
    data class Section(val id: UUID) : RecordLock

    /** It names nothing that can be found: locked while anything of the binder is (locks fail closed). */
    data object UnknownSection : RecordLock
}

/**
 * The sections documents belong to, from the binder's rows as a screen holds them: the iOS app's
 * `Attachment.sections`. Each row is found by the link the database keeps (its `pk`).
 */
class DocumentSections(
    assets: List<Asset>,
    obligations: List<Obligation>,
    entries: List<HistoryEntry>,
    items: List<ServiceItem>,
    readings: List<MeasurementLog>,
) {
    private val assets = assets.associateBy { it.pk }
    private val obligations = obligations.associateBy { it.pk }
    private val entries = entries.associateBy { it.pk }
    private val items = items.associateBy { it.pk }
    private val readings = readings.associateBy { it.pk }

    /**
     * Every section [document] belongs to, each once: its own, its deadline's, its record's in
     * Istoric (a visit's invoice, a bill), its part's record's and its reading's.
     */
    fun of(document: Attachment): List<Asset> {
        val entryOfPart = document.serviceItem?.let(items::get)?.entry?.let(entries::get)
        val candidates = listOf(
            document.asset,
            document.obligation?.let(obligations::get)?.asset,
            document.historyEntry?.let(entries::get)?.asset,
            entryOfPart?.asset,
            document.measurement?.let(readings::get)?.asset,
        )
        return candidates.mapNotNull { it?.let(assets::get) }.distinctBy { it.id }
    }

    /**
     * Whether a section [document] belongs to can't be found, whatever is locked on this phone: its
     * own, lost when another phone deleted it (its id still names it), or, with no section at all, it
     * isn't the whole household's either ([belongsToTheHousehold]). The iOS app's
     * `Attachment.hasUnknownSection`.
     */
    fun hasUnknownSection(document: Attachment): Boolean {
        val lostItsOwn = document.asset == null && document.assetID != null
        return lostItsOwn || (of(document).isEmpty() && !belongsToTheHousehold(document))
    }

    /**
     * Whether [document] is a paper of the whole household's: what holds it (a deadline, a record in
     * Istoric) is, and it names no section of its own. A deadline or a record that lost its section
     * doesn't open its papers.
     */
    fun belongsToTheHousehold(document: Attachment): Boolean {
        if (document.asset != null || document.assetID != null) return false
        val holders = listOfNotNull(
            document.obligation?.let(obligations::get)?.let(::lockOf),
            document.historyEntry?.let(entries::get)?.let(::lockOf),
        )
        return holders.isNotEmpty() && holders.all { it == RecordLock.Open }
    }

    private fun lockOf(deadline: Obligation): RecordLock = deadline.lock(deadline.asset?.let(assets::get))

    private fun lockOf(entry: HistoryEntry): RecordLock {
        val deadline = entry.obligation?.let(obligations::get)
        return entry.lock(entry.asset?.let(assets::get), deadline, deadline?.asset?.let(assets::get))
    }

    /**
     * The lock [document]'s page is drawn behind, each section answered by [isLocked]: a section
     * that is locked if it has one; [RecordLock.UnknownSection] when it lost its own section (another
     * phone deleted it: its id still names it); else its first section; a paper of the whole
     * household's is open, one that names nothing that can be found is [RecordLock.UnknownSection].
     * The one rule behind [CategoryLocks.lock] and [BinderLocks.lock].
     */
    internal fun lock(document: Attachment, isLocked: (Asset) -> Boolean): RecordLock {
        val belongs = of(document)
        val lockedSection = belongs.firstOrNull(isLocked)
        return when {
            lockedSection != null -> RecordLock.Section(lockedSection.id)
            hasUnknownSection(document) -> RecordLock.UnknownSection
            belongs.isNotEmpty() -> RecordLock.Section(belongs.first().id)
            else -> RecordLock.Open
        }
    }
}

/**
 * The lock [document]'s page is drawn behind, by the one answer for each section it belongs to: a
 * section whose category is locked if it has one (so the page is locked if any of them is), else its
 * first section. A document of the whole household's is open; one that names nothing that can be
 * found is [RecordLock.UnknownSection]. The iOS app's `Attachment.lock(among:)`.
 */
fun CategoryLocks.lock(
    document: Attachment,
    sections: DocumentSections,
    among: Map<String, CategoryTemplate>,
): RecordLock = sections.lock(document) { isSensitive(it, among) }

/** The same lock, each section answered by the whole binder's locks (what search reads, [BinderLocks.isLocked]). */
fun BinderLocks.lock(document: Attachment, sections: DocumentSections): RecordLock =
    sections.lock(document) { isLocked(it.templateKey) }

/**
 * Whether [document] is locked on this phone where it is named away from its page (search), by the
 * lock its page is drawn behind ([lock]): locked when any section it belongs to is; a paper of the
 * whole household's is open; one that names nothing that can be found is locked while anything of
 * the binder is (locks fail closed). The iOS app's `Attachment.isSensitive(among:binder:)`.
 */
fun BinderLocks.isLocked(document: Attachment, sections: DocumentSections): Boolean =
    when (val lock = lock(document, sections)) {
        RecordLock.Open -> false
        is RecordLock.Section ->
            sections.of(document).firstOrNull { it.id == lock.id }?.let { isLocked(it.templateKey) } ?: true
        RecordLock.UnknownSection -> anySectionLocked
    }
