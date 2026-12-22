package com.ar.dosarcusina.ui.dosar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.SealedText
import java.util.UUID

/**
 * One row under Date importante while it is edited, as the iOS app's `CustomFactEditor`. A new row
 * whose name says it is a code („Parolă Wi-Fi”, „Cod alarmă”, [CustomFact.looksLikeCode]) starts
 * as „Cod secret” and follows its name until the person sets the switch themselves; a row already
 * saved keeps what it is. A kept code is never turned back into plain text: switching it off
 * empties it, to be typed again.
 */
class KeyFactDraft(private val original: CustomFact?) {
    var label by mutableStateOf(original?.label.orEmpty())
        private set
    var value by mutableStateOf(original?.value.orEmpty())
    var isSecret by mutableStateOf(original?.isSecret ?: false)
        private set
    var isSensitive by mutableStateOf(original?.isSensitive ?: false)

    /** The person set „Cod secret” themselves, or the row was saved before: the name no longer decides. */
    private var choseSecret = original != null

    /** A new name; for a new row the person hasn't decided on, it decides whether it is a code. */
    fun rename(newLabel: String) {
        label = newLabel
        if (choseSecret) return
        val looksLikeCode = CustomFact.looksLikeCode(newLabel)
        if (looksLikeCode != isSecret) switchSecret(looksLikeCode)
    }

    /** The person's own „Cod secret”: from now on it is theirs, whatever the name says. */
    fun chooseSecret(on: Boolean) {
        choseSecret = true
        switchSecret(on)
    }

    /** Whether there is something to save. */
    val canSave: Boolean get() = label.isNotBlank() && value.isNotBlank()

    /**
     * The row as saved: its words trimmed, a typed value with any card number masked, a kept code
     * left exactly as it is kept (saving seals what was typed).
     */
    fun made(): CustomFact {
        val kept = if (SealedText.isSealed(value)) value else PaymentCardNumbers.redact(value.trim())
        return CustomFact(original?.id ?: UUID.randomUUID(), label.trim(), kept, isSecret || isSensitive, isSecret)
    }

    private fun switchSecret(on: Boolean) {
        if (!on && SealedText.isSealed(value)) value = ""
        isSecret = on
    }
}
