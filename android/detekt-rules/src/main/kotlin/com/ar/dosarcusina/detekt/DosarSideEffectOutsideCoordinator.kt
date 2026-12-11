package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * Only `SideEffectsCoordinator`, its notification/widget clients, and share-notice delivery touch
 * `NotificationManager`, `AlarmManager`, or `AppWidgetManager` side effects (the Android counterpart
 * of iOS's coordinator-only side effects rule). Read-only checks such as `areNotificationsEnabled()`
 * remain allowed in Settings.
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
        if (name !in SCOPED_SIDE_EFFECT_CALLS) return
        val receiver = expression.receiverExpression.text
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

        val SIDE_EFFECT_RECEIVERS = setOf(
            "NotificationManager",
            "AlarmManager",
            "AppWidgetManager",
        )
    }
}
