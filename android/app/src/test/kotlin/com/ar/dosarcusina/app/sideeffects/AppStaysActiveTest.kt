package com.ar.dosarcusina.app.sideeffects

import androidx.core.content.UnusedAppRestrictionsConstants
import com.ar.dosarcusina.app.sideeffects.AppStaysActive.BatteryChoice
import com.ar.dosarcusina.app.sideeffects.AppStaysActive.Page
import com.ar.dosarcusina.app.sideeffects.AppStaysActive.Switch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Whether Android may put the app to sleep and stop its reminders, for every answer Android gives about
 * unused apps, both battery answers and Android 11, 12 and a recent Android: what the reminders'
 * explanation and Setări say, which switches they name and which page the button opens.
 */
class AppStaysActiveTest {
    /** What each answer about unused apps means for the pause switch, from Android 12 on. */
    private val pauseFromAndroid12 = mapOf(
        UnusedAppRestrictions.API_31 to Switch.RESTRICTS,
        UnusedAppRestrictions.DISABLED to Switch.LETS_IT_STAY,
        // Android couldn't say: the switch is named, but nothing is said for a guess.
        UnusedAppRestrictions.ERROR to Switch.LETS_IT_STAY,
        UnusedAppRestrictions.FEATURE_NOT_AVAILABLE to Switch.ABSENT,
        UnusedAppRestrictions.API_30 to Switch.ABSENT,
        UnusedAppRestrictions.API_30_BACKPORT to Switch.ABSENT,
    )

    @Test
    fun `every answer, battery and Android version gives its switches`() {
        assertEquals(UnusedAppRestrictions.entries.toSet(), pauseFromAndroid12.keys)
        for (sdk in listOf(ANDROID_11, ANDROID_12, RECENT_ANDROID)) {
            for (status in UnusedAppRestrictions.entries) {
                for (ignoring in listOf(true, false)) {
                    val pause = if (sdk == ANDROID_11) Switch.ABSENT else pauseFromAndroid12.getValue(status)
                    val battery = if (ignoring) Switch.LETS_IT_STAY else Switch.RESTRICTS
                    val choice = if (sdk == ANDROID_11) BatteryChoice.NOT_OPTIMIZED else BatteryChoice.UNRESTRICTED
                    assertEquals(
                        AppStaysActive(pause, battery, choice),
                        AppStaysActive.of(status, ignoring, sdk),
                        "Android $sdk, $status, battery left out: $ignoring",
                    )
                }
            }
        }
    }

    @Test
    fun `on Android 11 only the battery is asked about, and the button opens the app's page`() {
        for (status in UnusedAppRestrictions.entries) {
            val restricted = AppStaysActive.of(status, ignoringBatteryOptimizations = false, sdk = ANDROID_11)
            assertEquals(true, restricted.mayBePutToSleep, "$status")
            assertEquals(false, restricted.namesPauseWhenUnused, "$status")
            assertEquals(Page.APP_DETAILS, restricted.page, "$status")
            val unrestricted = AppStaysActive.of(status, ignoringBatteryOptimizations = true, sdk = ANDROID_11)
            assertEquals(false, unrestricted.mayBePutToSleep, "$status")
        }
    }

    @Test
    fun `the battery line names Android 11's „Neoptimizata” and later Androids' „Fara restrictii”`() {
        for (sdk in listOf(ANDROID_11, ANDROID_12, ANDROID_12L, RECENT_ANDROID)) {
            for (status in UnusedAppRestrictions.entries) {
                assertEquals(
                    if (sdk == ANDROID_11) BatteryChoice.NOT_OPTIMIZED else BatteryChoice.UNRESTRICTED,
                    AppStaysActive.of(status, ignoringBatteryOptimizations = false, sdk = sdk).batteryChoice,
                    "Android $sdk, $status",
                )
            }
        }
    }

    @Test
    fun `from Android 12, the app may be put to sleep while either switch is still on`() {
        for (sdk in listOf(ANDROID_12, RECENT_ANDROID)) {
            for (status in UnusedAppRestrictions.entries) {
                for (ignoring in listOf(true, false)) {
                    val state = AppStaysActive.of(status, ignoring, sdk)
                    assertEquals(
                        status == UnusedAppRestrictions.API_31 || !ignoring,
                        state.mayBePutToSleep,
                        "Android $sdk, $status, battery left out: $ignoring",
                    )
                }
            }
        }
    }

    @Test
    fun `the pause switch is named, and its page opened, only where the phone has it`() {
        for (status in UnusedAppRestrictions.entries) {
            val state = AppStaysActive.of(status, ignoringBatteryOptimizations = false, sdk = RECENT_ANDROID)
            val hasIt = status in setOf(
                UnusedAppRestrictions.API_31,
                UnusedAppRestrictions.DISABLED,
                UnusedAppRestrictions.ERROR,
            )
            assertEquals(hasIt, state.namesPauseWhenUnused, "$status")
            assertEquals(if (hasIt) Page.UNUSED_APP_RESTRICTIONS else Page.APP_DETAILS, state.page, "$status")
        }
    }

    @Test
    fun `androidx's answers read as their cases, and one it adds later as an error`() {
        assertEquals(UnusedAppRestrictions.ERROR, UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.ERROR))
        assertEquals(
            UnusedAppRestrictions.FEATURE_NOT_AVAILABLE,
            UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.FEATURE_NOT_AVAILABLE),
        )
        assertEquals(UnusedAppRestrictions.DISABLED, UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.DISABLED))
        assertEquals(
            UnusedAppRestrictions.API_30_BACKPORT,
            UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.API_30_BACKPORT),
        )
        assertEquals(UnusedAppRestrictions.API_30, UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.API_30))
        assertEquals(UnusedAppRestrictions.API_31, UnusedAppRestrictions.of(UnusedAppRestrictionsConstants.API_31))
        assertEquals(UnusedAppRestrictions.ERROR, UnusedAppRestrictions.of(UNKNOWN_ANSWER))
    }

    private companion object {
        const val ANDROID_11 = 30
        const val ANDROID_12 = 31
        const val ANDROID_12L = 32
        const val RECENT_ANDROID = 36
        const val UNKNOWN_ANSWER = 99
    }
}
