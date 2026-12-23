package com.ar.dosarcusina.app.sideeffects

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ar.dosarcusina.app.DosarApplication
import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderActions
import com.ar.dosarcusina.core.reminders.ReminderIdentifiers
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.reminders.ReminderPurpose
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.locks.AppLockChoice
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
 * Fires when an `AlarmManager` reminder alarm triggers. The alarm names which reminder it is, never
 * what it says: the words are written now, from the deadline as the binder has it
 * ([ReminderAtFireTime]), so a deadline renamed or a category locked since it was scheduled never
 * shows its old title, as the iPhone app's reconciler plans each reminder's words on every pass.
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

    /** The words the alarm carried when it was scheduled: the way back, switched off ([ALARM_CARRIES_WORDS]). */
    private data class CarriedWords(val title: String, val body: String, val route: String)

    private fun extractAlarm(intent: Intent): ReminderAlarm? {
        val identifier = intent.getStringExtra(EXTRA_IDENTIFIER) ?: return null
        val purposeName = intent.getStringExtra(EXTRA_PURPOSE)
        val purpose = ReminderPurpose.entries.firstOrNull { it.name == purposeName } ?: ReminderPurpose.LEAD
        return ReminderAlarm(
            identifier = identifier,
            purpose = purpose,
            obligationId = intent.getStringExtra(EXTRA_OBLIGATION_ID)?.let(::parseUuid)
                ?: ReminderIdentifiers.obligationId(identifier),
            cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO)),
            fireAt = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_FIRE_AT_MILLIS, System.currentTimeMillis())),
            isTimeSensitive = intent.getBooleanExtra(EXTRA_TIME_SENSITIVE, false),
            wasProtected = intent.getBooleanExtra(EXTRA_PROTECTED, false),
            closesInTheApp = intent.getBooleanExtra(EXTRA_CLOSES_IN_APP, false),
            // An alarm set by an earlier version carries neither: it is said by its day, as then.
            duePrecision = DuePrecision.stored(intent.getStringExtra(EXTRA_DUE_PRECISION)),
            travelCutoff = StoredDay.day(intent.getStringExtra(EXTRA_TRAVEL_CUTOFF_ISO)),
        )
    }

    private fun carriedWords(intent: Intent): CarriedWords = CarriedWords(
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
        body = intent.getStringExtra(EXTRA_BODY).orEmpty(),
        route = intent.getStringExtra(EXTRA_ROUTE) ?: "dosarcusina://upcoming",
    )

    private suspend fun handleAlarm(app: DosarApplication, intent: Intent) {
        val alarm = extractAlarm(intent) ?: return
        val graph = app.graph
        val prefs = graph.preferences.values.value
        val notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true
        if (!notificationsOn) return
        val appLockOn = AppLockChoice.isOn(prefs)
        val zone = DosarCalendar.zone()
        val binder = graph.ready()
        // Worded as it shows: the binder may have taken a while to open, and the alarm was inexact.
        val shownAt = Instant.now()
        val deadlines = binder?.let {
            val snap = it.snapshot.value
            DosarSnapshotQueries.deadlines(snap, it.binderLocks(snap), zone)
        }
        if (ALARM_CARRIES_WORDS && binder == null) {
            val words = carriedWords(intent)
            val planned = ReminderAtFireTime.planned(
                alarm,
                alarm.wasProtected || OutsideAppLock.protects(appLockOn),
                alarm.closesInTheApp,
                zone,
                shownAt,
            )
            graph.notificationClient.showReminder(planned, ReminderMessage(words.title, words.body, words.route))
            return
        }
        val (planned, message) = ReminderAtFireTime.reminder(alarm, deadlines, appLockOn, zone, shownAt) ?: return
        graph.notificationClient.showReminder(planned, message)
        binder?.let { graph.sideEffects.reconcileNow(it) }
    }

    companion object {
        /**
         * The alarm carried its words from when it was scheduled, shown when the binder couldn't be
         * read as it fired. Switched off: it could show a title renamed or locked since.
         */
        private const val ALARM_CARRIES_WORDS = false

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
        private const val EXTRA_DUE_PRECISION = "dosar.alarm.duePrecision"
        private const val EXTRA_TRAVEL_CUTOFF_ISO = "dosar.alarm.travelCutoffIso"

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
                putExtra(EXTRA_DUE_PRECISION, planned.duePrecision.stored)
                planned.travelCutoff?.let { putExtra(EXTRA_TRAVEL_CUTOFF_ISO, it.isoString) }
                if (ALARM_CARRIES_WORDS) {
                    putExtra(EXTRA_TITLE, message.title)
                    putExtra(EXTRA_BODY, message.body)
                    putExtra(EXTRA_ROUTE, message.routePath)
                }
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
        val binder = graph.ready()
        // Saved, or kept for Urmează („Nu s-a salvat”) when it couldn't be: only then does the reminder go.
        graph.outsideEngine.performOrKeep(binder, action, OutsideSurface.NOTIFICATION)
        if (identifier != null) {
            graph.notificationClient.cancelActive(setOf(identifier))
        }
        binder?.let { graph.sideEffects.reconcileNow(it) }
    }

    private fun parseAction(intent: Intent): OutsideAction? {
        val obligationId = intent.getStringExtra(EXTRA_OBLIGATION_ID)?.let(::parseUuid) ?: return null
        return when (intent.action) {
            ACTION_COMPLETE -> {
                val cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO)) ?: return null
                OutsideAction.Complete(obligationId, cycle)
            }
            ACTION_SNOOZE -> OutsideAction.Snooze(
                obligationId,
                cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO)),
                days = ReminderActions.SNOOZE_DAYS,
            )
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
            cycle: CalendarDay,
        ): Intent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(EXTRA_IDENTIFIER, identifier)
            putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
            putExtra(EXTRA_CYCLE_ISO, cycle.isoString)
        }
    }
}

/** Re-schedules alarms and refreshes widgets after reboot, time/timezone change, or app update ([TimeChanges]). */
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
                // The phone keeps no alarm across a restart, nor always across an update: set them all again.
                if (intent.action in ALARMS_FORGOTTEN) app.graph.notificationClient.alarmsWereForgotten()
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
)

/** What leaves the phone without the app's alarms. */
private val ALARMS_FORGOTTEN = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)

private fun parseUuid(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}
