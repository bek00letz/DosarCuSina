package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.subscriptions.PostalAddress
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules
import kotlin.math.abs
import kotlin.math.max

/**
 * Reads supply/insured postal addresses and direct-debit statements,
 * backed by `CaptureCatalog` and `CaptureLexicon`.
 */
@Suppress("MagicNumber")
object ContractSupplyReader {
    private val CLEAN_CHARS = setOf(' ', ':', '-', '\t')
    private const val ADDRESS_CONFIDENCE = 0.7

    fun supplyAddress(text: CaptureText): CaptureField? =
        address(CaptureFieldKeys.SUPPLY_ADDRESS, text, CaptureLexicon.builtIn.supplyAddressLabels)

    fun address(
        key: String,
        text: CaptureText,
        labels: List<Pair<AddressLabelRole, List<String>>>,
    ): CaptureField? {
        val layout = LabelledLayout.ofWords(text, labels)
        for (found in layout.allFound(AddressLabelRole.PLACE)) {
            var value = cleanedAddress(found.value)
            var source = found.source
            val lastLine = found.lines.lastOrNull()
            val next = lastLine?.let { continuation(it, text, layout) }
            if (next != null) {
                value = "$value, ${TextRules.trimming(text.original[next], TextRules::isWhitespace)}"
                source = "$source ${text.original[next]}"
            }
            if (value.length <= ContractReader.ADDRESS_MAX_LENGTH && PostalAddress.read(value) != null) {
                return CaptureField(key, CaptureValue.Text(value), ADDRESS_CONFIDENCE, source, CaptureTier.HEURISTIC)
            }
        }
        return null
    }

    private fun cleanedAddress(value: String): String {
        var trimmed = value.trim { it in CLEAN_CHARS }
        if (RomanianText.fold(trimmed).startsWith("adresa")) {
            trimmed = trimmed.drop("adresa".length).trim { it in CLEAN_CHARS }
        }
        return trimmed
    }

    private fun continuation(
        line: Int,
        text: CaptureText,
        layout: LabelledLayout<AddressLabelRole>,
    ): Int? {
        val next = line + 1
        val samePage = next < text.original.size && text.pages[next] == text.pages[line]
        val isPlace = samePage && !layout.isLabelLine(next) && PostalAddress.namesOnlyThePlace(text.original[next])
        if (!isPlace) return null
        val above = text.boxes[line]
        val below = text.boxes[next]
        if (above != null && below != null) {
            val h = max(above.height, below.height)
            val aligned = below.horizontalOverlap(above) > 0.0 || abs(below.minX - above.minX) <= 2.0 * h
            if (below.minY < above.midY || below.minY - above.maxY > 1.2 * h || !aligned) return null
        }
        return next
    }

    fun statesDirectDebit(line: String): Boolean = DirectDebitRules().states(line)

    fun directDebit(text: CaptureText): CaptureField? {
        val rules = DirectDebitRules()
        for (idx in text.original.indices) {
            val line = text.original[idx]
            var statement: String? = null
            if (rules.states(line) || rules.isHeading(idx, text)) {
                statement = line
            } else if (idx + 1 < text.original.size &&
                text.pages[idx + 1] == text.pages[idx] &&
                !rules.states(text.original[idx + 1])
            ) {
                val joined = "$line ${text.original[idx + 1]}"
                if (rules.states(joined)) statement = joined
            }
            val found = statement ?: continue
            val printed = TextRules.trimming(found, TextRules::isWhitespace)
            return CaptureField(
                CaptureFieldKeys.DIRECT_DEBIT,
                CaptureValue.Text(printed),
                ADDRESS_CONFIDENCE,
                printed,
                CaptureTier.HEURISTIC,
            )
        }
        return null
    }

    private class DirectDebitRules {
        private val dd = CaptureCatalog.builtIn.directDebit
        private val statements = dd.statements.map { RomanianText.Keyword(it, RomanianText.WordMatch.WORD) }
        private val denials = dd.denials.map { RomanianText.Keyword(it, RomanianText.WordMatch.WORD) }
        private val offers = dd.offers.map { RomanianText.Keyword(it, RomanianText.WordMatch.STEM) }

        fun states(line: String): Boolean {
            val folded = RomanianText.fold(line)
            return statements.any { it.isFound(folded) } && !deniesOrOffers(folded)
        }

        private fun deniesOrOffers(folded: String): Boolean =
            folded.contains('?') || denials.any { it.isFound(folded) } || offers.any { it.isFound(folded) }

        fun isHeading(line: Int, text: CaptureText): Boolean {
            val words = RomanianText.words(text.original[line]).joinToString(" ")
            if (words !in dd.headings) return false
            val around = listOf(line - 1, line + 1).filter {
                it in text.folded.indices && text.pages[it] == text.pages[line]
            }
            return around.none { deniesOrOffers(text.folded[it]) }
        }
    }
}
