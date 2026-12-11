package com.ar.dosarcusina.app.sideeffects

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat

/**
 * The app's notification channels, and the one answer to whether reminders can show. Android has no
 * per-notification interruption level: a channel's importance is it. So the iPhone's
 * `interruptionLevel` (`.timeSensitive` for the last reminders of a deadline that matters, `.active` for
 * the rest) is two channels, the time-sensitive one high, which may sound and show over what is open.
 */
object ReminderChannels {
    /** Reminders, at the iPhone's `.active` level. */
    const val REMINDERS: String = "dosar.reminders"

    /** The last reminders of a deadline that matters, at the iPhone's `.timeSensitive` level. */
    const val TIME_SENSITIVE: String = "dosar.reminders.timeSensitive"

    /** The share's quiet notice („Am primit 2 acte”). */
    const val INBOX: String = "dosar.inbox"

    /** The channel a reminder is posted on. */
    fun forReminder(isTimeSensitive: Boolean): String = if (isTimeSensitive) TIME_SENSITIVE else REMINDERS

    /**
     * Whether reminders can show: the app may notify, and its reminders' channel isn't turned off
     * ([remindersImportance] is null before the channel exists, which the app makes with its first one).
     */
    fun remindersOn(notificationsEnabled: Boolean, remindersImportance: Int?): Boolean =
        notificationsEnabled && remindersImportance != NotificationManager.IMPORTANCE_NONE

    /** [remindersOn] as the phone says now: everywhere the app says whether reminders are on. */
    fun remindersOn(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return remindersOn(
            notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            remindersImportance = manager?.getNotificationChannel(REMINDERS)?.importance,
        )
    }
}
