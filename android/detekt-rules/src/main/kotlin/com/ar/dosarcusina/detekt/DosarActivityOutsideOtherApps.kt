package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression

/**
 * The app hands something to another app (the phone app, messages, a browser, the share sheet, the
 * calendar, the phone's settings) only through `OtherApps` (ui/ds/OtherApps.kt), which says plainly
 * when the device has no app for it instead of stopping. A `startActivity` anywhere else is
 * refused, whatever it is called on.
 */
class DosarActivityOutsideOtherApps(config: Config) : Rule(
    config,
    "Hand something to another app only through OtherApps, which says when the device has no app for it.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        if (name !in STARTS) return
        report(
            Finding(
                Entity.from(expression),
                "$name stops the app when the device has no app for it: use OtherApps (call, message, " +
                    "webPage, share, or open with its task), which says so in the failure toast.",
            ),
        )
    }

    private companion object {
        val STARTS = setOf("startActivity", "startActivities", "startActivityForResult", "startActivityIfNeeded")
    }
}
