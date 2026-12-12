package com.ar.dosarcusina.core.deadlines

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The lock's one rule for a deadline, as on the iPhone: closing a locked one asks, snoozing never does. */
class DeadlineChangeTest {
    @Test
    fun `closing asks to unlock only in a locked category`() {
        assertTrue(DeadlineChange.CLOSE.asksToUnlock(inLockedCategory = true))
        assertFalse(DeadlineChange.CLOSE.asksToUnlock(inLockedCategory = false))
    }

    @Test
    fun `snoozing never asks`() {
        assertFalse(DeadlineChange.SNOOZE.asksToUnlock(inLockedCategory = true))
        assertFalse(DeadlineChange.SNOOZE.asksToUnlock(inLockedCategory = false))
    }
}
