package com.ar.dosarcusina.app.share

import java.io.File
import java.io.IOException
import java.time.Instant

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
     * „Notificări”.
     */
    @Suppress("LongParameterList", "ReturnCount")
    fun deliver(
        items: List<IncomingItem>,
        inbox: ShareInbox?,
        center: InboxNoticeCenter,
        notificationsOn: Boolean,
        stop: ShareCancellation,
        now: () -> Instant = Instant::now,
    ): ShareConfirmation.Phase? {
        // Before anything is received, a failure is about every file shared.
        val shared = maxOf(items.size, 1)
        if (inbox == null) return failed(ShareFailure.INBOX_UNAVAILABLE, null, shared, now())
        val holding = try {
            if (!inbox.directory.isDirectory && !inbox.directory.mkdirs()) throw IOException("inbox not made")
            inbox.removeAbandonedStaging(now())
            inbox.makeStagingFolder()
        } catch (error: IOException) {
            return failed(error, inbox, shared, now())
        }
        try {
            val share = ShareReceiving.receiveAll(items, holding, inbox, stop, now)
            if (share.stopped || stop.isStopped) return null
            val missed = share.missed
            if (share.received.isEmpty()) return ShareConfirmation.Phase.nothingSaved(missed.missed)

            // From here to the notice nothing is read from the sender, so „Renunță” can't come between two commits.
            val saved = commit(share.received, inbox, missed, now)
            if (saved.isEmpty()) return ShareConfirmation.Phase.nothingSaved(missed.missed)
            ShareInbox.signalChange()
            // A quiet notice the person can tap to continue, only if they already allow notifications.
            val notified = InboxNotice.announce(inbox.waitingItems().orEmpty(), center, notificationsOn, stop)
            if (stop.isStopped) {
                takeBack(saved, inbox)
                return null
            }
            return ShareConfirmation.Phase.Saved(saved.size, InboxNotice.nextStep(saved, notified), missed.missed)
        } finally {
            inbox.discard(holding)
        }
    }

    /** What arrived, sorted into items and committed; an item that can't be committed is counted and logged. */
    private fun commit(
        received: List<ShareReceiving.Received>,
        inbox: ShareInbox,
        missed: ShareFailure.Tally,
        now: () -> Instant,
    ): List<InboxItem> {
        val saved = mutableListOf<InboxItem>()
        for (planned in ShareInbox.plan(received.map { it.kind })) {
            var staging: File? = null
            try {
                val folder = inbox.makeStagingFolder()
                staging = folder
                val files = planned.indices.mapIndexed { position, index ->
                    inbox.stage(received[index].file, folder, position)
                }
                val name = planned.indices.firstNotNullOfOrNull { received[it].name }
                saved += inbox.commit(folder, planned.payload, files, name, now())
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

    /** What a stopped share had already committed, taken out of the inbox again. */
    private fun takeBack(saved: List<InboxItem>, inbox: ShareInbox) {
        for (item in saved) runCatching { inbox.remove(item.id) }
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
