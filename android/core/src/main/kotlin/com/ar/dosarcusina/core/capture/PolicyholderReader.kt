package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.values.DosarLocale

/** Reads who a policy insures (name and optional CNP), backed by `CaptureCatalog` & `CaptureLexicon`. */
object PolicyholderReader {
    enum class Label { NAME, PERSONAL_NUMBER, OTHER }

    private const val NAME_CONFIDENCE = 0.7
    private const val CNP_CONFIDENCE = 0.97

    val labels: List<Pair<Label, List<LabelWording>>>
        get() {
            val policy = CaptureCatalog.builtIn.policyLabels
            val holderWords = CaptureCatalog.labelsFor(
                CaptureFieldKeys.POLICYHOLDER,
                policy,
            ).map { LabelWording.Words(it) }
            val cnpWords = CaptureCatalog.labelsFor(
                CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER,
                policy,
            ).map { LabelWording.Words(it) }
            val neighbours = CaptureLexicon.builtIn.policyholderNeighbourLabels.map { LabelWording.Words(it) }
            return listOf(
                Label.NAME to holderWords,
                Label.PERSONAL_NUMBER to cnpWords,
                Label.OTHER to (CompositeLabels.otherFields + neighbours),
            )
        }

    fun fields(text: CaptureText): List<CaptureField> {
        val layout = LabelledLayout(text, labels)
        val holder = layout.allFound(Label.NAME).firstNotNullOfOrNull { found ->
            RomanianFieldExtractor.personName(found.value.uppercase(DosarLocale.locale))?.let { name ->
                CaptureField(
                    key = CaptureFieldKeys.POLICYHOLDER,
                    value = CaptureValue.Text(titleCased(name)),
                    confidence = NAME_CONFIDENCE,
                    sourceText = found.source,
                    tier = CaptureTier.HEURISTIC,
                )
            }
        }
        val personal = layout.allFound(Label.PERSONAL_NUMBER).firstNotNullOfOrNull { found ->
            val digits = found.value.filterNot { it.isWhitespace() }
            val cnp = TextPattern.first("(?<!\\d)(\\d{13})(?!\\d)", digits)?.get(1)
            cnp?.takeIf(RomanianFieldExtractor::isValidCNP)?.let { validCnp ->
                CaptureField(
                    key = CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER,
                    value = CaptureValue.Text(validCnp),
                    confidence = CNP_CONFIDENCE,
                    sourceText = null,
                    tier = CaptureTier.DETERMINISTIC,
                )
            }
        }
        return listOfNotNull(holder, personal)
    }

    fun titleCased(text: String): String {
        val locale = DosarLocale.locale
        val sb = StringBuilder()
        var startsWord = true
        for (ch in text.trim()) {
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                startsWord = true
                continue
            }
            val piece = ch.toString()
            sb.append(if (startsWord) piece.uppercase(locale) else piece.lowercase(locale))
            startsWord = ch == '-' || ch == '\'' || ch == '\u2019'
        }
        return sb.toString()
    }
}
