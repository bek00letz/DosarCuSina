package com.ar.dosarcusina.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import com.ar.dosarcusina.app.capture.AppCaptureIntegration
import com.ar.dosarcusina.app.capture.PDFTextLines
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.PhoneDatabases
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.app.saving.MainThreadSaves
import com.ar.dosarcusina.app.security.AndroidDeviceSecurity
import com.ar.dosarcusina.app.security.AndroidLockPrompt
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.share.AndroidInboxNoticeCenter
import com.ar.dosarcusina.app.share.CaptureInboxPreviewer
import com.ar.dosarcusina.app.sideeffects.AndroidMidnightAlarm
import com.ar.dosarcusina.app.sideeffects.AndroidNotificationClient
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.app.sideeffects.TimeChanges
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.app.widgets.UpcomingWidgetProvider
import com.ar.dosarcusina.ui.locks.UnlockSession
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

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
        graph = AppGraph(
            places = places,
            databases = PhoneDatabases(this),
            log = log,
            preferencesWriter = Executors.newSingleThreadExecutor(::preferencesThread),
            sealer = KeystoreSecretSealer.android(),
            notificationClient = notificationClient,
            widgetUpdater = WidgetUpdater { UpcomingWidgetProvider.updateAll(this) },
            inboxNoticeCenter = AndroidInboxNoticeCenter(this),
            inboxPreviewer = CaptureInboxPreviewer(this),
            midnightAlarm = AndroidMidnightAlarm(this),
            mainThread = MainThreadSaves.android(
                log,
                debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            ),
        )
        graph.start(scope)
        TimeChanges.listenWhileRunning(this)
    }

    private fun preferencesThread(work: Runnable) = Thread(work, "Preferences").apply { isDaemon = true }
}

/** The app's one graph, from any of its contexts: an activity's, a screen's (`LocalContext.current`). */
val Context.appGraph: AppGraph get() = (applicationContext as DosarApplication).graph
