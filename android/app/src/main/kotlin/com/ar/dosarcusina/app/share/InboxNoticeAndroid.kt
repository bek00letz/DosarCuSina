package com.ar.dosarcusina.app.share

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.app.sideeffects.AndroidNotificationClient
import com.ar.dosarcusina.core.wording.Word

/**
 * Quiet notification posted when another app shares real items into [ShareInbox], and withdrawn by
 * `SideEffectsCoordinator` once handled (`InboxNotice.swift`).
 */
object InboxNoticeAndroid {
    const val IDENTIFIER: String = "inbox.waiting"
    private const val NOTIFICATION_ID = 94_001

    enum class NextStep {
        TAP_NOTICE,
        OPEN_APP,
        PRACTICE,
    }

    fun receivedTitle(count: Int): String =
        Word.shared("Am primit %lld acte", Word.count(count)).written()

    fun body(count: Int): String =
        Word.shared("Deschide aplicația ca să pui cele %lld acte la locul lor.", Word.count(count)).written()

    fun nextStep(saved: List<ShareInbox.InboxItem>, notified: Boolean): NextStep = when {
        saved.isNotEmpty() && saved.all { it.isPractice } -> NextStep.PRACTICE
        notified -> NextStep.TAP_NOTICE
        else -> NextStep.OPEN_APP
    }

    @SuppressLint("MissingPermission")
    fun announce(
        context: Context,
        waiting: List<ShareInbox.InboxItem>,
        notificationsOn: Boolean,
    ): Boolean {
        val real = waiting.filterNot { it.isPractice }
        if (real.isEmpty() || !notificationsOn) return false
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return false
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = "dosarcusina://intake".toUri()
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, AndroidNotificationClient.REMINDERS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(receivedTitle(real.size))
            .setContentText(body(real.size))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return runCatching {
            nm.notify(IDENTIFIER, NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun withdrawIfHandled(
        context: Context,
        waiting: List<ShareInbox.InboxItem>,
        notificationsOn: Boolean,
    ) {
        val hasRealWaiting = waiting.any { !it.isPractice }
        if (notificationsOn && hasRealWaiting) return
        val nm = NotificationManagerCompat.from(context)
        nm.cancel(IDENTIFIER, NOTIFICATION_ID)
        nm.cancel(NOTIFICATION_ID)
    }
}
