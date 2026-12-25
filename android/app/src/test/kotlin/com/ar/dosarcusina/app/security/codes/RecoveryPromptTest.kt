package com.ar.dosarcusina.app.security.codes

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The recovery code's sheet is offered after the person saved a code, while it isn't noted, once a run. */
class RecoveryPromptTest {
    private var status: RecoveryStatus? = RecoveryStatus.Kept(codeSeen = false)
    private val prompt = RecoveryPrompt { status }

    @Test
    fun `nothing is offered until the person saved a code`() {
        assertFalse(prompt.showsNow())
        prompt.codeSaved()
        assertTrue(prompt.showsNow())
    }

    @Test
    fun `once it was up it isn't offered again this run`() {
        prompt.codeSaved()
        prompt.offered()
        assertFalse(prompt.showsNow())
        prompt.codeSaved()
        assertFalse(prompt.showsNow())
    }

    @Test
    fun `a code already noted, or keys that don't open here, offer nothing`() {
        for (other in listOf(
            RecoveryStatus.Kept(codeSeen = true),
            RecoveryStatus.NeedsTheCode,
            RecoveryStatus.NoCodeYet,
            RecoveryStatus.Closed(ClosedWhy.LOST),
            null,
        )) {
            status = other
            prompt.codeSaved()
            assertFalse(prompt.showsNow(), "$other")
        }
    }

    @Test
    fun `a code noted meanwhile takes the sheet back before it shows`() {
        prompt.codeSaved()
        status = RecoveryStatus.Kept(codeSeen = true)
        assertFalse(prompt.showsNow())
    }
}
