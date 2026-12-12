package com.ar.dosarcusina.app.widgets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ar.dosarcusina.app.DosarApplication
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.sideeffects.WidgetCompletionQueue
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.core.widgets.WidgetCompletion
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * Handles „Gata” taps from [UpcomingWidgetProvider]: queues the completion immediately so the
 * widget updates right away, then drains through `SideEffectsCoordinator` / `OutsideActionEngine`.
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COMPLETE) return
        val obligationId = intent.getStringExtra(EXTRA_OBLIGATION_ID)?.let(::parseUuid) ?: return
        val dueDay = StoredDay.day(intent.getStringExtra(EXTRA_DUE_DAY_ISO)) ?: return
        val pendingResult = goAsync()
        val app = context.applicationContext as? DosarApplication
        val queue = app?.graph?.widgetQueue ?: WidgetCompletionQueue.inFolder(
            AppPlaces.under(context.filesDir, context.cacheDir).widgets,
            PersistenceLog {},
        )
        queue.enqueue(
            WidgetCompletion(obligationId, dueDay, requestedAt = Instant.now()),
        )
        UpcomingWidgetProvider.updateAll(context)
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.graph.ready()?.let { app.graph.sideEffects.reconcileNow(it) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_COMPLETE: String = "com.ar.dosarcusina.action.WIDGET_COMPLETE"
        private const val EXTRA_OBLIGATION_ID = "dosar.widget.obligationId"
        private const val EXTRA_DUE_DAY_ISO = "dosar.widget.dueDayIso"

        fun completeIntent(context: Context, obligationId: UUID, dueDay: CalendarDay): Intent =
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_COMPLETE
                putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
                putExtra(EXTRA_DUE_DAY_ISO, dueDay.isoString)
            }
    }
}

private fun parseUuid(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}
