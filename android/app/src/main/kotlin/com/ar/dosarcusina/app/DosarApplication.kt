package com.ar.dosarcusina.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.snapshotFlow
import com.ar.dosarcusina.app.capture.AppCaptureIntegration
import com.ar.dosarcusina.app.capture.PDFTextLines
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.PhoneDatabases
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.app.saving.MainThreadSaves
import com.ar.dosarcusina.app.security.AndroidDeviceSecurity
import com.ar.dosarcusina.app.security.AndroidKeyPrompt
import com.ar.dosarcusina.app.security.AndroidLockPrompt
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.security.codes.BinderCodes
import com.ar.dosarcusina.app.security.codes.CodeMove
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.KeysFileStore
import com.ar.dosarcusina.app.security.codes.KeystorePhoneKeys
import com.ar.dosarcusina.app.security.codes.LegacyCodes
import com.ar.dosarcusina.app.share.AndroidInboxNoticeCenter
import com.ar.dosarcusina.app.share.CaptureInboxPreviewer
import com.ar.dosarcusina.app.sideeffects.AndroidMidnightAlarm
import com.ar.dosarcusina.app.sideeffects.AndroidNotificationClient
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.app.sideeffects.TimeChanges
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.app.widgets.UpcomingWidgetProvider
import com.ar.dosarcusina.ui.locks.UnlockSession
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app as it starts: in Romanian ([AppLocale]), with its one [graph], which opens the binder away
 * from the main thread at once. Screens reach the graph through [appGraph].
 */
class DosarApplication : Application() {
    /** Everything the screens stand on, made once. */
    lateinit var graph: AppGraph
        private set

    /** The app's own work, for as long as it runs. */
    private val scope = CoroutineScope(SupervisorJob())

    /** The activity the phone's lock asks on: the one on screen, never kept alive by the app. */
    @Volatile
    private var promptActivity: WeakReference<Activity>? = null

    /**
     * The one unlock session for the app lock and the section locks, for as long as the app runs, as
     * iOS's one `BiometricVaultManager`: an activity made again (the phone turned, dark mode, the text
     * size) keeps it, and an open sheet with it. Its timing is its own ([UnlockSession.AWAY_GRACE_MILLIS]).
     */
    val unlockSession: UnlockSession by lazy {
        UnlockSession(
            prompt = AndroidLockPrompt { promptActivity?.get() },
            deviceSecurity = AndroidDeviceSecurity(this),
            keyPrompt = AndroidKeyPrompt { promptActivity?.get() },
        )
    }

    /** [activity] is the one on screen now: the lock asks on it. */
    fun asksOn(activity: Activity) {
        promptActivity = WeakReference(activity)
    }

    /** [activity] is gone: the lock no longer asks on it. */
    fun stopsAskingOn(activity: Activity) {
        if (promptActivity?.get() === activity) promptActivity = null
    }

    override fun onCreate() {
        super.onCreate()
        Locale.setDefault(AppLocale.locale)
        AppLocale.tellTheSystem(this)
        AppCaptureIntegration.install()
        // PDFBox reads its fonts' tables through the app's assets: set up once, before capture, a
        // page's coverage or a share reads any PDF.
        PDFTextLines.initIfNeeded(this)
        // A screenshot run keeps everything in a folder of its own (debug builds only, ScreenshotStage).
        val places = ScreenshotStage.places(this) ?: AppPlaces.under(files = filesDir, cache = cacheDir)
        val log = PhoneLog()
        ReminderChannels.ensure(this)
        val notificationClient = AndroidNotificationClient(this, places.reminders, log)
        val deviceSecurity = AndroidDeviceSecurity(this)
        val legacy = LegacyCodes(
            KeystoreSecretSealer.android(),
            keyKept = { KeystoreSecretSealer.androidKeyKept() },
            forgetKey = { KeystoreSecretSealer.forgetAndroidKey() },
        )
        val codes = CodeVault(
            legacy = legacy,
            phoneKeys = KeystorePhoneKeys(hasScreenLock = deviceSecurity::hasScreenLock),
            file = KeysFileStore(places.secrets, ::syncFolder),
            hasScreenLock = deviceSecurity::hasScreenLock,
            log = log,
        )
        graph = AppGraph(
            places = places,
            databases = PhoneDatabases(this),
            log = log,
            preferencesWriter = Executors.newSingleThreadExecutor(::preferencesThread),
            sealer = codes,
            notificationClient = notificationClient,
            widgetUpdater = WidgetUpdater { UpcomingWidgetProvider.updateAll(this) },
            inboxNoticeCenter = AndroidInboxNoticeCenter(this),
            inboxPreviewer = CaptureInboxPreviewer(this),
            midnightAlarm = AndroidMidnightAlarm(this),
            mainThread = MainThreadSaves.android(
                log,
                debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            ),
            // At the first start with no code of the first form left, its key goes.
            binderStarts = { binder ->
                log.attempt(FORGETTING_FIRST_FORM) {
                    legacy.forgetUnlessNeeded(
                        stillNeeded = { BinderCodes.holdsFormBefore(binder.snapshot.value) },
                        writtenThrough = { binder.store.writtenThrough() },
                    )
                }
            },
        )
        graph.start(scope)
        followCodes(codes, legacy, log)
        TimeChanges.listenWhileRunning(this)
    }

    /**
     * The codes' keys readied once the binder is open, away from it (until then codes are sealed and opened
     * as before), and followed while the app runs.
     */
    private fun followCodes(codes: CodeVault, legacy: LegacyCodes, log: PhoneLog) {
        scope.launch(Dispatchers.IO) {
            val binder = graph.binder.filterIsInstance<BinderState.Ready>().first().binder
            codes.prepare(binderHoldsSealedToAPair = BinderCodes.holdsSealedToAPair(binder.snapshot.value))
            // The phone's screen lock, set or taken away while the app runs, and keys that couldn't be read
            // just now, are followed each time the app is back in front, not only at the next start. Codes
            // of the first form move to the pair once it is ready, and again once the recovery code opened
            // the codes or made a new pair; one that didn't is tried again then.
            val inFront = snapshotFlow { unlockSession.locksApply to unlockSession.timesInFront }
            combine(inFront, codes.recovery.status) { front, _ -> front }.collect {
                codes.checkAgain()
                (graph.binder.value as? BinderState.Ready)?.binder?.let { open ->
                    CodeMove.follow(open.snapshot.value, open.unit, codes, legacy, log)
                }
            }
        }
    }

    /** The folder's own entries made durable after a rename; where the phone refuses, they stay as it left them. */
    private fun syncFolder(folder: File) {
        try {
            val descriptor = Os.open(folder.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        } catch (_: ErrnoException) {
            // The rename itself is done: the keys read either way.
        }
    }

    private fun preferencesThread(work: Runnable) = Thread(work, "Preferences").apply { isDaemon = true }
}

/** The app's one graph, from any of its contexts: an activity's, a screen's (`LocalContext.current`). */
val Context.appGraph: AppGraph get() = (applicationContext as DosarApplication).graph

private const val FORGETTING_FIRST_FORM = "codes.forgetFirstFormKey"
