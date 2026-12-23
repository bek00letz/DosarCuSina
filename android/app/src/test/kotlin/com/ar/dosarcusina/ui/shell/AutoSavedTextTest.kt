package com.ar.dosarcusina.ui.shell

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Text saved as it is typed saves once for each text, and a failed save is tried again. */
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
}
