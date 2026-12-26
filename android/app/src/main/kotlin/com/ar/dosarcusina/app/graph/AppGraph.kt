package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.app.phone.PhoneBoxOrder
import com.ar.dosarcusina.app.phone.PhoneCodeNotices
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.phone.PhoneRecentSearches
import com.ar.dosarcusina.app.phone.PhoneTrips
import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.saving.MainThreadSaves
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryPrompt
import com.ar.dosarcusina.app.share.InboxNoticeCenter
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.app.sideeffects.InMemoryNotificationClient
import com.ar.dosarcusina.app.sideeffects.MidnightAlarm
import com.ar.dosarcusina.app.sideeffects.NotificationClient
import com.ar.dosarcusina.app.sideeffects.OutsideActionEngine
import com.ar.dosarcusina.app.sideeffects.OutsideActionFailures
import com.ar.dosarcusina.app.sideeffects.SideEffectsCoordinator
import com.ar.dosarcusina.app.sideeffects.WidgetCompletionQueue
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.app.wording.AppHistoryWording
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.core.readiness.TripPlans
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.ChangeOrigin
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoFiles
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.history.HistoryWording
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.repairs.DataRepairLedger
import com.ar.dosarcusina.store.repairs.DataRepairs
import com.ar.dosarcusina.store.repairs.NotedCodes
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.capture.InboxPreviewing
import com.ar.dosarcusina.ui.capture.IntakeInbox
import com.ar.dosarcusina.ui.locks.AppLockChoice
import com.ar.dosarcusina.ui.settings.BackupLeftovers
import com.ar.dosarcusina.ui.shell.InboxLanding
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Where the binder stands as the app starts: what a screen shows before it can read anything. */
sealed interface BinderState {
    /** Opening, and doing what the app does at every start: a screen waits, without a flash. */
    data object Opening : BinderState

    /** Open and ready. */
    class Ready(val binder: OpenBinder) : BinderState

    /** It couldn't be opened; [kind] names the kind of error, never a value. */
    data class CouldNotOpen(val kind: String) : BinderState
}

/**
 * Everything the screens stand on, made once when the app starts and handed to them by hand: the
 * binder ([binder], once open), this phone's own small things ([boxOrder], [trips],
 * [recentSearches]) and the words the store writes with ([wording]). No framework: each piece is
 * made here from the ones before it, so there is one of each and one way to reach it.
 *
 * Making the graph does no reading or writing. [start] opens the binder away from the main thread
 * and runs what the app does at every start ([com.ar.dosarcusina.store.LaunchData]), and [binder]
 * says when it is ready.
 */
class AppGraph(
    val places: AppPlaces,
    /** Room's builder for the database: the phone's in the app. */
    private val databases: DatabaseBuilders,
    /** Where a step that fails with no one to tell is logged: the phone's log in the app. */
    val log: PersistenceLog,
    /** Where this phone's preferences are written, one at a time. */
    preferencesWriter: Executor,
    /**
     * Seals and opens device-bound PINs and secret codes: in [DosarApplication], the binder's codes on
     * this phone (`CodeVault`, its keys readied once the binder is open, sealing as
     * `KeystoreSecretSealer.android()` until then). No default, so nothing can make the app with a sealer
     * that forgets its key when the process ends; tests pass `KeystoreSecretSealer.ephemeral()` themselves.
     */
    private val sealer: SecretSealer,
    /** Platform notification & alarm surface, replaced by Android's client in [DosarApplication]. */
    val notificationClient: NotificationClient = InMemoryNotificationClient(),
    /** Platform widget invalidator, replaced by `UpcomingWidgetProvider.updateAll` in [DosarApplication]. */
    widgetUpdater: WidgetUpdater = WidgetUpdater.NO_OP,
    /** The share's notice on the phone ([AndroidInboxNoticeCenter] in [DosarApplication]); none in tests. */
    inboxNoticeCenter: InboxNoticeCenter = InboxNoticeCenter.NONE,
    /** Reads a shared item's first page for De verificat ([CaptureInboxPreviewer] in [DosarApplication]). */
    inboxPreviewer: InboxPreviewing = InboxPreviewing.NONE,
    /** The next midnight's pass ([AndroidMidnightAlarm] in [DosarApplication]); none in tests. */
    midnightAlarm: MidnightAlarm = MidnightAlarm.NONE,
    /** What says a step runs on the main thread ([MainThreadSaves.android] in [DosarApplication]); none in tests. */
    private val mainThread: MainThreadSaves = MainThreadSaves.NONE,
    /**
     * What happens as each binder starts, before anything of this run can hold one of its records (a
     * form, an undo): in [DosarApplication], the codes' key of before let go of once no code needs it.
     */
    private val binderStarts: (OpenBinder) -> Unit = {},
    /** The moment a step saves when it has no clock of its own; last, so a test can pass it as a trailing lambda. */
    private val clock: () -> Instant = Instant::now,
) {
    /** Where the person's saves run, off the main thread ([BinderSaves]). */
    val saves = BinderSaves(log = log)

    /** This phone's own small things, in one file. */
    val preferences = PhonePreferences(
        places.preferences,
        preferencesWriter,
        log,
        // A file that can't be read never opens the app: the whole-app lock reads as on.
        whenUnreadable = AppLockChoice.WHEN_UNREADABLE,
    )

    /** What other apps shared, waiting for De verificat: one inbox, written by the share, read by the app. */
    val inbox = ShareInbox(places.inbox)

    /** What forms keep of what the person typed and hasn't saved. */
    val drafts = FormDrafts(places.drafts, log, clock)

    /** De verificat: what waits in [inbox], read for the Adaugă tab and its badge. */
    val intake = IntakeInbox(
        inbox = inbox,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        previewer = inboxPreviewer,
        log = log,
        clock = clock,
        forgetChanges = { item -> drafts.forget(FormDrafts.RecordKind.INBOX_ITEM, item) },
    )

    /** Obligations whose last background action from a reminder or widget could not be saved. */
    val outsideFailures = OutsideActionFailures(File(places.widgets, "outside-failures.json"), log)

    /** Widget „Gata” completions queued until the binder reconciles them into the store. */
    val widgetQueue = WidgetCompletionQueue.inFolder(places.widgets, log)

    /** Executes reminder and widget quick actions against the open binder. */
    val outsideEngine = OutsideActionEngine(preferences, outsideFailures, log)

    /** Coordinates notifications, alarms, widget snapshots, and outside retry state. */
    val sideEffects = SideEffectsCoordinator(
        places = places,
        preferences = preferences,
        notificationClient = notificationClient,
        widgetUpdater = widgetUpdater,
        outsideEngine = outsideEngine,
        completionQueue = widgetQueue,
        failures = outsideFailures,
        log = log,
        clock = clock,
        inbox = inbox,
        inboxNotice = inboxNoticeCenter,
        midnightAlarm = midnightAlarm,
    )

    /** The person's order of the binder's boxes, on this phone. */
    val boxOrder = PhoneBoxOrder(preferences)

    /** The trips, on this phone only. */
    val trips = TripPlans(PhoneTrips(preferences))

    /** The last few searches, on this phone only. */
    val recentSearches = PhoneRecentSearches(preferences)

    /** The notices about a code in a note the person put away on this phone („Nu e un cod”). */
    val codeNotices = PhoneCodeNotices(preferences)

    /** Opening the app with something new from another app lands on De verificat, once. */
    val inboxLanding = InboxLanding(preferences)

    /** When the recovery code's sheet is offered after the person saved a code ([RecoveryPrompt]). */
    val recoveryPrompt = RecoveryPrompt(status = { (sealer as? CodeVault)?.recovery?.status?.value })

    /** The words a record of history is titled with. */
    val wording: HistoryWording = AppHistoryWording

    private val state = MutableStateFlow<BinderState>(BinderState.Opening)
    private var started: Job? = null
    private var observerScope: CoroutineScope? = null

    /** Where the binder stands: what screens observe. */
    val binder: StateFlow<BinderState> = state.asStateFlow()

    /** Opens the binder in [scope] on [context] (never the main thread), once; later calls give the same work. */
    fun start(scope: CoroutineScope, context: CoroutineContext = Dispatchers.IO): Job = synchronized(this) {
        observerScope = scope
        started ?: scope.launch(context) {
            val opened = open()
            state.value = opened
            if (opened is BinderState.Ready) {
                sideEffects.observe(scope, opened.binder)
            }
        }.also { started = it }
    }

    /** The binder once it is open; none when it couldn't be. */
    suspend fun ready(): OpenBinder? = when (val opened = binder.first { it !is BinderState.Opening }) {
        is BinderState.Ready -> opened.binder
        else -> null
    }

    /** Retries opening the binder after an error. */
    suspend fun retryOpening(): BinderState = withContext(Dispatchers.IO) {
        state.value = BinderState.Opening
        open().also { opened ->
            state.value = opened
            val scope = observerScope
            if (opened is BinderState.Ready && scope != null) {
                sideEffects.observe(scope, opened.binder)
            }
        }
    }

    /**
     * Closes the binder and sets it aside, untouched ([BinderAside]: never deleted), keeping the
     * lock files and the repair ledger, then opens a new, empty binder („Pornește cu un dosar gol”).
     * What forms kept unsaved goes with it, being of its records; what other apps shared stays. When the
     * binder can't be set aside, nothing is lost: it opens again as it was.
     */
    suspend fun resetBinder(): BinderState = withContext(Dispatchers.IO) {
        val previous = (state.value as? BinderState.Ready)?.binder
        // Screens let go of the binder first; then it closes once nothing still reads it.
        state.value = BinderState.Opening
        previous?.close()
        try {
            BinderAside.move(places.binder, clock())
            drafts.removeAll()
            intake.removeCaptures()
        } catch (error: IOException) {
            log.failed("binder.setAside", error)
        }
        open().also { opened ->
            state.value = opened
            val scope = observerScope
            if (opened is BinderState.Ready && scope != null) {
                sideEffects.observe(scope, opened.binder)
            }
        }
    }

    /**
     * What [start] does, on the thread that calls it: what an earlier run left for undo goes, this
     * phone's preferences are read, the store opens with its unit of work, locks and repair list, and
     * the app's start-up steps run, each logged if it fails while the next still runs.
     */
    internal fun open(): BinderState {
        UndoFiles.removeLeftovers(places.undo)
        places.share.deleteRecursively()
        // Copies of pages an earlier run was working on (a file picked for a form, a capture), before
        // any form of this run holds one: nothing kept names them.
        log.attempt(PAGE_COPIES) { PageCopies.removeLeftovers(places.pageCopies) }
        // What a share ended mid-copy left behind (the system stopped it, the phone restarted).
        log.attempt(INBOX_STAGING) { inbox.removeAbandonedStaging(clock()) }
        // What a backup step of an earlier run left: copies being brought in or written, and copies of
        // the whole binder made for saving or sending that no choice came back for.
        log.attempt(BACKUP_LEFTOVERS) {
            BackupLeftovers.removeLeftovers(places.backups, places.keptCopies, clock())
        }
        preferences.load()
        return try {
            val store = BinderStore.open(places.binder, databases)
            val binder = runCatching { assemble(store) }.onFailure { store.close() }.getOrThrow()
            // A binder that stops half way through its start closes, the one way a binder closes.
            runCatching { starts(binder) }.onFailure { runBlocking { binder.close() } }.getOrThrow()
            BinderState.Ready(binder)
        } catch (
            // Whatever stops the store opening is shown as one state, and logged by its kind.
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            log.failed(OPENING, error)
            BinderState.CouldNotOpen(PersistenceLog.kindOf(error))
        }
    }

    /**
     * Reads the binder once, which opens the database and brings it to the current version, then
     * does what the app does at every start.
     */
    private fun starts(binder: OpenBinder) {
        binder.unit.perform(ChangeOrigin.APP) { it.all(Tables.templates).size }
        binder.launch.prepare(clock())
        binder.refreshSnapshot()
        log.attempt(DRAFTS) { drafts.tidy { kind -> recordsOf(kind, binder.snapshot.value) } }
        binderStarts(binder)
    }

    /** The records a kept draft may be for, by kind; null for what waits in the inbox when it can't be read now. */
    private fun recordsOf(kind: FormDrafts.RecordKind, snap: BinderSnapshot): Set<UUID>? = when (kind) {
        FormDrafts.RecordKind.SECTION -> snap.all(Tables.assets).mapTo(mutableSetOf()) { it.id }
        FormDrafts.RecordKind.DEADLINE -> snap.all(Tables.obligations).mapTo(mutableSetOf()) { it.id }
        FormDrafts.RecordKind.INBOX_ITEM -> inbox.waitingItems()?.mapTo(mutableSetOf()) { it.id }
    }

    private fun assemble(store: BinderStore): OpenBinder {
        val locks = CategoryLocks(store.locks, Catalog.builtIn)
        val unit = UnitOfWork(store, locks, log, clock, places.undo, mainThread::check)
        val notedCodes = NotedCodes(sealer, codeNotices::isPutAway)
        val repairs = DataRepairCenter(
            DataRepairs(unit, DataRepairLedger.forStore(places.database), notedCodes = notedCodes),
        )
        val initial = runBlocking { store.reading(BinderSnapshot::read) }
        unit.onCodeSaved(recoveryPrompt::codeSaved)
        return OpenBinder(store, unit, locks, repairs, wording, initial, log, clock, sealer)
    }

    private companion object {
        const val OPENING = "Opening the binder"
        const val INBOX_STAGING = "Removing abandoned share staging"
        const val BACKUP_LEFTOVERS = "Removing what backups left"
        const val DRAFTS = "Tidying what forms kept"
        const val PAGE_COPIES = "Removing pages' temporary copies"
    }
}
