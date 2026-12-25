package com.ar.dosarcusina.ui.upcoming

import androidx.compose.runtime.saveable.Saver
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.shell.undoToast
import java.util.UUID

/**
 * „Am rezolvat” waiting to open for one deadline, at the cycle the person saw (the due day on the row
 * or the page), as the iOS app's `CompletionRequest`. The sheet takes it whole, so no way into it can
 * leave the cycle out.
 */
data class CompletionRequest(val obligationId: UUID, val cycle: CalendarDay) {
    companion object {
        /** The request for a row of Urmează: the due day the row showed. */
        fun of(meta: UpcomingRowMeta): CompletionRequest = CompletionRequest(meta.obligation.id, meta.snapshot.dueDay)

        /**
         * The request in a screen's saved state, as its deadline's id and the cycle's day: „Am rezolvat”
         * comes back open on the cycle tapped when Android makes the screen again, never on one worked
         * out again after a save moved the due day.
         */
        val saver: Saver<CompletionRequest?, String> = Saver(
            save = { request -> request?.let { "${it.obligationId} ${it.cycle.isoString}" } },
            restore = { text ->
                val (id, day) = text.split(' ').takeIf { it.size == 2 } ?: return@Saver null
                val cycle = CalendarDay.parse(day) ?: return@Saver null
                runCatching { UUID.fromString(id) }.getOrNull()?.let { CompletionRequest(it, cycle) }
            },
        )
    }
}

/**
 * Where completing starts, as the iOS app's `CompletionEntry`: every start carries the cycle the person
 * saw, so a row or a sheet left open while a reminder, the widget or another device closed that cycle
 * files nothing against the next one (`ObligationActionError.CycleClosed`, thrown by
 * [ObligationActions.complete]). A missing cycle means „whatever is open now” to the action, which only
 * a step that closes whatever is due may ask for; a screen never does.
 */
object CompletionEntry {
    /** What a one-tap „Gata” came to. */
    sealed interface AtOnce {
        /** The cycle was closed; [receipt] takes it back. */
        data class Done(val receipt: UndoReceipt) : AtOnce

        /**
         * The cycle tapped is no longer open: the second of two quick taps, or a row a reminder closed a
         * moment before. Nothing was written, and there is nothing to say: Urmează shows what is next.
         */
        data object ClosedAlready : AtOnce
    }

    /**
     * Closes [obligation] at once (a chore's one-tap „Gata”) for [cycle], the due day the row showed. A
     * cycle closed meanwhile is an answer, never a failure: a repeating deadline has moved on
     * (`CycleClosed`), a one-time one is closed (`NotActive`).
     */
    fun completeAtOnce(obligations: ObligationActions, obligation: Obligation, cycle: CalendarDay): AtOnce = try {
        AtOnce.Done(obligations.complete(obligation, cycle = cycle).receipt)
    } catch (_: ObligationActionError.CycleClosed) {
        AtOnce.ClosedAlready
    } catch (_: ObligationActionError.NotActive) {
        AtOnce.ClosedAlready
    }

    /**
     * The toast for a one-tap „Gata” on the deadline named [title]; none when its cycle was closed
     * already, so the first tap's stays, with its „Anulează”.
     */
    fun toast(title: String, outcome: AtOnce): DSToast? = when (outcome) {
        is AtOnce.Done -> undoToast(CompletionWording.doneToast(title, null), outcome.receipt)
        AtOnce.ClosedAlready -> null
    }
}
