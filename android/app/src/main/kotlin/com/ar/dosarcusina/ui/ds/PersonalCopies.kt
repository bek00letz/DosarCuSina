package com.ar.dosarcusina.ui.ds

/**
 * What the app keeps of a personal copy until it takes it off the clipboard: a keyed digest of the
 * text ([PersonalCopyDigester]), when it was copied on [PersonalCopies]' clock, and the clipboard's
 * own stamp of that copy, when it could be read. Never the text itself.
 */
data class PendingCopy(val digest: String, val copiedAt: Long, val clipStamp: Long?)

/** The keyed digest a pending copy is known by: null when it can't be made just now. */
fun interface PersonalCopyDigester {
    fun digest(text: String): String?
}

/** Where the pending copy waits, so a process Android closed meanwhile still finds it. */
interface PendingCopyStore {
    fun read(): PendingCopy?
    fun write(copy: PendingCopy)
    fun forget()
}

/**
 * The clipboard as the app sees it. Android lets an app read it only while the app is in front: away,
 * [stamp] and [text] are null, which reads the same as an empty clipboard.
 */
interface PersonalClipboard {
    /** The stamp the clipboard gave what it holds now (its description's timestamp), or null. */
    fun stamp(): Long?

    /** The text the clipboard holds now, or null. */
    fun text(): String?

    fun clear()
}

/**
 * A personal value copied in the app (`Clipboard.Kind.PERSONAL`) is taken off the clipboard by one
 * rule: only while it is still the app's own copy, the next time the app is in front after the person
 * left it ([Moment.RETURNED]), or once a minute has passed while they stayed ([Moment.IN_FRONT]).
 * Android lets an app read the clipboard only while it is in front, so nothing is cleared while it is
 * away; what was copied by anyone else since is never touched. iOS's `Clipboard.copy(_:.personal)`
 * gives its copy an expiry instead, which Android has no way to set.
 */
class PersonalCopies(
    private val store: PendingCopyStore,
    private val clipboard: PersonalClipboard,
    private val digester: PersonalCopyDigester,
    private val clock: () -> Long,
) {
    enum class Moment {
        /** The app is in front again after the person left it: clear now, whatever the time. */
        RETURNED,

        /** The app stayed in front: clear once [LIFETIME_MILLIS] has passed since the copy. */
        IN_FRONT,
    }

    /** Remember the copy just put on the clipboard; one that can't be known again is not remembered. */
    fun copied(text: String) {
        val digest = digester.digest(text)
        if (digest == null) {
            store.forget()
            return
        }
        store.write(PendingCopy(digest = digest, copiedAt = clock(), clipStamp = clipboard.stamp()))
    }

    /**
     * Whether the copy still waiting is due at [moment]: always once the person came back, and after
     * [LIFETIME_MILLIS] while they stayed (a clock that went back, a phone started again, counts as due).
     */
    fun isDue(copy: PendingCopy, moment: Moment): Boolean {
        if (moment == Moment.RETURNED) return true
        val elapsed = clock() - copy.copiedAt
        return elapsed < 0 || elapsed >= LIFETIME_MILLIS
    }

    /**
     * Take the pending copy off the clipboard at [moment] if it is due and the clipboard still holds it,
     * then forget it. A clipboard holding something else (another stamp, other text) is left as it is
     * and the copy forgotten. A clipboard that can't be read just now keeps the copy waiting.
     */
    fun check(moment: Moment): Outcome {
        val pending = store.read() ?: return Outcome.NOTHING_WAITING
        if (!isDue(pending, moment)) return Outcome.NOT_YET
        val stillOurs = holdsStill(pending) ?: return Outcome.UNREADABLE
        store.forget()
        return if (stillOurs) {
            clipboard.clear()
            Outcome.CLEARED
        } else {
            Outcome.REPLACED
        }
    }

    /** Whether the clipboard still holds [pending]: null when it can't be told just now. */
    private fun holdsStill(pending: PendingCopy): Boolean? {
        val stamp = clipboard.stamp() ?: return null
        // Another stamp is another copy: its text isn't read, so Android never tells the person the
        // app read what someone else copied.
        if (pending.clipStamp != null && stamp != pending.clipStamp) return false
        val text = clipboard.text() ?: return null
        val digest = digester.digest(text) ?: return null
        return digest == pending.digest
    }

    enum class Outcome { NOTHING_WAITING, NOT_YET, UNREADABLE, REPLACED, CLEARED }

    companion object {
        /** How long a personal copy stays while the app is in front, as iOS's `personalLifetime`. */
        const val LIFETIME_MILLIS: Long = 60_000L
    }
}
