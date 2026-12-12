package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.share.InboxNotice
import com.ar.dosarcusina.app.share.InboxNoticeCenter
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.widgets.WidgetFeed
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.settings.PREF_REMINDER_MINUTE
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Platform hook notifying home screen widgets that [WidgetFeed] changed. */
fun interface WidgetUpdater {
    fun updateAll()

    companion object {
        val NO_OP: WidgetUpdater = WidgetUpdater {}
    }
}

/** Small companion file written beside `widget-snapshot.json` so widgets know lock & open state. */
data class WidgetStateMeta(
    val appLockOn: Boolean,
    val hasOpenedOnce: Boolean,
) {
    companion object {
        private const val FILE_NAME = "widget-state.json"

        fun fileIn(widgetsDir: File): File = File(widgetsDir, FILE_NAME)

        fun read(widgetsDir: File, log: PersistenceLog): WidgetStateMeta {
            val obj = JsonFileStore.readJson(fileIn(widgetsDir), log, "Reading widget state") as? JsonObject
                ?: return WidgetStateMeta(appLockOn = false, hasOpenedOnce = false)
            return WidgetStateMeta(
                appLockOn = obj["appLockOn"]?.jsonPrimitive?.booleanOrNull == true,
                hasOpenedOnce = obj["hasOpenedOnce"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }

        fun write(widgetsDir: File, meta: WidgetStateMeta, log: PersistenceLog) {
            val obj = buildJsonObject {
                put("appLockOn", JsonPrimitive(meta.appLockOn))
                put("hasOpenedOnce", JsonPrimitive(meta.hasOpenedOnce))
            }
            JsonFileStore.writeJson(fileIn(widgetsDir), obj, log, "Writing widget state")
        }
    }
}

/**
 * The one coordinator owning notifications, alarms, widget feed snapshots, outside action retry
 * state, and widget queue draining, matching iOS `SideEffectsCoordinator`.
 */
@Suppress("LongParameterList")
class SideEffectsCoordinator(
    private val places: AppPlaces,
    private val preferences: PhonePreferences,
    private val notificationClient: NotificationClient,
    private val widgetUpdater: WidgetUpdater,
    private val outsideEngine: OutsideActionEngine,
    private val completionQueue: WidgetCompletionQueue,
    private val failures: OutsideActionFailures,
    private val log: PersistenceLog,
    private val clock: () -> Instant = Instant::now,
    private val zoneProvider: () -> ZoneId = DosarCalendar::zone,
    /** What other apps shared: the share's notice is withdrawn once none of what it announced waits. */
    private val inbox: ShareInbox? = null,
    /** The share's notice on the phone ([InboxNotice]). */
    private val inboxNotice: InboxNoticeCenter = InboxNoticeCenter.NONE,
    /** The next midnight's pass ([TimeChanges]), set again by every pass. */
    private val midnightAlarm: MidnightAlarm = MidnightAlarm.NONE,
) {
    private val reconciler = NotificationReconciler(notificationClient)
    private val reconcileMutex = Mutex()
    private val observerLock = Any()
    private var observationJob: Job? = null

    /**
     * Follows [binder] in [scope]: a pass now, and again whenever it saves, a lock or a preference
     * changes. The binder's close ([OpenBinder.close]) cancels this and waits for it to end.
     */
    fun observe(scope: CoroutineScope, binder: OpenBinder) {
        synchronized(observerLock) {
            observationJob?.cancel()
            observationJob = scope.launch(Dispatchers.IO) {
                reconcileNow(binder)
                launch {
                    binder.snapshot.drop(1).collectLatest { reconcileNow(binder) }
                }
                launch {
                    binder.locks.choices.generation.drop(1).collectLatest { reconcileNow(binder) }
                }
                launch {
                    preferences.values.drop(1).collectLatest { reconcileNow(binder) }
                }
                launch {
                    // An item filed or dismissed in De verificat: the share's notice may have done its job.
                    ShareInbox.changed.drop(1).collectLatest { followInboxNotice() }
                }
            }.also(binder::follows)
        }
    }

    /**
     * One pass over [binder], one at a time; none once the binder is closing (null), and its close
     * waits for a pass under way ([OpenBinder.whileOpen]).
     */
    suspend fun reconcileNow(binder: OpenBinder): ReconcileSummary? = withContext(Dispatchers.IO) {
        reconcileMutex.withLock { binder.whileOpen { pass(binder) } }
    }

    private fun pass(binder: OpenBinder): ReconcileSummary {
        drainWidgetQueue(binder)
        val now = clock()
        val zone = zoneProvider()
        val today = CalendarDay.of(now, zone)
        // The day changes at midnight where the phone is now: the next pass is then.
        midnightAlarm.setFor(TimeChanges.nextMidnight(now, zone))
        val prefs = preferences.values.value
        val notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true
        val appLockOn = (prefs[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
        val minuteOfDay = (prefs[PREF_REMINDER_MINUTE] as? JsonPrimitive)?.intOrNull
            ?: ReminderClock.DEFAULT_MINUTE_OF_DAY

        val snap = binder.snapshot.value
        val locks = binder.binderLocks(snap)
        val outside = DeadlineSnapshot.forOutside(DosarSnapshotQueries.deadlines(snap, locks, zone))
        val openCycles = outside.filter { it.status == ObligationStatus.ACTIVE }.associate { it.id to it.dueDay }
        // A failed tap is forgotten once its cycle has closed, wherever it closed (its page, a sync, an import).
        failures.settle(openCycles)
        completionQueue.retainOnly(openCycles.keys)

        val summary = reconciler.reconcile(
            deadlines = outside,
            notificationsOn = notificationsOn,
            appLockOn = appLockOn,
            defaultMinuteOfDay = minuteOfDay,
            now = now,
            zone = zone,
        )

        val feed = WidgetFeed.build(
            deadlines = outside,
            today = today,
            generatedAt = now,
            unassignedName = Word.app("Fără secțiune").written(),
        )
        log.attempt("Writing widget feed") {
            JsonFileStore.writeTextAtomic(File(places.widgets, WidgetFeed.FILE_NAME), WidgetFeed.encode(feed))
        }
        WidgetStateMeta.write(places.widgets, WidgetStateMeta(appLockOn = appLockOn, hasOpenedOnce = true), log)
        widgetUpdater.updateAll()
        followInboxNotice(notificationsOn)
        return summary
    }

    /**
     * The share's notice („Am primit 2 acte”), posted by the share itself, withdrawn here once none of
     * the items it announced still waits, or once „Notificări” is off ([InboxNotice.follow]). The only
     * thing the app does with it.
     */
    fun followInboxNotice(notificationsOn: Boolean = notificationsOn()) {
        val inbox = inbox ?: return
        log.attempt("Following the share's notice") {
            val waiting = inbox.waitingItems()?.map { it.id }?.toSet()
            InboxNotice.follow(waiting, notificationsOn, inboxNotice)
        }
    }

    private fun notificationsOn(): Boolean =
        (preferences.values.value[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true

    /**
     * Applies the widget's queued taps, each dated when it was tapped, as iOS's
     * `IntentEngine.applyQueuedWidgetCompletions`: one that couldn't be saved stays to be tried again
     * (and waits in Urmează meanwhile); the rest, done or left for the app, leave the queue.
     */
    private fun drainWidgetQueue(binder: OpenBinder) {
        val pending = completionQueue.all()
        if (pending.isEmpty()) return
        val now = clock()
        val zone = zoneProvider()
        val handled = pending.filter { item ->
            val action = OutsideAction.Complete(item.obligationId, item.dueDay, actedAt = item.requestedAt)
            outsideEngine.perform(binder, action, OutsideSurface.WIDGET, now, zone) !is OutsideOutcome.Failed
        }
        completionQueue.remove(handled, now)
    }
}
