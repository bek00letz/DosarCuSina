package com.ar.dosarcusina.ui.upcoming

import androidx.compose.runtime.saveable.Saver
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Obligation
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
    /**
     * Closes [obligation] at once (a chore's one-tap „Gata”) for [cycle], the due day the row showed.
     * Throws `CycleClosed` when that cycle was closed meanwhile; nothing is written then.
     */
    fun completeAtOnce(obligations: ObligationActions, obligation: Obligation, cycle: CalendarDay): UndoReceipt =
        obligations.complete(obligation, cycle = cycle).receipt
}
