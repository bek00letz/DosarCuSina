package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.wording.Word
import java.util.UUID

/**
 * The quiet notification that follows a share: „Am primit 2 acte. Deschide aplicația ca să le pui la
 * locul lor.” A tap opens the app at Adaugă › De verificat. As the iPhone app's `InboxNotice`:
 * - the share posts it ([announce]), only when the person already allows notifications and left
 *   Setări's „Notificări” on: it never asks, and never for the practice invoice;
 * - the coordinator withdraws it ([follow]) on every pass, once none of the items it announced still
 *   waits (filed, dismissed or set aside), or once „Notificări” is off;
 * - nothing else posts, changes or removes it. Android's notification manager is reached only
 *   through [InboxNoticeCenter]'s phone side ([AndroidInboxNoticeCenter]), the one file the detekt
 *   rule `DosarSideEffectOutsideCoordinator` lets do so outside the coordinator.
 */
object InboxNotice {
    /** One notice at a time: a new share replaces the one before. */
    const val IDENTIFIER: String = "inbox.waiting"

    /** What the notice says, and which items it is about. */
    data class Content(val title: String, val body: String, val itemIds: List<UUID>)

    /** What the share's confirmation tells the person to do next. */
    enum class NextStep {
        /** A notice is on its way: tapping it opens De verificat. */
        TAP_NOTICE,

        /** No notice (notifications aren't allowed): open the app. */
        OPEN_APP,

        /** The practice invoice, sent from inside the app: go back to it. */
        PRACTICE,
    }

    /**
     * The notice for what waits now, or none when nothing real waits (only the practice). It counts
     * documents, not files: photos shared together are one; never a paper captured in the app.
     */
    fun content(waiting: List<InboxItem>): Content? {
        val real = waiting.filter { !it.isPractice && it.capture == null }
        if (real.isEmpty()) return null
        return Content(receivedTitle(real.size), body(real.size), real.map { it.id })
    }

    /** „Am primit un act”, „Am primit 2 acte”: the notice's title, and the confirmation's. */
    fun receivedTitle(count: Int): String = Word.shared("Am primit %lld acte", Word.count(count)).written()

    /**
     * „Deschide aplicația ca să-l pui la locul lui.” for one document, „… ca să le pui la locul lor.” for
     * several: the String Catalog's plural forms, which leave the number out.
     */
    fun body(count: Int): String =
        Word.shared("Deschide aplicația ca să pui cele %lld acte la locul lor.", Word.count(count)).written()

    /** The next step after a share that saved [saved], when a notice was (or wasn't) posted. */
    fun nextStep(saved: List<InboxItem>, notified: Boolean): NextStep = when {
        saved.isNotEmpty() && saved.all { it.isPractice } -> NextStep.PRACTICE
        notified -> NextStep.TAP_NOTICE
        else -> NextStep.OPEN_APP
    }

    /**
     * Whether the notice has done its job: none of the items it announced still waits, or
     * notifications are off on this phone.
     */
    fun shouldWithdraw(announced: List<UUID>, waiting: Set<UUID>, notificationsOn: Boolean = true): Boolean =
        !notificationsOn || announced.none { it in waiting }

    /**
     * The share's side: posts the notice for what waits, replacing the one before, when the person
     * already allowed notifications and left „Notificări” on. Never for a share stopped with „Renunță”
     * ([stop]). Returns whether it posted.
     */
    fun announce(
        waiting: List<InboxItem>,
        center: InboxNoticeCenter,
        notificationsOn: Boolean,
        stop: ShareCancellation? = null,
    ): Boolean {
        if (stop?.isStopped == true || !notificationsOn) return false
        val content = content(waiting) ?: return false
        if (!center.isAllowed() || stop?.isStopped == true) return false
        return center.post(content)
    }

    /**
     * The app's side, run only by the coordinator: withdraws the notice once none of the items it
     * announced still waits, or once notifications are off. [waiting] is none when what waits can't be
     * told just now: the notice then stays, unless notifications are off. Returns whether it did.
     */
    fun follow(waiting: Set<UUID>?, notificationsOn: Boolean, center: InboxNoticeCenter): Boolean {
        val announced = center.announced() ?: return false
        if (waiting == null && notificationsOn) return false
        if (!shouldWithdraw(announced, waiting.orEmpty(), notificationsOn)) return false
        center.withdraw()
        return true
    }
}

/** The parts of the notification manager the inbox notice uses, so tests can swap in a fake. */
interface InboxNoticeCenter {
    /** The person already allowed notifications. Never asks. */
    fun isAllowed(): Boolean

    fun post(content: InboxNotice.Content): Boolean

    /** The items the notice on the phone is about; none when there is none. */
    fun announced(): List<UUID>?

    /** Removes the notice. */
    fun withdraw()

    companion object {
        /** No notices at all: tests, and a graph made without a phone. */
        val NONE: InboxNoticeCenter = object : InboxNoticeCenter {
            override fun isAllowed() = false

            override fun post(content: InboxNotice.Content) = false

            override fun announced(): List<UUID>? = null

            override fun withdraw() = Unit
        }
    }
}
