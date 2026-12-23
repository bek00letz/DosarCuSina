package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.ui.dosar.KeyFactDraft
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * A kept code never reaches a secret field's text box, whoever passes it and however the screen
 * came back: what the field shows comes from its value alone.
 */
class SecretFieldShowsTest {
    private val kept = SealedText.PREFIX + "AAAA"

    @Test
    fun `a kept code shows as kept, and anything else as the box`() {
        assertEquals(SecretFieldShows.KEPT, SecretFieldShows.of(kept))
        assertEquals(SecretFieldShows.TYPING, SecretFieldShows.of(""))
        assertEquals(SecretFieldShows.TYPING, SecretFieldShows.of("0000"))
    }

    @Test
    fun `a screen that comes back with its saved row shows the code as kept again, never in the box`() {
        // „Schimbă” empties the value; the activity is made again and the row starts from what is saved.
        val saved = CustomFact(UUID.randomUUID(), "Cod alarmă", kept, isSensitive = true, isSecret = true)
        val before = KeyFactDraft(saved)
        before.value = ""
        assertEquals(SecretFieldShows.TYPING, SecretFieldShows.of(before.value))
        val again = KeyFactDraft(saved)
        assertEquals(SecretFieldShows.KEPT, SecretFieldShows.of(again.value))
    }
}
