package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * The app hands something to another app (the phone app, messages, a browser, the share sheet, the
 * calendar, the phone's settings) only through `OtherApps` (ui/ds/OtherApps.kt), and starts a system
 * picker or request (the camera, photos, files, contacts, a permission) only through the launcher
 * `rememberOtherAppLauncher` makes there. Both say plainly when the device has no app for it instead
 * of stopping. One of the app's own screens opens only through `OwnScreens.open`, in the same file,
 * which takes only an explicit intent naming one of the app's own classes. A `startActivity` anywhere
 * else is refused, whatever it is called on, and so is an activity-result launcher made anywhere
 * else, whose `launch` would stop the app the same way.
 */
class DosarActivityOutsideOtherApps(config: Config) : Rule(
    config,
    "Hand something to another app only through OtherApps, which says when the device has no app for it.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        val message = when {
            name in STARTS ->
                "$name stops the app when the device has no app for it: use OtherApps (call, message, " +
                    "webPage, share, or open with its task), which says so in the failure toast, or, for " +
                    "one of the app's own screens, OwnScreens.open with an explicit intent."
            name in LAUNCHERS || (name == REGISTER && expression.isOnTheRegistry()) ->
                "A launcher made with $name stops the app when the device has no app for it: make it with " +
                    "rememberOtherAppLauncher and its task, whose launch says so in the failure toast."
            else -> return
        }
        report(Finding(Entity.from(expression), message))
    }

    /** `activityResultRegistry.register(…)`, the registry a launcher is made from by hand. */
    private fun KtCallExpression.isOnTheRegistry(): Boolean {
        val call = parent as? KtDotQualifiedExpression ?: return false
        return call.selectorExpression == this && call.receiverExpression.text.endsWith(REGISTRY)
    }

    private companion object {
        val STARTS = setOf("startActivity", "startActivities", "startActivityForResult", "startActivityIfNeeded")
        val LAUNCHERS = setOf("rememberLauncherForActivityResult", "registerForActivityResult")
        const val REGISTER = "register"
        const val REGISTRY = "activityResultRegistry"
    }
}
