package com.ar.dosarcusina.app.sideeffects

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.ar.dosarcusina.core.wording.Word

/**
 * The app's notification channels, and the one answer to which reminders can show. Android has no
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
            name(REMINDERS),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = Word.app("Termene, cu amintiri din timp.").written()
        }
        // The last reminders of a deadline that matters, as the iPhone's time-sensitive ones.
        val timeSensitive = NotificationChannel(
            TIME_SENSITIVE,
            name(TIME_SENSITIVE),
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

    /** A reminder channel's name, as the phone's settings list it and Setări names it. */
    fun name(channelId: String): String = when (channelId) {
        TIME_SENSITIVE -> Word.app("Termene").written()
        else -> Word.app("Notificări").written()
    }

    /**
     * The phone lets the app notify at all: the permission, whatever its channels say. Everywhere the
     * app says whether it may notify ([com.ar.dosarcusina.ui.upcoming.ReminderPermission]).
     */
    fun appMayNotify(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Which kinds of reminder may show, from the app's permission and each channel's importance (null: not made). */
    fun allowed(notificationsEnabled: Boolean, remindersImportance: Int?, timeSensitiveImportance: Int?): Allowed =
        Allowed(
            appMayNotify = notificationsEnabled,
            remindersChannelOn = isOn(remindersImportance),
            timeSensitiveChannelOn = isOn(timeSensitiveImportance),
        )

    /** [allowed] as the phone says now; read again on every pass and whenever the app comes back to the front. */
    fun allowed(context: Context): Allowed {
        val manager = context.getSystemService(NotificationManager::class.java)
        return allowed(
            notificationsEnabled = appMayNotify(context),
            remindersImportance = manager?.getNotificationChannel(REMINDERS)?.importance,
            timeSensitiveImportance = manager?.getNotificationChannel(TIME_SENSITIVE)?.importance,
        )
    }

    /** A channel not turned off in the phone's settings, or not made yet. */
    private fun isOn(importance: Int?): Boolean = importance != NotificationManager.IMPORTANCE_NONE

    /**
     * Which kinds of reminder may show now, each by its own channel: turning one channel off in the
     * phone's settings stops only its kind, and the app's permission stops every one.
     */
    data class Allowed(
        /** The phone lets the app notify at all. */
        val appMayNotify: Boolean,
        /** „Notificări”: the reminders ahead of time. */
        val remindersChannelOn: Boolean,
        /** „Termene”: the last reminders of a deadline that matters. */
        val timeSensitiveChannelOn: Boolean,
    ) {
        /** The reminders ahead of time may show. */
        val reminders: Boolean get() = appMayNotify && remindersChannelOn

        /** The last reminders of a deadline that matters may show. */
        val timeSensitive: Boolean get() = appMayNotify && timeSensitiveChannelOn

        /** A reminder of this kind may show, on the channel it is posted on ([forReminder]). */
        fun allows(isTimeSensitive: Boolean): Boolean = if (isTimeSensitive) timeSensitive else reminders

        /** The reminder channels turned off in the phone's settings, in the order Setări lists them. */
        val channelsOff: List<String>
            get() = listOfNotNull(
                REMINDERS.takeUnless { remindersChannelOn },
                TIME_SENSITIVE.takeUnless { timeSensitiveChannelOn },
            )

        companion object {
            /** Nothing may show: the app's „Notificări” is off, or the phone doesn't let the app notify. */
            val NONE: Allowed = Allowed(
                appMayNotify = false,
                remindersChannelOn = false,
                timeSensitiveChannelOn = false,
            )

            /** Every kind may show. */
            val ALL: Allowed = Allowed(appMayNotify = true, remindersChannelOn = true, timeSensitiveChannelOn = true)
        }
    }
}
