package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.wording.Word

/**
 * What the share's confirmation says and does, phase by phase, as the iPhone app's
 * `ShareConfirmation`. [ShareReceiveActivity] draws it; it lives apart so the tests pin it.
 *
 * It stays until the person taps „Închide”: what happens next („Atinge notificarea ca să continui…”)
 * matters too much to vanish before it is read.
 */
data class ShareConfirmation(
    val title: String,
    val message: String? = null,
    /**
     * What didn't arrive when something else did: how many files and why, then what to do
     * ([ShareFailureWording.note]). Part of the one confirmation, under its message.
     */
    val note: String? = null,
    val action: Action,
) {
    /** Where the share is. */
    sealed interface Phase {
        data object Working : Phase

        /**
         * [count] documents (photos shared together are one), and what the person does next; with
         * [notArrived], the files of the same share that didn't arrive, and why.
         */
        data class Saved(
            val count: Int,
            val next: InboxNotice.NextStep,
            val notArrived: ShareFailure.Missed? = null,
        ) : Phase

        /** Nothing it can read: not a photo, a PDF or text. */
        data object Unsupported : Phase

        /**
         * One file, shared alone, that is neither a backup („Pune înapoi o copie” takes those) nor a
         * photo, a PDF or text ([OpenedFile.Destination.CANNOT_OPEN]).
         */
        data object Unopenable : Phase

        /**
         * Nothing arrived, and why, for [count] files: each reason says what to do next. With
         * [ofReason], only that many had the reason: the files failed differently.
         */
        data class Failed(val failure: ShareFailure, val count: Int = 1, val ofReason: Int? = null) : Phase

        companion object {
            /**
             * A share where nothing arrived: why, counted by the files it tried in vain, or that there
             * was nothing it can read when it tried none.
             */
            fun nothingSaved(missed: ShareFailure.Missed?): Phase {
                val failed = missed?.failed ?: return Unsupported
                return Failed(failed.failure, failed.files, if (failed.isMixed) failed.ofReason else null)
            }
        }
    }

    /**
     * The one button under it. Neither is „Gata” nor „Anulează”: while copying it stops before anything
     * arrives („Renunță”), and once there is something to say it only closes („Închide”). Those two
     * words keep their one meaning (docs/COPY_GUIDE.md).
     */
    enum class Action {
        CANCEL,
        CLOSE,
        ;

        val title: String
            get() = when (this) {
                CANCEL -> Word.shared("Renunță").written()
                CLOSE -> Word.shared("Închide").written()
            }
    }

    companion object {
        fun from(phase: Phase): ShareConfirmation = when (phase) {
            Phase.Working -> ShareConfirmation(title = Word.shared("Se trimite…").written(), action = Action.CANCEL)
            is Phase.Saved -> ShareConfirmation(
                // „Am primit un act”, „Am primit 2 acte”: the same words as the notice.
                title = InboxNotice.receivedTitle(phase.count),
                message = savedMessage(phase.next),
                note = phase.notArrived?.let(ShareFailureWording::note),
                action = Action.CLOSE,
            )
            Phase.Unsupported -> ShareConfirmation(
                title = Word.shared("Nu pot primi asta").written(),
                message = ShareFailureWording.advice(ShareFailure.UNSUPPORTED_TYPE),
                action = Action.CLOSE,
            )
            Phase.Unopenable -> ShareConfirmation(
                title = Word.shared("Nu pot primi asta").written(),
                message = OpenedFile.message,
                action = Action.CLOSE,
            )
            is Phase.Failed -> failed(phase)
        }

        private fun savedMessage(next: InboxNotice.NextStep): String = when (next) {
            InboxNotice.NextStep.TAP_NOTICE ->
                Word.shared("Atinge notificarea ca să continui. Te așteaptă în aplicație, la De verificat.").written()
            InboxNotice.NextStep.OPEN_APP ->
                Word.shared("Deschide Dosar cu Șină ca să continui. Te așteaptă la De verificat.").written()
            InboxNotice.NextStep.PRACTICE ->
                Word.shared("Te întorci în aplicație și vezi unde a ajuns.").written()
        }

        private fun failed(phase: Phase.Failed): ShareConfirmation {
            val part = ShareFailure.Missed.Part(phase.count, phase.failure, phase.ofReason)
            // Different reasons: the title says what is true of all of them, the message the most
            // telling reason, counted by those that had it.
            return if (part.isMixed) {
                ShareConfirmation(
                    title = ShareFailureWording.title(ShareFailure.COULD_NOT_COPY, phase.count),
                    message = ShareFailureWording.mixedReason(part),
                    action = Action.CLOSE,
                )
            } else {
                ShareConfirmation(
                    title = ShareFailureWording.title(phase.failure, phase.count),
                    message = ShareFailureWording.advice(phase.failure, phase.count),
                    action = Action.CLOSE,
                )
            }
        }
    }
}
