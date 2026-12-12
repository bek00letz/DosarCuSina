package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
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
        if (cutoff != null && (reminder.purpose == ReminderPurpose.TRAVEL_LEAD || fireDay <= cutoff)) {
            return describeTravel(deadline, fireDay, cutoff, isSensitive, route)
        }
        val daysBefore = fireDay.daysTo(deadline.dueDay)
        if (isSensitive) {
            return ReminderMessage(
                title = genericTitle(daysBefore, fireDay),
                body = Word.app("Deschide Dosar cu Șină pentru detalii.").written(),
                routePath = route,
            )
        }
        val title = if (rule.urgency(deadline.dueDay, fireDay) == AttentionUrgency.WITHIN_GRACE) {
            Word.app("Încă de făcut: %@", Word.text(deadline.title)).written()
        } else {
            specificTitle(deadline.title, daysBefore, fireDay)
        }
        val dueText = DosarFormat.dayMonth(deadline.dueDay)
        val sectionName = deadline.sectionName?.takeIf { it.isNotBlank() }
        val body = if (sectionName != null) {
            Word.app("%@ · până pe %@", Word.text(sectionName), Word.text(dueText)).written()
        } else {
            Word.app("Până pe %@", Word.text(dueText)).written()
        }
        return ReminderMessage(title = title, body = body, routePath = route)
    }

    /**
     * What a reminder says when its deadline can't be read as it fires (the binder didn't open): a
     * locked category's generic words about its cycle, never a name, so nothing a later change
     * renamed or locked can show. One with no deadline or cycle says what [describe] says of it.
     */
    fun withoutItsDeadline(reminder: PlannedReminder, zone: ZoneId): ReminderMessage {
        val cycle = reminder.cycle
        val id = reminder.obligationId
        if (reminder.purpose == ReminderPurpose.CONTINUE || cycle == null || id == null) {
            return describe(reminder, null, zone)
        }
        val fireDay = CalendarDay.of(reminder.fireAt, zone)
        return ReminderMessage(
            title = genericTitle(fireDay.daysTo(cycle), fireDay),
            body = Word.app("Deschide Dosar cu Șină pentru detalii.").written(),
            routePath = "dosarcusina://obligation/${id.toString().lowercase()}",
        )
    }

    private fun describeTravel(
        deadline: DeadlineSnapshot,
        fireDay: CalendarDay,
        cutoff: CalendarDay,
        isSensitive: Boolean,
        route: String,
    ): ReminderMessage {
        val daysToCutoff = fireDay.daysTo(cutoff)
        val title = if (isSensitive) {
            genericTravelTitle(daysToCutoff, fireDay)
        } else {
            travelTitle(deadline.title, daysToCutoff, fireDay)
        }
        val cutoffText = DosarFormat.dayMonth(cutoff)
        val sectionName = deadline.sectionName?.takeIf { it.isNotBlank() }
        val body = when {
            isSensitive -> Word.app("Deschide Dosar cu Șină pentru detalii.").written()
            sectionName != null ->
                Word.app("%@ · bun de călătorit până pe %@", Word.text(sectionName), Word.text(cutoffText)).written()
            else -> Word.app("Bun de călătorit până pe %@", Word.text(cutoffText)).written()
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
