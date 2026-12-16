package com.ar.dosarcusina.app

import android.content.Context
import android.content.Intent
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.ui.capture.CaptureFlowInput
import com.ar.dosarcusina.ui.shell.AppNavigator
import kotlinx.coroutines.CoroutineScope

/**
 * Google Play's screenshots are taken from the debug build only (its own `ScreenshotStage`, in
 * src/debug): a release build is never a screenshot run and opens nothing for one.
 */
object ScreenshotStage {
    /** Never a screenshot run's places: the app keeps what it keeps where it always does. */
    @Suppress("UnusedParameter", "FunctionOnlyReturningConstant")
    fun places(context: Context): AppPlaces? = null

    /** Nothing to open. */
    @Suppress("UnusedParameter")
    fun prepare(context: Context, intent: Intent?, navigator: AppNavigator, scope: CoroutineScope) = Unit

    /** No invoice to read. */
    @Suppress("UnusedParameter", "FunctionOnlyReturningConstant")
    fun captureInput(context: Context): CaptureFlowInput? = null
}
