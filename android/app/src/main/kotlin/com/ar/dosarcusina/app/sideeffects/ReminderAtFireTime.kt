package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderCopy
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.reminders.ReminderPurpose
import com.ar.dosarcusina.core.reminders.TriggerParts
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** What a reminder's alarm carries: which reminder it is, never its words. */
internal data class ReminderAlarm(
    val identifier: String,
    val purpose: ReminderPurpose,
    val obligationId: UUID?,
    /** The cycle it was planned for. */
    val cycle: CalendarDay?,
    val fireAt: Instant,
    val isTimeSensitive: Boolean,
    /** It was a locked category's (or the app was locked) when it was planned. */
    val wasProtected: Boolean,
    val closesInTheApp: Boolean,
    /** How its deadline's day is said, as planned: by its month for one known only by its month. */
    val duePrecision: DuePrecision = DuePrecision.DAY,
    /** Its document's last day good for travel, as planned, when it has one. */
    val travelCutoff: CalendarDay? = null,
)

/**
 * What a reminder says as its alarm fires, from the deadline as the binder has it then: its title
 * now, generic while its category is locked now, nothing once its cycle has closed or
 * moved. The iPhone app gets the same by planning every reminder's words on each pass
 * (`NotificationReconciler`); an alarm here can outlive a pass, so it reads them again itself.
 * It is worded by the moment it shows, not the one it was planned for: alarms are inexact, so the
 * battery saver can hold a 23:45 reminder past midnight, when its „Azi” would name a day gone by.
 */
internal object ReminderAtFireTime {
    /**
     * The reminder to show for [alarm], or null when there is nothing to remind of. [deadlines] are
     * the binder's deadlines now, null when the binder couldn't be read: then it says only a locked
     * category's generic words ([ReminderCopy.withoutItsDeadline]), never a name it carried. It is
     * worded as of [shownAt], the moment it shows ([planned]).
     */
    fun reminder(
        alarm: ReminderAlarm,
        deadlines: List<DeadlineSnapshot>?,
        appLockOn: Boolean,
        zone: ZoneId,
        shownAt: Instant,
    ): Pair<PlannedReminder, ReminderMessage>? {
        val obligationId = alarm.obligationId
        if (obligationId == null) {
            // „Open the app” and the like: about no deadline, so nothing of one to read.
            val isProtected = alarm.wasProtected || OutsideAppLock.protects(appLockOn)
            val planned = planned(alarm, isProtected, alarm.closesInTheApp, zone, shownAt)
            return planned to ReminderCopy.describe(planned, null, zone)
        }
        if (deadlines == null) {
            val planned = planned(alarm, isProtected = true, closesInTheApp = true, zone = zone, shownAt = shownAt)
            return planned to ReminderCopy.withoutItsDeadline(planned, zone)
        }
        val deadline = DeadlineSnapshot.forOutside(deadlines).firstOrNull { it.id == obligationId } ?: return null
        val onItsCycle = alarm.cycle == null || deadline.dueDay == alarm.cycle
        if (deadline.status != ObligationStatus.ACTIVE || !onItsCycle) return null
        val planned = planned(
            alarm.copy(
                cycle = deadline.dueDay,
                duePrecision = deadline.duePrecision,
                travelCutoff = deadline.urgencyRule.travelCutoff(deadline.dueDay),
            ),
            isProtected = deadline.isSensitive || OutsideAppLock.protects(appLockOn),
            closesInTheApp = deadline.closesInTheApp || deadline.isExample,
            zone = zone,
            shownAt = shownAt,
        )
        return planned to ReminderCopy.describe(planned, deadline, zone)
    }

    /**
     * The [PlannedReminder] [alarm] stands for, protected and closing in the app as given, at the
     * moment it shows: [shownAt], or the moment it was planned for when the clock reads earlier (a
     * clock set back), so a reminder is never worded as of a day before the one it was planned for.
     */
    fun planned(
        alarm: ReminderAlarm,
        isProtected: Boolean,
        closesInTheApp: Boolean,
        zone: ZoneId,
        shownAt: Instant,
    ): PlannedReminder {
        val at = maxOf(alarm.fireAt, shownAt)
        return PlannedReminder(
            identifier = alarm.identifier,
            purpose = alarm.purpose,
            obligationId = alarm.obligationId,
            cycle = alarm.cycle,
            day = CalendarDay.of(at, zone),
            fireAt = at,
            trigger = TriggerParts.of(at, zone),
            isTimeSensitive = alarm.isTimeSensitive,
            isProtected = isProtected,
            closesInTheApp = closesInTheApp,
            duePrecision = alarm.duePrecision,
            travelCutoff = alarm.travelCutoff,
        )
    }
}
