package com.ar.dosarcusina.ui.upcoming

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.ScreenLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import java.util.UUID

/**
 * Completes one deadline from outside the app (a reminder notification or widget), opening for the
 * exact [cycle] the person saw (`ObligationActions.complete(..., cycle = cycle)`). Protects its own
 * content behind the category lock of the deadline's section ([RouteLock.DrawnByItsScreen]).
 */
@Composable
fun OutsideCompletionSheet(obligationId: UUID, cycle: CalendarDay) {
    val sheet = LocalScreenSheet.current
    val (snap, _) = rememberBinderView()
    val screenLock = remember(snap, obligationId) {
        val obligation = snap.all(Tables.obligations).firstOrNull { it.id == obligationId }
        val assetId = obligation?.asset?.let { snap.row(Tables.assets, it)?.id }
        when {
            obligation == null -> RouteLock.UnknownSection
            assetId != null -> RouteLock.Section(assetId)
            else -> RouteLock.Open
        }
    }
    val dismiss: () -> Unit = { sheet?.close?.invoke() ?: Unit }
    RouteLockGate(lock = screenLock, inSheet = true, onClose = dismiss) {
        ScreenLock(screenLock) {
            ObligationCompleteSheet(
                obligationId = obligationId,
                expectedCycle = cycle,
                onDismiss = dismiss,
                onCompleted = { dismiss() },
            )
        }
    }
}
