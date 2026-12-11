package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.wording.Word

/**
 * UI model for the Android share sheet overlay ([ShareReceiveActivity]), matching iOS
 * `ShareConfirmation.swift`.
 */
data class ShareConfirmation(
    val title: String,
    val message: String? = null,
    val note: String? = null,
    val action: Action,
) {
    sealed interface Phase {
        data object Working : Phase
        data class Saved(
            val count: Int,
            val next: InboxNoticeAndroid.NextStep,
            val notArrived: MissedShare? = null,
        ) : Phase

        data object Unsupported : Phase
        data class Failed(
            val failure: ShareFailure,
            val count: Int = 1,
            val ofReason: Int? = null,
        ) : Phase

        companion object {
            fun nothingSaved(missed: MissedShare?): Phase {
                val failed = missed?.failedPart ?: return Unsupported
                return Failed(
                    failure = failed.failure,
                    count = failed.files,
                    ofReason = if (failed.isMixed) failed.ofReason else null,
                )
            }
        }
    }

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
            Phase.Working -> ShareConfirmation(
                title = Word.shared("Se trimite…").written(),
                action = Action.CANCEL,
            )
            is Phase.Saved -> ShareConfirmation(
                title = InboxNoticeAndroid.receivedTitle(phase.count),
                message = savedMessage(phase.next),
                note = phase.notArrived?.let(ShareFailureWording::note),
                action = Action.CLOSE,
            )
            Phase.Unsupported -> ShareConfirmation(
                title = Word.shared("Nu pot primi asta").written(),
                message = ShareFailureWording.advice(ShareFailure.UNSUPPORTED_TYPE),
                action = Action.CLOSE,
            )
            is Phase.Failed -> buildFailed(phase)
        }

        private fun savedMessage(next: InboxNoticeAndroid.NextStep): String = when (next) {
            InboxNoticeAndroid.NextStep.TAP_NOTICE ->
                Word.shared("Atinge notificarea ca să continui. Te așteaptă în aplicație, la De verificat.").written()
            InboxNoticeAndroid.NextStep.OPEN_APP ->
                Word.shared("Deschide Dosar cu Șină ca să continui. Te așteaptă la De verificat.").written()
            InboxNoticeAndroid.NextStep.PRACTICE ->
                Word.shared("Te întorci în aplicație și vezi unde a ajuns.").written()
        }

        private fun buildFailed(phase: Phase.Failed): ShareConfirmation {
            val part = MissedSharePart(files = phase.count, failure = phase.failure, ofReason = phase.ofReason)
            return if (part.isMixed) {
                ShareConfirmation(
                    title = ShareFailureWording.title(ShareFailure.COULD_NOT_COPY, count = phase.count),
                    message = ShareFailureWording.mixedReason(part),
                    action = Action.CLOSE,
                )
            } else {
                ShareConfirmation(
                    title = ShareFailureWording.title(phase.failure, count = phase.count),
                    message = ShareFailureWording.advice(phase.failure, count = phase.count),
                    action = Action.CLOSE,
                )
            }
        }
    }
}
