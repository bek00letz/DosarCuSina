package com.ar.dosarcusina.ui.drafts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.core.values.JsonCodec
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.attempting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * One form's draft, as the iOS app's `FormDraft` (ios/DosarCuSina/Views/Drafts/FormDraft.swift): what its
 * notice reads ([FormDraftColumn]), the steps it takes when the person answers, and how the form ends it
 * ([finish] after a save). The keeping itself, as the person types, is [KeepsDraft] in the form.
 *
 * The rules, the same on every form:
 * - A draft found when the form opens waits for an answer at the top of the form: „Continuă” puts it back,
 *   „Renunță” takes it away. Until then nothing new is kept, and nothing but an answer takes it away: not a
 *   save, not giving up what was typed, not closing the form. It waits for the next time, until its seven
 *   days are up.
 * - „Continuă” after the person typed asks first whether to replace what they typed ([asksToReplace]);
 *   keeping what they typed takes the draft away; closing the question without an answer changes nothing.
 * - A draft that can't be read as the form opens is left as it is, and the form keeps nothing over it.
 * - After „Continuă”, a draft that left a code out says it must be typed again.
 * - A paper the form holds is kept beside its draft, written once, away from the main thread. „Continuă”
 *   brings it back, or says the photo must be added again.
 * - Kept a moment after each change and whenever the form leaves the screen (the app goes to the background,
 *   the lock comes back over it); taken away when nothing differs from the start, on a save ([finish]) and
 *   when the person gives up the changes ([discard], the discard guard's).
 *
 * It is kept with the form through the activity being made again ([rememberFormDraft]).
 */
@Stable
@Suppress("TooManyFunctions") // One draft's life: found, answered, kept, its paper, ended.
class FormDraft<T : Any> internal constructor(
    private val store: FormDrafts,
    /** The form and its record; none keeps nothing (an example's form). */
    private val key: FormDrafts.Key?,
    private val codec: JsonCodec<T>,
    /** Where a paper brought back is copied, for the form to hold as one just picked. */
    private val copies: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : RetainObserver {
    /** What a form keeps now, and how it takes a draft back. */
    class Shown<T>(
        val value: T,
        /** Whether anything differs from the form as it opened. */
        val hasChanges: Boolean,
        /** What of the value a draft keeps: never a code, card numbers masked. */
        val kept: (T) -> DraftKept<T>,
        /** Puts a draft's value back in the form. */
        val putBack: (T) -> Unit,
        /** The paper whose photo is kept; none when it has none, or its photo is kept only on request. */
        val paper: PickedDocument? = null,
        /** Takes back the paper that waited beside the draft. */
        val takePaper: (PickedDocument) -> Unit = {},
        /** Whether a draft's value had a paper, kept beside it or left out. */
        val hadPaper: (T) -> Boolean = { false },
        /** Whether what it holds is the person's, when that is less than [hasChanges]. */
        val hasTyped: Boolean = hasChanges,
    )

    /** The draft found when the form opened, not answered yet. */
    private var found: FormDrafts.Saved<T>? by mutableStateOf(null)

    /** When the draft that waits for an answer was started; none when none waits. */
    val waitingSince: Instant? get() = found?.startedAt

    /** „Continuă” after typing: whether to replace what was typed. */
    var asksToReplace by mutableStateOf(false)
        private set

    /** The draft put back left a code out. */
    var saysCodeLeftOut by mutableStateOf(false)
        private set

    /** The draft put back came without its paper: kept only on request, or its file is gone. */
    var saysPaperLeftOut by mutableStateOf(false)
        private set

    /** The draft's paper is on its way back: saving waits for it, and nothing is kept meanwhile. */
    var isPuttingPaperBack by mutableStateOf(false)
        private set

    /** Saved or given up: nothing more is kept. */
    private var hasEnded = false

    /** The form is gone for good: a paper on its way back has no form to take it. */
    private var isGone = false

    /** A draft is there that couldn't be read as the form opened: nothing is kept over it. */
    private var holdsUnread = false
    private var startedAt: Instant? = null
    private var form: Shown<T>? = null

    /** The paper beside the draft, or on its way there, by its digest; none once it went or failed. */
    private var paperKept: String? = null
    private var paperWork: Job? = null

    init {
        // Read as the form is made, so its notice is there on the first frame, never popping in.
        when (val there = key?.let { store.read(it, codec) }) {
            is FormDrafts.Found.Draft -> found = there.saved
            FormDrafts.Found.NotNow -> holdsUnread = true
            FormDrafts.Found.None, null -> Unit
        }
    }

    // The person's answers

    /** „Continuă”. */
    fun continueDraft() {
        if (form?.hasTyped == true) asksToReplace = true else putDraftBack()
    }

    /** „Înlocuiește”: the draft replaces what was typed. */
    fun replaceTyped() {
        asksToReplace = false
        putDraftBack()
    }

    /** „Păstrează ce am scris”: what was typed stays, the draft goes. */
    fun keepTyped() {
        asksToReplace = false
        dropWaiting()
    }

    /** The question closed without an answer: nothing changes. */
    fun closeQuestion() {
        asksToReplace = false
    }

    /** „Renunță” on the notice: the draft goes, the form stays as it opened. */
    fun dropWaiting() {
        if (found == null) return
        takeAway()
        found = null
    }

    /** The form saved: what it kept goes, and nothing more is kept. A draft still waiting stays. */
    fun finish() = end()

    /** The person gave up what they typed: what the form kept goes. A draft still waiting stays. */
    fun discard() = end()

    private fun end() {
        hasEnded = true
        if (found == null && !holdsUnread) takeAway()
    }

    private fun takeAway() {
        key?.let(store::remove)
        paperKept = null
        startedAt = null
    }

    private fun putDraftBack() {
        val saved = found ?: return
        val shown = form ?: return
        shown.putBack(saved.value)
        found = null
        startedAt = saved.startedAt
        saysCodeLeftOut = saved.leftOutCode
        if (shown.hadPaper(saved.value)) putPaperBack() else saysPaperLeftOut = false
    }

    // Keeping it

    /** What the form shows now, for its next keep and for the person's answer. */
    internal fun shows(shown: Shown<T>) {
        form = shown
        if (shown.paper != null) saysPaperLeftOut = false
    }

    private val mayKeep: Boolean get() = found == null && !holdsUnread && !hasEnded && !isPuttingPaperBack

    /** Keeps the form as it is now, or takes the draft away when nothing differs from its start. */
    internal fun keep() {
        val key = key ?: return
        val shown = form
        if (shown == null || !mayKeep) return
        if (!shown.hasChanges) return takeAway()
        keepPaper(key, shown.paper)
        startedAt = store.write(key, codec, shown.kept(shown.value), startedAt)
    }

    // Its paper

    private fun keepPaper(key: FormDrafts.Key, paper: PickedDocument?) {
        if (paper?.sha256 == paperKept) return
        paperKept = paper?.sha256
        // Opened now, on the form's own thread: the form may let go of its copy as it leaves the screen,
        // and the file opened reads to its end all the same.
        val input = paper?.let(::openOrNull)
        val earlier = paperWork
        paperWork = scope.launch {
            // One after another, so the newest paper is the one that stays.
            earlier?.join()
            val written = input != null && writePaper(key, input, paper)
            // Not whole, taken off, or the draft ended or took another paper while it was written.
            if (hasEnded || paperKept != paper?.sha256 || !written) {
                if (paperKept == paper?.sha256) paperKept = null
                withContext(io) { store.removePaper(key) }
            }
        }
    }

    private suspend fun writePaper(key: FormDrafts.Key, input: InputStream, paper: PickedDocument): Boolean {
        val kept = FormDrafts.Paper(paper.tempFile, paper.displayName, paper.contentType, paper.sha256)
        return withContext(io) { store.keepPaper(key, input, kept) }
    }

    private fun openOrNull(paper: PickedDocument): InputStream? = try {
        paper.open()
    } catch (_: IOException) {
        null
    }

    private fun putPaperBack() {
        val key = key ?: return
        isPuttingPaperBack = true
        paperWork = scope.launch {
            val back = attempting { withContext(io) { store.paper(key)?.let(::copied) } }.getOrNull()
            isPuttingPaperBack = false
            when {
                back == null -> saysPaperLeftOut = true
                // Closed meanwhile: the paper stays with the draft.
                hasEnded || isGone -> back.deleteTemp()
                else -> {
                    paperKept = back.sha256
                    form?.takePaper?.invoke(back)
                }
            }
        }
    }

    private fun copied(paper: FormDrafts.Paper): PickedDocument {
        val copy = PageCopies.create(copies, PageCopies.Kind.PICKED, ".part")
        paper.file.copyTo(copy, overwrite = true)
        return PickedDocument(paper.name, paper.contentType, copy.length(), copy, paper.sha256)
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    override fun onRetired() {
        isGone = true
    }

    override fun onUnused() = onRetired()
}

/** How long after the last change a draft is kept: once per pause in typing, not per letter. */
private val SETTLE = 1.seconds

/**
 * The form's [FormDraft] for [key], kept through the activity being made again, with the open binder
 * beside it as [com.ar.dosarcusina.ui.shell.rememberDraft]'s are. No [key] keeps nothing (an example's form).
 */
@Composable
fun <T : Any> rememberFormDraft(key: FormDrafts.Key?, codec: JsonCodec<T>): FormDraft<T> {
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    return retain(graph, binder, key) { FormDraft(graph.drafts, key, codec, graph.places.pageCopies, MainScope()) }
}

/**
 * Keeps what the form shows as its draft: a moment after each change, and at once when the app leaves the
 * screen or the form does. Inside a sheet, giving up the changes takes it away too (the sheet's discard
 * guard). The form's content sits in a [FormDraftColumn], which shows the draft that waits.
 */
@Composable
fun <T : Any> KeepsDraft(draft: FormDraft<T>, shown: FormDraft.Shown<T>) {
    val sheet = LocalScreenSheet.current
    SideEffect { draft.shows(shown) }
    LaunchedEffect(draft, shown.value, shown.hasChanges, shown.paper, draft.waitingSince) {
        delay(SETTLE)
        draft.keep()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { draft.keep() }
    DisposableEffect(draft, sheet) {
        sheet?.discardDraft = draft::discard
        onDispose {
            draft.keep()
            sheet?.discardDraft = null
        }
    }
}
