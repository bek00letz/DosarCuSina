package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.draftWords
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.ui.upcoming.CompletionDraft
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal

/**
 * What „Am rezolvat” keeps in a draft, as the iOS app's `CompletionFormDraft`: what was filled in, and what
 * its paper was read as. What the deadline asks for ([CompletionDraft.shape]) is never kept: the sheet knows
 * it when it opens again.
 */
internal data class CompletionKept(
    val doneDay: CalendarDay?,
    val amount: BigDecimal?,
    val currency: String,
    val reading: Double?,
    val newEnd: CalendarDay?,
    val note: String,
    val paper: PaperKept?,
) {
    /** As kept: a completion holds no code; its note with card numbers masked, as a save masks it. */
    fun kept(): DraftKept<CompletionKept> = DraftKept(copy(note = draftWords(note)))

    /** The sheet's own draft again, over [opened], the one it opens with now. */
    fun puttingBack(opened: CompletionDraft): CompletionDraft = opened.copy(
        doneDay = doneDay ?: opened.doneDay,
        costAmount = amount,
        costCurrency = currency,
        counterReading = reading,
        newEndDay = newEnd,
        note = note,
    )

    companion object {
        private const val DONE = "doneDay"
        private const val AMOUNT = "amount"
        private const val CURRENCY = "currency"
        private const val READING = "reading"
        private const val NEW_END = "newEnd"
        private const val NOTE = "note"
        private const val PAPER = "paper"

        fun of(draft: CompletionDraft, paper: PaperKept?): CompletionKept = CompletionKept(
            doneDay = draft.doneDay,
            amount = draft.costAmount,
            currency = draft.costCurrency,
            reading = draft.counterReading,
            newEnd = draft.newEndDay,
            note = draft.note,
            paper = paper,
        )

        val codec = DraftCodec<CompletionKept>(
            write = { draft ->
                buildJsonObject {
                    put(DONE, draft.doneDay?.isoString)
                    put(AMOUNT, draft.amount?.toPlainString())
                    put(CURRENCY, draft.currency)
                    put(READING, draft.reading)
                    put(NEW_END, draft.newEnd?.isoString)
                    put(NOTE, draft.note)
                    draft.paper?.let { put(PAPER, it.toJson()) }
                }
            },
            read = { read ->
                CompletionKept(
                    doneDay = read.day(DONE),
                    amount = read.decimal(AMOUNT),
                    currency = read.text(CURRENCY) ?: Money.DEFAULT_CURRENCY,
                    reading = read.number(READING),
                    newEnd = read.day(NEW_END),
                    note = read.text(NOTE).orEmpty(),
                    paper = read.child(PAPER)?.let { PaperKept.of(it) },
                )
            },
        )
    }
}
