package com.ar.dosarcusina.ui.settings

import androidx.compose.runtime.snapshotFlow
import com.ar.dosarcusina.ui.shell.AppNavigator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapNotNull

/**
 * A backup another app opened, taken by Setări's backup page as one picked with „Pune înapoi o
 * copie”, once the page can take it. Until then it stays with the navigator: while the app lock is
 * closed, while a backup is being made, read or put back, and while a password is asked or a backup
 * is offered to put back. Taken any sooner, it would end that work's way or be dropped by it, and
 * the person would never hear of it; this way it opens by itself once the other ends.
 */
internal object WaitingBackups {
    /**
     * Each waiting backup, handed out once, as soon as the app lock is open and [isBusy] is no longer
     * true. [isBusy] reads the page's state, so the flow follows it.
     */
    fun arrivals(navigator: AppNavigator, isBusy: () -> Boolean): Flow<String> =
        snapshotFlow { navigator.pendingBackup.takeIf { !navigator.isLocked && !isBusy() } }
            .filterNotNull()
            .mapNotNull { navigator.consumeBackup() }
}
