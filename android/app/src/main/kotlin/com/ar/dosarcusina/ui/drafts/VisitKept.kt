package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.DraftReader
import com.ar.dosarcusina.app.drafts.draftWords
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.ui.add.VisitProviderChoice
import com.ar.dosarcusina.ui.dosar.VisitProviderTyped
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.util.UUID

/** Who did a visit, as its draft keeps it: a firm of the binder by its id, or a name typed or read. */
internal data class VisitProviderKept(val id: UUID?, val isNew: Boolean, val name: String, val taxId: String) {
    fun masked() = copy(name = draftWords(name), taxId = draftWords(taxId))

    /** The form's own again; a firm that left the binder meanwhile is none. */
    fun puttingBack(providers: List<Provider>): VisitProviderTyped {
        val existing = id?.let { kept -> providers.firstOrNull { it.id == kept } }
        val choice = when {
            isNew -> VisitProviderChoice.NewNamed
            existing != null -> VisitProviderChoice.Existing(existing)
            else -> VisitProviderChoice.None
        }
        return VisitProviderTyped(choice, name, taxId)
    }

    companion object {
        fun of(typed: VisitProviderTyped) = VisitProviderKept(
            id = (typed.choice as? VisitProviderChoice.Existing)?.provider?.id,
            isNew = typed.choice is VisitProviderChoice.NewNamed,
            name = typed.newName,
            taxId = typed.newTaxId,
        )
    }
}

/**
 * What the visit form keeps in a draft, as the iOS app's `VisitFormDraft`: everything it holds, who did it,
 * and what its paper was read as. What it says of a paper or a provider being there
 * ([VisitDraft.hasPaper], [VisitDraft.hasProvider]) the form works out again.
 */
internal data class VisitKept(val draft: VisitDraft, val provider: VisitProviderKept, val paper: PaperKept?) {
    /** As kept: a visit holds no code; its words with card numbers masked, as a save masks them. */
    fun kept(): DraftKept<VisitKept> = DraftKept(
        copy(
            draft = draft.copy(
                note = draftWords(draft.note),
                parts = draft.parts.mapValues { (_, part) -> part.copy(brand = draftWords(part.brand)) },
                extras = draft.extras.map { it.copy(name = draftWords(it.name)) },
                reference = draft.reference?.let(::draftWords),
            ),
            provider = provider.masked(),
        ),
    )

    companion object {
        private const val DATE = "date"
        private const val TICKED = "ticked"
        private const val PARTS = "parts"
        private const val ROWS = "rows"
        private const val NAME = "name"
        private const val COST = "cost"
        private const val BRAND = "brand"
        private const val ODOMETER = "odometer"
        private const val ODOMETER_FROM_PAPER = "odometerFromPaper"
        private const val TOTAL = "total"
        private const val CURRENCY = "currency"
        private const val NOTE = "note"
        private const val RATING = "rating"
        private const val REFERENCE = "reference"
        private const val PROVIDER = "provider"
        private const val PROVIDER_ID = "id"
        private const val PROVIDER_IS_NEW = "isNew"
        private const val PROVIDER_TAX_ID = "taxID"
        private const val PAPER = "paper"

        fun of(draft: VisitDraft, provider: VisitProviderTyped, paper: PaperKept?): VisitKept =
            VisitKept(draft.copy(hasPaper = false, hasProvider = false), VisitProviderKept.of(provider), paper)

        private fun costed(cost: BigDecimal?, text: String, words: String): JsonObject = buildJsonObject {
            put(COST, cost?.toPlainString())
            put(text, words)
        }

        private fun json(provider: VisitProviderKept): JsonObject = buildJsonObject {
            put(PROVIDER_ID, provider.id?.toString())
            put(PROVIDER_IS_NEW, provider.isNew)
            put(NAME, provider.name)
            put(PROVIDER_TAX_ID, provider.taxId)
        }

        private fun json(kept: VisitKept): JsonObject = buildJsonObject {
            val draft = kept.draft
            put(DATE, MachineText.moment(draft.date))
            put(TICKED, JsonArray(draft.ticked.map(::JsonPrimitive)))
            put(PARTS, JsonObject(draft.parts.mapValues { (_, part) -> costed(part.cost, BRAND, part.brand) }))
            put(ROWS, JsonArray(draft.extras.map { costed(it.cost, NAME, it.name) }))
            put(ODOMETER, draft.odometer)
            put(ODOMETER_FROM_PAPER, draft.odometerSource == ReadingSource.DOCUMENT)
            put(TOTAL, draft.total?.toPlainString())
            put(CURRENCY, draft.currency)
            put(NOTE, draft.note)
            put(RATING, draft.rating)
            put(REFERENCE, draft.reference)
            put(PROVIDER, json(kept.provider))
            kept.paper?.let { put(PAPER, it.toJson()) }
        }

        private fun provider(read: DraftReader?) = VisitProviderKept(
            id = read?.text(PROVIDER_ID)?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            isNew = read?.flag(PROVIDER_IS_NEW) ?: false,
            name = read?.text(NAME).orEmpty(),
            taxId = read?.text(PROVIDER_TAX_ID).orEmpty(),
        )

        private fun visit(read: DraftReader): VisitDraft? = read.moment(DATE)?.let { date ->
            VisitDraft(
                date = date,
                ticked = read.texts(TICKED),
                parts = read.children(PARTS)
                    .mapValues { (_, part) -> VisitDraft.Part(part.decimal(COST), part.text(BRAND).orEmpty()) },
                extras = read.objects(ROWS)
                    .map { VisitDraft.Extra(it.text(NAME).orEmpty(), it.decimal(COST)) },
                odometer = read.number(ODOMETER),
                odometerSource =
                    if (read.flag(ODOMETER_FROM_PAPER)) ReadingSource.DOCUMENT else ReadingSource.PERSON,
                total = read.decimal(TOTAL),
                currency = read.text(CURRENCY) ?: Money.DEFAULT_CURRENCY,
                note = read.text(NOTE).orEmpty(),
                rating = read.int(RATING),
                reference = read.text(REFERENCE),
            )
        }

        val codec = DraftCodec<VisitKept>(
            write = { json(it) },
            read = { read ->
                visit(read)?.let {
                    VisitKept(it, provider(read.child(PROVIDER)), read.child(PAPER)?.let { PaperKept.of(it) })
                }
            },
        )
    }
}
