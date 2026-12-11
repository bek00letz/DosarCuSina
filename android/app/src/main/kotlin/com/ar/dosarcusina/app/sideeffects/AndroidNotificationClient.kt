package com.ar.dosarcusina.app.sideeffects

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.core.reminders.DeliveredReminder
import com.ar.dosarcusina.core.reminders.PlannedReminder
import com.ar.dosarcusina.core.reminders.ReminderActions
import com.ar.dosarcusina.core.reminders.ReminderIdentifiers
import com.ar.dosarcusina.core.reminders.ReminderMessage
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.UUID

/**
 * Android [NotificationClient] backed by `AlarmManager.setAndAllowWhileIdle` (no `SCHEDULE_EXACT_ALARM`)
 * and `NotificationManagerCompat`. Scheduled fingerprints and metadata are persisted in
 * `places.reminders/scheduled.json` so stale alarms are cancelled cleanly across process restarts.
 */
class AndroidNotificationClient(
    private val context: Context,
    remindersDir: File,
    private val log: PersistenceLog,
) : NotificationClient {
    private val store = ScheduledReminderStore(File(remindersDir, "scheduled.json"), log)
    private val stateLock = Any()

    override fun areNotificationsEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    override fun pendingIdentifiers(): Set<String> = synchronized(stateLock) { store.read().keys }

    override fun pendingFingerprints(): Map<String, String> = synchronized(stateLock) {
        store.read().mapValues { it.value.fingerprint }
    }

    override fun activeNotifications(): List<DeliveredReminder> {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return emptyList()
        return manager.activeNotifications.mapNotNull { sbn ->
            val extras = sbn.notification.extras
            val identifier = extras.getString(EXTRA_IDENTIFIER) ?: return@mapNotNull null
            val obligationId = extras.getString(EXTRA_OBLIGATION_ID)?.let(::parseUuid)
                ?: ReminderIdentifiers.obligationId(identifier)
            val cycle = StoredDay.day(extras.getString(EXTRA_CYCLE_ISO))
            val isProtected = extras.getBoolean(EXTRA_PROTECTED, false)
            DeliveredReminder(
                identifier = identifier,
                obligationId = obligationId,
                cycle = cycle,
                isProtected = isProtected,
            )
        }
    }

    override fun schedule(reminders: List<ScheduledReminder>) {
        if (reminders.isEmpty()) return
        ensureChannels()
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        synchronized(stateLock) {
            val stored = store.read().toMutableMap()
            for (item in reminders) {
                val intent = ReminderAlarmReceiver.alarmIntent(context, item.planned, item.message)
                val pending = PendingIntent.getBroadcast(
                    context,
                    requestCode(item.planned.identifier, "alarm"),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    item.planned.fireAt.toEpochMilli(),
                    pending,
                )
                stored[item.planned.identifier] = ScheduledReminderEntry(
                    identifier = item.planned.identifier,
                    obligationId = item.planned.obligationId?.toString()?.lowercase(),
                    cycleIso = item.planned.cycle?.isoString,
                    fireAtMillis = item.planned.fireAt.toEpochMilli(),
                    fingerprint = item.fingerprint,
                )
            }
            store.write(stored)
        }
    }

    override fun cancelPending(identifiers: Set<String>) {
        if (identifiers.isEmpty()) return
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        synchronized(stateLock) {
            val stored = store.read().toMutableMap()
            for (id in identifiers) {
                val pending = PendingIntent.getBroadcast(
                    context,
                    requestCode(id, "alarm"),
                    ReminderAlarmReceiver.baseAlarmIntent(context, id),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (pending != null) {
                    alarmManager?.cancel(pending)
                    pending.cancel()
                }
                stored.remove(id)
            }
            store.write(stored)
        }
    }

    override fun cancelActive(identifiers: Set<String>) {
        if (identifiers.isEmpty()) return
        val nm = NotificationManagerCompat.from(context)
        for (id in identifiers) {
            nm.cancel(id, notificationId(id))
            nm.cancel(notificationId(id))
        }
    }

    @SuppressLint("MissingPermission")
    override fun showReminder(reminder: PlannedReminder, message: ReminderMessage) {
        if (!areNotificationsEnabled()) return
        ensureChannels()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = message.routePath.toUri()
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPending = PendingIntent.getActivity(
            context,
            requestCode(reminder.identifier, "open"),
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, REMINDERS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(message.title)
            .setContentText(message.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
            .setContentIntent(contentPending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(
                if (reminder.isTimeSensitive) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT,
            )
            .apply {
                addExtras(
                    android.os.Bundle().apply {
                        putString(EXTRA_IDENTIFIER, reminder.identifier)
                        reminder.obligationId?.let { putString(EXTRA_OBLIGATION_ID, it.toString().lowercase()) }
                        reminder.cycle?.let { putString(EXTRA_CYCLE_ISO, it.isoString) }
                        putBoolean(EXTRA_PROTECTED, reminder.isProtected)
                    },
                )
            }

        val obligationId = reminder.obligationId
        val cycle = reminder.cycle
        if (obligationId != null && cycle != null) {
            builder.addAction(
                0,
                Word.app("Am rezolvat").written(),
                completeActionIntent(reminder.identifier, obligationId, cycle, reminder),
            )
            // „Amână” on a locked category's reminder too: it asks nothing and names nothing
            // (DeadlineChange). Kept off before, behind REMINDERS_HIDE_SNOOZE_WHEN_PROTECTED.
            if (!(REMINDERS_HIDE_SNOOZE_WHEN_PROTECTED && reminder.isProtected)) {
                builder.addAction(
                    0,
                    ReminderActions.snoozeTitle,
                    snoozeActionIntent(reminder.identifier, obligationId, cycle),
                )
            }
        }
        runCatching {
            NotificationManagerCompat.from(context).notify(
                reminder.identifier,
                notificationId(reminder.identifier),
                builder.build(),
            )
        }
    }

    private fun completeActionIntent(
        identifier: String,
        obligationId: UUID,
        cycle: CalendarDay,
        reminder: PlannedReminder,
    ): PendingIntent {
        if (reminder.isProtected || reminder.closesInTheApp) {
            val activityIntent = MainActivity.completeProtectedIntent(context, obligationId, cycle)
            return PendingIntent.getActivity(
                context,
                requestCode(identifier, "complete"),
                activityIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val actionIntent = ReminderActionReceiver.completeIntent(context, identifier, obligationId, cycle)
        return PendingIntent.getBroadcast(
            context,
            requestCode(identifier, "complete"),
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun snoozeActionIntent(identifier: String, obligationId: UUID, cycle: CalendarDay): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(identifier, "snooze"),
            ReminderActionReceiver.snoozeIntent(context, identifier, obligationId, cycle),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val reminders = NotificationChannel(
            REMINDERS_CHANNEL_ID,
            Word.app("Notificări").written(),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = Word.app("Termene, cu amintiri din timp.").written()
        }
        // The share's quiet notice („Am primit 2 acte”), apart so it never makes a sound: the share
        // posts it (app/share/AndroidInboxNoticeCenter.kt), the coordinator withdraws it.
        val inbox = NotificationChannel(
            INBOX_CHANNEL_ID,
            Word.app("De verificat").written(),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = Word.app("Ce ai trimis din alte aplicații.").written()
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(reminders)
        manager.createNotificationChannel(inbox)
        // An earlier build made a channel for share problems that nothing ever posted to; those are
        // listed in Setări › Despre › „Probleme la primire”, never notified.
        manager.deleteNotificationChannel(RETIRED_SHARE_PROBLEMS_CHANNEL_ID)
    }

    companion object {
        const val REMINDERS_CHANNEL_ID: String = "dosar.reminders"
        const val INBOX_CHANNEL_ID: String = "dosar.inbox"
        private const val RETIRED_SHARE_PROBLEMS_CHANNEL_ID = "dosar.share.problems"

        private const val EXTRA_IDENTIFIER = "dosar.reminder.identifier"
        private const val EXTRA_OBLIGATION_ID = "dosar.reminder.obligationId"
        private const val EXTRA_CYCLE_ISO = "dosar.reminder.cycleIso"
        private const val EXTRA_PROTECTED = "dosar.reminder.protected"

        fun notificationId(identifier: String): Int {
            val raw = identifier.hashCode() and Int.MAX_VALUE
            return if (raw == 0) 1 else raw
        }

        private fun requestCode(identifier: String, kind: String): Int =
            ("$identifier|$kind".hashCode() and Int.MAX_VALUE).let { if (it == 0) 1 else it }

        private fun parseUuid(raw: String): UUID? = try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private data class ScheduledReminderEntry(
    val identifier: String,
    val obligationId: String?,
    val cycleIso: String?,
    val fireAtMillis: Long,
    val fingerprint: String,
)

private class ScheduledReminderStore(
    private val file: File,
    private val log: PersistenceLog,
) {
    fun read(): Map<String, ScheduledReminderEntry> {
        val array = JsonFileStore.readJson(file, log, "Reading scheduled reminders") as? JsonArray
            ?: return emptyMap()
        return array.mapNotNull(::decode).associateBy { it.identifier }
    }

    fun write(entries: Map<String, ScheduledReminderEntry>) {
        val array = buildJsonArray {
            for (entry in entries.values) {
                add(
                    buildJsonObject {
                        put("identifier", JsonPrimitive(entry.identifier))
                        entry.obligationId?.let { put("obligationId", JsonPrimitive(it)) }
                        entry.cycleIso?.let { put("cycleIso", JsonPrimitive(it)) }
                        put("fireAtMillis", JsonPrimitive(entry.fireAtMillis))
                        put("fingerprint", JsonPrimitive(entry.fingerprint))
                    },
                )
            }
        }
        JsonFileStore.writeJson(file, array, log, "Writing scheduled reminders")
    }

    private fun decode(element: kotlinx.serialization.json.JsonElement): ScheduledReminderEntry? {
        val obj = element as? JsonObject ?: return null
        val id = obj["identifier"]?.jsonPrimitive?.content ?: return null
        val fp = obj["fingerprint"]?.jsonPrimitive?.content ?: return null
        return ScheduledReminderEntry(
            identifier = id,
            obligationId = (obj["obligationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            cycleIso = (obj["cycleIso"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            fireAtMillis = obj["fireAtMillis"]?.jsonPrimitive?.longOrNull ?: 0L,
            fingerprint = fp,
        )
    }
}

/**
 * A locked category's reminder offered only „Am rezolvat”. Switched off: „Amână” never asks to unlock
 * (DeadlineChange), so it is offered on every reminder about a deadline, as on the iPhone.
 */
private const val REMINDERS_HIDE_SNOOZE_WHEN_PROTECTED = false
