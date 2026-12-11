package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.RomanianText
import kotlin.math.min

/** Decides what kind of document a capture is, from MRZ and weighted keywords. */
@Suppress("MagicNumber")
object DocumentClassifier {
    data class Classification(val kind: CaptureDocumentKind, val confidence: Double)

    fun classify(text: CaptureText, mrz: MRZParser.Result?): Classification {
        if (mrz != null) {
            return Classification(
                kind = IdentityTemplates.kind(mrz),
                confidence = if (mrz.allChecksValid) 0.98 else 0.8,
            )
        }
        val catalog = CaptureCatalog.builtIn
        val wholeWords = CaptureLexicon.builtIn.wholeSignalWords
        val haystack = text.joinedFolded
        val scores = linkedMapOf<CaptureDocumentKind, Double>()
        for ((kind, signals) in catalog.classifierSignals) {
            scores[kind] = signals.sumOf { (word, weight) ->
                val mode = if (word in wholeWords) RomanianText.WordMatch.WORD else null
                if (CaptureText.containsWord(word, haystack, mode)) weight else 0.0
            }
        }
        adjustAmbiguousKinds(scores, haystack, catalog)
        applyCardCues(scores, text, catalog)

        val order = CaptureDocumentKind.entries.withIndex().associate { it.value to it.index }
        val ranked = scores.entries.sortedWith(
            compareByDescending<Map.Entry<CaptureDocumentKind, Double>> { it.value }
                .thenBy { order[it.key] ?: 0 },
        )
        val best = ranked.firstOrNull()
        if (best == null || best.value < 2.0) return Classification(CaptureDocumentKind.OTHER, 0.3)
        val runnerUp = ranked.drop(1).firstOrNull()?.value ?: 0.0
        val margin = (best.value - runnerUp) / best.value
        val strength = min(best.value / 6.0, 1.0)
        return Classification(best.key, 0.4 + 0.5 * margin * strength + 0.1 * strength)
    }

    private fun adjustAmbiguousKinds(
        scores: MutableMap<CaptureDocumentKind, Double>,
        haystack: String,
        catalog: CaptureCatalog,
    ) {
        val rca = scores[CaptureDocumentKind.RCA_POLICY] ?: 0.0
        if (rca >= 3.0) {
            scores[CaptureDocumentKind.INSURANCE_POLICY] = (scores[CaptureDocumentKind.INSURANCE_POLICY] ?: 0.0) * 0.5
        }
        if (rca >= catalog.policyWithItsGreenCard) {
            scores.remove(CaptureDocumentKind.GREEN_CARD)
        }
        val isBill = catalog.billMarkers.any { CaptureText.containsWord(it, haystack) }
        val contract = scores[CaptureDocumentKind.CONTRACT] ?: 0.0
        if (contract >= 4.0 && !isBill) {
            scores[CaptureDocumentKind.UTILITY_INVOICE] = (scores[CaptureDocumentKind.UTILITY_INVOICE] ?: 0.0) * 0.5
        } else if (isBill) {
            scores[CaptureDocumentKind.CONTRACT] = contract * 0.5
        }
        if (CaptureText.containsWord("bon fiscal", haystack)) {
            scores[CaptureDocumentKind.SERVICE_INVOICE] = (scores[CaptureDocumentKind.SERVICE_INVOICE] ?: 0.0) * 0.5
        }
    }

    private fun applyCardCues(
        scores: MutableMap<CaptureDocumentKind, Double>,
        text: CaptureText,
        catalog: CaptureCatalog,
    ) {
        val hints = linkedMapOf<CaptureDocumentKind, Double>()
        for (profile in catalog.profiles) {
            val cues = profile.cardNumberCues ?: continue
            when (CardNumberCues.evidence(cues, text)) {
                CardNumberCues.Evidence.WITH_CUES ->
                    scores[profile.kind] = (scores[profile.kind] ?: 0.0) + cues.weight
                CardNumberCues.Evidence.BARE ->
                    hints[profile.kind] = (hints[profile.kind] ?: 0.0) + cues.bareWeight
                CardNumberCues.Evidence.NO_NUMBER -> Unit
            }
        }
        if (scores.values.all { it == 0.0 }) {
            for ((k, v) in hints) scores[k] = (scores[k] ?: 0.0) + v
        }
    }
}
