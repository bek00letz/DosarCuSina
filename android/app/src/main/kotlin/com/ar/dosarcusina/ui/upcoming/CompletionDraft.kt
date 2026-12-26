package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.catalog.RecurrenceEngine
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.obligations.ObligationActions
import java.math.BigDecimal

/**
 * Editable state and validation for the shaped completion sheet, matching iOS `CompletionDraft`.
 */
data class CompletionDraft(
    val shape: CompletionShape,
    val dueDay: CalendarDay,
    val recurrence: RecurrenceRule,
    val doneDay: CalendarDay,
    val initialDoneDay: CalendarDay = doneDay,
    val costAmount: BigDecimal? = null,
    val costCurrency: String = Money.DEFAULT_CURRENCY,
    val counterReading: Double? = null,
    val newEndDay: CalendarDay? = null,
    val note: String = "",
    /**
     * How exactly the deadline's day is known: a month-only one's new end is picked as a month and
     * kept as its last day, whatever day a paper prints ([DuePrecision.storedDay]).
     */
    val precision: DuePrecision = DuePrecision.DAY,
) {
    /** Whether the person changed anything in the completion sheet. */
    val hasChanges: Boolean
        get() = doneDay != initialDoneDay ||
            costAmount != null ||
            counterReading != null ||
            newEndDay != null ||
            note.isNotBlank()

    /**
     * Whether closing asks for a new expiry/end day ([CompletionShape.asksNewExpiry]) that hasn't
     * been entered yet.
     */
    val lacksNewDay: Boolean
        get() = shape.asksNewExpiry && newEndDay == null

    /**
     * Error message when a chosen [newEndDay] has passed on [today], as a day or as a month
     * ([precision]), or null when valid or blank.
     */
    fun newDayProblem(today: CalendarDay): String? =
        newEndDay?.takeIf { !ObligationActions.continues(it, today, precision) }?.let {
            SaveFailureWording.newDayHasPassed(precision)
        }

    /** Whether the sheet can submit on [today]. */
    fun canSave(today: CalendarDay): Boolean =
        !lacksNewDay && newDayProblem(today) == null

    /** Preview of the next due day when completing on [doneDay] or with [newEndDay]. */
    fun previewNextDue(): CalendarDay? = when {
        shape.replacesDocument -> null
        shape.asksNewExpiry -> newEndDay?.let(precision::storedDay)
        recurrence is RecurrenceRule.Interval ->
            RecurrenceEngine.nextDue(due = dueDay, completedOn = doneDay, rule = recurrence)
                ?.day
                ?.let(precision::storedDay)
        else -> null
    }
}
