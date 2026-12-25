package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.app.security.codes.SealerPhoneCodes
import com.ar.dosarcusina.app.wording.AppSearchWording
import com.ar.dosarcusina.archive.DossierArchiveService
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.CatalogComponentResolver
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.LaunchData
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.RoomArchiveTarget
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.capture.CaptureFiler
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.examples.ExampleDataService
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.history.HistoryWording
import com.ar.dosarcusina.store.learning.IssuerLessons
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.providers.ProviderActions
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.repairs.DataRepairStepId
import com.ar.dosarcusina.store.search.SearchChanges
import com.ar.dosarcusina.store.search.SearchIndexer
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.store.templates.TemplateStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * The binder once it is open, and everything that changes it: the one way screens reach the
 * household's data. Each action saves through the one unit of work ([unit]), so a screen never
 * writes a record itself, and each is made once here, by hand, from the same store, locks and words.
 *
 * It closes one way, [close]: what follows it stops and what is under way on it ends first, then the
 * store closes. Work that follows the binder is started with [follows]; a pass that reads it runs
 * inside [whileOpen], which never starts once the binder is closing.
 */
class OpenBinder(
    val store: BinderStore,
    /** The one way the binder saves; its undo receipts take a step back. */
    val unit: UnitOfWork,
    /** This phone's locks, the one way a category is locked or opened. */
    val locks: CategoryLocks,
    /** The repair list, the calm prompt and the suggestions' note read its state. */
    val repairs: DataRepairCenter,
    wording: HistoryWording,
    initialSnapshot: BinderSnapshot = runBlocking { store.reading(BinderSnapshot::read) },
    private val log: PersistenceLog = PersistenceLog {},
    private val clock: () -> Instant = Instant::now,
    val sealer: SecretSealer = SecretSealer.NOT_YET,
) {
    val templates = TemplateStore(unit, locks)
    val obligations = ObligationActions(unit)
    val assets = AssetActions(unit, sealer = sealer)
    val history = HistoryActions(unit, wording)
    val providers = ProviderActions(unit)
    val issuerLessons = IssuerLessons(unit, now = clock)
    val attachments = AttachmentActions(unit, now = clock)
    val captureDocuments = CaptureDocumentStore(clock = clock)
    val captureFiler = CaptureFiler(
        unit = unit,
        documents = captureDocuments,
        historyWording = wording,
        now = clock,
        componentResolver = CatalogComponentResolver(),
    )

    /** Where a backup is brought in, with the repair list it looks at again. */
    val archive = RoomArchiveTarget(unit, repairs)

    /** Backup export, inspection and import over the Room store, a backup's codes sealed as this phone seals them. */
    val archiveService =
        DossierArchiveService(archive, Catalog.builtIn, zone = DosarCalendar::zone, codes = SealerPhoneCodes(sealer))

    /** What the app does to the binder at every start. */
    val launch = LaunchData(unit, repairs)

    /** Loading and removing the example household. */
    val examples = ExampleDataService(unit, launch, wording, now = clock)

    /** Off-main-thread search index over the binder. */
    val search = SearchIndexer(store, locks, AppSearchWording)

    private val snapshotState = MutableStateFlow(initialSnapshot)

    /** The binder's own work (the search index after a save, after a lock changes): stopped by [close]. */
    private val ownWork = SupervisorJob()
    private val backgroundScope = CoroutineScope(ownWork + Dispatchers.IO)

    /** Guards [closing], [following] and [inUse]. */
    private val gate = Any()
    private var closing = false
    private val following = LinkedHashSet<Job>()
    private val inUse = MutableStateFlow(0)
    private val closed = CompletableDeferred<Unit>()

    /** The binder as currently stored; updates automatically after every save. */
    val snapshot: StateFlow<BinderSnapshot> = snapshotState.asStateFlow()

    init {
        unit.onSaved { changes ->
            refreshSnapshot()
            backgroundScope.launch {
                log.attempt("Updating search index") { runBlocking { search.apply(changes) } }
            }
        }
        backgroundScope.launch {
            locks.choices.generation.drop(1).collect {
                log.attempt("Refreshing search locks") {
                    runBlocking { search.apply(SearchChanges(everything = true)) }
                }
            }
        }
    }

    /** Re-reads the stored snapshot into [snapshot]; nothing once the binder is closing. */
    fun refreshSnapshot() {
        whileOpen { snapshotState.value = runBlocking { store.reading(BinderSnapshot::read) } }
    }

    /**
     * Looks again for one kind of suggestion ([DataRepairCenter.refreshSuggestions]), away from the main
     * thread, after what it suggests was done, taken back or put away from its own notice.
     */
    fun refreshSuggestions(of: DataRepairStepId) {
        backgroundScope.launch {
            whileOpen { log.attempt("Looking again for suggestions") { repairs.refreshSuggestions(of) } }
        }
    }

    /**
     * [job] reads this binder for as long as it runs (the coordinator's observer): [close] cancels
     * it and waits for it to end. Cancelled at once when the binder is already closing.
     */
    fun follows(job: Job) {
        val kept = synchronized(gate) { !closing && following.add(job) }
        if (!kept) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { synchronized(gate) { following.remove(job) } }
    }

    /**
     * Runs [work] on the open binder, and [close] waits for it to end; none once the binder is
     * closing, so a pass that starts after it stops at once instead of reaching a closed store.
     */
    inline fun <T> whileOpen(work: () -> T): T? {
        if (!enter()) return null
        try {
            return work()
        } finally {
            leave()
        }
    }

    @PublishedApi
    internal fun enter(): Boolean = synchronized(gate) {
        if (!closing) inUse.value += 1
        !closing
    }

    @PublishedApi
    internal fun leave() {
        synchronized(gate) { inUse.value -= 1 }
    }

    /**
     * Closes the binder, the one way it is closed: nothing new starts on it ([whileOpen], [follows]),
     * what follows it is cancelled and waited for (its search index, the coordinator's observer),
     * the passes under way end, and then the store closes ([BinderStore.close], which waits in turn
     * for a unit or a read under way). Called again, it waits for the first close to finish. Never
     * from inside [whileOpen] or a job it follows, which would wait for itself.
     */
    suspend fun close() {
        val (first, followers) = synchronized(gate) {
            val first = !closing
            closing = true
            first to following.toList()
        }
        if (!first) return closed.await()
        // Once begun, a close runs to its end even if whoever asked for it is cancelled: stopped half
        // way, the binder would follow nothing while its store stayed open.
        withContext(NonCancellable + Dispatchers.IO) {
            ownWork.cancel()
            followers.forEach { it.cancel() }
            ownWork.join()
            followers.joinAll()
            inUse.first { it == 0 }
            try {
                store.close()
            } finally {
                closed.complete(Unit)
            }
        }
    }

    /** Current lock view across every category any section names. */
    fun binderLocks(snap: BinderSnapshot = snapshot.value): BinderLocks =
        BinderLocks.of(snap.all(Tables.templates), snap.all(Tables.assets).map { it.templateKey }, locks)
}
