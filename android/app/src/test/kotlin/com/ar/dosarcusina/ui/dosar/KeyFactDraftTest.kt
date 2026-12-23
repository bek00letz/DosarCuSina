package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.text.SealedText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** A row under Date importante while it is edited: named as a code, it starts hidden, as on the iPhone. */
class KeyFactDraftTest {
    private val kept = SealedText.PREFIX + "AAAA"

    private fun keptCode(label: String = "Cod alarmă", id: UUID = UUID.randomUUID()) =
        CustomFact(id, label, kept, isSensitive = true, isSecret = true)

    @Test
    fun `a new row named as a code starts hidden, and follows its name until the person decides`() {
        val draft = KeyFactDraft(null)
        assertFalse(draft.isSecret)
        draft.rename("Cod alarmă")
        assertTrue(draft.isSecret, "Named as a code: hidden")
        draft.rename("Cod client")
        assertFalse(draft.isSecret, "Named as an ordinary identifier again: shown")
        draft.rename("Parolă Wi-Fi")
        assertTrue(draft.isSecret)
    }

    @Test
    fun `once the person sets the switch, the name no longer decides`() {
        val draft = KeyFactDraft(null)
        draft.rename("Parolă Wi-Fi")
        draft.chooseSecret(false)
        draft.rename("Parolă Wi-Fi casă")
        assertFalse(draft.isSecret, "The person's choice stays")

        val other = KeyFactDraft(null)
        other.chooseSecret(true)
        other.rename("Cod client")
        assertTrue(other.isSecret)
    }

    @Test
    fun `a saved row keeps what it is whatever its new name`() {
        val ordinary = KeyFactDraft(CustomFact(UUID.randomUUID(), "Număr contract", "123"))
        ordinary.rename("Cod alarmă")
        assertFalse(ordinary.isSecret)

        val code = KeyFactDraft(keptCode())
        code.rename("Cod client")
        assertTrue(code.isSecret)
    }

    @Test
    fun `turning a kept code off empties it, to be typed again, never shown as text`() {
        val draft = KeyFactDraft(keptCode())
        draft.chooseSecret(false)
        assertFalse(draft.isSecret)
        assertEquals("", draft.value)
        assertFalse(draft.canSave, "Nothing to save until a value is typed")
    }

    @Test
    fun `a code typed and not yet saved stays when the switch goes off`() {
        val draft = KeyFactDraft(null)
        draft.rename("Cod alarmă")
        draft.value = "0000"
        draft.chooseSecret(false)
        assertEquals("0000", draft.value)
    }

    @Test
    fun `a kept code is saved exactly as kept, and a typed value is trimmed with card numbers masked`() {
        val id = UUID.randomUUID()
        val code = KeyFactDraft(keptCode(id = id))
        code.rename("  Cod alarmă casă ")
        assertEquals(keptCode("Cod alarmă casă", id), code.made())

        val typed = KeyFactDraft(null)
        typed.rename("Card")
        typed.value = " 4111 1111 1111 1111 "
        val made = typed.made()
        assertFalse(made.value.contains("4111 1111 1111 1111"), "A card number is masked")
        assertFalse(made.isSecret)
    }
}
