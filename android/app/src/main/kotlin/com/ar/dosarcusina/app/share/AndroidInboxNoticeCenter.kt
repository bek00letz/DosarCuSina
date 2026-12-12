package com.ar.dosarcusina.app.share

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.app.sideeffects.AndroidNotificationClient
import java.util.UUID

/**
 * The phone's side of the share's notice ([InboxNotice]): **the one file outside the side-effects
 * coordinator that reaches Android's notification manager**, and only for this one notice (the
 * detekt rule `DosarSideEffectOutsideCoordinator` lets this file, and no other, do so). The share
 * posts it while the person is still in the app they shared from; the coordinator withdraws it.
 *
 * Quiet: on De verificat's own channel, which makes no sound; a tap opens De verificat
 * (`dosarcusina://intake`). The items it announces ride in its extras, so the coordinator can tell
 * when none of them still waits.
 */
class AndroidInboxNoticeCenter(private val context: Context) : InboxNoticeCenter {
    private val manager: NotificationManagerCompat get() = NotificationManagerCompat.from(context)

    override fun isAllowed(): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(AndroidNotificationClient.INBOX_CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    // The permission is checked by isAllowed (areNotificationsEnabled) just before.
    @SuppressLint("MissingPermission")
    override fun post(content: InboxNotice.Content): Boolean {
        val open = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = INTAKE_LINK.toUri()
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val tap = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = NotificationCompat.Builder(context, AndroidNotificationClient.INBOX_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.body))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(InboxNotice.IDENTIFIER)
            .addExtras(android.os.Bundle().apply { putString(EXTRA_ITEMS, content.itemIds.joinToString(",")) })
            .build()
        return runCatching { manager.notify(InboxNotice.IDENTIFIER, NOTIFICATION_ID, notice) }.isSuccess
    }

    override fun announced(): List<UUID>? {
        val shown = manager.activeNotifications.firstOrNull {
            it.tag == InboxNotice.IDENTIFIER && it.id == NOTIFICATION_ID
        } ?: return null
        val ids = shown.notification.extras.getString(EXTRA_ITEMS).orEmpty()
        return ids.split(',').mapNotNull { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
    }

    override fun withdraw() {
        manager.cancel(InboxNotice.IDENTIFIER, NOTIFICATION_ID)
    }

    private companion object {
        const val NOTIFICATION_ID = 94_001
        const val EXTRA_ITEMS = "dosar.inbox.items"
        const val INTAKE_LINK = "dosarcusina://intake"
    }
}
