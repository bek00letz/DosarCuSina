package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.reminders.BadgePlanner
import com.ar.dosarcusina.core.reminders.DeliveredReminder
import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.reminders.ReminderCopy
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.reminders.ReminderPlanner
import com.ar.dosarcusina.core.reminders.ShownReminders
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import java.time.Instant
import java.time.ZoneId

/** One reminder handed to a [NotificationClient] for scheduling or comparison. */
data class ScheduledReminder(
    val planned: PlannedReminder,
    val message: ReminderMessage,
    val fingerprint: String,
)

/** Abstract notification & alarm surface so [NotificationReconciler] is testable on the JVM. */
interface NotificationClient {
    fun areNotificationsEnabled(): Boolean
    fun pendingIdentifiers(): Set<String>
    fun pendingFingerprints(): Map<String, String>

    /**
     * The phone forgot every alarm (it restarted, the app was updated): nothing counts as pending, so
     * the next pass sets every reminder again.
     */
    fun alarmsWereForgotten()
    fun activeNotifications(): List<DeliveredReminder>
    fun schedule(reminders: List<ScheduledReminder>)
    fun cancelPending(identifiers: Set<String>)
    fun cancelActive(identifiers: Set<String>)
    fun showReminder(
        reminder: PlannedReminder,
        message: ReminderMessage,
    )
}

/** In-memory [NotificationClient] used as the default in headless JVM tests. */
class InMemoryNotificationClient(
    var enabled: Boolean = true,
) : NotificationClient {
    val scheduled = LinkedHashMap<String, ScheduledReminder>()
    val shown = LinkedHashMap<String, DeliveredReminder>()
    val shownMessages = LinkedHashMap<String, ReminderMessage>()

    override fun areNotificationsEnabled(): Boolean = enabled

    override fun pendingIdentifiers(): Set<String> = scheduled.keys.toSet()

    override fun pendingFingerprints(): Map<String, String> = scheduled.mapValues { it.value.fingerprint }

    override fun alarmsWereForgotten() = scheduled.clear()

    override fun activeNotifications(): List<DeliveredReminder> = shown.values.toList()

    override fun schedule(reminders: List<ScheduledReminder>) {
        for (item in reminders) {
            scheduled[item.planned.identifier] = item
        }
    }

    override fun cancelPending(identifiers: Set<String>) {
        identifiers.forEach { scheduled.remove(it) }
    }

    override fun cancelActive(identifiers: Set<String>) {
        identifiers.forEach {
            shown.remove(it)
            shownMessages.remove(it)
        }
    }

    override fun showReminder(reminder: PlannedReminder, message: ReminderMessage) {
        shown[reminder.identifier] = DeliveredReminder(
            identifier = reminder.identifier,
            obligationId = reminder.obligationId,
            cycle = reminder.cycle,
            isProtected = reminder.isProtected,
        )
        shownMessages[reminder.identifier] = message
    }
}

/** Result of one reconciliation pass, useful in tests and diagnostics. */
data class ReconcileSummary(
    val plannedCount: Int,
    val scheduledCount: Int,
    val cancelledPendingCount: Int,
    val cancelledShownCount: Int,
)

/**
 * Pure reconciler between [ReminderPlanner] + [ShownReminders] and a [NotificationClient], matching
 * iOS `NotificationReconciler.swift`.
 */
class NotificationReconciler(
    private val client: NotificationClient,
) {
    fun reconcile(
        deadlines: List<DeadlineSnapshot>,
        notificationsOn: Boolean,
        appLockOn: Boolean,
        defaultMinuteOfDay: Int = ReminderClock.DEFAULT_MINUTE_OF_DAY,
        now: Instant = Instant.now(),
        zone: ZoneId,
    ): ReconcileSummary {
        val outside = DeadlineSnapshot.forOutside(deadlines)
        val openCycles = ShownReminders.openCycles(outside)
        val lockedIds = ShownReminders.locked(outside)
        val active = client.activeNotifications()
        val pendingIds = client.pendingIdentifiers()

        if (!notificationsOn || !client.areNotificationsEnabled()) {
            val allShown = active.map { it.identifier }.toSet()
            client.cancelPending(pendingIds)
            client.cancelActive(allShown)
            return ReconcileSummary(0, 0, pendingIds.size, allShown.size)
        }

        // Only what iOS's `NotificationReconciler.isOutdated` withdraws: a closed cycle's, or one that
        // names a deadline whose category is locked now. A generic one (the app lock's included) stays.
        val outdatedShown = active.filter { shown ->
            ShownReminders.isOutdated(shown, openCycles, lockedIds)
        }.map { it.identifier }.toSet()
        if (outdatedShown.isNotEmpty()) {
            client.cancelActive(outdatedShown)
        }

        val byId = outside.associateBy { it.id }
        val basePlan = ReminderPlanner.plan(
            deadlines = outside,
            now = now,
            zone = zone,
            defaultMinuteOfDay = defaultMinuteOfDay,
        )
        val badged = BadgePlanner.plan(
            reminders = basePlan,
            deadlines = outside,
            now = now,
            zone = zone,
        )
        // Badge-only events do not show user alerts on Android (Android badges track posted notifications).
        val alertReminders = badged.filter { it.showsAlert }
        val desired = alertReminders.map { raw ->
            val deadline = raw.obligationId?.let(byId::get)
            val protected = raw.isProtected || appLockOn
            val effective = raw.copy(isProtected = protected)
            val msg = ReminderCopy.describe(effective, deadline, zone)
            val fp = fingerprint(effective, msg)
            ScheduledReminder(effective, msg, fp)
        }
        val desiredById = desired.associateBy { it.planned.identifier }
        val existingFingerprints = client.pendingFingerprints()

        val stalePending = pendingIds - desiredById.keys
        if (stalePending.isNotEmpty()) {
            client.cancelPending(stalePending)
        }
        val toSchedule = desired.filter { item ->
            existingFingerprints[item.planned.identifier] != item.fingerprint
        }
        if (toSchedule.isNotEmpty()) {
            client.schedule(toSchedule)
        }

        return ReconcileSummary(
            plannedCount = desired.size,
            scheduledCount = toSchedule.size,
            cancelledPendingCount = stalePending.size,
            cancelledShownCount = outdatedShown.size,
        )
    }

    private fun fingerprint(reminder: PlannedReminder, message: ReminderMessage): String = listOf(
        reminder.fireAt.epochSecond.toString(),
        reminder.cycle?.isoString.orEmpty(),
        message.title,
        message.body,
        if (reminder.isTimeSensitive) "ts" else "a",
        if (reminder.isProtected) "locked" else "open",
        if (reminder.closesInTheApp) "inApp" else "outside",
    ).joinToString("|")
}
