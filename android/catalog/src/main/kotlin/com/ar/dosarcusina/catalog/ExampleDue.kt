package com.ar.dosarcusina.catalog

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import kotlinx.serialization.json.JsonObject

/**
 * How a deadline of the example household looks the day the household loads, and how far inside that
 * look its day sits, as the iOS app's `ExampleHousehold.Due`
 * (ios/DosarCuSina/Services/Examples/ExampleHousehold.swift). The day is never a count of days: it is
 * worked out from the deadline's own urgency rule ([UrgencyRule], its reminders' leads in the app's
 * month arithmetic), so no month's length changes how it looks. It is the first of the days the
 * deadline may fall on, counting away from today, on which the rule gives it this look, then
 * [marginDays] more of those days the same way. A deadline may fall on any day, except one that follows
 * dates in the year (a tyre change on 15 April and 1 November), which stays on its own dates
 * ([RecurrenceEngine.nextFixedDate]). One due soon is `marginDays + 1` days ahead whatever the month,
 * one that is late counts back from yesterday, and one due today has no margin.
 */
data class ExampleDue(val looks: AttentionUrgency, val marginDays: Int) {
    /** Late deadlines count back from today; every other look counts forward. */
    private val step: Int
        get() = if (looks == AttentionUrgency.OVERDUE || looks == AttentionUrgency.WITHIN_GRACE) -1 else 1

    /**
     * Its day when the household loads on [today], by [timing], what a deadline of the blueprint is
     * ([Timing.of]). Null when no day it may fall on has this look.
     */
    fun day(today: CalendarDay, timing: Timing): CalendarDay? = when (looks) {
        AttentionUrgency.TODAY -> today.takeIf { marginDays == 0 && timing.fallsOn(it) }
        else -> generateSequence(today.addingDays(step)) { it.addingDays(step) }
            .take(SEARCH_DAYS)
            .filter(timing.fallsOn)
            .dropWhile { timing.rule(it).urgency(it, today) != looks }
            .drop(marginDays)
            .firstOrNull()
    }

    /**
     * What a deadline made from a blueprint is, as far as its look goes: the days it may fall on, and its
     * urgency rule for the cycle due on a day (what the made deadline's `urgencyRule` reads).
     */
    class Timing(val fallsOn: (CalendarDay) -> Boolean, val rule: (CalendarDay) -> UrgencyRule) {
        companion object {
            /** A deadline made from [blueprint] for a section with [values]. */
            fun of(blueprint: ObligationBlueprint, values: FieldValues): Timing {
                val profile = blueprint.remindersFor(values).rule
                val recurrence = blueprint.recurrenceRule
                val dates = (recurrence as? RecurrenceRule.FixedDates)?.dates.orEmpty()
                val fallsOn: (CalendarDay) -> Boolean = if (dates.isEmpty()) {
                    { true }
                } else {
                    { day -> RecurrenceEngine.nextFixedDate(onOrAfter = day, dates = dates) == day }
                }
                return Timing(fallsOn) { due ->
                    profile.forCycle(RecurrenceEngine.cycleStart(due, recurrence), due).urgencyRule
                }
            }
        }
    }

    companion object {
        /**
         * The furthest from today an example's look may begin: three years, past every example
         * deadline's longest reminder. Past it, the deadline keeps the day its blueprint gives.
         */
        const val SEARCH_DAYS = 3 * 366

        /** The look [fields] declare for the deadline [key]; a [CatalogError] when it isn't one. */
        fun read(fields: JsonObject, key: String): ExampleDue {
            val looks = fields.string("looks")
            return ExampleDue(
                looks = AttentionUrgency.entries.firstOrNull { it.stored == looks }
                    ?: throw CatalogError("$key looks $looks, which this build doesn't know"),
                marginDays = fields.int("marginDays"),
            )
        }
    }
}
