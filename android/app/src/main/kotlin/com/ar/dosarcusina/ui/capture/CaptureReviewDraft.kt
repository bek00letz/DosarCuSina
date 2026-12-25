package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.LowerReadingQuestion
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.drafts.CaptureReviewKept
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.FormSaves
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.attempting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One capture's review while the person fills it, kept through the activity being made again, as a
 * form's draft is: its reading ([coordinator], which goes on and is never sent to the AI provider
 * twice), the review as the person left it ([review], with each newer reading laid under their edits
 * once, even when it comes while no screen is there), what the review asked or said after a save, the
 * back being read, and its save ([saves]). The one place a review's state lives. What of it outlives the
 * app is [unsaved]'s, the document waiting in De verificat, and the review's draft
 * ([com.ar.dosarcusina.ui.drafts.CaptureReviewKept]), the person's changes to it.
 *
 * When the review is gone for good (closed, or the section's lock it sits behind came back) the
 * reading stops and its pages go, unless a save reads them, which lets go of them when it ends.
 */
@Stable
// The one owner of a capture's review, and all it works with: its reading, its save and its questions.
@Suppress("TooManyFunctions", "LongParameterList")
class CaptureReviewDraft internal constructor(
    val input: CaptureFlowInput,
    private val binder: OpenBinder,
    private val appContext: Context,
    val filingPort: CaptureFilingPort,
    val processingPort: CaptureProcessingPort,
    val aiSettings: AISettingsStore,
    private val intake: IntakeInbox,
    binderSaves: BinderSaves,
    /** The document kept while it is reviewed, with its capture's sheet. */
    val unsaved: UnsavedCapture,
) : RetainObserver {
    private val scope = MainScope()

    /** The reading, kept with the review: one per capture, in the app's context and the review's own scope. */
    val coordinator = CaptureCoordinator(
        context = appContext,
        scope = scope,
        processingPort = processingPort,
        aiSettings = aiSettings,
        cloudExtractor = CloudCaptureExtractor(aiSettings, client = CapturePortsRegistry.aiClient),
        ownerId = input.preferredAssetId,
        lessons = binder.issuerLessons.book(binder.snapshot.value, binder.binderLocks()),
        sending = ::sending,
        onReading = ::read,
    )

    /** The review as the person left it: none until the first reading is there. */
    var review by mutableStateOf<CaptureReviewState?>(null)
        private set

    /** Why the last save didn't work, in plain words. */
    var saveError by mutableStateOf<String?>(null)

    /** What the save asked: something of the person's added to an example. */
    var exampleQuestion by mutableStateOf<ExampleSectionQuestion?>(null)

    /** What the save asked: a counter lower than the last one. */
    var readingQuestion by mutableStateOf<LowerReadingQuestion?>(null)

    /** Why the back's photos didn't open. */
    var backError by mutableStateOf<String?>(null)

    /** The review's save: once, kept through the activity being made again ([FormSaves]). */
    val saves = FormSaves<CaptureFlowResult>(binderSaves)

    init {
        coordinator.start(input.payload)
    }

    /** The person changed the review. */
    fun change(next: CaptureReviewState) {
        review = next
        keepUnsaved()
    }

    /** „Continuă”: what a draft kept of the person's changes, laid over a fresh review of what was read. */
    internal fun putBack(kept: CaptureReviewKept) {
        val current = review ?: return
        val snap = binder.snapshot.value
        change(kept.puttingBack(fresh(current.result, snap), processingPort, filingPort, snap))
    }

    /** Keeps the document as it stands, headed where the review is, in case the app stops ([UnsavedCapture]). */
    private fun keepUnsaved() {
        val current = review ?: return
        val headedFor = filingPort.placeCategories(current, binder.snapshot.value)?.sorted()
        val place = UnsavedCapture.Place(mayWait = current.mayWaitUnsaved, categories = headedFor)
        unsaved.keep(coordinator.currentPayload ?: input.payload, place)
    }

    /**
     * A new reading, before anything is asked about it ([CaptureCoordinator]): a start's makes the review
     * afresh (a reading started again never keeps the old one), a newer one is laid under the person's edits.
     */
    private fun read(result: CaptureResult, isFirst: Boolean) {
        if (isFirst) review = fresh(result, binder.snapshot.value) else layUnder(result)
        keepUnsaved()
    }

    /** A newer reading (pages added, the AI provider's) laid under what the person changed, once. */
    private fun layUnder(reread: CaptureResult) {
        val current = review ?: return
        if (reread.id == current.result.id && reread.readWithCloudModel == current.usedCloudModel) return
        val snap = binder.snapshot.value
        review = fresh(reread, snap).carryingEdits(previous = current, filingPort = filingPort, snap = snap)
    }

    private fun fresh(result: CaptureResult, snap: BinderSnapshot) = CaptureReviewState.fromResult(
        result = result,
        filingPort = filingPort,
        snap = snap,
        preferredAssetId = input.preferredAssetId,
        filesAsPersonalDocument = input.filesAsPersonalDocument,
        staysOnPhone = startsOnPhoneOnly(snap),
    )

    /**
     * Whether a page may go to the AI provider, from the place the review proposes as it is now
     * ([CaptureFilingPort.headsForProtectedPlace]) and the section the capture started from: asked just
     * before anything is sent. A capture started from nowhere is protected only by where its review goes.
     */
    private fun sending(): ProviderSending {
        val snap = binder.snapshot.value
        val startedFrom = input.preferredAssetId?.let { CaptureDestination.ExistingAsset(it) }
        val isProtected = input.filesAsPersonalDocument ||
            startedFrom?.let { sectionLocks(it, snap, binder.binderLocks(snap)).isNotEmpty() } == true ||
            review?.let { filingPort.headsForProtectedPlace(it, snap) } == true
        return ProviderSending(isProtected = isProtected, staysOnPhone = startsOnPhoneOnly(snap))
    }

    /** Whether the section the capture started from keeps a value read on the phone only. */
    private fun startsOnPhoneOnly(snap: BinderSnapshot): Boolean {
        val asset = input.preferredAssetId?.let { id -> snap.all(Tables.assets).firstOrNull { it.id == id } }
        val texts = asset?.keptValues?.value?.storage
            ?.mapNotNull { (key, value) -> value.textValue?.let { key to it } }
            ?.toMap()
            .orEmpty()
        return PhoneOnlyReading.holdsOne(texts)
    }

    /** Pages can be added: a capture of photos. */
    val addsPages: Boolean get() = input.payload is CapturePayload.Images

    /** The back's photos, taken with the camera: read with the front. */
    fun addPages(pages: CapturePayload.Images) {
        backError = null
        coordinator.addPages(pages)
    }

    /** The back's photos, picked: read away from the main thread, in the review's own scope, then with the front. */
    fun addPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val read = attempting {
                withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        PickedFileStorage.bytes(appContext, uri)?.let { CapturePayload.Images.Page(it) }
                    }
                }
            }
            read.onSuccess { pages ->
                if (pages.isEmpty()) {
                    backError = CaptureReviewWording.photoDidNotOpen
                } else {
                    addPages(CapturePayload.Images(pages))
                }
            }.onFailure { error ->
                val tooLarge = error as? CaptureInput.InputError.TooLarge
                backError = tooLarge?.message ?: CaptureReviewWording.photoDidNotOpen
            }
        }
    }

    /**
     * „Salvează” was tapped on [tapped]: its pages are the save's from now ([CaptureCoordinator.lend]),
     * through the step before it (Face ID can take a while, and a newer reading may come meanwhile) and
     * the filing, which carries the loan on. Given back with [notSaved] when the step stops short.
     */
    fun startSaving(tapped: CaptureReviewState) {
        saveError = null
        coordinator.lend(tapped.result.document)
    }

    /** The step before the save stopped short (refused, failed, or the screen went): its pages are given back. */
    fun notSaved(reason: Throwable? = null) {
        coordinator.giveBack(saved = false)
        reason?.let(::refused)
    }

    /**
     * Files what [CaptureFilingPort.prepare] made ready, once, through [saves], with the pages lent at the
     * tap ([startSaving]) until it ends. A shared item it filed leaves De verificat in the save's own end,
     * with its toast, whether or not the review is still there.
     */
    fun file(prepared: PreparedFiling, lowerReading: LowerReadingAnswer? = null) {
        if (saves.isSaving) return
        // What the toast says is what the review closes with: one result, made where the save ends.
        var filed: CaptureFlowResult? = null
        saves.run(
            binder,
            save = { filingPort.file(appContext, prepared, lowerReading) },
            toast = { outcome ->
                val result = intake.filed(outcome.asResult(), input.origin)
                filed = result
                (result as? CaptureFlowResult.Filed)?.toast
            },
            keep = { outcome -> filed ?: outcome.asResult() },
            ended = { saved ->
                coordinator.giveBack(saved)
                // Filed, wherever the review is by now: it waits nowhere any more.
                if (saved) unsaved.end()
            },
        )
    }

    private fun CaptureFilingOutcome.asResult() = CaptureFlowResult.filing(assetName, assetId, receipt)

    /** How the save went, on the review shown: closed when it filed, else what it asked or why it didn't. */
    fun took(outcome: FormOutcome<CaptureFlowResult>, close: (CaptureFlowResult) -> Unit) = when (outcome) {
        is FormOutcome.Saved -> close(outcome.value)
        is FormOutcome.Refused -> refused(outcome.reason)
    }

    /** A save, or the step before it, that didn't file: what it asked, else why. */
    fun refused(reason: Throwable) {
        when (reason) {
            is ExampleSectionQuestion -> exampleQuestion = reason
            is LowerReadingAsked -> readingQuestion = reason.question
            else -> saveError = SaveFailureWording.message(reason, formKept = true)
        }
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    /**
     * „Șterge din De verificat”: the shared item the review was opened from leaves De verificat, with
     * „Anulează”; one already gone leaves nothing to do.
     */
    fun removeFromInbox(): CaptureFlowResult = intake.removal(input.origin, input.inboxItemTitle.orEmpty())

    /**
     * The review is gone for good: its reading stops, its pages go (a running save's when it ends),
     * and its save says how it went on the shell.
     */
    override fun onRetired() {
        coordinator.close()
        saves.onRetired()
        scope.cancel()
    }

    /** Made and never kept: gone as a retired one is. */
    override fun onUnused() = onRetired()
}

/**
 * The review of [input], kept through the activity being made again with the open binder, as a form's
 * draft is ([com.ar.dosarcusina.ui.shell.rememberDraft]); its document waits as [unsaved].
 */
@Composable
fun rememberCaptureReview(input: CaptureFlowInput, unsaved: UnsavedCapture): CaptureReviewDraft {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val app = LocalContext.current.applicationContext
    return retain(binder, input.id) {
        CaptureReviewDraft(
            input = input,
            binder = binder,
            appContext = app,
            filingPort = CapturePortsRegistry.filingPortFactory(binder),
            processingPort = CapturePortsRegistry.processingPort,
            aiSettings = AISettingsStore.forGraph(app, graph.preferences),
            intake = graph.intake,
            binderSaves = graph.saves,
            unsaved = unsaved,
        )
    }
}
