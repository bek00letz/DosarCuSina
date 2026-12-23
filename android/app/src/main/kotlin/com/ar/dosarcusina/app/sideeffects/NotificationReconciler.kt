package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.reminders.BadgePlanner
import com.ar.dosarcusina.core.reminders.DeliveredReminder
import com.ar.dosarcusina.core.reminders.MissedReminder
import com.ar.dosarcusina.core.reminders.MissedReminders
import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.reminders.ReminderCopy
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.reminders.ReminderPlanner
import com.ar.dosarcusina.core.reminders.ShownMoment
import com.ar.dosarcusina.core.reminders.ShownReminders
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** One reminder handed to a [NotificationClient] for scheduling or comparison. */
data class ScheduledReminder(
    val planned: PlannedReminder,
    val message: ReminderMessage,
    val fingerprint: String,
)

/** When reminders were last planned, and what was shown since ([ReminderPass]). */
interface ReminderPasses {
    /** The last time a pass planned the reminders, with the ones shown since; null before the first. */
    fun lastPass(): ReminderPass?

    /** A pass planned the reminders [at], with what [allowed] let show. */
    fun recordPass(at: Instant, allowed: ReminderChannels.Allowed)
}

/** Abstract notification & alarm surface so [NotificationReconciler] is testable on the JVM. */
interface NotificationClient : ReminderPasses {
    /** Which kinds of reminder may show now: the app's permission and each kind's channel. */
    fun allowedReminders(): ReminderChannels.Allowed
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

    /** Shows [reminder] now, when its kind may show, and keeps that it was shown ([ReminderPassLog.shown]). */
    fun showReminder(
        reminder: PlannedReminder,
        message: ReminderMessage,
    )
}

/** In-memory [NotificationClient] used as the default in headless JVM tests. */
class InMemoryNotificationClient(
    var enabled: Boolean = true,
    /** The „Notificări” channel, the reminders ahead of time. */
    var remindersChannelOn: Boolean = true,
    /** The „Termene” channel, the last reminders of a deadline that matters. */
    var timeSensitiveChannelOn: Boolean = true,
) : NotificationClient {
    val scheduled = LinkedHashMap<String, ScheduledReminder>()
    val shown = LinkedHashMap<String, DeliveredReminder>()
    val shownMessages = LinkedHashMap<String, ReminderMessage>()
    var pass: ReminderPass? = null

    override fun allowedReminders(): ReminderChannels.Allowed =
        ReminderChannels.Allowed(enabled, remindersChannelOn, timeSensitiveChannelOn)

    override fun lastPass(): ReminderPass? = pass

    override fun recordPass(at: Instant, allowed: ReminderChannels.Allowed) {
        pass = ReminderPass.made(at, allowed, pass)
    }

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
        if (!allowedReminders().allows(reminder.isTimeSensitive)) return
        pass = pass?.showing(ShownSincePass(ShownMoment(reminder.identifier, reminder.cycle), reminder.fireAt))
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
    /** Reminders whose moment passed while nothing could show them, shown now ([MissedReminders]). */
    val missedShownCount: Int = 0,
)

/**
 * Pure reconciler between [ReminderPlanner] + [ShownReminders] and a [NotificationClient], matching
 * iOS `NotificationReconciler.swift`. Each kind of reminder is planned only while its own channel
 * lets it show ([ReminderChannels.Allowed]), and a reminder whose moment passed while the phone was
 * off shows once as the next pass plans ([MissedReminders]), as the iPhone shows one once it starts.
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
        val allowed = if (notificationsOn) client.allowedReminders() else ReminderChannels.Allowed.NONE
        val last = client.lastPass()

        if (!allowed.appMayNotify) {
            val allShown = active.map { it.identifier }.toSet()
            client.cancelPending(pendingIds)
            client.cancelActive(allShown)
            client.recordPass(now, allowed)
            return ReconcileSummary(0, 0, pendingIds.size, allShown.size)
        }

        // Only what iOS's `NotificationReconciler.isOutdated` withdraws: a closed cycle's, or one that
        // names a deadline whose category is locked now. A generic one stays.
        val outdatedShown = active.filter { shown ->
            ShownReminders.isOutdated(shown, openCycles, lockedIds)
        }.map { it.identifier }.toSet()
        if (outdatedShown.isNotEmpty()) {
            client.cancelActive(outdatedShown)
        }

        val pass = Pass(outside, appLockOn, zone, now, defaultMinuteOfDay)
        val missed = last?.let { showMissed(it, allowed, pass) }.orEmpty()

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
        // Badge-only events do not show user alerts on Android (Android badges track posted notifications);
        // a kind whose channel is off isn't planned, and its alarms set before go.
        val desired = badged
            .filter { it.showsAlert && allowed.allows(it.isTimeSensitive) }
            .map(pass::scheduled)
        val desiredById = desired.associateBy { it.planned.identifier }
        val existingFingerprints = client.pendingFingerprints()

        val stalePending = client.pendingIdentifiers() - desiredById.keys
        if (stalePending.isNotEmpty()) {
            client.cancelPending(stalePending)
        }
        val toSchedule = desired.filter { item ->
            existingFingerprints[item.planned.identifier] != item.fingerprint
        }
        if (toSchedule.isNotEmpty()) {
            client.schedule(toSchedule)
        }
        // Kept last: a pass that stops halfway leaves the missed ones to the next, which knows those it showed.
        client.recordPass(now, allowed)

        return ReconcileSummary(
            plannedCount = desired.size,
            scheduledCount = toSchedule.size,
            cancelledPendingCount = stalePending.size,
            cancelledShownCount = outdatedShown.size,
            missedShownCount = missed.size,
        )
    }

    /**
     * A reminder whose moment passed since the [last] pass and never rang (the phone was off), of a
     * kind that could show then and can now: its deadline's latest, once, worded for now, and the
     * alarms of every moment it stands for go.
     */
    private fun showMissed(last: ReminderPass, allowed: ReminderChannels.Allowed, pass: Pass): List<MissedReminder> {
        val missed = MissedReminders.find(
            deadlines = pass.outside,
            since = last.at,
            now = pass.now,
            zone = pass.zone,
            defaultMinuteOfDay = pass.defaultMinuteOfDay,
            shown = last.shownMoments,
            allows = { last.planned(it.isTimeSensitive) && allowed.allows(it.isTimeSensitive) },
        )
        for (item in missed) {
            val shown = pass.scheduled(item.reminder)
            client.cancelPending(item.passed)
            client.showReminder(shown.planned, shown.message)
        }
        return missed
    }

    /** One pass's deadlines and settings, and a reminder worded as every one is (the app lock as it says). */
    private class Pass(
        val outside: List<DeadlineSnapshot>,
        val appLockOn: Boolean,
        val zone: ZoneId,
        val now: Instant,
        val defaultMinuteOfDay: Int,
    ) {
        private val byId: Map<UUID, DeadlineSnapshot> = outside.associateBy { it.id }

        fun scheduled(raw: PlannedReminder): ScheduledReminder {
            val effective = raw.copy(isProtected = raw.isProtected || OutsideAppLock.protects(appLockOn))
            val message = ReminderCopy.describe(effective, raw.obligationId?.let(byId::get), zone)
            return ScheduledReminder(effective, message, fingerprint(effective, message))
        }
    }

}

/** What a reminder says and when: one that is pending already with the same is left alone. */
private fun fingerprint(reminder: PlannedReminder, message: ReminderMessage): String = listOf(
    reminder.fireAt.epochSecond.toString(),
    reminder.cycle?.isoString.orEmpty(),
    message.title,
    message.body,
    if (reminder.isTimeSensitive) "ts" else "a",
    if (reminder.isProtected) "locked" else "open",
    if (reminder.closesInTheApp) "inApp" else "outside",
    // What the alarm carries to say its day when the binder can't be read as it shows.
    reminder.duePrecision.stored,
    reminder.travelCutoff?.isoString.orEmpty(),
).joinToString("|")
