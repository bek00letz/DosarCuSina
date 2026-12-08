package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.text.TextPattern
import java.math.BigDecimal

/**
 * Reads contract terms, consumption point codes, and service kind, mirroring iOS `ContractReader`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object ContractReader {
    const val ADDRESS_MAX_LENGTH = 160
    val plausibleMonths: IntRange = 1..120
    const val POD_SHAPE = "^RO[A-Z0-9]{10,25}$"
    const val POD_ALONE = "(?<![A-Z0-9])(RO\\d{3}[A-Z0-9]{8,20})(?![A-Z0-9])"
    const val CLC_SHAPE = "^(?=[A-Z0-9]*\\d)[A-Z0-9]{6,20}$"
    const val CLC_ALONE = "(?<![A-Z0-9])(DEG\\d{6,16})(?![A-Z0-9])"

    fun contractFields(text: CaptureText, window: DateWindow): List<CaptureField> {
        val fields = identifierFields(text).toMutableList()
        val layout = LabelledLayout.ofWords(text, CaptureCatalog.builtIn.contractLabels)

        layout.day(CaptureFieldKeys.START_DATE, window)?.let { (day, src) ->
            fields.add(field(CaptureFieldKeys.START_DATE, CaptureValue.Day(day), 0.7, src))
        }
        val periods = layout.allFound(CaptureFieldKeys.MINIMUM_MONTHS)
        val period = periods.firstOrNull { months(it.folded) != null } ?: periods.firstOrNull()
        if (period != null) {
            months(period.folded)?.let { m ->
                fields.add(
                    field(CaptureFieldKeys.MINIMUM_MONTHS, CaptureValue.NumberValue(BigDecimal(m)), 0.7, period.source),
                )
            }
            val dates = RomanianFieldExtractor.dates(period.folded, period.label.line, window)
            if (dates.size >= 2 && dates[0].day < dates[1].day) {
                fields.add(
                    field(CaptureFieldKeys.START_DATE, CaptureValue.Day(dates[0].day), 0.65, period.source),
                )
                fields.add(
                    field(CaptureFieldKeys.MINIMUM_PERIOD_END, CaptureValue.Day(dates[1].day), 0.7, period.source),
                )
            } else if (dates.isNotEmpty() && CaptureText.containsWord("pana", period.folded)) {
                fields.add(
                    field(
                        CaptureFieldKeys.MINIMUM_PERIOD_END,
                        CaptureValue.Day(dates.first().day),
                        0.65,
                        period.source,
                    ),
                )
            }
        }
        layout.day(CaptureFieldKeys.MINIMUM_PERIOD_END, window)?.let { (day, src) ->
            fields.add(field(CaptureFieldKeys.MINIMUM_PERIOD_END, CaptureValue.Day(day), 0.75, src))
        }
        monthlyPrice(text, layout)?.let { fields.add(it) }
        return fields
    }

    fun monthlyPrice(text: CaptureText, layout: LabelledLayout<String>): CaptureField? =
        layout.allFound(CaptureFieldKeys.MONTHLY_PRICE).firstNotNullOfOrNull { found ->
            val line = text.folded[found.label.line]
            if (line.contains("%")) return@firstNotNullOfOrNull null
            val onLine = RomanianFieldExtractor.amounts(line).filter { it.amount > BigDecimal.ZERO && it.hasCurrency }
            val amount = onLine.firstOrNull()
                ?: RomanianFieldExtractor.amounts(found.folded).firstOrNull { it.amount > BigDecimal.ZERO }
                ?: return@firstNotNullOfOrNull null
            val curr = RomanianFieldExtractor.currency(if (onLine.isEmpty()) found.folded else line)
                ?: RomanianFieldExtractor.dominantCurrency(text)
            field(
                CaptureFieldKeys.MONTHLY_PRICE,
                CaptureValue.MoneyValue(com.ar.dosarcusina.core.values.Money(amount.amount, curr)),
                0.65,
                found.source,
            )
        }

    fun identifierFields(text: CaptureText): List<CaptureField> {
        val fields = mutableListOf<CaptureField>()
        val layout = LabelledLayout.ofWords(text, CaptureCatalog.builtIn.contractLabels)
        layout.composite(CompositeValue.contract, CaptureFieldKeys.CONTRACT_NUMBER)?.let { found ->
            val conf = if (found.quality == CompositeValue.Quality.CONFLICTING) found.quality.confidence else 0.7
            fields.add(field(CaptureFieldKeys.CONTRACT_NUMBER, CaptureValue.Text(found.value), conf, found.source))
        }
        layout.found(CaptureFieldKeys.CLIENT_CODE)?.let { f ->
            code(f.value)?.let { fields.add(field(CaptureFieldKeys.CLIENT_CODE, CaptureValue.Text(it), 0.7, f.source)) }
        }
        layout.found(CaptureFieldKeys.ACCOUNT)?.let { f ->
            code(f.value)?.let { fields.add(field(CaptureFieldKeys.ACCOUNT, CaptureValue.Text(it), 0.7, f.source)) }
        }
        addConsumptionCodes(text, layout, fields)
        layout.found(CaptureFieldKeys.PHONE_NUMBER)?.let { f ->
            RomanianFieldExtractor.phones(f.folded).firstOrNull(::isMobileNumber)?.let { phone ->
                fields.add(field(CaptureFieldKeys.PHONE_NUMBER, CaptureValue.Text(displayPhone(phone)), 0.75, f.source))
            }
        }
        val identifiers = fields.mapTo(mutableSetOf()) { it.key }
        serviceKind(text, identifiers)?.let { service ->
            fields.add(field(CaptureFieldKeys.SERVICE_KIND, CaptureValue.Text(service), 0.7, null))
        }
        ContractSupplyReader.supplyAddress(text)?.let { fields.add(it) }
        ContractSupplyReader.directDebit(text)?.let { fields.add(it) }
        return fields
    }

    private fun addConsumptionCodes(
        text: CaptureText,
        layout: LabelledLayout<String>,
        fields: MutableList<CaptureField>,
    ) {
        var place = layout.found(CaptureFieldKeys.PLACE_CODE)?.let { f ->
            code(f.value)?.let { it to f.source }
        }
        val clc = consumptionPoint(CaptureFieldKeys.CLC_CODE, CLC_SHAPE, CLC_ALONE, text, layout)
        var pod = consumptionPoint(CaptureFieldKeys.POD_CODE, POD_SHAPE, POD_ALONE, text, layout)
        if (pod != null && pod.first == clc?.first) pod = null
        if (place != null && (place.first == pod?.first || place.first == clc?.first)) place = null
        pod?.let { fields.add(field(CaptureFieldKeys.POD_CODE, CaptureValue.Text(it.first), 0.75, it.second)) }
        clc?.let { fields.add(field(CaptureFieldKeys.CLC_CODE, CaptureValue.Text(it.first), 0.75, it.second)) }
        place?.let { fields.add(field(CaptureFieldKeys.PLACE_CODE, CaptureValue.Text(it.first), 0.7, it.second)) }
    }

    private fun consumptionPoint(
        key: String,
        shape: String,
        alone: String,
        text: CaptureText,
        layout: LabelledLayout<String>,
    ): Pair<String, String>? {
        val labelled = layout.allFound(key).firstNotNullOfOrNull { found ->
            val value = code(found.value) ?: return@firstNotNullOfOrNull null
            if (TextPattern.first(shape, value, caseInsensitive = false) != null) value to found.source else null
        }
        return labelled ?: text.original.firstNotNullOfOrNull { line ->
            TextPattern.first(alone, line.uppercase(), caseInsensitive = false)?.get(1)?.let { it to line }
        }
    }

    fun code(value: String): String? {
        val candidates = value.uppercase().split(' ', ',', ';', ':').filter { it.isNotEmpty() }
        return candidates.asSequence()
            .map { it.trim('.', '-', '/') }
            .firstOrNull { w ->
                w.length in 3..30 &&
                    w.any { it.isDigit() } &&
                    w.all { it.isLetterOrDigit() || it in "/-." } &&
                    w !in setOf("NR", "NR.")
            }
    }

    fun months(folded: String): Int? {
        val pat = "(?<!\\d)(\\d{1,3})\\s*(?:\\([^)]*\\)\\s*)?(?:de\\s+)?(luni|luna|ani|an)(?![a-z])"
        val m = TextPattern.first(pat, folded) ?: return null
        val n = m[1]?.toIntOrNull() ?: return null
        val unit = m[2] ?: return null
        val total = if (unit.startsWith("an")) n * 12 else n
        return total.takeIf { it in plausibleMonths }
    }

    fun isMobileNumber(digits: String): Boolean {
        val nat = national(digits)
        return nat.startsWith("07") && nat.length == 10
    }

    fun displayPhone(digits: String): String {
        val nat = national(digits)
        return if (nat.length != 10) nat
        else "${nat.substring(0, 4)} ${nat.substring(4, 7)} ${nat.substring(7, 10)}"
    }

    fun national(text: String): String {
        val digits = text.filter { it in '0'..'9' }
        return when {
            digits.startsWith("0040") -> "0${digits.drop(4)}"
            digits.startsWith("40") && digits.length == 11 -> "0${digits.drop(2)}"
            else -> digits
        }
    }

    private const val SERVICE_GAS = "service.gas"
    private const val SERVICE_ELECTRICITY = "service.electricity"
    private const val SERVICE_MOBILE = "service.mobile"

    fun serviceKind(text: CaptureText, identifiers: Set<String>): String? {
        val hasCLC = CaptureFieldKeys.CLC_CODE in identifiers
        val hasPOD = CaptureFieldKeys.POD_CODE in identifiers
        if (hasCLC != hasPOD) return if (hasCLC) SERVICE_GAS else SERVICE_ELECTRICITY
        val haystack = text.joinedFolded
        val scores = CaptureCatalog.builtIn.serviceSignals.map { (service, words) ->
            var score = words.sumOf { (w, weight) -> if (CaptureText.containsWord(w, haystack)) weight else 0 }
            if (service == SERVICE_MOBILE && CaptureFieldKeys.PHONE_NUMBER in identifiers) score += 3
            service to score
        }.filter { it.second >= 2 }.sortedByDescending { it.second }
        val best = scores.firstOrNull() ?: return null
        val second = scores.drop(1).firstOrNull()
        return if (second != null && second.second == best.second) null else best.first
    }

    private fun field(key: String, value: CaptureValue, confidence: Double, source: String?) =
        CaptureField(key, value, confidence, source, CaptureTier.HEURISTIC)
}
