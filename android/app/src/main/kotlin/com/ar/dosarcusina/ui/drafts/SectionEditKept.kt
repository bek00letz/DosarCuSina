package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.DraftReader
import com.ar.dosarcusina.app.drafts.draftWords
import com.ar.dosarcusina.archive.SecretRules
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.store.sections.SectionEditStart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a section's or a document's „Editează” keeps in a draft, as the iOS app's `SectionEditDraft`: the
 * name, the values and the note as typed, and what the form started from, so a draft put back days later
 * still lays only the person's changes over what is stored then.
 */
data class SectionEditKept(
    val name: String,
    val values: FieldValues,
    val notes: String,
    val start: SectionEditStart,
) {
    /**
     * The draft as kept: no code (a secret field's value, typed or sealed, in the form or in its start),
     * card numbers masked as a save masks them.
     */
    fun kept(fields: List<FieldDefinition>): DraftKept<SectionEditKept> {
        val typed = SecretRules.stripping(values, fields)
        val started = SecretRules.stripping(start.values, fields)
        // A code was typed when what was left out differs from what the form started with.
        val leftOut = leftOut(values, typed) != leftOut(start.values, started)
        val draft = copy(
            name = draftWords(name),
            values = masked(typed, fields),
            notes = draftWords(notes),
            start = start.copy(values = started),
        )
        return DraftKept(draft, leftOut)
    }

    /**
     * The draft put back over the form as it opened: the codes the form holds (sealed, or a secret field's)
     * stay, since a draft never keeps them.
     */
    fun puttingBack(opened: SectionEditStart, fields: List<FieldDefinition>): SectionEditKept {
        val codes = leftOut(opened.values, SecretRules.stripping(opened.values, fields))
        return copy(
            values = withCodes(values, codes),
            start = start.copy(values = withCodes(start.values, codes)),
        )
    }

    companion object {
        private const val NAME = "name"
        private const val VALUES = "values"
        private const val NOTES = "notes"
        private const val START = "start"

        private fun leftOut(all: FieldValues, kept: FieldValues): Map<String, FieldValue> =
            all.storage.filterKeys { kept[it] == null }

        private fun withCodes(values: FieldValues, codes: Map<String, FieldValue>): FieldValues =
            codes.entries.fold(values) { result, (key, code) ->
                if (result[key] == null) result.with(key, code) else result
            }

        private fun masked(values: FieldValues, fields: List<FieldDefinition>): FieldValues {
            val texts = values.storage.mapNotNull { (key, value) -> value.textValue?.let { key to it } }.toMap()
            val typed = { fields.map { PaymentCardNumbers.TypedField(it.key, it.type) } }
            val changes = PaymentCardNumbers.sanitizing(texts, typed, SecretRules::isSealed)
            val read = values.mappingUnreadable { PaymentCardNumbers.redacting(it, SecretRules::isSealed) }
            return changes.entries.fold(read) { result, (key, text) -> result.with(key, text?.let(FieldValue::Text)) }
        }

        private fun json(name: String, values: FieldValues, notes: String?): JsonObject = buildJsonObject {
            put(NAME, name)
            put(VALUES, values.toJson())
            put(NOTES, notes)
        }

        private fun values(read: DraftReader): FieldValues = read.value(VALUES, FieldValues.codec) ?: FieldValues()

        val codec = DraftCodec<SectionEditKept>(
            write = { draft ->
                val start = draft.start
                JsonObject(
                    json(draft.name, draft.values, draft.notes) +
                        (START to json(start.name, start.values, start.notes)),
                )
            },
            read = { read ->
                read.child(START)?.let { start ->
                    SectionEditKept(
                        name = read.text(NAME).orEmpty(),
                        values = values(read),
                        notes = read.text(NOTES).orEmpty(),
                        start = SectionEditStart(start.text(NAME).orEmpty(), values(start), start.text(NOTES)),
                    )
                }
            },
        )
    }
}
