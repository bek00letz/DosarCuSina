package com.ar.dosarcusina.app

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.lifecycleScope
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.app.security.AndroidLockPrompt
import com.ar.dosarcusina.app.share.ContentItem
import com.ar.dosarcusina.app.share.OpenedFile
import com.ar.dosarcusina.app.share.ShareReceiveActivity
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DosarTheme
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.AppNavigator
import com.ar.dosarcusina.ui.shell.AppRoot
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.ShellKeeper
import com.ar.dosarcusina.ui.shell.DeepLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    /** The shell's routes and places, kept by [MainModel] across this activity being made again. */
    private val model: MainModel by viewModels()
    private val navigator: AppNavigator get() = model.shell.navigator

    /** The shell this activity draws, for the tests on a phone. */
    internal val shell: ShellKeeper get() = model.shell
    /** The app's one session ([DosarApplication.unlockSession]): this activity made again keeps it. */
    private val unlockSession: UnlockSession get() = (application as DosarApplication).unlockSession

    /**
     * Its own session, lost whenever the activity was made again (the phone turned, dark mode, the text
     * size): every lock closed and an open sheet's words gone. Switched off; kept as the way back.
     */
    private val activitySession by lazy { UnlockSession(prompt = AndroidLockPrompt { this }) }

    // Romanian on every phone, before Android 13 too (AppLocale).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The link the app was opened with is followed once: an activity made again (for the app's
        // language on a first launch, or after its process was let go) never follows it a second
        // time. The route it gave waits in the model's navigator, which the new activity finds.
        if (savedInstanceState == null) {
            handleIntent(intent)
            // A screenshot run's scene (debug builds only); nothing in any other launch. Its work runs
            // in the model's scope, so the activity made again for the app's language doesn't end it.
            ScreenshotStage.prepare(applicationContext, intent, navigator, model.viewModelScope)
        }
        (application as DosarApplication).asksOn(this)
        val session = if (SESSION_PER_ACTIVITY) activitySession else unlockSession
        setContent {
            DosarTheme {
                AppRoot(
                    graph = appGraph,
                    keeper = model.shell,
                    unlockSession = session,
                )
            }
        }
    }

    // The activity keeps itself through a turn, dark mode or a new text size (the manifest's
    // configChanges); the bars' icons follow dark mode again here, as they did when it was made again.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onStart() {
        super.onStart()
        Clipboard.appStarted(this)
        val binder = (appGraph.binder.value as? BinderState.Ready)?.binder ?: return
        lifecycleScope.launch { appGraph.sideEffects.reconcileNow(binder) }
    }

    // Android hands the clipboard to the app only once its window has focus: a personal copy waiting
    // since the person left is checked then (Clipboard, PersonalCopies).
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        Clipboard.windowFocusChanged(this, hasFocus)
    }

    override fun onDestroy() {
        (application as DosarApplication).stopsAskingOn(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == ACTION_COMPLETE_PROTECTED) {
            val rawId = intent.getStringExtra(EXTRA_OBLIGATION_ID)
            val id = rawId?.let { try { UUID.fromString(it) } catch (_: IllegalArgumentException) { null } }
            val cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO))
            if (id != null && cycle != null) {
                navigator.open(AppRoute.Completion(id, cycle))
                return
            }
        }
        val data = intent.data
        when {
            intent.action == Intent.ACTION_VIEW && data != null && data.scheme == ContentResolver.SCHEME_CONTENT ->
                openFile(data, intent.type)
            else -> intent.dataString?.let(DeepLink::route)?.let(navigator::open)
        }
    }

    /**
     * A file another app opened with the app (a tap in Files, an attachment, a download), or a
     * backup the share handed over ([openFileIntent]), sent where its first bytes say ([OpenedFile]):
     * a backup to Setări's „Pune înapoi o copie” through the [navigator], so it waits behind the app
     * lock as every route does; a photo, a PDF or text to De verificat through the share; anything
     * else said plainly. Read away from the main thread, in the model's scope, so the activity made
     * again meanwhile loses nothing.
     */
    private fun openFile(uri: Uri, type: String?) {
        val file = ContentItem(applicationContext.contentResolver, uri, type, isOwn = false)
        val app = applicationContext
        model.viewModelScope.launch {
            val destination = withContext(Dispatchers.IO) {
                OpenedFile.destination(OpenedFile.header(file::open), file.mimeType, file.name)
            }
            when (destination) {
                // One that couldn't be read is read again by the restore, which says why it can't.
                OpenedFile.Destination.RESTORE, OpenedFile.Destination.UNREAD -> navigator.openBackup(uri.toString())
                OpenedFile.Destination.INBOX ->
                    app.startActivity(ShareReceiveActivity.receiving(app, uri, file.mimeType))
                OpenedFile.Destination.CANNOT_OPEN -> navigator.cannotOpenFile()
            }
        }
    }

    companion object {
        /** Each activity had its own unlock session. Switched off: the app keeps one ([DosarApplication]). */
        private const val SESSION_PER_ACTIVITY = false

        const val ACTION_COMPLETE_PROTECTED: String = "com.ar.dosarcusina.action.COMPLETE_PROTECTED"
        private const val EXTRA_OBLIGATION_ID = "dosar.complete.obligationId"
        private const val EXTRA_CYCLE_ISO = "dosar.complete.cycleIso"

        /**
         * Opens the app with a file another app handed over ([uri], read with the grant it came
         * with), as a file opened from Files is: the share hands a backup shared alone over this way.
         */
        fun openFileIntent(context: Context, uri: Uri): Intent =
            Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java).apply {
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }

        fun completeProtectedIntent(context: Context, obligationId: UUID, cycle: CalendarDay): Intent =
            Intent(context, MainActivity::class.java).apply {
                action = ACTION_COMPLETE_PROTECTED
                putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
                putExtra(EXTRA_CYCLE_ISO, cycle.isoString)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
    }
}

/**
 * What [MainActivity] keeps while it is made again: the shell's navigator, with any route not yet
 * opened, and the open binder's router. A new process starts with a new one, from the places the
 * activity's saved state kept ([ShellKeeper.keptIn]) when Android closed the app in the background.
 */
class MainModel(handle: SavedStateHandle) : ViewModel() {
    val shell: ShellKeeper = ShellKeeper.keptIn(handle)
}
