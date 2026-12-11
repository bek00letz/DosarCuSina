package com.ar.dosarcusina.app.graph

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
import com.ar.dosarcusina.store.examples.ExampleDataService
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.history.HistoryWording
import com.ar.dosarcusina.store.learning.IssuerLessons
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.providers.ProviderActions
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.store.search.SearchChanges
import com.ar.dosarcusina.store.search.SearchIndexer
import com.ar.dosarcusina.store.templates.TemplateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.Instant

/**
 * The binder once it is open, and everything that changes it: the one way screens reach the
 * household's data. Each action saves through the one unit of work ([unit]), so a screen never
 * writes a record itself, and each is made once here, by hand, from the same store, locks and words.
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
    initialSnapshot: BinderSnapshot = runBlocking { BinderSnapshot.read(store.database) },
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

    /** Backup export, inspection and import over the Room store. */
    val archiveService = DossierArchiveService(archive, Catalog.builtIn, zone = DosarCalendar::zone)

    /** What the app does to the binder at every start. */
    val launch = LaunchData(unit, repairs)

    /** Loading and removing the example household. */
    val examples = ExampleDataService(unit, launch, wording, now = clock)

    /** Off-main-thread search index over the binder. */
    val search = SearchIndexer(store, locks, AppSearchWording)

    private val snapshotState = MutableStateFlow(initialSnapshot)
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    /** Re-reads the stored snapshot into [snapshot]. */
    fun refreshSnapshot() {
        snapshotState.value = runBlocking { BinderSnapshot.read(store.database) }
    }

    /** Current lock view across every category any section names. */
    fun binderLocks(snap: BinderSnapshot = snapshot.value): BinderLocks =
        BinderLocks.of(snap.all(Tables.templates), snap.all(Tables.assets).map { it.templateKey }, locks)
}
