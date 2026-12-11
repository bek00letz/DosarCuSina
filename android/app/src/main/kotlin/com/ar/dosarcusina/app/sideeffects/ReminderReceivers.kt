package com.ar.dosarcusina.app.sideeffects

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ar.dosarcusina.app.DosarApplication
import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderActions
import com.ar.dosarcusina.core.reminders.ReminderCopy
import com.ar.dosarcusina.core.reminders.ReminderIdentifiers
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.reminders.ReminderPurpose
import com.ar.dosarcusina.core.reminders.TriggerParts
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.Instant
import java.util.UUID

/**
 * Fires when an `AlarmManager` reminder alarm triggers, re-validating lock status and open cycle
 * against the live binder before posting a notification.
 */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val app = context.applicationContext as? DosarApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleAlarm(app, intent)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private data class AlarmPayload(
        val identifier: String,
        val purpose: ReminderPurpose,
        val obligationId: UUID?,
        val cycle: CalendarDay?,
        val fireAt: Instant,
        val fallbackTitle: String,
        val fallbackBody: String,
        val fallbackRoute: String,
        val isTimeSensitive: Boolean,
        val extraProtected: Boolean,
        val extraClosesInApp: Boolean,
    )

    private fun extractPayload(intent: Intent): AlarmPayload? {
        val identifier = intent.getStringExtra(EXTRA_IDENTIFIER) ?: return null
        val purposeName = intent.getStringExtra(EXTRA_PURPOSE)
        val purpose = ReminderPurpose.entries.firstOrNull { it.name == purposeName } ?: ReminderPurpose.LEAD
        return AlarmPayload(
            identifier = identifier,
            purpose = purpose,
            obligationId = intent.getStringExtra(EXTRA_OBLIGATION_ID)?.let(::parseUuid)
                ?: ReminderIdentifiers.obligationId(identifier),
            cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO)),
            fireAt = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_FIRE_AT_MILLIS, System.currentTimeMillis())),
            fallbackTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            fallbackBody = intent.getStringExtra(EXTRA_BODY).orEmpty(),
            fallbackRoute = intent.getStringExtra(EXTRA_ROUTE) ?: "dosarcusina://upcoming",
            isTimeSensitive = intent.getBooleanExtra(EXTRA_TIME_SENSITIVE, false),
            extraProtected = intent.getBooleanExtra(EXTRA_PROTECTED, false),
            extraClosesInApp = intent.getBooleanExtra(EXTRA_CLOSES_IN_APP, false),
        )
    }

    private suspend fun handleAlarm(app: DosarApplication, intent: Intent) {
        val payload = extractPayload(intent) ?: return
        val graph = app.graph
        val prefs = graph.preferences.values.value
        val notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true
        if (!notificationsOn) return
        val appLockOn = (prefs[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
        val zone = DosarCalendar.zone()
        val binder = graph.ready()
        if (binder == null || payload.obligationId == null) {
            postFallback(graph.notificationClient, payload, appLockOn, zone)
            return
        }
        val snap = binder.snapshot.value
        val deadline = DeadlineSnapshot.forOutside(
            DosarSnapshotQueries.deadlines(snap, binder.binderLocks(snap), zone),
        ).firstOrNull { it.id == payload.obligationId } ?: return
        val cycleMatches = deadline.status == ObligationStatus.ACTIVE &&
            (payload.cycle == null || deadline.dueDay == payload.cycle)
        if (!cycleMatches) return

        val planned = PlannedReminder(
            identifier = payload.identifier,
            purpose = payload.purpose,
            obligationId = deadline.id,
            cycle = deadline.dueDay,
            day = CalendarDay.of(payload.fireAt, zone),
            fireAt = payload.fireAt,
            trigger = TriggerParts.of(payload.fireAt, zone),
            isTimeSensitive = payload.isTimeSensitive,
            isProtected = deadline.isSensitive || appLockOn,
            closesInTheApp = deadline.closesInTheApp || deadline.isExample,
        )
        graph.notificationClient.showReminder(planned, ReminderCopy.describe(planned, deadline, zone))
        graph.sideEffects.reconcileNow(binder)
    }

    private fun postFallback(
        client: NotificationClient,
        payload: AlarmPayload,
        appLockOn: Boolean,
        zone: java.time.ZoneId,
    ) {
        val protectedReminder = PlannedReminder(
            identifier = payload.identifier,
            purpose = payload.purpose,
            obligationId = payload.obligationId,
            cycle = payload.cycle,
            day = CalendarDay.of(payload.fireAt, zone),
            fireAt = payload.fireAt,
            trigger = TriggerParts.of(payload.fireAt, zone),
            isTimeSensitive = payload.isTimeSensitive,
            isProtected = payload.extraProtected || appLockOn,
            closesInTheApp = payload.extraClosesInApp,
        )
        client.showReminder(
            protectedReminder,
            ReminderMessage(payload.fallbackTitle, payload.fallbackBody, payload.fallbackRoute),
        )
    }

    companion object {
        private const val ACTION_TRIGGER = "com.ar.dosarcusina.action.REMINDER_TRIGGER"
        private const val EXTRA_IDENTIFIER = "dosar.alarm.identifier"
        private const val EXTRA_PURPOSE = "dosar.alarm.purpose"
        private const val EXTRA_OBLIGATION_ID = "dosar.alarm.obligationId"
        private const val EXTRA_CYCLE_ISO = "dosar.alarm.cycleIso"
        private const val EXTRA_FIRE_AT_MILLIS = "dosar.alarm.fireAtMillis"
        private const val EXTRA_TITLE = "dosar.alarm.title"
        private const val EXTRA_BODY = "dosar.alarm.body"
        private const val EXTRA_ROUTE = "dosar.alarm.route"
        private const val EXTRA_TIME_SENSITIVE = "dosar.alarm.timeSensitive"
        private const val EXTRA_PROTECTED = "dosar.alarm.protected"
        private const val EXTRA_CLOSES_IN_APP = "dosar.alarm.closesInApp"

        fun baseAlarmIntent(context: Context, identifier: String): Intent =
            Intent(context, ReminderAlarmReceiver::class.java).apply {
                action = ACTION_TRIGGER
                putExtra(EXTRA_IDENTIFIER, identifier)
            }

        fun alarmIntent(context: Context, planned: PlannedReminder, message: ReminderMessage): Intent =
            baseAlarmIntent(context, planned.identifier).apply {
                putExtra(EXTRA_PURPOSE, planned.purpose.name)
                planned.obligationId?.let { putExtra(EXTRA_OBLIGATION_ID, it.toString().lowercase()) }
                planned.cycle?.let { putExtra(EXTRA_CYCLE_ISO, it.isoString) }
                putExtra(EXTRA_FIRE_AT_MILLIS, planned.fireAt.toEpochMilli())
                putExtra(EXTRA_TITLE, message.title)
                putExtra(EXTRA_BODY, message.body)
                putExtra(EXTRA_ROUTE, message.routePath)
                putExtra(EXTRA_TIME_SENSITIVE, planned.isTimeSensitive)
                putExtra(EXTRA_PROTECTED, planned.isProtected)
                putExtra(EXTRA_CLOSES_IN_APP, planned.closesInTheApp)
            }
    }
}

/** Handles notification action buttons („Am rezolvat” and „Amână 3 zile”) silently when open. */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val app = context.applicationContext as? DosarApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleAction(app, intent)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleAction(app: DosarApplication, intent: Intent) {
        val identifier = intent.getStringExtra(EXTRA_IDENTIFIER)
        val action = parseAction(intent) ?: return
        val graph = app.graph
        if (identifier != null) {
            graph.notificationClient.cancelActive(setOf(identifier))
        }
        val binder = graph.ready() ?: return
        graph.outsideEngine.perform(binder, action, OutsideSurface.NOTIFICATION)
        graph.sideEffects.reconcileNow(binder)
    }

    private fun parseAction(intent: Intent): OutsideAction? {
        val obligationId = intent.getStringExtra(EXTRA_OBLIGATION_ID)?.let(::parseUuid) ?: return null
        return when (intent.action) {
            ACTION_COMPLETE -> {
                val cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO)) ?: return null
                OutsideAction.Complete(obligationId, cycle)
            }
            ACTION_SNOOZE -> OutsideAction.Snooze(obligationId, days = ReminderActions.SNOOZE_DAYS)
            else -> null
        }
    }

    companion object {
        const val ACTION_COMPLETE: String = "com.ar.dosarcusina.action.REMINDER_COMPLETE"
        const val ACTION_SNOOZE: String = "com.ar.dosarcusina.action.REMINDER_SNOOZE"
        private const val EXTRA_IDENTIFIER = "dosar.action.identifier"
        private const val EXTRA_OBLIGATION_ID = "dosar.action.obligationId"
        private const val EXTRA_CYCLE_ISO = "dosar.action.cycleIso"

        fun completeIntent(
            context: Context,
            identifier: String,
            obligationId: UUID,
            cycle: CalendarDay,
        ): Intent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ACTION_COMPLETE
            putExtra(EXTRA_IDENTIFIER, identifier)
            putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
            putExtra(EXTRA_CYCLE_ISO, cycle.isoString)
        }

        fun snoozeIntent(
            context: Context,
            identifier: String,
            obligationId: UUID,
        ): Intent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(EXTRA_IDENTIFIER, identifier)
            putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
        }
    }
}

/** Re-schedules alarms and refreshes widgets after reboot, time/timezone change, or app update. */
class SystemRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Only the system's own news, as the manifest lists it: anything else sent here does nothing.
        if (intent.action !in SYSTEM_CHANGES) return
        val pendingResult = goAsync()
        val app = context.applicationContext as? DosarApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.graph.ready()?.let { app.graph.sideEffects.reconcileNow(it) }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/** What [SystemRescheduleReceiver] answers: the phone restarted, the app updated, the clock or zone moved. */
private val SYSTEM_CHANGES = setOf(
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_MY_PACKAGE_REPLACED,
    Intent.ACTION_TIME_CHANGED,
    Intent.ACTION_TIMEZONE_CHANGED,
    Intent.ACTION_DATE_CHANGED,
)

private fun parseUuid(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}
