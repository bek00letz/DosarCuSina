package com.ar.dosarcusina.ui.capture

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.share.CaptureInboxPreviewer
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.attempting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * A document being read, kept until it is saved, as the iOS app's `UnsavedCapture`: if the app stops while
 * its review is open, the document waits in De verificat, and what the person changed waits with it as a
 * draft ([com.ar.dosarcusina.ui.drafts.CaptureReviewKept]).
 *
 * - **Where:** the share's inbox, as an item of the app's own ([InboxItem.capture]): the pages, where the
 *   capture was started and the categories it is headed for.
 * - **When:** from the first reading, again when pages are added. Never a document whose photo is kept only
 *   on request, or that is read only on the phone ([mayWaitUnsaved]).
 * - **Hidden while it is on screen** ([IntakeInbox.captureOpened]): it shows only once its capture is gone
 *   without the person having ended it.
 * - **It goes** when the document is saved, and when the person closes the capture ([end]). A capture that
 *   goes any other way (the lock came back over its page, Android took the app's screens away) wasn't
 *   closed by them, so it stays.
 *
 * An item opened from De verificat already waits there: nothing is written for it, and closing leaves it,
 * as for everything there. One of the app's own takes the pages added to it.
 *
 * It lives with the capture's sheet, outside the lock its review is drawn behind ([CaptureFlowSheet]).
 */
@Stable
class UnsavedCapture internal constructor(
    private val input: CaptureFlowInput,
    /** The item it was opened from, in De verificat. */
    item: InboxItem?,
    private val intake: IntakeInbox,
    private val log: PersistenceLog,
    /** Reads a picked file its link names. */
    private val pickedFile: (Uri) -> PickedDocument,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    now: Instant = Instant.now(),
) : RetainObserver {
    /** Where a review is headed, and whether its document may wait there. */
    data class Place(val mayWait: Boolean, val categories: List<String>?)

    /** How many files, and headed where, was asked to be written last. */
    private data class Wanted(val files: Int, val categories: List<String>?)

    /** The item it waits as. */
    val id: UUID = item?.id ?: input.id

    /** Made by this capture, not opened from De verificat. */
    private val isOurs = item == null

    /** What another app sent stays as it arrived. */
    private val keeps = input.keepsUnsaved && (item?.capture != null || input.origin == null)

    /** The document waits in De verificat, or will if the app stops now. */
    var isWaiting: Boolean by mutableStateOf(item != null)
        private set

    private val startedAt = item?.receivedAt ?: now

    /** The item as written, for one of the app's own. */
    private var written: InboxItem? = item?.takeIf { it.capture != null }

    @Volatile
    private var wanted: Wanted? = item?.capture?.let { Wanted(item.files.size, it.headedFor) }

    @Volatile
    private var hasEnded = false

    /** The last write, for tests to wait on. */
    internal var work: Job? = null
        private set

    /** Where the person's changes are kept with the item; none when nothing can be kept. */
    fun draftKey(form: FormDrafts.Form): FormDrafts.Key? =
        if (!isOurs || keeps) FormDrafts.Key(form, id) else null

    /**
     * Keeps [payload], headed for [place]; or lets go of what was kept when it may no longer wait (the
     * person said it is a bank card).
     */
    fun keep(payload: CapturePayload, place: Place) {
        if (!keeps || hasEnded) return
        if (!place.mayWait) return drop()
        val next = Wanted(payload.fileCount, place.categories)
        if (next == wanted) return
        wanted = next
        if (isOurs) intake.captureOpened(id)
        val earlier = work
        work = scope.launch {
            // One after another, so the newest is the one that stays.
            earlier?.join()
            write(payload, next)
        }
    }

    /** The person saved the document or closed its capture. */
    fun end() {
        if (hasEnded) return
        hasEnded = true
        if (isOurs && wanted != null) intake.captureClosed(id, byPerson = true)
    }

    /** Lets go of what was kept of a capture on screen; an item already in De verificat stays there. */
    private fun drop() {
        if (!isOurs || wanted == null) return
        wanted = null
        written = null
        isWaiting = false
        intake.captureClosed(id, byPerson = true)
    }

    private suspend fun write(payload: CapturePayload, next: Wanted) {
        if (hasEnded || wanted != next) return
        val before = written
        attempting { withContext(io) { writeItem(payload, next, before) } }
            .onSuccess { item ->
                // Saved, closed or no longer to be kept while it was written: what was written goes too.
                if (item == null || intake.hasRemoved(id)) return
                written = item
                isWaiting = true
                // Opened from De verificat: its row follows (more pages, another place).
                if (!isOurs) withContext(io) { intake.refresh() }
            }
            // The document stays on screen as it is: keeping it is only a safety net.
            .onFailure { log.failed(KEEPING, it) }
    }

    /** The item written: only where it is headed when its pages are the ones already there, else all of it. */
    private fun writeItem(payload: CapturePayload, next: Wanted, before: InboxItem?): InboxItem? {
        val capture = before?.capture
        if (capture != null && before.files.size == next.files) {
            return intake.keepCapture(id) { inbox -> inbox.keep(capture.copy(headedFor = next.categories), before) }
        }
        return intake.keepCapture(
            id = id,
            startedAt = startedAt,
            capture = InboxItem.Capture(
                sectionId = input.preferredAssetId,
                filesAsPersonalDocument = input.filesAsPersonalDocument,
                headedFor = next.categories,
            ),
            stage = { inbox -> inbox.stagePaper(payload, pickedFile) },
        )
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    /** Its sheet is gone and the person ended nothing: what was kept waits in De verificat. */
    override fun onRetired() {
        if (!hasEnded && isOurs && wanted != null) intake.captureClosed(id, byPerson = false)
    }

    override fun onUnused() = onRetired()

    private companion object {
        const val KEEPING = "Keeping a document being read"
    }
}

/**
 * Whether the document may wait in De verificat until it is saved: never one whose photo is kept only on
 * request, or that is, or may be, read only on the phone ([CaptureInboxPreviewer.mayKeepPicture]).
 */
val CaptureReviewState.mayWaitUnsaved: Boolean
    get() = !photoIsOnRequest && !staysOnPhone && !PhoneOnlyReading.isPhoneOnly(kind) &&
        CaptureInboxPreviewer.mayKeepPicture(result)

/** The files it is kept as: one for each photo or page, else one. */
private val CapturePayload.fileCount: Int get() = (this as? CapturePayload.Images)?.pages?.size ?: 1

/** A captured document's files, written to a staging folder of the inbox and ready to be an item. */
class StagedPaper(
    val folder: File,
    val payload: InboxItem.Payload,
    val files: List<String>,
    /** The files whose page is already flattened (the camera's). */
    val flattened: List<String> = emptyList(),
)

/**
 * Writes a document captured in the app to a staging folder, whole or not at all, within what a share may
 * be: each photo as it was taken, the camera's pages marked flattened, a PDF or a text as it is.
 */
internal fun ShareInbox.stagePaper(payload: CapturePayload, pickedFile: (Uri) -> PickedDocument): StagedPaper {
    val folder = makeStagingFolder()
    var isWhole = false
    try {
        val paper = when (payload) {
            is CapturePayload.Images -> stagePages(payload.pages, folder)
            is CapturePayload.Pdf ->
                StagedPaper(folder, InboxItem.Payload.PDF, listOf(stage(payload.bytes.inputStream(), folder, 0, "pdf")))
            is CapturePayload.Text -> {
                val text = payload.content.toByteArray(Charsets.UTF_8).inputStream()
                StagedPaper(folder, InboxItem.Payload.TEXT, listOf(stage(text, folder, 0, "txt")))
            }
            is CapturePayload.ContentUri -> stagePicked(pickedFile(payload.uri), folder)
        }
        isWhole = true
        return paper
    } finally {
        if (!isWhole) discard(folder)
    }
}

private fun ShareInbox.stagePages(pages: List<CapturePayload.Images.Page>, folder: File): StagedPaper {
    var size = 0L
    val files = pages.mapIndexed { index, page ->
        stage(page.bytes.inputStream(), folder, index, sharedSoFar = size).also { size += page.bytes.size }
    }
    val flattened = files.filterIndexed { index, _ -> pages[index].isPerspectiveCorrected }
    return StagedPaper(folder, InboxItem.Payload.IMAGES, files, flattened)
}

/** A picked file, read from its link into a copy of the app's own, which goes once it is staged. */
private fun ShareInbox.stagePicked(picked: PickedDocument, folder: File): StagedPaper = try {
    val isPdf = picked.contentType == DocumentDraft.CONTENT_PDF
    val file = stage(picked.open(), folder, 0, if (isPdf) "pdf" else null)
    StagedPaper(folder, if (isPdf) InboxItem.Payload.PDF else InboxItem.Payload.IMAGES, listOf(file))
} finally {
    picked.deleteTemp()
}

/**
 * The [UnsavedCapture] of the capture on screen, [input], with the open binder beside it as its review's
 * draft is; none while there is no capture. Gone without being ended, its document waits in De verificat.
 */
@Composable
fun rememberUnsavedCapture(input: CaptureFlowInput?): UnsavedCapture? {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val app = LocalContext.current.applicationContext
    return retain(binder, input?.id) {
        input?.let { capture ->
            UnsavedCapture(
                input = capture,
                item = (capture.origin as? CaptureOrigin.Shared)?.let { graph.intake.waitingItem(it.itemId) },
                intake = graph.intake,
                log = graph.log,
                pickedFile = { uri -> PickedFileStorage.prepare(app, uri) },
                scope = MainScope(),
            )
        }
    }
}
