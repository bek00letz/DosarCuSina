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
) {
    /** What De verificat shows. */
    data class State(
        /** Items waiting for review, newest first. */
        val items: List<InboxItem> = emptyList(),
        /** Items that arrived but couldn't be opened, set aside, newest first. */
        val unreadable: List<UnreadableInboxItem> = emptyList(),
        /** What the phone read of each waiting item, once it has. */
        val previews: Map<UUID, InboxPreview> = emptyMap(),
        /** Each waiting item's first page, small, when one may be shown. */
        val thumbnails: Map<UUID, File> = emptyMap(),
        /** Items leaving (dismissed, or filed) while their toast can still take that back. */
        val leaving: Set<UUID> = emptySet(),
    ) {
        /** What still waits in De verificat: everything but what is leaving. */
        val waiting: List<InboxItem> get() = items.filter { it.id !in leaving }

        /** What the Adaugă tab counts: what waits, and what couldn't be opened. */
        val count: Int get() = waiting.size + unreadable.size
    }

    private val current = MutableStateFlow(State())
    private val previewLock = Any()
    private var previewing: Job? = null

    val state: StateFlow<State> = current.asStateFlow()

    /** Re-reads the inbox folder (off the main thread). */
    fun refresh() {
        val contents = runCatching { inbox.contents(clock()) }
            .onFailure { log.failed(READING, it) }
            .getOrNull() ?: return
        val ids = contents.items.map { it.id }.toSet()
        current.update { old ->
            val previews = old.previews.filterKeys { it in ids }.toMutableMap()
            val thumbnails = old.thumbnails.filterKeys { it in ids }.toMutableMap()
            for (item in contents.items.filter { it.id !in previews }) {
                val kept = inbox.preview(item)
                if (kept != null) previews[item.id] = kept
                if (kept?.hasThumbnail == true) inbox.thumbnail(item)?.let { thumbnails[item.id] = it }
            }
            State(contents.items, contents.unreadable, previews, thumbnails, old.leaving intersect ids)
        }
        readMissing()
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
    fun remove(item: InboxItem) {
        scope.launch(io) {
            log.attempt(REMOVING) { inbox.remove(item.id) }
            current.update { old ->
                old.copy(
                    items = old.items.filter { it.id != item.id },
                    leaving = old.leaving - item.id,
                    previews = old.previews - item.id,
                    thumbnails = old.thumbnails - item.id,
                )
            }
        }
    }

    /** Removes something that couldn't be opened. */
    fun remove(item: UnreadableInboxItem) {
        scope.launch(io) {
            log.attempt(REMOVING) { inbox.removeUnreadable(item.id) }
            current.update { old -> old.copy(unreadable = old.unreadable.filter { it.id != item.id }) }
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
     * Takes an item out of De verificat with „Anulează” („Șterge” on its row, „Șterge din De
     * verificat” in its review): hidden at once, brought back by the toast's button, removed for good
     * once the toast is gone. [title] is what its row calls it.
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

    /** Reads, one after another, the items the phone hasn't read yet. */
    private fun readMissing() {
        synchronized(previewLock) {
            if (previewing?.isActive == true) return
            if (current.value.items.none { it.id !in current.value.previews }) return
            previewing = scope.launch(io) {
                val tried = mutableSetOf<UUID>()
                var next = nextUnread(tried)
                while (next != null) {
                    tried += next.id
                    preview(next)
                    next = nextUnread(tried)
                }
            }
        }
    }

    private fun nextUnread(tried: Set<UUID>): InboxItem? {
        val state = current.value
        return state.items.firstOrNull { it.id !in state.previews && it.id !in tried }
    }

    /** Reads one item's first page and keeps what it found beside it, unless it left meanwhile. */
    private suspend fun preview(item: InboxItem) {
        val read = runCatching { previewer.read(item, inbox.files(item)) }
            .onFailure { log.failed(PREVIEWING, it) }
            .getOrNull()
        if (read == null || current.value.items.none { it.id == item.id }) return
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
