package com.ar.dosarcusina.app.locale

import android.app.UiModeManager
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dark mode follows the phone while the app is open, and the app stays Romanian: the app lays only
 * its language over the phone's configuration (AppLocale), so the activity, which keeps itself
 * through a change of dark mode, reads the new one. Android 12 and later let a test change dark
 * mode for the app alone.
 */
@RunWith(AndroidJUnit4::class)
class DarkModeFollowsTheSystemTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun darkModeChangesWhileTheAppIsOpenAndTheAppStaysRomanian() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val uiModes = context.getSystemService(UiModeManager::class.java)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var night = false
            scenario.onActivity { night = it.resources.configuration.isNightModeActive }
            uiModes.setApplicationNightMode(if (night) UiModeManager.MODE_NIGHT_NO else UiModeManager.MODE_NIGHT_YES)
            try {
                var now = night
                waitFor("the activity to read the new dark mode") {
                    scenario.onActivity { now = it.resources.configuration.isNightModeActive }
                    now != night
                }
                var language = ""
                scenario.onActivity { language = it.resources.configuration.locales[0].language }
                assertEquals("ro", language)
            } finally {
                uiModes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
            }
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
        /** How long a phone may take to hand the activity the change: far more than it needs, a bound only. */
        const val WAIT_MS = 10_000L
        const val POLL_MS = 100L
    }
}
