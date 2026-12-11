package com.ar.dosarcusina.app

import android.app.Application
import android.content.Context
import com.ar.dosarcusina.app.capture.AppCaptureIntegration
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.PhoneDatabases
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.share.AndroidInboxNoticeCenter
import com.ar.dosarcusina.app.share.CaptureInboxPreviewer
import com.ar.dosarcusina.app.sideeffects.AndroidMidnightAlarm
import com.ar.dosarcusina.app.sideeffects.AndroidNotificationClient
import com.ar.dosarcusina.app.sideeffects.TimeChanges
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.app.widgets.UpcomingWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.Locale
import java.util.concurrent.Executors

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

    override fun onCreate() {
        super.onCreate()
        Locale.setDefault(AppLocale.locale)
        AppLocale.tellTheSystem(this)
        AppCaptureIntegration.install()
        val places = AppPlaces.under(files = filesDir, cache = cacheDir)
        val log = PhoneLog()
        val notificationClient = AndroidNotificationClient(this, places.reminders, log).apply {
            ensureChannels()
        }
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
        )
        graph.start(scope)
        TimeChanges.listenWhileRunning(this)
    }

    private fun preferencesThread(work: Runnable) = Thread(work, "Preferences").apply { isDaemon = true }
}

/** The app's one graph, from any of its contexts: an activity's, a screen's (`LocalContext.current`). */
val Context.appGraph: AppGraph get() = (applicationContext as DosarApplication).graph
