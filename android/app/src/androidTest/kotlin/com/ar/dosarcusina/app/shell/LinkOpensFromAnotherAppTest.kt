package com.ar.dosarcusina.app.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.appGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DeepLink
import com.ar.dosarcusina.ui.shell.PREF_ONBOARDING_DONE
import com.ar.dosarcusina.ui.shell.SettingsSection
import com.ar.dosarcusina.ui.shell.ShellSheet
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A link to a place in the app (`dosarcusina://`) another app opens ([AnotherAppActivity], a process
 * of its own, without asking for a new task, as a notes or a chat app does) lands on that place in
 * the binder's screens, in the app's own task at its root, never a second copy inside the sender's.
 */
@RunWith(AndroidJUnit4::class)
class LinkOpensFromAnotherAppTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun aLinkOpenedFromAnotherAppLandsInTheAppsOwnTask() {
        waitFor("the binder to open") { context.appGraph.binder.value is BinderState.Ready }
        // Past onboarding, so the shell takes the route (onboarding holds routes back).
        instrumentation.runOnMainSync {
            context.appGraph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
        }
        // Setări's „Despre”: a place every binder has.
        val route = AppRoute.Settings(SettingsSection.ABOUT)
        context.startActivity(
            Intent().apply {
                setClassName(instrumentation.context.packageName, AnotherAppActivity::class.java.name)
                data = Uri.parse(DeepLink.url(route))
                putExtra(AnotherAppActivity.EXTRA_APP, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        var binderScreens: MainActivity? = null
        waitFor("Setări's „Despre”") {
            binderScreens = resumed()
            val binder = (context.appGraph.binder.value as? BinderState.Ready)?.binder
            var shown: ShellSheet? = null
            binderScreens?.let { screens ->
                instrumentation.runOnMainSync { shown = binder?.let { screens.shell.router(it).sheets.shown } }
            }
            shown == ShellSheet.Settings(SettingsSection.ABOUT)
        }
        val screens = checkNotNull(binderScreens)
        // In the app's own task: opened inside the sender's, they would stand over its screen.
        assertTrue("Opened inside the sender's task", screens.isTaskRoot)
        instrumentation.runOnMainSync { screens.finish() }
    }

    /** The binder's screens, when they are in front. */
    private fun resumed(): MainActivity? {
        var found: MainActivity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .firstOrNull()
        }
        return found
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
        const val POLL_MS = 200L
    }
}
