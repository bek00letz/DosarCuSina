package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.text.CodesInText
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.schema.withKeptFacts
import com.ar.dosarcusina.store.security.SecretFields
import com.ar.dosarcusina.store.security.SecretSealer
import java.util.UUID

/** Why a code wasn't kept, as the iOS app's `CodeKeepingError`. */
sealed class CodeKeepingError(message: String) : Exception(message) {
    /** The place has no section to keep a code in (a deadline of the whole household, a firm). */
    class Nowhere : CodeKeepingError("No section holds this note")

    /** It holds no code now. */
    class NothingToKeep : CodeKeepingError("The place holds no code")

    /** It reads otherwise than when it was shown: nothing changes, and what it holds is worked out again. */
    class ChangedSinceShown : CodeKeepingError("The place changed since it was shown")
}

/**
 * How a code typed into ordinary text becomes a „Cod secret” row of its section: the one change behind
 * [AssetActions.keepCodes] and the suggestion for notes saved before
 * ([com.ar.dosarcusina.store.repairs.CodesInNotesStep]), each in its own step.
 */
internal object CodeKeeping {
    /** What stands in a note, or a row's value, where a code was before it was kept. */
    val leftInText: String get() = Word.app("(cod secret)").written()

    /**
     * The section what [place] holds would be kept in, as [view] holds both now; throws why it can't be
     * ([CodeKeepingError]), a place that no longer reads as [shown] among it.
     */
    fun section(place: CodePlace, shown: CodePlace.Reading, view: BinderView): Asset {
        val here = place.storedIn(view)
        val section = here?.section
        val refusal = when {
            here == null -> CodeKeepingError.ChangedSinceShown()
            section == null -> CodeKeepingError.Nowhere()
            here.reading != shown -> CodeKeepingError.ChangedSinceShown()
            here.offer == null -> CodeKeepingError.NothingToKeep()
            else -> null
        }
        if (refusal != null) throw refusal
        return requireNotNull(section)
    }

    /**
     * Keeps what [place] holds in [step], as it reads there: each code found in the text becomes a row
     * named in the text's words and leaves the text, [leftInText] where it stood; a row named as a code's
     * becomes a secret row itself. Rows are sealed with [sealer]. Changes nothing when it holds no code, or
     * no section holds it.
     */
    fun keep(place: CodePlace, step: Step, sealer: SecretSealer) {
        val here = place.storedIn(step) ?: return
        val section = here.section ?: return
        val offer = here.offer ?: return
        val rows = section.keptFacts.items
        val isTheRow = { fact: CustomFact -> here is CodePlace.Row && fact.id == here.rowId }
        val kept = when (offer) {
            is CodePlace.Offer.WholeRow ->
                rows.map { if (isTheRow(it)) it.copy(isSensitive = true, isSecret = true) else it }
            is CodePlace.Offer.InText -> {
                val left = CodesInText.replacing(here.text.orEmpty(), offer.found, leftInText)
                val codes = offer.found.map {
                    CustomFact(UUID.randomUUID(), it.label, it.value, isSensitive = true, isSecret = true)
                }
                writeNote(here, left, step)
                // A row's codes stand right under it; a note's, after every row.
                if (here is CodePlace.Row) {
                    rows.flatMap { if (isTheRow(it)) listOf(it.copy(value = left)) + codes else listOf(it) }
                } else {
                    rows + codes
                }
            }
        }
        // Read again: a section's own note was just written on the same record.
        val stored = requireNotNull(step.row(Tables.assets, section.pk)) { "No section in row ${section.pk}" }
        val sealed = SecretFields.sealingFacts(kept, sealer)
        step.update(stored.withKeptFacts(stored.keptFacts.replacingItems(sealed)))
    }

    /**
     * Writes the note [place] is as [left]. A record that is a note takes its title from its text again,
     * which may have held the code.
     */
    private fun writeNote(place: CodePlace, left: String, step: Step) = when (place) {
        is CodePlace.SectionNote -> step.update(place.asset.copy(notes = left))
        is CodePlace.DeadlineNote -> step.update(place.obligation.copy(notes = left))
        is CodePlace.RecordNote -> {
            val title = HistoryActions.noteTitle(left).takeIf { place.entry.kindRaw == HistoryKind.NOTE.raw }
            step.update(place.entry.copy(note = left, title = title ?: place.entry.title))
        }
        // A row's value is written with the section's rows; a firm's note has no section to keep a code in.
        is CodePlace.Row, is CodePlace.FirmNote -> Unit
    }
}
