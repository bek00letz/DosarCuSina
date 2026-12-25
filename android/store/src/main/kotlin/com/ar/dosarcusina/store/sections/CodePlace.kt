package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.text.CodesInText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.locks.isTheHouseholds
import com.ar.dosarcusina.store.locks.lock
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.keptFacts
import java.time.Instant
import java.util.UUID

/**
 * Where a code typed into ordinary text can stand: a note of a section, a deadline, a record in Istoric or
 * a firm, or an ordinary row under Date importante, as the iOS app's `CodePlace`
 * (ios/DosarCuSina/Services/Obligations/AssetActions+Codes.swift). What it holds is read by one rule
 * ([CodesInText], a row's name by [CustomFact.looksLikeCode]), and kept as a „Cod secret” row of its section
 * by [AssetActions.keepCodes]. It holds the records as they were read; [storedIn] reads them again.
 */
sealed interface CodePlace {
    /** The note of a section, or of a personal document. */
    data class SectionNote(val asset: Asset) : CodePlace

    /** A deadline's note, with the deadline's section; none for one of the whole household's ([of]). */
    data class DeadlineNote(val obligation: Obligation, val holder: Asset?) : CodePlace

    /**
     * The note of a record in Istoric, with the section that holds it, its own or its deadline's, and the
     * [deadline] it is of ([of]).
     */
    data class RecordNote(val entry: HistoryEntry, val holder: Asset?, val deadline: Obligation?) : CodePlace

    /** A firm's or a person's note in Agendă, which no section holds. */
    data class FirmNote(val provider: Provider) : CodePlace

    /** A row under Date importante of the section, by its id. */
    data class Row(val asset: Asset, val rowId: UUID) : CodePlace

    /** What the place holds now that could be kept as a code. */
    sealed interface Offer {
        /** Codes inside its text, each with the row it would make. */
        data class InText(val found: List<CodesInText.Found>) : Offer

        /** A row named as a code's („Parolă Wi-Fi”) that isn't kept as one: the whole row becomes one. */
        data class WholeRow(val label: String) : Offer
    }

    /**
     * What the place reads, as an offer was worked out from: its text, and a row's name and whether it is
     * secret. A step taken from an offer changes nothing once the place reads otherwise
     * ([AssetActions.keepCodes]).
     */
    data class Reading(val text: String?, val rowName: String?, val rowIsSecret: Boolean?) {
        /** Never says the text, which may hold a code. */
        override fun toString(): String = "Reading"
    }

    /** Whether it is on an example, where nothing of the person's is kept. */
    val isExample: Boolean
        get() = when (this) {
            is SectionNote -> asset.isExample
            is Row -> asset.isExample
            is DeadlineNote -> obligation.isExample
            is RecordNote -> entry.isExample
            is FirmNote -> provider.isExample
        }

    /**
     * The section a code found here is kept in, a record's by its deadline when it has none of its own (as its
     * lock is read); none where there is none (a deadline of the whole household or its record, a firm), where
     * nothing can be kept and the screen only says so.
     */
    val section: Asset?
        get() = when (this) {
            is SectionNote -> asset
            is Row -> asset
            is DeadlineNote -> holder
            is RecordNote -> holder
            is FirmNote -> null
        }

    /**
     * Whether it is on a deadline or a record whose section can't be found (another phone deleted it, its id
     * still naming it): by the same answer as its lock. It isn't the household's, so nothing is offered until
     * it has a section.
     */
    val isLost: Boolean
        get() = when (this) {
            is DeadlineNote -> obligation.lock(holder) == RecordLock.UnknownSection
            is RecordNote ->
                entry.lock(holder.takeIf { entry.asset != null }, deadline, holder) == RecordLock.UnknownSection
            is SectionNote, is Row, is FirmNote -> false
        }

    /** The row it is, when it is one that is still there. */
    val row: CustomFact?
        get() = (this as? Row)?.let { place -> place.asset.keptFacts.items.firstOrNull { it.id == place.rowId } }

    /** The text read for codes. */
    val text: String?
        get() = when (this) {
            is SectionNote -> asset.notes
            is DeadlineNote -> obligation.notes
            is RecordNote -> entry.note
            is FirmNote -> provider.notes
            is Row -> row?.value
        }

    /** What it reads. */
    val reading: Reading get() = Reading(text, row?.label, row?.isSecret)

    /**
     * What it holds, none when nothing: the one answer the notice, the suggestion and the action read. A
     * secret row, one named as a code's that holds a day, an amount or a phone number, text with no code in
     * it, or one that lost its section ([isLost]) offers nothing.
     */
    val offer: Offer?
        get() {
            val plain = row?.takeIf { !it.isSecret && it.value.isNotBlank() }
            return when {
                isLost || this is Row && plain == null -> null
                plain != null && CustomFact.looksLikeCode(plain.label) && CodesInText.canBeACode(plain.value) ->
                    Offer.WholeRow(plain.label)
                else -> text?.let(CodesInText::find)?.takeIf { it.isNotEmpty() }?.let { Offer.InText(it) }
            }
        }

    /** How many codes it holds. */
    val codeCount: Int
        get() = when (val offer = offer) {
            is Offer.InText -> offer.found.size
            is Offer.WholeRow -> 1
            null -> 0
        }

    /** The id of the record it is on, for a finding's id: never anything of the code. */
    val recordId: UUID
        get() = when (this) {
            is SectionNote -> asset.id
            is Row -> asset.id
            is DeadlineNote -> obligation.id
            is RecordNote -> entry.id
            is FirmNote -> provider.id
        }

    /** When the record it is on last changed: a notice put away comes back once this moves. */
    val changedAt: Instant
        get() = when (this) {
            is SectionNote -> asset.updatedAt
            is Row -> asset.updatedAt
            is DeadlineNote -> obligation.updatedAt
            is RecordNote -> entry.updatedAt
            is FirmNote -> provider.updatedAt
        }

    /**
     * What a place no section holds is called in a suggestion: a deadline's title, a firm's name; a record's by
     * its deadline, when that is the household's, never by its own title (a note's is its first line, which may
     * be the code); nothing when the name holds a code itself.
     */
    val nameOutside: String?
        get() = when (this) {
            is DeadlineNote -> obligation.title
            is FirmNote -> provider.name
            is RecordNote -> deadline?.takeIf { it.isTheHouseholds }?.title
            is SectionNote, is Row -> null
        }?.takeIf { CodesInText.find(it).isEmpty() }

    /** The same place as [view] holds it now; none when its record is gone. */
    fun storedIn(view: BinderView): CodePlace? = when (this) {
        is SectionNote -> view.row(Tables.assets, asset.pk)?.let(::SectionNote)
        is Row -> view.row(Tables.assets, asset.pk)?.let { Row(it, rowId) }
        is DeadlineNote -> view.row(Tables.obligations, obligation.pk)?.let { of(it, view) }
        is RecordNote -> view.row(Tables.history, entry.pk)?.let { of(it, view) }
        is FirmNote -> view.row(Tables.providers, provider.pk)?.let(::FirmNote)
    }

    companion object {
        /** A deadline's note, its section as [view] holds it. */
        fun of(obligation: Obligation, view: BinderView): DeadlineNote =
            DeadlineNote(obligation, obligation.asset?.let { view.row(Tables.assets, it) })

        /** The note of a record in Istoric, its deadline and its section, else its deadline's, as [view] holds them. */
        fun of(entry: HistoryEntry, view: BinderView): RecordNote {
            val deadline = entry.obligation?.let { view.row(Tables.obligations, it) }
            val hasItsOwn = entry.asset != null || entry.assetID != null
            val holder = if (hasItsOwn) entry.asset else deadline?.asset
            return RecordNote(entry, holder?.let { view.row(Tables.assets, it) }, deadline)
        }

        /**
         * Every place of the binder that holds a code, examples left out: each section's note and ordinary
         * rows, then each deadline's and record's note, then each firm's.
         */
        fun holdingCodes(view: BinderView): List<CodePlace> {
            val places = mutableListOf<CodePlace>()
            for (asset in view.all(Tables.assets)) {
                places += SectionNote(asset)
                asset.keptFacts.items.mapTo(places) { Row(asset, it.id) }
            }
            view.all(Tables.obligations).mapTo(places) { of(it, view) }
            view.all(Tables.history).mapTo(places) { of(it, view) }
            view.all(Tables.providers).mapTo(places, ::FirmNote)
            return places.filter { !it.isExample && it.offer != null }
        }
    }
}
