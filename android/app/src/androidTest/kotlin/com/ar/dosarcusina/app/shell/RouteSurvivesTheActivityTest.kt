package com.ar.dosarcusina.app.shell

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.appGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.AppTab
import com.ar.dosarcusina.ui.shell.DeepLink
import com.ar.dosarcusina.ui.shell.PREF_ONBOARDING_DONE
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A route the app was opened with, and the place it opened, survive the activity being made again:
 * on Android 13 and later the system makes it again on a first launch, as it applies the app's
 * language. Before the shell was kept outside the activity, the route (in the activity's navigator,
 * or already in the shell's router) went with the first activity, and the app opened on Dosar.
 */
@RunWith(AndroidJUnit4::class)
class RouteSurvivesTheActivityTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun aLinkTheAppWasOpenedWithLandsAfterTheActivityIsMadeAgain() {
        val url = Uri.parse(DeepLink.url(AppRoute.Upcoming))
        val link = Intent(Intent.ACTION_VIEW, url, context, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(link).use { scenario ->
            waitFor("the binder to open") { context.appGraph.binder.value is BinderState.Ready }
            // Past onboarding, so the shell takes the route (onboarding holds routes back).
            scenario.onActivity { context.appGraph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true) }
            scenario.recreate()
            var tab: AppTab? = null
            waitFor("the link's tab") {
                scenario.onActivity { activity ->
                    val binder = (context.appGraph.binder.value as? BinderState.Ready)?.binder
                    tab = binder?.let { activity.shell.router(it).tab }
                }
                tab == AppTab.UPCOMING
            }
            assertEquals(AppTab.UPCOMING, tab)
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Waited ${WAIT_MS / 1000} s for $what" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private companion object {
        /** How long a phone may take to open the binder and draw: far more than it needs, a bound only. */
        const val WAIT_MS = 30_000L
        const val POLL_MS = 100L
    }
}
