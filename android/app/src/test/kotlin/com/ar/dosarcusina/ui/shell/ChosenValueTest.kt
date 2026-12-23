package com.ar.dosarcusina.ui.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * A value chosen outright (stars, a switch) shows at once while it saves, never jumps back to the
 * stored one before the snapshot that carries it, and is put back when its save fails.
 */
class ChosenValueTest {
    private val failures = mutableListOf<Throwable>()
    private val failed: (Throwable) -> Unit = { failures += it }

    @Test
    fun `the choice shows at once, and the stored value once the save's snapshot has come`() {
        val stars = ChosenValue<Int?>(2)
        stars.chosen(4)
        assertEquals(4, stars.shown)
        stars.ended(null, failed)
        assertEquals(4, stars.shown, "the snapshot carrying the save hasn't come yet")
        stars.storedIs(4)
        stars.storedChanged()
        assertEquals(4, stars.shown)
        stars.storedIs(5)
        assertEquals(5, stars.shown, "after that, a change from elsewhere shows")
    }

    @Test
    fun `a snapshot that came before the save ended is enough`() {
        val stars = ChosenValue<Int?>(2)
        stars.chosen(4)
        stars.storedIs(4)
        stars.storedChanged()
        assertEquals(4, stars.shown)
        stars.ended(null, failed)
        stars.storedIs(1)
        assertEquals(1, stars.shown)
    }

    @Test
    fun `a failed save puts back what is stored and says why`() {
        val again = ChosenValue(false)
        again.chosen(true)
        val refused = IllegalStateException("refused")
        again.ended(refused, failed)
        assertEquals(false, again.shown)
        assertEquals(listOf<Throwable>(refused), failures)
    }

    @Test
    fun `quick taps show the last one until every save has ended`() {
        val stars = ChosenValue<Int?>(2)
        stars.chosen(4)
        stars.chosen(5)
        stars.ended(IllegalStateException("refused"), failed)
        assertEquals(5, stars.shown, "the later choice is still saving")
        stars.storedIs(5)
        stars.ended(null, failed)
        stars.storedChanged()
        assertEquals(5, stars.shown)
    }

    @Test
    fun `no stars chosen shows as none, not as what is stored`() {
        val stars = ChosenValue<Int?>(3)
        stars.chosen(null)
        assertNull(stars.shown)
    }
}
