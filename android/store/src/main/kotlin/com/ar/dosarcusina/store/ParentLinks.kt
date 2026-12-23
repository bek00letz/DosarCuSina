package com.ar.dosarcusina.store

import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.ServiceItem
import java.util.UUID

/**
 * Each record a section, a record of history or a document holds keeps the id of the one that
 * holds it beside its link, as the iOS app's `ParentLinks`
 * (ios/DosarCuSina/Services/Persistence/ParentLinks.swift): `Obligation.assetID`,
 * `Attachment.assetID`, `HistoryEntry.assetID`, `MeasurementLog.assetID`, `ServiceItem.entryID`,
 * `AttachmentPage.attachmentID`. A link is a row, which lets go when the row goes; the id stays,
 * so a record left without what held it can go back to a copy of it ([rehome]).
 *
 * The unit of work stamps every held record a step saves ([stamp] over a step), before change
 * times and undo read the step; the rest is pure: the caller reads the rows and writes what these
 * give back.
 */
object ParentLinks {
    /** The names of the ids, in every model that has one. */
    val idNames: Set<String> = setOf("assetID", "entryID", "attachmentID")

    /** Writes the id of what holds it into every held record [step] saves, from its link. */
    internal fun stamp(step: Step) {
        val assets = IdOfRow { row -> step.row(Tables.assets, row)?.id }
        val entries = IdOfRow { row -> step.row(Tables.history, row)?.id }
        val attachments = IdOfRow { row -> step.row(Tables.attachments, row)?.id }
        // What a step takes out is no longer in it, so a holder gone in this step is gone here too.
        val assetHere = HolderIsHere { id -> step.all(Tables.assets).any { it.id == id } }
        val entryHere = HolderIsHere { id -> step.all(Tables.history).any { it.id == id } }
        val attachmentHere = HolderIsHere { id -> step.all(Tables.attachments).any { it.id == id } }
        stamp(step, Tables.obligations) { stamp(it, assets, assetHere) }
        stamp(step, Tables.attachments) { stamp(it, assets, assetHere) }
        stamp(step, Tables.history) { stamp(it, assets, assetHere) }
        stamp(step, Tables.readings) { stamp(it, assets, assetHere) }
        stamp(step, Tables.items) { stamp(it, entries, entryHere) }
        stamp(step, Tables.pages) { stamp(it, attachments, attachmentHere) }
    }

    private fun <R : Any> stamp(step: Step, table: Table<R>, follow: (R) -> R) {
        for (record in step.changes(table).saved) {
            val stamped = follow(record)
            if (stamped !== record) step.update(stamped)
        }
    }

    /** The id of the record a row is: what [stamp] writes from a link. */
    fun interface IdOfRow {
        fun id(row: Long): UUID?
    }

    /**
     * Whether the record [isHere]'s id names is here once the step is saved: a link that let go of
     * what is no longer here (another phone deleted it, or the step takes it out) keeps its id.
     */
    fun interface HolderIsHere {
        fun isHere(id: UUID): Boolean
    }

    // Stamping: every save writes the id of what holds a record from its link, before change
    // times and undo read the step, so an id is never a change of its own. A link that let go of
    // what is no longer here keeps its id, so the record still goes back to a copy with that id or
    // waits for „Recuperate” however often it is saved since, and reads as locked while anything
    // is (its section can't be found); a link the app moved away from what is still here follows.
    // The iOS app's `ParentLinks.stamp` with `holderIsGone`.

    fun stamp(record: Obligation, assets: IdOfRow, isHere: HolderIsHere): Obligation =
        follow(record.assetID, record.asset, assets, isHere)?.let { record.copy(assetID = it.value) } ?: record

    fun stamp(record: Attachment, assets: IdOfRow, isHere: HolderIsHere): Attachment =
        follow(record.assetID, record.asset, assets, isHere)?.let { record.copy(assetID = it.value) } ?: record

    fun stamp(record: HistoryEntry, assets: IdOfRow, isHere: HolderIsHere): HistoryEntry =
        follow(record.assetID, record.asset, assets, isHere)?.let { record.copy(assetID = it.value) } ?: record

    fun stamp(record: MeasurementLog, assets: IdOfRow, isHere: HolderIsHere): MeasurementLog =
        follow(record.assetID, record.asset, assets, isHere)?.let { record.copy(assetID = it.value) } ?: record

    fun stamp(record: ServiceItem, entries: IdOfRow, isHere: HolderIsHere): ServiceItem =
        follow(record.entryID, record.entry, entries, isHere)?.let { record.copy(entryID = it.value) } ?: record

    fun stamp(record: AttachmentPage, attachments: IdOfRow, isHere: HolderIsHere): AttachmentPage =
        follow(record.attachmentID, record.attachment, attachments, isHere)
            ?.let { record.copy(attachmentID = it.value) } ?: record

    /**
     * The id to write when it isn't the one the link names (none for no link), or null when it
     * already is, or when the link let go of what is no longer here.
     */
    private fun follow(id: UUID?, link: Long?, ids: IdOfRow, isHere: HolderIsHere): Holder? {
        val linked = link?.let(ids::id)
        return when {
            linked == id -> null
            linked == null && id != null && !isHere.isHere(id) -> null
            else -> Holder(linked)
        }
    }

    private class Holder(val value: UUID?)

    // Left without what held them

    /** The row of a record with an id here, if there is one. */
    fun interface RowOfId {
        fun row(id: UUID): Long?
    }

    /** Every record whose link let go while its id still names what held it, and what it goes back to. */
    data class Held(
        val obligations: List<Obligation> = emptyList(),
        val attachments: List<Attachment> = emptyList(),
        val history: List<HistoryEntry> = emptyList(),
        val readings: List<MeasurementLog> = emptyList(),
        val items: List<ServiceItem> = emptyList(),
        val pages: List<AttachmentPage> = emptyList(),
    ) {
        val isEmpty: Boolean
            get() = obligations.isEmpty() && attachments.isEmpty() && history.isEmpty() &&
                readings.isEmpty() && items.isEmpty() && pages.isEmpty()

        /** Only the records left without what held them: no link, and an id that names it. */
        fun loose(): Held = Held(
            obligations = obligations.filter { it.asset == null && it.assetID != null },
            attachments = attachments.filter { it.asset == null && it.assetID != null },
            history = history.filter { it.asset == null && it.assetID != null },
            readings = readings.filter { it.asset == null && it.assetID != null },
            items = items.filter { it.entry == null && it.entryID != null },
            pages = pages.filter { it.attachment == null && it.attachmentID != null },
        )
    }

    /**
     * Puts back every record of [records] left without what held it whose holder is here by its
     * id ([assets], [entries], [attachments]: the row of the copy with that id), and gives only
     * the records it put back, to be saved as the app's own step (no change time: the link is
     * what the person last saw). Run at launch and after every change that came from elsewhere,
     * before copies meet (`RecordsMeet`). A record whose holder isn't here stays as it is, for
     * the repair list (`LostRecordsStep`).
     */
    fun rehome(records: Held, assets: RowOfId, entries: RowOfId, attachments: RowOfId): Held {
        val loose = records.loose()
        return Held(
            obligations = loose.obligations.mapNotNull { r -> r.assetID?.let(assets::row)?.let { r.copy(asset = it) } },
            attachments = loose.attachments.mapNotNull { r -> r.assetID?.let(assets::row)?.let { r.copy(asset = it) } },
            history = loose.history.mapNotNull { r -> r.assetID?.let(assets::row)?.let { r.copy(asset = it) } },
            readings = loose.readings.mapNotNull { r -> r.assetID?.let(assets::row)?.let { r.copy(asset = it) } },
            items = loose.items.mapNotNull { r -> r.entryID?.let(entries::row)?.let { r.copy(entry = it) } },
            pages = loose.pages.mapNotNull { r ->
                r.attachmentID?.let(attachments::row)?.let { r.copy(attachment = it) }
            },
        )
    }
}
