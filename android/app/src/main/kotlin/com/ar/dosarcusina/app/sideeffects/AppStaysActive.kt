package com.ar.dosarcusina.app.sideeffects

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.PackageManagerCompat
import androidx.core.content.UnusedAppRestrictionsConstants
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * What Android says of putting an unused app to sleep (`PackageManagerCompat
 * .getUnusedAppRestrictionsStatus`), in the app's own terms: [UnusedAppRestrictionsConstants], one case each.
 */
enum class UnusedAppRestrictions {
    /** Android couldn't say. */
    ERROR,

    /** The phone has no such restriction. */
    FEATURE_NOT_AVAILABLE,

    /** The person turned it off for this app. */
    DISABLED,

    /** Android 11 or earlier, through Google Play: an unused app's permissions are taken away. */
    API_30_BACKPORT,

    /** Android 11: an unused app's permissions are taken away. */
    API_30,

    /** Android 12 and later: an unused app is put to sleep, its alarms stopped until it is opened. */
    API_31,
    ;

    companion object {
        /** The case for androidx's constant; one it doesn't know yet reads as [ERROR]. */
        fun of(constant: Int): UnusedAppRestrictions = when (constant) {
            UnusedAppRestrictionsConstants.FEATURE_NOT_AVAILABLE -> FEATURE_NOT_AVAILABLE
            UnusedAppRestrictionsConstants.DISABLED -> DISABLED
            UnusedAppRestrictionsConstants.API_30_BACKPORT -> API_30_BACKPORT
            UnusedAppRestrictionsConstants.API_30 -> API_30
            UnusedAppRestrictionsConstants.API_31 -> API_31
            else -> ERROR
        }
    }
}

/**
 * Whether Android may stop the app's reminders while the person doesn't open it, by the two switches
 * on the app's own page in the phone's settings: pausing the app when it isn't used (Android 12 and
 * later), and its battery use. People open the app rarely, so reminders keep coming only while both
 * let it stay active. The one rule for what the reminders' explanation and Setări say about it.
 */
data class AppStaysActive(
    val pauseWhenUnused: Switch,
    val battery: Switch,
    /** What the battery switch is set to, in the words this Android version shows. */
    val batteryChoice: BatteryChoice = BatteryChoice.UNRESTRICTED,
) {
    /** One of the two switches. */
    enum class Switch {
        /** This phone has no such switch, or nothing it does stops reminders. */
        ABSENT,

        /** On: Android may stop the reminders. */
        RESTRICTS,

        /** Changed as reminders need. */
        LETS_IT_STAY,
    }

    /** The battery setting that lets the app stay, as Android names it. */
    enum class BatteryChoice {
        /** „Fără restricții”, from Android 12. */
        UNRESTRICTED,

        /** „Neoptimizată”, Android 11's battery optimization list. */
        NOT_OPTIMIZED,
    }

    /** Which page „Deschide setările aplicației” opens. */
    enum class Page {
        /** The official way to the app's unused-app switch (`IntentCompat.createManageUnusedAppRestrictionsIntent`). */
        UNUSED_APP_RESTRICTIONS,

        /** The app's own page in the phone's settings, where its battery use is. */
        APP_DETAILS,
    }

    /** A switch on the app's page may still stop the reminders: the explanation asks, Setări says so. */
    val mayBePutToSleep: Boolean get() = pauseWhenUnused == Switch.RESTRICTS || battery == Switch.RESTRICTS

    /** The pause switch is on this phone, so it is named beside the battery one. */
    val namesPauseWhenUnused: Boolean get() = pauseWhenUnused != Switch.ABSENT

    /** The page the button opens: the unused-app one where that switch is, else the app's page. */
    val page: Page get() = if (namesPauseWhenUnused) Page.UNUSED_APP_RESTRICTIONS else Page.APP_DETAILS

    companion object {
        /** Android 12, the first that puts an unused app to sleep. */
        private const val FIRST_TO_PUT_APPS_TO_SLEEP: Int = 31

        /**
         * The two switches from what Android says. Pausing the app when unused is a switch only from
         * Android 12 ([UnusedAppRestrictions.API_31] on, [UnusedAppRestrictions.DISABLED] off; while
         * Android can't say, it is there but not counted as on, so nothing is said for a guess). On
         * Android 11 an unused app only loses its permissions, which stop no reminder, so it isn't
         * asked about there. The battery switch restricts unless the app is left out of battery
         * optimization, which Android 11 calls „Neoptimizată” and later ones „Fără restricții”.
         */
        fun of(
            unusedAppRestrictions: UnusedAppRestrictions,
            ignoringBatteryOptimizations: Boolean,
            sdk: Int,
        ): AppStaysActive =
            AppStaysActive(
                pauseWhenUnused = when {
                    sdk < FIRST_TO_PUT_APPS_TO_SLEEP -> Switch.ABSENT
                    unusedAppRestrictions == UnusedAppRestrictions.API_31 -> Switch.RESTRICTS
                    unusedAppRestrictions == UnusedAppRestrictions.DISABLED -> Switch.LETS_IT_STAY
                    unusedAppRestrictions == UnusedAppRestrictions.ERROR -> Switch.LETS_IT_STAY
                    else -> Switch.ABSENT
                },
                battery = if (ignoringBatteryOptimizations) Switch.LETS_IT_STAY else Switch.RESTRICTS,
                batteryChoice = if (sdk < FIRST_TO_PUT_APPS_TO_SLEEP) {
                    BatteryChoice.NOT_OPTIMIZED
                } else {
                    BatteryChoice.UNRESTRICTED
                },
            )

        /** [of] as the phone says now; read whenever the app comes back to the front. */
        suspend fun read(context: Context): AppStaysActive = of(
            unusedAppRestrictions = unusedAppRestrictions(context),
            // Unknown counts as left out: nothing is said for a guess.
            ignoringBatteryOptimizations = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) ?: true,
            sdk = Build.VERSION.SDK_INT,
        )

        private suspend fun unusedAppRestrictions(context: Context): UnusedAppRestrictions {
            val future = runCatching { PackageManagerCompat.getUnusedAppRestrictionsStatus(context) }
                .getOrNull() ?: return UnusedAppRestrictions.ERROR
            return suspendCancellableCoroutine { continuation ->
                future.addListener(
                    {
                        val status = runCatching { future.get() }.getOrNull()
                        if (continuation.isActive) {
                            continuation.resume(status?.let(UnusedAppRestrictions::of) ?: UnusedAppRestrictions.ERROR)
                        }
                    },
                    ContextCompat.getMainExecutor(context),
                )
                continuation.invokeOnCancellation { future.cancel(false) }
            }
        }

        /** The page to open for [page], started for a result so what the person changed is read on return. */
        fun intent(context: Context, page: Page): Intent = when (page) {
            Page.UNUSED_APP_RESTRICTIONS ->
                runCatching { IntentCompat.createManageUnusedAppRestrictionsIntent(context, context.packageName) }
                    .getOrNull() ?: appDetails(context)
            Page.APP_DETAILS -> appDetails(context)
        }

        /** The app's own page in the phone's settings, for a phone that can't open [intent]'s. */
        fun appDetails(context: Context): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }
}
