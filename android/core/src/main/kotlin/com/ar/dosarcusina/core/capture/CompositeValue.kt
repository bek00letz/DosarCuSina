package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.RomanianText

/** How a value printed in pieces (series and number) is parsed, joined, and compared. */
data class CompositeValue(
    val series: String?,
    val number: String,
    val joiner: String,
    val requiresSeries: Boolean,
    val example: String,
) {
    data class Parts(var series: String? = null, var number: String? = null) {
        val isEmpty: Boolean get() = series == null && number == null
    }

    enum class Quality(val confidence: Double) {
        CONFLICTING(CaptureConsistency.DISPUTED),
        NUMBER_ONLY(CONF_NUMBER_ONLY),
        JOINED_FROM_TWO_PLACES(CONF_JOINED),
        WHOLE(CONF_WHOLE),
    }

    data class Found(val parts: Parts, val value: String, val quality: Quality, val source: String)

    fun parts(inValue: String): Parts? {
        val text = prepared(inValue)
        val numGroup = "($number)"
        var result: Parts? = null
        if (series != null) {
            val both = "(?<![A-Z0-9/])$notAPartWord($series)$separator$numGroup(?![A-Z0-9])"
            for (m in TextPattern.matches(both, text, caseInsensitive = false)) {
                val found = m[1]
                val digits = m[2]
                val matches = found != null && digits != null && isSeries(found)
                if (matches && digits.any { it.isDigit() }) {
                    result = Parts(found, digits)
                    break
                }
            }
        }
        if (result == null) {
            val alone = numberAlone(text, anchored = false)
            if (alone != null) result = Parts(null, alone)
        }
        if (result == null && series != null) {
            val m = TextPattern.first("^[\\s:.,-]*$notAPartWord($series)[\\s:.,;-]*$", text, caseInsensitive = false)
            val found = m?.get(1)
            if (found != null && isSeries(found)) result = Parts(found, null)
        }
        return result
    }

    fun numberAlone(text: String, anchored: Boolean): String? {
        val prep = if (anchored) prepared(text) else text
        val start = if (anchored) "^[\\s:.,-]*" else "(?<![A-Z0-9/.-])"
        val pattern = "$start$CONNECTOR?($number)(?![A-Z0-9])"
        for (m in TextPattern.matches(pattern, prep, caseInsensitive = false)) {
            val digits = m[1] ?: continue
            if (digits.any { it.isDigit() } && digits !in CompositeLabels.partWords) return digits
        }
        return null
    }

    fun wholeLine(line: String): Parts? {
        val text = prepared(line)
        val numGroup = "($number)"
        val pattern = if (series != null) {
            "^\\s*$notAPartWord($series)$separator$numGroup\\s*$"
        } else {
            "^\\s*$CONNECTOR?$numGroup\\s*$"
        }
        val m = TextPattern.first(pattern, text, caseInsensitive = false) ?: return null
        val p = if (series == null) Parts(null, m[1]) else Parts(m[1], m[2])
        val hasDigits = p.number?.any { it.isDigit() } == true
        val validSeries = p.series?.let(::isSeries) ?: true
        return if (hasDigits && validSeries) p else null
    }

    private fun isSeries(text: String): Boolean =
        text.any { it.isLetter() } && text !in CompositeLabels.partWords

    fun isPartial(parts: Parts): Boolean =
        series != null && (parts.series == null || parts.number == null)

    fun joined(parts: Parts): String =
        listOfNotNull(parts.series, parts.number).joinToString(joiner)

    fun normalized(value: String): String {
        if (series == null) return value
        val read = parts(value) ?: return value
        return joined(read)
    }

    fun agreement(first: String, second: String): String? {
        if (RomanianText.compact(first) == RomanianText.compact(second)) return normalized(first)
        if (series == null) return null
        val a = parts(first) ?: return null
        val b = parts(second) ?: return null
        fun compat(x: String?, y: String?): Boolean = x == null || y == null || x == y
        if (!compat(a.series, b.series) || !compat(a.number, b.number)) return null
        val merged = Parts(a.series ?: b.series, a.number ?: b.number)
        return if (merged.isEmpty) null else joined(merged)
    }

    fun choose(readings: List<Pair<Parts, String>>): Found? {
        val wholes = readings.filter { (p, _) -> p.number != null && (series == null || p.series != null) }
        val firstWhole = wholes.firstOrNull()
        val chosen: Found?
        if (firstWhole != null) {
            val joinedFirst = joined(firstWhole.first)
            val differs = wholes.any { (p, _) ->
                RomanianText.compact(joined(p)) != RomanianText.compact(joinedFirst)
            }
            val quality = if (differs) Quality.CONFLICTING else Quality.WHOLE
            chosen = Found(firstWhole.first, joinedFirst, quality, firstWhole.second)
        } else {
            val seriesOnly = readings.firstOrNull { (p, _) -> p.series != null && p.number == null }
            val numberOnly = readings.firstOrNull { (p, _) -> p.series == null && p.number != null }
            chosen = when {
                seriesOnly != null && numberOnly != null -> {
                    val p = Parts(seriesOnly.first.series, numberOnly.first.number)
                    Found(p, joined(p), Quality.JOINED_FROM_TWO_PLACES, "${seriesOnly.second} ${numberOnly.second}")
                }
                numberOnly != null && !requiresSeries ->
                    Found(numberOnly.first, joined(numberOnly.first), Quality.NUMBER_ONLY, numberOnly.second)
                else -> null
            }
        }
        return chosen
    }

    companion object {
        private const val CONF_WHOLE = 0.78
        private const val CONF_JOINED = 0.7
        private const val CONF_NUMBER_ONLY = 0.62

        private const val CONNECTOR = "(?:(?:NR|NO|NUMARUL|NUMAR|NUMBER)\\s*\\.?\\s*:?\\s*)"
        private val notAPartWord: String
            get() = "(?!(?:${CaptureCatalog.builtIn.partWords.joinToString("|")})(?![A-Z0-9]))"
        private val separator: String
            get() = "(?:\\s*[,;]?\\s*$CONNECTOR|\\s*[,;]\\s*|\\s+|(?<=[A-Z])(?=\\d))"

        val policy: CompositeValue get() = CaptureCatalog.builtIn.compositeShape("policy")
        val identityCard: CompositeValue get() = CaptureCatalog.builtIn.compositeShape("identityCard")
        val invoice: CompositeValue get() = CaptureCatalog.builtIn.compositeShape("invoice")
        val contract: CompositeValue get() = CaptureCatalog.builtIn.compositeShape("contract")
        val vehicleCard: CompositeValue get() = CaptureCatalog.builtIn.compositeShape("vehicleCard")

        fun byKey(key: String): CompositeValue? = when (key) {
            CaptureFieldKeys.POLICY_NUMBER -> policy
            CaptureFieldKeys.INVOICE_NUMBER -> invoice
            CaptureFieldKeys.CONTRACT_NUMBER -> contract
            CaptureFieldKeys.CIV_NUMBER -> vehicleCard
            else -> null
        }

        fun shape(ofKey: String, kind: CaptureDocumentKind?): CompositeValue? {
            val fromKey = byKey(ofKey)
            val fromTemplate = if (fromKey == null && kind != null) {
                CaptureCatalog.builtIn.identityTemplates
                    .filter { it.kind == kind }
                    .flatMap { it.fields }
                    .firstOrNull { it.key == ofKey && it.format is IdentityFormat.Composite }
                    ?.let { CaptureCatalog.builtIn.compositeShape((it.format as IdentityFormat.Composite).shapeName) }
            } else {
                null
            }
            return fromKey ?: fromTemplate
        }

        fun prepared(text: String): String =
            RomanianText.fold(text).uppercase().replace(UnicodePattern.regex("\\s*/\\s*"), "/")

        fun reconcile(fields: List<CaptureField>, kind: CaptureDocumentKind): List<CaptureField> {
            val normalized = fields.map { field ->
                val text = field.value.text ?: return@map field
                val fieldShape = shape(field.key, kind) ?: return@map field
                val norm = fieldShape.normalized(text)
                if (norm == text) field else field.copy(value = CaptureValue.Text(norm))
            }.toMutableList()
            val own = kind.profile.numberKey
            if (own == null || own == CaptureFieldKeys.DOCUMENT_NUMBER) return normalized
            val strayIdx = normalized.indexOfFirst { it.key == CaptureFieldKeys.DOCUMENT_NUMBER }
            if (strayIdx < 0) return normalized
            val stray = normalized.removeAt(strayIdx)
            val strayText = stray.value.text ?: return normalized
            val ownShape = shape(own, kind)
            val existingIdx = normalized.indexOfFirst { it.key == own }
            if (existingIdx >= 0) {
                val existing = normalized[existingIdx]
                val text = existing.value.text ?: return normalized
                val agreed = ownShape?.agreement(text, strayText) ?: return normalized
                val bestTier = if (existing.tier.rank < stray.tier.rank) existing.tier else stray.tier
                normalized[existingIdx] = CaptureField(
                    key = own,
                    value = CaptureValue.Text(agreed),
                    confidence = minOf(existing.confidence, stray.confidence),
                    sourceText = existing.sourceText ?: stray.sourceText,
                    tier = bestTier,
                )
            } else {
                val value = ownShape?.normalized(strayText) ?: strayText
                normalized.add(stray.copy(key = own, value = CaptureValue.Text(value)))
            }
            return normalized
        }
    }
}
