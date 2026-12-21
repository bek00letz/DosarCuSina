package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import java.time.Instant
import java.time.ZoneId

/** A reminder that was shown: which one, and the cycle it was about. */
data class ShownMoment(val identifier: String, val cycle: CalendarDay?)

/** A deadline's reminder to show now for the moments it missed, and the reminders it stands for. */
data class MissedReminder(
    /** The latest moment it missed, worded as of now: its moment is now, its day today. */
    val reminder: PlannedReminder,
    /** Every reminder of the deadline whose moment passed unshown, the latest among them. */
    val passed: Set<String>,
)

/**
 * The reminders whose moment passed while nothing could show them: the phone was off, or forgot its
 * alarms. The iPhone shows a notification whose moment passed while it was off once it starts; an
 * Android alarm that never rang is simply gone, so the app finds them itself, as it plans again.
 *
 * - Only moments after the last time reminders were planned count ([since]): a first plan, or one
 *   after a move to a new phone, has none, so old reminders never come at once.
 * - Only what that plan set: [ReminderPlanner.plan] as it was at [since] (each lead once, the
 *   follow-up, the catch-up, the snooze's end, while the deadline is open and as many as the phone
 *   held), never a moment from before its cycle was known ([DeadlineSnapshot.cycleKnownSince]).
 * - Never one already shown ([shown]), nor one [allows] refuses (its kind of reminder is off).
 * - One per deadline, its latest moment, worded for now: „Azi”, „Depășit” as the day is now.
 */
object MissedReminders {
    fun find(
        deadlines: List<DeadlineSnapshot>,
        since: Instant,
        now: Instant,
        zone: ZoneId,
        defaultMinuteOfDay: Int = ReminderClock.DEFAULT_MINUTE_OF_DAY,
        shown: Set<ShownMoment> = emptySet(),
        allows: (PlannedReminder) -> Boolean = { true },
    ): List<MissedReminder> {
        if (!now.isAfter(since)) return emptyList()
        val byId = deadlines.associateBy { it.id }
        val passed = ReminderPlanner.plan(deadlines, since, zone, defaultMinuteOfDay)
            .filter { reminder ->
                val knownSince = reminder.obligationId?.let(byId::get)?.cycleKnownSince
                reminder.obligationId != null &&
                    !reminder.fireAt.isAfter(now) &&
                    (knownSince == null || reminder.fireAt.isAfter(knownSince)) &&
                    ShownMoment(reminder.identifier, reminder.cycle) !in shown &&
                    allows(reminder)
            }
        return passed
            .groupBy { it.obligationId }
            .map { (_, missed) ->
                val latest = missed.maxWith(ReminderPlanner.BY_TIME)
                MissedReminder(
                    reminder = latest.copy(
                        day = CalendarDay.of(now, zone),
                        fireAt = now,
                        trigger = TriggerParts.of(now, zone),
                    ),
                    passed = missed.map { it.identifier }.toSet(),
                )
            }
            .sortedWith(compareBy(ReminderPlanner.BY_TIME) { it.reminder })
    }
}
