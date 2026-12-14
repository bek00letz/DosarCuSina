@file:Suppress("MatchingDeclarationName") // LockCover, WindowPrivacyPolicy, and PrivacyCoverView live together.

package com.ar.dosarcusina.ui.locks

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSMotion
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalReduceMotion

/**
 * What covers the app right now, if anything, matching iOS `LockCover` (`LockWindow.swift`).
 */
enum class LockCover {
    /** The app lock: nothing of the app shows or can be reached until unlocked. */
    LOCK,

    /** The privacy cover when leaving the foreground while locked content could be on screen. */
    PRIVACY,
    ;

    enum class Phase {
        ACTIVE,
        INACTIVE,
        BACKGROUND,
    }

    companion object {
        /**
         * What covers the app. On a phone with no screen lock ([hasScreenLock] false) the locks don't lock, so
         * nothing covers it: whoever holds the phone opens the app anyway, and its screenshots work.
         */
        fun decide(
            appLockEnabled: Boolean,
            anySectionLocked: Boolean,
            isSessionUnlocked: Boolean,
            phase: Phase,
            isAuthenticating: Boolean,
            hasScreenLock: Boolean,
        ): LockCover? = when {
            !hasScreenLock -> null
            appLockEnabled && !isSessionUnlocked -> LOCK
            phase == Phase.ACTIVE -> null
            phase == Phase.INACTIVE && isAuthenticating -> null
            !appLockEnabled && !(isSessionUnlocked && anySectionLocked) -> null
            else -> PRIVACY
        }
    }
}

/**
 * Window-level screenshot & recent-apps snapshot rules across Android 13+ (`setRecentsScreenshotEnabled`)
 * and Android 11–12 (`FLAG_SECURE`).
 *
 * - On Android 13+: recent-apps previews are disabled whenever any lock exists (`appLockEnabled || anySectionLocked`),
 *   while `FLAG_SECURE` is set only when the screen is currently locked,
 *   so scrolling screenshots ("Capture more") keep working when unlocked!
 * - On Android 11–12: `setRecentsScreenshotEnabled` does not exist, so `FLAG_SECURE` covers whenever
 *   any lock applies or the screen is showing a lock gate.
 */
data class WindowPrivacyPolicy(
    val recentsScreenshotEnabled: Boolean,
    val flagSecure: Boolean,
) {
    companion object {
        fun decide(
            sdkInt: Int,
            appLockEnabled: Boolean,
            anySectionLocked: Boolean,
            isSessionUnlocked: Boolean,
            isScreenShowingLockedGate: Boolean,
            hasScreenLock: Boolean,
        ): WindowPrivacyPolicy {
            // No screen lock, no locks: recent apps show the app and screenshots work, as for a binder with none.
            if (!hasScreenLock) return WindowPrivacyPolicy(recentsScreenshotEnabled = true, flagSecure = false)
            val currentlyLocked = (appLockEnabled && !isSessionUnlocked) || isScreenShowingLockedGate
            return if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                WindowPrivacyPolicy(
                    recentsScreenshotEnabled = !(appLockEnabled || anySectionLocked),
                    flagSecure = currentlyLocked,
                )
            } else {
                WindowPrivacyPolicy(
                    recentsScreenshotEnabled = false,
                    flagSecure = currentlyLocked || appLockEnabled || (isSessionUnlocked && anySectionLocked),
                )
            }
        }
    }
}

/** Applies [policy] to the hosting [Activity] window and clears focus/keyboard when covered. */
@Composable
fun ApplyWindowPrivacy(
    activity: Activity?,
    policy: WindowPrivacyPolicy,
    cover: LockCover?,
) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(cover) {
        if (cover != null) focusManager.clearFocus(force = true)
    }
    DisposableEffect(activity, policy) {
        if (activity != null) {
            if (policy.flagSecure) {
                activity.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.setRecentsScreenshotEnabled(policy.recentsScreenshotEnabled)
            }
        }
        onDispose {}
    }
}

/**
 * Full-screen privacy cover shown immediately when leaving the foreground with sensitive content
 * unlocked, and fading out cleanly with [DSMotion.STANDARD] upon return.
 */
@Composable
fun PrivacyCoverOverlay(visible: Boolean) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(DSMotion.STANDARD.spec(reduceMotion)),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().background(DS.colors.background).padding(DSSpace.xl),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DSSpace.s),
            ) {
                DSIcon(DSSymbol.LOCK, tint = DS.colors.accent, size = DSIconSize.hero)
                DSText(stringResource(R.string.app_name), style = DSTextStyle.TITLE)
            }
        }
    }
}
