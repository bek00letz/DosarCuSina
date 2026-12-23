package com.ar.dosarcusina.ui.shell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.coroutines.cancellation.CancellationException

/**
 * A sheet's close always finishes ([closeSheet]): hidden, or interrupted while hiding (the sheet
 * showing itself as it is laid out, a finger on it), it is taken off once; stopped itself (the screen
 * going, the sheet asked back), it takes nothing off.
 */
class SheetClosingTest {
    @Test
    fun aSheetHiddenIsTakenOffOnce() = runBlocking {
        var gone = 0
        closeSheet(hide = { }) { gone += 1 }
        assertEquals(1, gone)
    }

    @Test
    fun aHideInterruptedByTheSheetShowingItselfStillTakesItOffAndIsNotTriedAgain() = runBlocking {
        var hides = 0
        var gone = 0
        closeSheet(
            hide = {
                hides += 1
                throw CancellationException("the sheet showed itself as it was laid out")
            },
        ) { gone += 1 }
        assertEquals(1, hides, "a drag would refuse each try: it is never tried again")
        assertEquals(1, gone)
    }

    @Test
    fun aCloseStoppedItselfTakesNothingOff() = runBlocking {
        var gone = false
        val hiding = CompletableDeferred<Unit>()
        val close = launch {
            closeSheet(
                hide = {
                    hiding.complete(Unit)
                    awaitCancellation()
                },
            ) { gone = true }
        }
        hiding.await()
        close.cancelAndJoin()
        assertTrue(close.isCancelled)
        assertFalse(gone, "the screen went, or the sheet was asked back: it stays as it is")
    }
}
