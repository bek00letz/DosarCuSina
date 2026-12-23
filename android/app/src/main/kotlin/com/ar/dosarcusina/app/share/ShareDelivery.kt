package com.ar.dosarcusina.app.share

import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/**
 * One share, from the items handed over to what the confirmation says, as the iPhone app's
 * `ShareDelivery`: every item is received into the share's holding folder
 * ([ShareReceiving.receiveAll]), what arrived is sorted into inbox items ([ShareInbox.plan]: photos
 * together, each PDF alone) and committed, and the quiet notice is posted when the person already
 * allows it ([InboxNotice]). [ShareReceiveActivity] runs it, away from the main thread.
 *
 * „Renunță” ([ShareCancellation.stop]) stops it wherever it is: nothing more is opened, the copy under
 * way stops between two pieces, what was staged for this share is removed, no notice is posted, and
 * what it had already committed is taken out of the inbox again.
 */
object ShareDelivery {
    /**
     * Delivers [items] into [inbox]. Returns what the confirmation says, or none when the person
     * stopped the share: then nothing of it is left in the inbox. [notificationsOn] is Setări's
     * „Notificări”. [share] names this share for as long as its screen lives, across Android closing
     * the app under it: delivered again, what it delivered before isn't, and still counts as saved.
     */
    @Suppress("LongParameterList", "ReturnCount")
    fun deliver(
        items: List<IncomingItem>,
        inbox: ShareInbox?,
        center: InboxNoticeCenter,
        notificationsOn: Boolean,
        stop: ShareCancellation,
        share: UUID = UUID.randomUUID(),
        now: () -> Instant = Instant::now,
    ): ShareConfirmation.Phase? {
        // Before anything is received, a failure is about every file shared.
        val shared = maxOf(items.size, 1)
        if (inbox == null) return failed(ShareFailure.INBOX_UNAVAILABLE, null, shared, now())
        // Run again after Android closed the app under its confirmation: said again, nothing received.
        ShareOutcome.kept(share, inbox)?.let { return it.said(inbox, center) }
        val holding = try {
            if (!inbox.directory.isDirectory && !inbox.directory.mkdirs()) throw IOException("inbox not made")
            inbox.removeAbandonedStaging(now())
            inbox.makeStagingFolder()
        } catch (error: IOException) {
            return failed(error, inbox, shared, now())
        }
        try {
            // The items a run of this share delivered before Android closed the app under it: their files
            // aren't received again.
            val before = items.indices.mapNotNull { inbox.deliveredInto(fileId(share, it)) }.toSet()
            val received = ShareReceiving.receiveAll(items, holding, inbox, stop, now) { place ->
                inbox.deliveredInto(fileId(share, place)) != null
            }
            if (received.stopped || stop.isStopped) return null
            val missed = received.missed
            if (received.received.isEmpty() && before.isEmpty()) {
                return ShareConfirmation.Phase.nothingSaved(missed.missed)
            }

            // From here to the notice nothing is read from the sender, so „Renunță” can't come between two commits.
            val saved = commit(received.received, inbox, missed, share, now)
            val nothingSaved = saved.isEmpty() && before.isEmpty()
            if (nothingSaved) return ShareConfirmation.Phase.nothingSaved(missed.missed)
            ShareInbox.signalChange()
            // A quiet notice the person can tap to continue, only if they already allow notifications.
            val notified = InboxNotice.announce(inbox.waitingItems().orEmpty(), center, notificationsOn, stop)
            if (stop.isStopped) {
                takeBack(saved, inbox, share, received.received)
                return null
            }
            // What a run before this one delivered counts too: the person shared it once.
            val outcome = ShareOutcome(saved.map { it.id } + before, missed.missed)
            outcome.keep(share, inbox)
            return ShareConfirmation.Phase.Saved(outcome.count, InboxNotice.nextStep(saved, notified), missed.missed)
        } finally {
            inbox.discard(holding)
        }
    }

    /**
     * What arrived, sorted into items and committed, each file marked as its place in [share]
     * ([fileId]); an item that can't be committed is counted and logged. A file a run of the same share
     * already delivered isn't delivered again.
     */
    private fun commit(
        received: List<ShareReceiving.Received>,
        inbox: ShareInbox,
        missed: ShareFailure.Tally,
        share: UUID,
        now: () -> Instant,
    ): List<InboxItem> {
        val fresh = received.filter { inbox.deliveredInto(fileId(share, it.place)) == null }
        val saved = mutableListOf<InboxItem>()
        for (planned in ShareInbox.plan(fresh.map { it.kind })) {
            var staging: File? = null
            try {
                val folder = inbox.makeStagingFolder()
                staging = folder
                val files = planned.indices.mapIndexed { position, index ->
                    inbox.stage(fresh[index].file, folder, position)
                }
                val name = planned.indices.firstNotNullOfOrNull { fresh[it].name }
                val marks = planned.indices.map { fileId(share, fresh[it].place) }
                saved += inbox.commit(folder, planned.payload, files, name, now(), marking = marks)
            } catch (error: IOException) {
                staging?.let(inbox::discard)
                val attempt = ShareFailureLog.Attempt.of("commit", error)
                missed.add(attempt.failure, planned.indices.size)
                val files = planned.indices.size
                val entry = ShareFailureLog.Entry(
                    at = now(),
                    failure = attempt.failure,
                    attempts = listOf(attempt),
                    files = files,
                )
                ShareFailureLog.record(entry, inbox)
            }
        }
        return saved
    }

    /**
     * The name the file at [place] of [share], as the sender handed it over, is marked delivered by:
     * the same each time the share runs, however many of its other files arrive.
     */
    internal fun fileId(share: UUID, place: Int): UUID =
        UUID.nameUUIDFromBytes("$share/$place".toByteArray(Charsets.UTF_8))

    /** What a stopped share had already committed, taken out of the inbox again with its files' marks. */
    private fun takeBack(
        saved: List<InboxItem>,
        inbox: ShareInbox,
        share: UUID,
        received: List<ShareReceiving.Received>,
    ) {
        for (item in saved) runCatching { inbox.remove(item.id) }
        val taken = saved.map { it.id }.toSet()
        inbox.forgetDelivered(
            received.map { fileId(share, it.place) }.filter { inbox.deliveredInto(it) in taken },
        )
        ShareInbox.signalChange()
    }

    /** A share that failed before any item could be received: logged, and told. */
    private fun failed(error: Throwable, inbox: ShareInbox?, files: Int, at: Instant): ShareConfirmation.Phase {
        val attempt = ShareFailureLog.Attempt.of("inbox", error)
        val entry = ShareFailureLog.Entry(at = at, failure = attempt.failure, attempts = listOf(attempt))
        ShareFailureLog.record(entry, inbox)
        return ShareConfirmation.Phase.Failed(attempt.failure, files)
    }

    private fun failed(failure: ShareFailure, inbox: ShareInbox?, files: Int, at: Instant): ShareConfirmation.Phase {
        val attempt = ShareFailureLog.Attempt.of("inbox", failure)
        ShareFailureLog.record(ShareFailureLog.Entry(at = at, failure = failure, attempts = listOf(attempt)), inbox)
        return ShareConfirmation.Phase.Failed(failure, files)
    }
}
