package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.app.share.UnreadableInboxItem
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.add.InboxWording
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSUndo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Reads one waiting item's first page on the phone: what it is, its pages and a small picture when
 * one may be shown ([InboxPreview]). The app's is [com.ar.dosarcusina.app.share.CaptureInboxPreviewer].
 */
fun interface InboxPreviewing {
    /** None when the item couldn't be read now: it is tried again next time De verificat is read. */
    suspend fun read(item: InboxItem, files: List<File>): Pair<InboxPreview, ByteArray?>?

    companion object {
        /** Reads nothing (tests that only look at the list). */
        val NONE: InboxPreviewing = InboxPreviewing { _, _ -> null }
    }
}

/**
 * De verificat: what other apps shared, waiting in the share's inbox ([ShareInbox]) for the person
 * to review, as the iPhone app's `IntakeInbox`. One inbox: the share writes it, this reads it, and
 * an item leaves it once it is filed or dismissed ([remove]), never while its toast can still take
 * that back ([setAside], [keep]).
 *
 * Read again whenever the app comes to the front and whenever the inbox changes in this process
 * ([ShareInbox.changed]); each new item's first page is read once, one at a time
 * ([InboxPreviewing]), and kept beside it.
 *
 * A document captured in the app and not saved waits here too ([UnsavedCapture]), hidden while its
 * capture is on screen ([State.openCaptures]).
 */
@Suppress("TooManyFunctions") // Reading, hiding, removing and previewing the one inbox, as the iPhone's.
class IntakeInbox(
    private val inbox: ShareInbox,
    private val scope: CoroutineScope,
    private val previewer: InboxPreviewing = InboxPreviewing.NONE,
    private val log: PersistenceLog = PersistenceLog { },
    private val clock: () -> Instant = Instant::now,
    /** Where files are read and removed: off the main thread. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Takes away what the person changed in an item's review ([com.ar.dosarcusina.app.drafts.FormDrafts]). */
    private val forgetChanges: (UUID) -> Unit = {},
) {
    /** What De verificat shows. */
    data class State(
        /** Items waiting for review, in De verificat's order ([InboxItem.INBOX_ORDER]). */
        val items: List<InboxItem> = emptyList(),
        /** Items that arrived but couldn't be opened, set aside, newest first. */
        val unreadable: List<UnreadableInboxItem> = emptyList(),
        /** What the phone read of each waiting item, once it has. */
        val previews: Map<UUID, InboxPreview> = emptyMap(),
        /** Each waiting item's first page, small, when one may be shown. */
        val thumbnails: Map<UUID, File> = emptyMap(),
        /** Items leaving (dismissed, or filed) while their toast can still take that back. */
        val leaving: Set<UUID> = emptySet(),
        /** The app's own captures on screen now: kept in case the app stops, and only then shown. */
        val openCaptures: Set<UUID> = emptySet(),
    ) {
        /** What still waits in De verificat: everything but what is leaving, and what is on screen. */
        val waiting: List<InboxItem> get() = items.filter { it.id !in leaving && it.id !in openCaptures }

        /** What the Adaugă tab counts: what waits, and what couldn't be opened. */
        val count: Int get() = waiting.size + unreadable.size
    }

    private val current = MutableStateFlow(State())

    /**
     * Whatever reads or writes the inbox's items, one at a time (a refresh, a removal): the inbox read
     * later is the one shown, never an older read after it, nor a read from before a removal after it.
     */
    private val refreshLock = Any()

    /**
     * Items taken out for good: one written again since (its pages were still being written) goes too,
     * and never shows.
     */
    private val removed: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    /** Guards [previewing] and [lookAgain]. */
    private val previewLock = Any()

    /** The reading under way, until it decides nothing is left ([looksAgain]). */
    private var previewing: Job? = null

    /** A refresh came while [previewing] ran: it looks again before it ends. */
    private var lookAgain = false

    /** The item being read now, for a phone test that waited in vain ([describe]). */
    @Volatile
    private var readingNow: UUID? = null

    /** Run as a reading finds nothing left, before it decides to end: the tests' way into that moment. */
    internal var onNothingLeft: () -> Unit = {}

    /** Run between reading the inbox and showing what was read: the tests' way into that moment. */
    internal var onInboxRead: () -> Unit = {}

    val state: StateFlow<State> = current.asStateFlow()

    /** Re-reads the inbox folder (off the main thread). */
    fun refresh() {
        if (synchronized(refreshLock) { readInbox() }) readMissing()
    }

    /** Reads the inbox into [state]: whether it could be read now. */
    private fun readInbox(): Boolean {
        val contents = runCatching { inbox.contents(clock()) }
            .onFailure { log.failed(READING, it) }
            .getOrNull() ?: return false
        onInboxRead()
        contents.items.filter { it.id in removed }.forEach { item -> log.attempt(REMOVING) { inbox.remove(item.id) } }
        val items = contents.items.filter { it.id !in removed }
        val ids = items.map { it.id }.toSet()
        current.update { old ->
            // One of the app's own with more pages is read again.
            val files = old.items.associate { it.id to it.files }
            val same = items.filter { files[it.id] == it.files }.map { it.id }.toSet()
            val previews = old.previews.filterKeys { it in same }.toMutableMap()
            val thumbnails = old.thumbnails.filterKeys { it in same }.toMutableMap()
            for (item in items.filter { it.id !in previews }) {
                val kept = inbox.preview(item)
                if (kept != null) previews[item.id] = kept
                if (kept?.hasThumbnail == true) inbox.thumbnail(item)?.let { thumbnails[item.id] = it }
            }
            State(items, contents.unreadable, previews, thumbnails, old.leaving intersect ids, old.openCaptures)
        }
        return true
    }

    /** Hides an item that is leaving, until [remove] takes it for good or [keep] brings it back. */
    fun setAside(item: InboxItem) {
        current.update { it.copy(leaving = it.leaving + item.id) }
    }

    /** Brings back an item that was leaving („Anulează”). */
    fun keep(item: InboxItem) {
        current.update { it.copy(leaving = it.leaving - item.id) }
    }

    /** Removes an item once it was filed or the person dismissed it. */
    fun remove(item: InboxItem): Unit = remove(item.id)

    /**
     * The same, by its id: gone for good, with what the person changed in its review. One opened as a
     * capture again before it went stays ([captureOpened]).
     */
    fun remove(id: UUID) {
        removed += id
        scope.launch(io) {
            synchronized(refreshLock) {
                if (id !in removed) return@synchronized
                log.attempt(REMOVING) { inbox.remove(id) }
                forgetChanges(id)
                current.update { old ->
                    old.copy(
                        items = old.items.filter { it.id != id },
                        leaving = old.leaving - id,
                        openCaptures = old.openCaptures - id,
                        previews = old.previews - id,
                        thumbnails = old.thumbnails - id,
                    )
                }
            }
        }
    }

    // The app's own captures

    /** A capture of the app's own is on screen: whatever is kept of it stays hidden. */
    fun captureOpened(id: UUID) {
        removed -= id
        current.update { it.copy(openCaptures = it.openCaptures + id) }
    }

    /**
     * A capture of the app's own left the screen: closed by the person or filed ([byPerson]), what was
     * kept of it goes; gone any other way, it waits in De verificat.
     */
    fun captureClosed(id: UUID, byPerson: Boolean) {
        if (byPerson) return remove(id)
        current.update { it.copy(openCaptures = it.openCaptures - id) }
        scope.launch(io) { refresh() }
    }

    /** Whether the item was taken out for good. */
    fun hasRemoved(id: UUID): Boolean = id in removed

    /**
     * Writes a capture of the app's own ([write]), one at a time with the inbox's other steps, unless it
     * was taken out for good meanwhile: then none.
     */
    fun keepCapture(id: UUID, write: (ShareInbox) -> InboxItem): InboxItem? =
        synchronized(refreshLock) { if (hasRemoved(id)) null else write(inbox) }

    /**
     * The same for one written whole: [stage] writes its files first, outside the inbox's own steps (many
     * pages take a while), then they take the place of the ones before, all at once.
     */
    fun keepCapture(
        id: UUID,
        startedAt: Instant,
        capture: InboxItem.Capture,
        stage: (ShareInbox) -> StagedPaper,
    ): InboxItem? {
        val paper = stage(inbox)
        try {
            return keepCapture(id) {
                it.commit(
                    staging = paper.folder,
                    payload = paper.payload,
                    files = paper.files,
                    originalName = null,
                    receivedAt = startedAt,
                    id = id,
                    capture = capture.copy(flattened = paper.flattened),
                )
            }
        } finally {
            // Committed, the folder has moved and nothing is left here.
            inbox.discard(paper.folder)
        }
    }

    /**
     * „Pornește cu un dosar gol”: what was captured in the app and not saved goes with the old binder;
     * what other apps sent stays.
     */
    fun removeCaptures() {
        scope.launch(io) {
            val waiting = runCatching { inbox.waitingItems() }.onFailure { log.failed(READING, it) }.getOrNull()
            waiting.orEmpty().filter { it.capture != null }.forEach(::remove)
        }
    }

    /** Removes something that couldn't be opened. */
    fun remove(item: UnreadableInboxItem) {
        scope.launch(io) {
            synchronized(refreshLock) {
                log.attempt(REMOVING) { inbox.removeUnreadable(item.id) }
                current.update { old -> old.copy(unreadable = old.unreadable.filter { it.id != item.id }) }
            }
        }
    }

    /** The item's files, in page order. */
    fun files(item: InboxItem): List<File> = inbox.files(item)

    /** What capture reads of an item (off the main thread): its photos, its PDF or its text. */
    fun payload(item: InboxItem): CapturePayload = payload(item, inbox.files(item))

    /** The row an item shows in De verificat ([InboxWording]). */
    fun row(item: InboxItem, lockedCategories: Set<String>, isSessionUnlocked: Boolean): InboxWording.Row =
        InboxWording.row(item, current.value.previews[item.id], lockedCategories, isSessionUnlocked)

    /**
     * Takes an item out of De verificat with „Anulează” („Șterge” or „Renunță” on its row, „Șterge din
     * De verificat” in its review): hidden at once, brought back by the toast's button, removed for good
     * once the toast is gone. [title] is its row's name.
     */
    fun dismissal(item: InboxItem, title: String): DSToast {
        setAside(item)
        return DSToast(
            title = Word.app("Am scos „%@” din De verificat.", Word.text(title)).written(),
            tone = DSToastTone.DELETED,
            undo = object : DSUndo {
                override val canUndo: Boolean get() = item.id in current.value.leaving
                override fun undo() = keep(item)
            },
            // Outside the database: the item only leaves the inbox once the undo can't come any more.
            whenGone = { if (item.id in current.value.leaving) remove(item) },
        )
    }

    /** The item [id], while it waits in De verificat: none once it is filed, removed or gone. */
    fun waitingItem(id: UUID): InboxItem? = current.value.waiting.firstOrNull { it.id == id }

    /**
     * What filing a capture opened from [origin] ends with: a shared item still waiting leaves De
     * verificat with the filing's toast ([leaving]). It is looked up by its id as the save ends,
     * wherever the review is then; one gone meanwhile leaves nothing to do, and the filing stands.
     */
    fun filed(result: CaptureFlowResult, origin: CaptureOrigin?): CaptureFlowResult {
        val shared = origin as? CaptureOrigin.Shared ?: return result
        return waitingItem(shared.itemId)?.let { leaving(result, it) } ?: result
    }

    /**
     * „Șterge din De verificat” in the review of a shared item still waiting ([dismissal]); nothing to
     * do for one gone meanwhile.
     */
    fun removal(origin: CaptureOrigin?, title: String): CaptureFlowResult {
        val shared = origin as? CaptureOrigin.Shared ?: return CaptureFlowResult.Dismissed
        val item = waitingItem(shared.itemId) ?: return CaptureFlowResult.Dismissed
        return CaptureFlowResult.RemovedFromInbox(dismissal(item, title))
    }

    /**
     * What a capture of an inbox item ends with, as the item leaves De verificat: filed with a toast
     * that can take it back, the item is hidden until the toast is gone, and back if it is undone;
     * filed for good, it goes at once. Taken out with its review's „Șterge din De verificat”, it
     * already left; closed without saving, it stays.
     */
    fun leaving(result: CaptureFlowResult, item: InboxItem): CaptureFlowResult {
        val toast = when (result) {
            is CaptureFlowResult.Filed -> result.toast
            is CaptureFlowResult.VisitSaved -> result.toast
            is CaptureFlowResult.RemovedFromInbox, CaptureFlowResult.Dismissed -> return result
        }
        if (!toast.offersUndo) {
            remove(item)
            return result
        }
        setAside(item)
        val afterUndo = toast.afterUndo
        val whenGone = toast.whenGone
        val shown = toast.copy(
            afterUndo = {
                keep(item)
                afterUndo?.invoke()
            },
            whenGone = {
                if (item.id in current.value.leaving) remove(item)
                whenGone?.invoke()
            },
        )
        return when (result) {
            is CaptureFlowResult.Filed -> result.copy(toast = shown)
            is CaptureFlowResult.VisitSaved -> result.copy(toast = shown)
        }
    }

    /**
     * Reads, one after another, the items the phone hasn't read yet. A refresh while a reading runs
     * never starts a second one: it tells the one under way to look again before it ends, so an item
     * that arrives as it finds nothing left is still read ([looksAgain]).
     */
    private fun readMissing() {
        synchronized(previewLock) {
            if (previewing != null) {
                lookAgain = true
                return
            }
            if (nextUnread(emptySet()) == null) return
            val reading = scope.launch(io, start = CoroutineStart.LAZY) { readAll() }
            previewing = reading
            // A reading that never ran (its scope was stopped) or stopped half way ends here too.
            reading.invokeOnCompletion {
                synchronized(previewLock) {
                    if (previewing === reading) {
                        previewing = null
                        lookAgain = false
                    }
                }
            }
            reading.start()
        }
    }

    /** The reading itself: each item not read yet, once per look; failed ones again on the next look. */
    private suspend fun readAll() {
        var tried = mutableSetOf<UUID>()
        var reading = true
        while (reading) {
            val next = nextUnread(tried)
            if (next != null) {
                tried += next.id
                readingNow = next.id
                try {
                    preview(next)
                } finally {
                    readingNow = null
                }
            } else {
                onNothingLeft()
                if (looksAgain()) tried = mutableSetOf() else reading = false
            }
        }
    }

    /**
     * Nothing is left to read: whether a refresh came meanwhile, else the reading ends. Deciding and
     * ending are one step under [previewLock], so a refresh either asks this reading to look again
     * or finds it ended and starts the next.
     */
    private fun looksAgain(): Boolean = synchronized(previewLock) {
        val again = lookAgain
        lookAgain = false
        if (!again) previewing = null
        again
    }

    /**
     * What De verificat holds and does now, by ids and kinds only, never a name: for a phone test that
     * waited in vain, so it says whether an item was never seen, never read, or read without end.
     */
    internal fun describe(): String {
        val state = current.value
        val running = synchronized(previewLock) { previewing?.let { "running, look again: $lookAgain" } ?: "none" }
        return buildString {
            append("items: ").append(state.items.map { "${it.id} ${it.payload}" }).append('\n')
            append("previews: ").append(state.previews.keys).append('\n')
            append("unreadable: ").append(state.unreadable.size).append(", leaving: ").append(state.leaving)
            append('\n').append("reading: ").append(running).append(", item: ").append(readingNow)
        }
    }

    private fun nextUnread(tried: Set<UUID>): InboxItem? {
        val state = current.value
        // A capture on screen is being read there already.
        return state.items.firstOrNull {
            it.id !in state.previews && it.id !in tried && it.id !in state.openCaptures
        }
    }

    /** Reads one item's first page and keeps what it found beside it, unless it left meanwhile. */
    private suspend fun preview(item: InboxItem) {
        val read = runCatching { previewer.read(item, inbox.files(item)) }
            .onFailure { log.failed(PREVIEWING, it) }
            .getOrNull()
        // The very item read: one with more pages since is read again.
        if (read == null || current.value.items.none { it.id == item.id && it.files == item.files }) return
        log.attempt(PREVIEWING) { inbox.savePreview(read.first, read.second, item) }
        val preview = read.first.copy(hasThumbnail = read.second != null)
        val thumbnail = if (read.second != null) inbox.thumbnail(item) else null
        current.update { old ->
            val thumbnails = if (thumbnail != null) old.thumbnails + (item.id to thumbnail) else old.thumbnails
            old.copy(previews = old.previews + (item.id to preview), thumbnails = thumbnails)
        }
    }

    companion object {
        /**
         * What capture reads of an item's [files]: its photos as one document's pages, its PDF, or its
         * text, read only as UTF-8 and within text's limit ([CaptureInput.text]), which refuses the rest
         * with the words the person is shown ([CaptureInput.InputError]).
         */
        fun payload(item: InboxItem, files: List<File>): CapturePayload = when (item.payload) {
            InboxItem.Payload.IMAGES -> CapturePayload.Images(
                files.map { file ->
                    CapturePayload.Images.Page(
                        bytes = file.readBytes(),
                        isPerspectiveCorrected = file.name in item.capture?.flattened.orEmpty(),
                        displayName = item.originalName,
                        mimeType = ShareInbox.typeOfName(file.name) ?: IMAGE_TYPE,
                    )
                },
            )
            InboxItem.Payload.PDF -> CapturePayload.Pdf(files.first().readBytes(), item.originalName)
            InboxItem.Payload.TEXT -> CapturePayload.Text(CaptureInput.text(files), item.originalName)
        }

        /**
         * What De verificat reads to tell an item apart, as iOS's `InboxPreviewer.firstPage`: its first
         * photo alone (the others are never read), its PDF's first page, or its text.
         */
        fun firstPage(item: InboxItem, files: List<File>): CapturePayload = when (item.payload) {
            InboxItem.Payload.IMAGES -> payload(item, files.take(1))
            InboxItem.Payload.PDF -> CapturePayload.Pdf(files.first().readBytes(), item.originalName, pageLimit = 1)
            InboxItem.Payload.TEXT -> payload(item, files)
        }

        private const val IMAGE_TYPE = "image/jpeg"
        private const val READING = "Reading De verificat"
        const val REMOVING = "Removing an item from De verificat"
        const val PREVIEWING = "Reading a shared item's first page"
    }
}
