package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.values.RomanianText

/**
 * Documents read only on the phone, never by the person's AI provider (`PhoneOnlyReading`).
 */
object PhoneOnlyReading {
    val decisiveWords: List<String> get() = CaptureCatalog.builtIn.phoneOnlyDecisiveWords
    val decisiveWeight: Double get() = CaptureCatalog.builtIn.phoneOnlyDecisiveWeight

    fun isPhoneOnly(kind: CaptureDocumentKind): Boolean =
        DocumentTypeCatalog.builtIn.isReadOnPhoneOnly(kind.profile.documentType)

    fun holdsOne(values: Map<String, String?>): Boolean =
        DocumentTypeCatalog.builtIn.isReadOnPhoneOnly(values[DocumentTypeCatalog.builtIn.typeField])

    fun mayBeOne(kinds: List<CaptureDocumentKind>, text: String, mask: CaptureCardMask): Boolean =
        kinds.any(::isPhoneOnly) || mask.showsCardNumber(text) || hasDecisiveWords(text)

    fun mayBeOne(result: CaptureResult): Boolean {
        if (CaptureNotice.ReadOnPhoneOnly in result.notices) return true
        val kinds = listOf(result.kind) + result.kindAlternatives.map { it.value }
        return kinds.any(::isPhoneOnly) ||
            result.showsCardNumber ||
            hasDecisiveWords(result.recognizedText) ||
            hasDecisiveWords(result.source?.text ?: "")
    }

    fun hasDecisiveWords(text: String): Boolean {
        if (text.isEmpty()) return false
        val folded = RomanianText.fold(text)
        return decisiveWords.any { CaptureText.containsWord(it, folded) }
    }
}
