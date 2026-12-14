package com.ar.dosarcusina.ui.locks

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ar.dosarcusina.ui.ds.DS

/**
 * Whether the app is covered right now (the app lock or the privacy cover), provided by the root.
 * Everything of the app stays composed under the cover, so an open sheet keeps what was typed in it
 * and a photo or file being picked still arrives; [hiddenWhileCovered] keeps it out of sight and out
 * of TalkBack's reach meanwhile, in the app's window and in every sheet's own window alike.
 */
val LocalAppCovered = compositionLocalOf { false }

/**
 * Hides what it is set on while the app is covered: nothing drawn, nothing TalkBack can read. The
 * one way the app's content and its sheets go out of sight under the lock.
 */
fun Modifier.hiddenWhileCovered(covered: Boolean): Modifier =
    if (covered) alpha(0f).clearAndSetSemantics {} else this

/**
 * The app lock in a window of its own above every other window of the app, a sheet's and a
 * dialog's included, as the iPhone app's `LockWindowHost` draws it above every sheet. Back leaves
 * the app as it is (the lock can't be closed by it), the way the home button would.
 */
@Composable
fun LockWindow(content: @Composable () -> Unit) {
    val activity: Activity? = LocalActivity.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler { activity?.moveTaskToBack(true) }
        Box(Modifier.fillMaxSize().background(DS.colors.background)) { content() }
    }
}
