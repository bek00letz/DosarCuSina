package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.Word
import java.time.ZoneId

/** The text shown in a system notification for one [PlannedReminder], plus its deep-link path. */
data class ReminderMessage(
    val title: String,
    val body: String,
    val routePath: String,
)

/**
 * Formats [PlannedReminder] titles, bodies, and routes from the shared string catalogs, matching
 * iOS `ReminderPlanner` (`ios/DosarCuSina/Services/Reminders/ReminderPlanner.swift` lines 216–379).
 */
object ReminderCopy {
    fun describe(
        reminder: PlannedReminder,
        deadline: DeadlineSnapshot?,
        zone: ZoneId,
    ): ReminderMessage {
        if (reminder.purpose == ReminderPurpose.CONTINUE || deadline == null) {
            return ReminderMessage(
                title = Word.app("Deschide Dosar cu Șină o clipă").written(),
                body = Word.app("Ca să-ți amintesc în continuare de termene, deschide aplicația.").written(),
                routePath = "dosarcusina://upcoming",
            )
        }
        val fireDay = CalendarDay.of(reminder.fireAt, zone)
        val rule = deadline.urgencyRule
        val cutoff = rule.travelCutoff(deadline.dueDay)?.takeIf { fireDay <= it }
        val isSensitive = reminder.isProtected || deadline.isSensitive
        val route = "dosarcusina://obligation/${deadline.id.toString().lowercase()}"
        if (isSensitive) {
            // Said from what the reminder carries, as when its deadline can't be read: one rule for both.
            val carried = reminder.copy(
                obligationId = deadline.id,
                cycle = deadline.dueDay,
                duePrecision = deadline.duePrecision,
                travelCutoff = rule.travelCutoff(deadline.dueDay),
            )
            return withoutItsDeadline(carried, zone)
        }
        if (cutoff != null) return describeTravel(deadline, fireDay, cutoff, route)
        val daysBefore = fireDay.daysTo(deadline.dueDay)
        val byMonth = deadline.duePrecision == DuePrecision.MONTH && daysBefore >= 0
        val title = when {
            // Still within the grace the person accepts, so the follow-up stays calm.
            rule.urgency(deadline.dueDay, fireDay) == AttentionUrgency.WITHIN_GRACE ->
                Word.app("Încă de făcut: %@", Word.text(deadline.title)).written()
            byMonth -> monthTitle(deadline.title, deadline.dueDay, fireDay)
            else -> specificTitle(deadline.title, daysBefore, fireDay)
        }
        val body = dueBody(deadline.dueDay, deadline.duePrecision, deadline.sectionName)
        return ReminderMessage(title = title, body = body, routePath = route)
    }

    /**
     * A deadline known only by its month ([DuePrecision.MONTH]), by its month as the person reads it
     * on [day]: „Luna aceasta: Trusă medicală”, „Luna viitoare: Trusă medicală”, further ahead
     * „În mai 2028: Trusă medicală”. Never a count of days to a last day nobody printed.
     */
    internal fun monthTitle(title: String, due: CalendarDay, day: CalendarDay): String =
        when (DueMonth.of(due, day)) {
            DueMonth.THIS -> Word.app("Luna aceasta: %@", Word.text(title)).written()
            DueMonth.NEXT -> Word.app("Luna viitoare: %@", Word.text(title)).written()
            DueMonth.LATER -> Word.app("În %@: %@", Word.text(DosarFormat.monthYear(due)), Word.text(title)).written()
        }

    /** The same for a protected category, naming nothing: „Ai un termen luna aceasta”. */
    internal fun genericMonthTitle(due: CalendarDay, day: CalendarDay): String = when (DueMonth.of(due, day)) {
        DueMonth.THIS -> Word.app("Ai un termen luna aceasta").written()
        DueMonth.NEXT -> Word.app("Ai un termen luna viitoare").written()
        DueMonth.LATER -> Word.app("Ai un termen în %@", Word.text(DosarFormat.monthYear(due))).written()
    }

    /** Which month a month-only deadline falls in, read on a day: its own (or one gone by), the next, or later. */
    internal enum class DueMonth {
        THIS,
        NEXT,
        LATER,
        ;

        companion object {
            fun of(due: CalendarDay, day: CalendarDay): DueMonth {
                val thisMonth = day.firstDayOfMonth
                val dueMonth = due.firstDayOfMonth
                return when {
                    dueMonth <= thisMonth -> THIS
                    dueMonth == thisMonth.addingMonths(1) -> NEXT
                    else -> LATER
                }
            }
        }
    }

    /**
     * A reminder's body: „VW Golf · până pe 7 noiembrie”, or for a deadline known only by its month
     * „VW Golf · până la sfârșitul lui mai 2028”, good through the month's last day.
     */
    internal fun dueBody(due: CalendarDay, precision: DuePrecision, sectionName: String?): String {
        val named = sectionName?.takeIf { it.isNotBlank() }
        return when (precision) {
            DuePrecision.DAY -> {
                val dueText = DosarFormat.dayMonth(due, precision)
                if (named != null) {
                    Word.app("%@ · până pe %@", Word.text(named), Word.text(dueText)).written()
                } else {
                    Word.app("Până pe %@", Word.text(dueText)).written()
                }
            }
            DuePrecision.MONTH -> {
                val month = DosarFormat.monthYear(due)
                if (named != null) {
                    Word.app("%@ · până la sfârșitul lui %@", Word.text(named), Word.text(month)).written()
                } else {
                    Word.app("Până la sfârșitul lui %@", Word.text(month)).written()
                }
            }
        }
    }

    /**
     * A locked category's words, naming nothing, from what the reminder carries alone: what a locked
     * category's reminder says, and what one says when its deadline can't be read as it fires (the
     * binder didn't open), so nothing a later change renamed or locked can show. Its day is said as
     * its page says it: the last day good for travel while that is ahead, by its month for a
     * deadline known only by its month, else by the days to its cycle. One with no deadline or
     * cycle says what [describe] says of it.
     */
    fun withoutItsDeadline(reminder: PlannedReminder, zone: ZoneId): ReminderMessage {
        val cycle = reminder.cycle
        val id = reminder.obligationId
        if (reminder.purpose == ReminderPurpose.CONTINUE || cycle == null || id == null) {
            return describe(reminder, null, zone)
        }
        val fireDay = CalendarDay.of(reminder.fireAt, zone)
        val cutoff = reminder.travelCutoff?.takeIf { fireDay <= it }
        val daysBefore = fireDay.daysTo(cycle)
        val title = when {
            cutoff != null -> genericTravelTitle(fireDay.daysTo(cutoff), fireDay)
            reminder.duePrecision == DuePrecision.MONTH && daysBefore >= 0 -> genericMonthTitle(cycle, fireDay)
            else -> genericTitle(daysBefore, fireDay)
        }
        return ReminderMessage(
            title = title,
            body = Word.app("Deschide Dosar cu Șină pentru detalii.").written(),
            routePath = "dosarcusina://obligation/${id.toString().lowercase()}",
        )
    }

    private fun describeTravel(
        deadline: DeadlineSnapshot,
        fireDay: CalendarDay,
        cutoff: CalendarDay,
        route: String,
    ): ReminderMessage {
        val title = travelTitle(deadline.title, fireDay.daysTo(cutoff), fireDay)
        val cutoffText = DosarFormat.dayMonth(cutoff)
        val sectionName = deadline.sectionName?.takeIf { it.isNotBlank() }
        val body = if (sectionName != null) {
            Word.app("%@ · bun de călătorit până pe %@", Word.text(sectionName), Word.text(cutoffText)).written()
        } else {
            Word.app("Bun de călătorit până pe %@", Word.text(cutoffText)).written()
        }
        return ReminderMessage(title = title, body = body, routePath = route)
    }

    internal fun specificTitle(title: String, daysBefore: Int, fireDay: CalendarDay): String = when {
        daysBefore < 0 -> Word.app("Depășit: %@", Word.text(title)).written()
        daysBefore == 0 -> Word.app("Azi: %@", Word.text(title)).written()
        daysBefore == 1 -> Word.app("Mâine: %@", Word.text(title)).written()
        else -> {
            val phrase = DurationWording.inside(DurationWording.distance(daysBefore, fireDay), startsSentence = true)
            Word.app("%@: %@", Word.text(phrase), Word.text(title)).written()
        }
    }

    internal fun travelTitle(title: String, daysBefore: Int, fireDay: CalendarDay): String = when {
        daysBefore <= 0 -> Word.app("Azi e ultima zi bună de călătorit: %@", Word.text(title)).written()
        daysBefore == 1 -> Word.app("Mâine e ultima zi bună de călătorit: %@", Word.text(title)).written()
        else -> {
            val phrase = DurationWording.distance(daysBefore, fireDay)
            Word.app("Bun de călătorit încă %@: %@", Word.text(phrase), Word.text(title)).written()
        }
    }

    internal fun genericTravelTitle(daysBefore: Int, fireDay: CalendarDay): String = when {
        daysBefore <= 0 -> Word.app("Azi e ultima zi în care un act e bun de călătorit").written()
        daysBefore == 1 -> Word.app("Mâine e ultima zi în care un act e bun de călătorit").written()
        else -> {
            val phrase = DurationWording.distance(daysBefore, fireDay)
            Word.app("Un act e bun de călătorit încă %@", Word.text(phrase)).written()
        }
    }

    internal fun genericTitle(daysBefore: Int, fireDay: CalendarDay): String = when {
        daysBefore < 0 -> Word.app("Ai un termen depășit").written()
        daysBefore == 0 -> Word.app("Ai un termen azi").written()
        daysBefore == 1 -> Word.app("Ai un termen mâine").written()
        else -> {
            val phrase = DurationWording.inside(DurationWording.distance(daysBefore, fireDay))
            Word.app("Ai un termen %@", Word.text(phrase)).written()
        }
    }
}
