package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.RomanianText

/** Whether a page may be an identity or other personal document, whatever kind the reading settled on. */
object IdentitySignals {
    private const val MIN_ZONE_LINE = 25

    fun mayBeIdentity(result: CaptureResult): Boolean {
        if (result.kind.isPersonalDocument || result.kindAlternatives.any { it.value.isPersonalDocument }) {
            return true
        }
        val text = result.source?.text ?: result.recognizedText
        return hasMachineReadableZone(text) ||
            hasPersonalNumber(text) ||
            hasIdentityWords(text) ||
            result.showsCardNumber
    }

    fun hasMachineReadableZone(text: String): Boolean {
        if (text.contains("<<<")) return true
        return text.split('\n', '\r').any { line ->
            val compact = line.replace(" ", "")
            compact.length >= MIN_ZONE_LINE &&
                compact.contains("<<") &&
                compact.all { it == '<' || (it in 'A'..'Z') || (it in '0'..'9') }
        }
    }

    fun hasPersonalNumber(text: String): Boolean =
        UnicodePattern.regex("(?<!\\d)[1-9]\\d{12}(?!\\d)").containsMatchIn(text)

    fun hasIdentityWords(text: String): Boolean {
        val folded = RomanianText.fold(text)
        return CaptureLexicon.builtIn.identityWords.any { folded.contains(it) }
    }
}
