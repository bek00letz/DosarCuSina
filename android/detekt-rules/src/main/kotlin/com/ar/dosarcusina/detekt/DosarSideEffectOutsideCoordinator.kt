package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * Only `SideEffectsCoordinator`, its notification/widget clients, and the share's notice
 * (app/share/AndroidInboxNoticeCenter.kt, the one named exception) touch `NotificationManager`,
 * `AlarmManager`, or `AppWidgetManager` side effects (the Android counterpart of iOS's
 * coordinator-only side effects rule). Building a notification anywhere else is reported too, and so
 * is taking hold of the notification manager for anything but a read-only check, so a manager kept in
 * a variable of another name can't post around the rule. Read-only checks such as
 * `NotificationManagerCompat.from(context).areNotificationsEnabled()` remain allowed in Settings.
 */
class DosarSideEffectOutsideCoordinator(config: Config) : Rule(
    config,
    "Schedule alarms, post notifications, or update widgets only inside SideEffectsCoordinator and its clients.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        if (name !in DIRECT_SIDE_EFFECT_CALLS) return
        report(
            Finding(
                Entity.from(expression),
                "$name belongs in SideEffectsCoordinator or its clients, not directly at call sites.",
            ),
        )
    }

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        val call = expression.selectorExpression as? KtCallExpression ?: return
        val name = call.calleeName ?: return
        val receiver = expression.receiverExpression.text
        if (name == "Builder" && receiver in NOTIFICATION_TYPES) {
            report(
                Finding(
                    Entity.from(expression),
                    "A notification is built only by SideEffectsCoordinator's clients and the share's notice.",
                ),
            )
            return
        }
        if (isManagerTakenHold(name, receiver, call) && !isReadOnly(expression)) {
            report(
                Finding(
                    Entity.from(expression),
                    "The notification manager is only read here; posting goes through SideEffectsCoordinator.",
                ),
            )
            return
        }
        scoped(expression, name, receiver)
    }

    /** `NotificationManagerCompat.from(…)`, or the system's `NotificationManager` service. */
    private fun isManagerTakenHold(name: String, receiver: String, call: KtCallExpression): Boolean = when (name) {
        "from" -> receiver == "NotificationManagerCompat"
        "getSystemService" -> call.valueArguments.any { it.text.contains("NotificationManager") }
        else -> false
    }

    /** The manager taken only to ask something of it at once (`.areNotificationsEnabled()`). */
    private fun isReadOnly(expression: KtDotQualifiedExpression): Boolean {
        val parent = expression.parent as? KtDotQualifiedExpression ?: return false
        if (parent.receiverExpression != expression) return false
        val asked = (parent.selectorExpression as? KtCallExpression)?.calleeName ?: parent.selectorExpression?.text
        return asked in READ_ONLY_CALLS
    }

    private fun scoped(expression: KtDotQualifiedExpression, name: String, receiver: String) {
        if (name !in SCOPED_SIDE_EFFECT_CALLS) return
        if (SIDE_EFFECT_RECEIVERS.none { receiver.contains(it, ignoreCase = true) }) return
        report(
            Finding(
                Entity.from(expression),
                "$name on $receiver must go through SideEffectsCoordinator instead of direct calls.",
            ),
        )
    }

    private companion object {
        val DIRECT_SIDE_EFFECT_CALLS = setOf(
            "createNotificationChannel",
            "createNotificationChannels",
            "deleteNotificationChannel",
            "setAndAllowWhileIdle",
            "setExact",
            "setExactAndAllowWhileIdle",
            "setWindow",
            "setRepeating",
            "setInexactRepeating",
            "setAlarmClock",
            "updateAppWidget",
            "partiallyUpdateAppWidget",
            "notifyAppWidgetViewDataChanged",
        )

        val SCOPED_SIDE_EFFECT_CALLS = setOf(
            "notify",
            "cancel",
            "cancelAll",
        )

        val NOTIFICATION_TYPES = setOf("NotificationCompat", "Notification", "android.app.Notification")

        /** What may be asked of the notification manager anywhere: whether, and on which channel, it may post. */
        val READ_ONLY_CALLS = setOf("areNotificationsEnabled", "getNotificationChannel", "importance")

        val SIDE_EFFECT_RECEIVERS = setOf(
            "NotificationManager",
            "AlarmManager",
            "AppWidgetManager",
        )
    }
}
