package com.ar.dosarcusina.app.sideeffects

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.ar.dosarcusina.core.wording.Word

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

    /** A channel an earlier build made for share problems; nothing ever posted to it. */
    private const val RETIRED_SHARE_PROBLEMS: String = "dosar.share.problems"

    /** Makes the app's channels, in the app's words, as they are now; safe to call again. */
    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val reminders = NotificationChannel(
            REMINDERS,
            Word.app("Notificări").written(),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = Word.app("Termene, cu amintiri din timp.").written()
        }
        // The last reminders of a deadline that matters, as the iPhone's time-sensitive ones.
        val timeSensitive = NotificationChannel(
            TIME_SENSITIVE,
            Word.app("Termene").written(),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = Word.app("Spune ce termene au nevoie de atenție acum.").written()
        }
        // The share's quiet notice („Am primit 2 acte”), apart so it never makes a sound: the share
        // posts it (app/share/AndroidInboxNoticeCenter.kt), the coordinator withdraws it.
        val inbox = NotificationChannel(
            INBOX,
            Word.app("De verificat").written(),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = Word.app("Ce ai trimis din alte aplicații.").written()
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(reminders)
        manager.createNotificationChannel(timeSensitive)
        manager.createNotificationChannel(inbox)
        // An earlier build made a channel for share problems that nothing ever posted to; those are
        // listed in Setări › Despre › „Probleme la primire”, never notified.
        manager.deleteNotificationChannel(RETIRED_SHARE_PROBLEMS)
    }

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
