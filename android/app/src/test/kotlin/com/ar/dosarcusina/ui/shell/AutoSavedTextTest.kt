package com.ar.dosarcusina.ui.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Text saved as it is typed saves once for each text, a failed save is tried again, and the field
 * follows what is stored without ever losing words typed here.
 */
class AutoSavedTextTest {
    @Test
    fun `the same text from a pause and from the page closing saves once`() {
        val notes = AutoSavedText("Program 9–17")
        assertTrue(notes.sends("Program 9–17, sâmbăta nu"))
        assertFalse(notes.sends("Program 9–17, sâmbăta nu"))
        assertFalse(notes.sends("Program 9–17, sâmbăta nu "), "spaces around it change nothing")
    }

    @Test
    fun `what the page opened with isn't saved again`() {
        assertFalse(AutoSavedText("Program 9–17").sends("Program 9–17"))
    }

    @Test
    fun `a failed save leaves its text unsent, so the page closing tries it again`() {
        val notes = AutoSavedText("")
        assertTrue(notes.sends("Sună înainte"))
        notes.ended("Sună înainte", savedWell = false)
        assertTrue(notes.sends("Sună înainte"))
    }

    @Test
    fun `a failure behind a later text leaves the later one sent`() {
        val notes = AutoSavedText("")
        assertTrue(notes.sends("Sună"))
        assertTrue(notes.sends("Sună înainte"))
        notes.ended("Sună", savedWell = false)
        assertFalse(notes.sends("Sună înainte"))
    }

    @Test
    fun `after a failure, it falls back to what was last saved`() {
        val notes = AutoSavedText("")
        notes.sends("Sună")
        notes.ended("Sună", savedWell = true)
        notes.sends("Sună înainte")
        notes.ended("Sună înainte", savedWell = false)
        assertFalse(notes.sends("Sună"), "that one is stored")
        assertTrue(notes.sends("Sună înainte"))
    }

    @Test
    fun `a change made elsewhere shows when nothing typed waits`() {
        val notes = AutoSavedText("Sună")
        notes.storedIs("Sună înainte de 10")
        assertEquals("Sună înainte de 10", notes.text)
        assertFalse(notes.sends("Sună înainte de 10"), "what came from the store isn't saved back")
    }

    @Test
    fun `a change made elsewhere leaves words typed and not yet sent`() {
        val notes = AutoSavedText("Sună")
        notes.text = "Sună dimineața"
        notes.storedIs("Sună înainte de 10")
        assertEquals("Sună dimineața", notes.text)
        assertTrue(notes.sends(notes.text))
    }

    @Test
    fun `a change made elsewhere leaves words still saving`() {
        val notes = AutoSavedText("Sună")
        notes.text = "Sună dimineața"
        notes.sends(notes.text)
        notes.storedIs("Sună înainte de 10")
        assertEquals("Sună dimineața", notes.text)
    }

    @Test
    fun `the page's own save coming back late never replaces newer words`() {
        val notes = AutoSavedText("")
        notes.text = "Sună"
        notes.sends(notes.text)
        notes.ended("Sună", savedWell = true)
        notes.text = "Sună înainte"
        notes.sends(notes.text)
        notes.ended("Sună înainte", savedWell = true)
        notes.storedIs("Sună")
        assertEquals("Sună înainte", notes.text, "the snapshot of the first save came after both ended")
        notes.storedIs("Sună înainte")
        notes.storedIs("Program 9–17")
        assertEquals("Program 9–17", notes.text, "once the store caught up, a change elsewhere shows again")
    }

    @Test
    fun `the store keeping the text trimmed leaves it as typed`() {
        val notes = AutoSavedText("")
        notes.text = "Sună "
        notes.sends(notes.text)
        notes.ended("Sună ", savedWell = true)
        notes.storedIs("Sună")
        assertEquals("Sună ", notes.text)
    }
}
