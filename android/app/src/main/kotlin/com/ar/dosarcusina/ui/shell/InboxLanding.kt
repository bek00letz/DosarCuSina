package com.ar.dosarcusina.ui.shell

import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/**
 * Opening the app while something shared waits lands on Adaugă › De verificat, once, as the iPhone
 * app's `InboxLanding`.
 *
 * When the app comes to the front from the background and something arrived that the person hasn't
 * seen in De verificat yet, it opens there through the [AppNavigator], like a link: so only once the
 * app lock lets the navigator hand it out. It never fights the person:
 * - a route they are opening wins (a reminder, a link, a widget, the share's own notice, whose tap
 *   opens De verificat anyway);
 * - nothing moves while something is open over the tabs (a sheet, a form, a dialog, onboarding);
 * - what De verificat has shown counts as seen ([markSeen], kept on the phone), so it lands once per
 *   arrival, and never for a practice item.
 *
 * Unlike the iPhone, it never waits for a route to come with the opening: Android hands the activity
 * the intent it was opened with (`onCreate`, `onNewIntent`) before it resumes, so by [didBecomeActive]
 * the navigator already knows.
 */
class InboxLanding(private val preferences: PhonePreferences) {
    /** A cold start counts as coming from the background. */
    private var cameFromBackground = true

    /** The navigator's count when the app last left, so a route opened since is known. */
    private var routesBeforeBackground = 0

    /** The newest arrival De verificat has shown. */
    val seenThrough: Instant?
        get() = (preferences[SEEN_THROUGH_KEY] as? JsonPrimitive)?.content?.let(MachineText::moment)

    /** What De verificat shows now has been seen. */
    fun markSeen(items: List<InboxItem>) {
        val newest = items.filterNot { it.isPractice }.maxOfOrNull { it.receivedAt } ?: return
        if (newest <= (seenThrough ?: Instant.MIN)) return
        preferences[SEEN_THROUGH_KEY] = JsonPrimitive(MachineText.moment(newest))
    }

    /** The app went to the background. */
    fun didEnterBackground(navigator: AppNavigator) {
        cameFromBackground = true
        routesBeforeBackground = navigator.openCount
    }

    /**
     * The app is in front again. Opens De verificat when something new waits, no route came with the
     * app and nothing is open over the tabs; returns whether it did. Once per coming back: what it
     * decides holds until the app leaves again.
     */
    fun didBecomeActive(waiting: () -> List<InboxItem>, navigator: AppNavigator, isBusy: () -> Boolean): Boolean {
        if (!cameFromBackground) return false
        cameFromBackground = false
        val routeOpened = navigator.openCount != routesBeforeBackground || navigator.pendingRoute != null
        val lands = !routeOpened && owesLanding(waiting(), seenThrough) && !isBusy()
        if (lands) navigator.open(ROUTE)
        return lands
    }

    companion object {
        /** De verificat: the top of the Adaugă tab. */
        val ROUTE: AppRoute = AppRoute.Intake

        /** The iPhone app's key. */
        const val SEEN_THROUGH_KEY: String = "inbox.seenThrough"

        /** Whether something real arrived that De verificat hasn't shown yet. */
        fun owesLanding(waiting: List<InboxItem>, seenThrough: Instant?): Boolean =
            waiting.any { !it.isPractice && it.receivedAt > (seenThrough ?: Instant.MIN) }
    }
}
