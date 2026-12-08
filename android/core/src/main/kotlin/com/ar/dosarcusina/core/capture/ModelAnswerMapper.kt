package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.subscriptions.PostalAddress
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.text.PaymentCardNetwork
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.DosarLocale
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/**
 * Turns a language model's JSON answer into [CaptureField]s checked by the same rules as phone extractors,
 * mirroring iOS `ModelAnswerMapper`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object ModelAnswerMapper {
    const val CHECKED = 0.95
    const val GROUNDED = 0.8
    const val CANDIDATE = 0.5
    const val PRINTED_IN_TEXT = 0.72
    val warrantyMonths: IntRange = 1..240
    private const val MAX_INTEGER_VALUE = 10_000_000
    private val MAX_METER_INDEX = BigDecimal(100_000_000)

    private enum class Evidence(val confidence: Double) {
        CHECKED(ModelAnswerMapper.CHECKED),
        GROUNDED(ModelAnswerMapper.GROUNDED),
        CANDIDATE(ModelAnswerMapper.CANDIDATE),
    }

    fun kind(fromAnswer: JsonElement): CaptureDocumentKind? {
        val raw = (fromAnswer as? JsonObject)?.get(ModelQuestions.kindName) as? JsonPrimitive ?: return null
        if (!raw.isString) return null
        return CaptureDocumentKind.ofRaw(raw.content)
    }

    fun fields(
        fromAnswer: JsonElement,
        asked: ModelQuestions,
        recognizedText: String,
        today: CalendarDay,
        resolver: CaptureComponentResolving,
    ): List<CaptureField> {
        val root = fromAnswer as? JsonObject ?: return emptyList()
        val kind = kind(root) ?: asked.kind
        val context = Context(
            kind = kind,
            reader = asked.reader,
            compactText = RomanianText.compact(recognizedText),
            printed = CaptureText(recognizedText),
            today = today,
            resolver = resolver,
        )
        addMachineReadableZone(root, asked.fields, context)
        for (field in asked.fields) {
            val key = field.key
            val raw = root[field.name]?.takeUnless { it is JsonNull }
            if (key != null && raw != null) mapField(field, key, raw, context)
        }
        addHolderNameIfMissing(context)
        return context.fields
    }

    private class Context(
        val kind: CaptureDocumentKind,
        val reader: ModelQuestions.Reader,
        val compactText: String,
        val printed: CaptureText,
        val today: CalendarDay,
        val resolver: CaptureComponentResolving,
        val fields: MutableList<CaptureField> = mutableListOf(),
    ) {
        fun add(
            key: String,
            value: CaptureValue,
            evidence: Evidence,
            inText: Boolean,
            source: String? = null,
        ) {
            if (fields.any { it.key == key }) return
            val confidence = when (reader) {
                ModelQuestions.Reader.PAGE -> evidence.confidence
                ModelQuestions.Reader.TEXT -> {
                    if (!inText) return
                    PRINTED_IN_TEXT
                }
            }
            fields.add(CaptureField(key, value, confidence, source, reader.tier))
        }

        fun isPrinted(value: String, key: String? = null): Boolean {
            val whole = RomanianText.compact(value)
            if (whole.isEmpty()) return false
            if (compactText.contains(whole)) return true
            val shape = key?.let { CompositeValue.shape(it, kind) } ?: return false
            val parts = shape.parts(value) ?: return false
            val pieces = listOfNotNull(parts.series, parts.number).map(RomanianText::compact)
            return pieces.size == 2 && pieces.all { compactText.contains(it) }
        }

        fun printedEvidence(value: String, key: String? = null): Evidence =
            if (isPrinted(value, key)) Evidence.GROUNDED else Evidence.CANDIDATE
    }

    private fun addMachineReadableZone(root: JsonObject, askedFields: List<ModelField>, ctx: Context) {
        val zone = askedFields.firstOrNull { it.format == ModelFieldFormat.MACHINE_READABLE_ZONE } ?: return
        val lines = (root[zone.name] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.takeIf { it.isNotEmpty() } ?: return
        val mrz = MRZParser.parse(lines.joinToString("\n"), ctx.today.noon(DosarCalendar.zone())) ?: return
        if (!mrz.allChecksValid) return
        for (field in CaptureAnalyzer.machineReadableFields(mrz)) {
            ctx.add(field.key, field.value, Evidence.CHECKED, inText = true, CaptureField.MACHINE_READABLE_SOURCE)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun mapField(field: ModelField, key: String, raw: JsonElement, ctx: Context) {
        when (field.format) {
            ModelFieldFormat.MACHINE_READABLE_ZONE -> Unit
            ModelFieldFormat.DATE -> mapDate(key, raw, ctx)
            ModelFieldFormat.PERSONAL_NUMBER -> mapPersonalNumber(key, raw, ctx)
            ModelFieldFormat.VIN -> mapVin(key, raw, ctx)
            ModelFieldFormat.SEX -> mapSex(key, raw, ctx)
            ModelFieldFormat.NAME -> mapName(key, raw, ctx)
            ModelFieldFormat.CATEGORIES -> mapCategories(key, raw, ctx)
            ModelFieldFormat.MONEY -> mapMoney(key, raw, ctx)
            ModelFieldFormat.INTEGER -> mapInteger(key, raw, ctx)
            ModelFieldFormat.METER_INDEX -> mapMeterIndex(key, raw, ctx)
            ModelFieldFormat.LINE_ITEMS -> mapLineItems(key, raw, ctx)
            ModelFieldFormat.METER_READING -> mapMeterReading(key, raw, ctx)
            ModelFieldFormat.SERVICE_KIND -> mapServiceKind(key, raw, ctx)
            ModelFieldFormat.COVERAGE -> mapCoverage(key, raw, ctx)
            ModelFieldFormat.CARD_NETWORK -> mapCardNetwork(key, raw, ctx)
            ModelFieldFormat.CARD_LAST_FOUR -> mapCardLastFour(key, raw, ctx)
            ModelFieldFormat.TEXT,
            ModelFieldFormat.DOCUMENT_NUMBER,
            ModelFieldFormat.COUNTRY,
            ModelFieldFormat.PLATE,
            ModelFieldFormat.PHONE,
            -> mapGenericText(field, key, raw, ctx)
        }
    }

    private fun mapDate(key: String, raw: JsonElement, ctx: Context) {
        val text = raw.stringValue() ?: return
        val day = isoDay(text) ?: return
        val window = CaptureConsistency.window(key, ctx.kind, ctx.today)
        val inText = RomanianFieldExtractor.allDates(ctx.printed, window).any { it.day == day }
        val hasWindow = CaptureConsistency.rules(ctx.kind).any { it is ConsistencyRule.Within && it.field == key }
        val inWindow = hasWindow && CaptureConsistency.isPlausible(day, key, ctx.kind, ctx.today)
        ctx.add(key, CaptureValue.Day(day), if (inText || inWindow) Evidence.GROUNDED else Evidence.CANDIDATE, inText)
    }

    private fun mapPersonalNumber(key: String, raw: JsonElement, ctx: Context) {
        val digits = raw.stringValue()?.filter { it.isDigit() } ?: return
        if (digits.length != 13) return
        val evidence = if (RomanianFieldExtractor.isValidCNP(digits)) Evidence.CHECKED else Evidence.CANDIDATE
        ctx.add(key, CaptureValue.Text(digits), evidence, ctx.isPrinted(digits))
    }

    private fun mapVin(key: String, raw: JsonElement, ctx: Context) {
        val vin = raw.stringValue()?.let(RomanianText::compact) ?: return
        if (vin.length != 17) return
        val evidence = if (RomanianFieldExtractor.vinChecksumValid(vin)) Evidence.CHECKED else ctx.printedEvidence(vin)
        ctx.add(key, CaptureValue.Text(vin), evidence, ctx.isPrinted(vin))
    }

    private fun mapSex(key: String, raw: JsonElement, ctx: Context) {
        val letter = raw.stringValue()?.uppercase()?.firstOrNull { it == 'M' || it == 'F' } ?: return
        ctx.add(key, CaptureValue.Text(letter.toString()), Evidence.GROUNDED, inText = true)
    }

    private fun mapName(key: String, raw: JsonElement, ctx: Context) {
        val text = raw.stringValue() ?: return
        val name = RomanianFieldExtractor.personName(text.uppercase(DosarLocale.locale)) ?: return
        ctx.add(key, CaptureValue.Text(name), ctx.printedEvidence(name), ctx.isPrinted(name))
    }

    private fun mapCategories(key: String, raw: JsonElement, ctx: Context) {
        val text = raw.stringValue() ?: return
        val parsed = IdentityDocumentReader.parse(text, IdentityFormat.Categories) ?: return
        ctx.add(key, parsed.value, ctx.printedEvidence(text), ctx.isPrinted(text))
    }

    private fun mapMoney(key: String, raw: JsonElement, ctx: Context) {
        val obj = raw as? JsonObject ?: return
        val reading = ModelQuestions.number(obj["amount"], NumberKind.MONEY) ?: return
        if (reading.value <= BigDecimal.ZERO) return
        val currency = normalizedCurrency(obj["currency"]?.stringValue())
        val amounts = ctx.printed.folded
            .flatMap { RomanianFieldExtractor.amounts(it) }
            .mapTo(mutableSetOf()) { it.amount }
        val inText = amounts.any { it.compareTo(reading.value) == 0 }
        val evidence = if (inText && !reading.needsCheck) Evidence.GROUNDED else Evidence.CANDIDATE
        ctx.add(key, CaptureValue.MoneyValue(Money(reading.value, currency)), evidence, inText)
    }

    private fun mapInteger(key: String, raw: JsonElement, ctx: Context) {
        val kind = if (key == CaptureFieldKeys.ODOMETER) NumberKind.KILOMETRES else NumberKind.COUNT
        val value = ModelQuestions.wholeNumber(raw, kind) ?: return
        if (value !in 0 until MAX_INTEGER_VALUE) return
        if (key == CaptureFieldKeys.MINIMUM_MONTHS && value !in ContractReader.plausibleMonths) return
        if (key == CaptureFieldKeys.WARRANTY_MONTHS && value !in warrantyMonths) return
        val typed = if (key == CaptureFieldKeys.ODOMETER) {
            CaptureValue.Metric(BigDecimal(value), MeasurementUnit.KILOMETRES)
        } else {
            CaptureValue.NumberValue(BigDecimal(value))
        }
        val inText = ctx.compactText.contains(value.toString())
        ctx.add(key, typed, if (inText) Evidence.GROUNDED else Evidence.CANDIDATE, inText)
    }

    private fun mapMeterIndex(key: String, raw: JsonElement, ctx: Context) {
        val reading = ModelQuestions.number(raw, NumberKind.METER_INDEX) ?: return
        if (reading.value < BigDecimal.ZERO || reading.value >= MAX_METER_INDEX) return
        val digits = raw.stringValue() ?: reading.value.toPlainString()
        val evidence = if (reading.needsCheck) Evidence.CANDIDATE else ctx.printedEvidence(digits)
        ctx.add(key, CaptureValue.NumberValue(reading.value), evidence, ctx.isPrinted(digits))
    }

    private fun mapLineItems(key: String, raw: JsonElement, ctx: Context) {
        val currency = normalizedCurrency(null)
        val items = (raw as? JsonArray)?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val description = obj["description"]?.stringValue()
                ?.let { TextRules.trimming(it, TextRules::isWhitespace) }
                ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val money = ModelQuestions.number(obj["amount"], NumberKind.MONEY)?.let { Money(it.value, currency) }
            CaptureLineItem(
                description = description,
                amount = money,
                componentKey = ctx.resolver.componentKey(description),
            )
        } ?: emptyList()
        val kept = if (ctx.reader == ModelQuestions.Reader.TEXT) {
            items.filter { ctx.isPrinted(it.description) }
        } else {
            items
        }
        if (kept.isEmpty()) return
        val allPrinted = kept.all { ctx.isPrinted(it.description) }
        val ev = if (allPrinted) Evidence.GROUNDED else Evidence.CANDIDATE
        ctx.add(key, CaptureValue.LineItems(kept), ev, allPrinted)
    }

    private fun mapMeterReading(key: String, raw: JsonElement, ctx: Context) {
        val basis = ReadingBasis.stored(raw.stringValue()) ?: return
        val cues = CaptureDocumentKind.UTILITY_INVOICE.profile.meterReadingCues
        val said = cues?.let { MeterReadingCues.mentions(it, basis, ctx.printed) } ?: false
        ctx.add(key, CaptureValue.Text(basis.raw), if (said) Evidence.GROUNDED else Evidence.CANDIDATE, said)
    }

    private fun mapServiceKind(key: String, raw: JsonElement, ctx: Context) {
        val service = raw.stringValue()?.let { ServiceKind.service(it)?.key } ?: return
        ctx.add(key, CaptureValue.Text(service), Evidence.GROUNDED, inText = true)
    }

    private fun mapCoverage(key: String, raw: JsonElement, ctx: Context) {
        val cover = InsuranceCover.key(raw.stringValue()) ?: return
        if (cover !in InsuranceCover.all) return
        ctx.add(key, CaptureValue.Text(cover), Evidence.GROUNDED, inText = true)
    }

    private fun mapCardNetwork(key: String, raw: JsonElement, ctx: Context) {
        val value = raw.stringValue()?.let(RomanianText::fold) ?: return
        val network = PaymentCardNetwork.all.firstOrNull {
            RomanianText.fold(it) == value || RomanianText.fold(it.substringAfter('.')) == value
        } ?: return
        ctx.add(key, CaptureValue.Text(network), Evidence.GROUNDED, inText = true)
    }

    private fun mapCardLastFour(key: String, raw: JsonElement, ctx: Context) {
        val lastFour = raw.stringValue()?.let { PaymentCardNumbers.lastFourOf(it) } ?: return
        ctx.add(key, CaptureValue.Text(lastFour), ctx.printedEvidence(lastFour), ctx.isPrinted(lastFour))
    }

    private fun mapGenericText(field: ModelField, key: String, raw: JsonElement, ctx: Context) {
        val rawStr = raw.stringValue()?.let { TextRules.trimming(it, TextRules::isWhitespaceOrNewline) } ?: return
        if (rawStr.isEmpty() || rawStr.lowercase() == "null") return
        val upper = field.format == ModelFieldFormat.DOCUMENT_NUMBER || field.format == ModelFieldFormat.PLATE
        var value = if (upper) rawStr.uppercase() else rawStr
        val valid = when (key) {
            CaptureFieldKeys.PHONE_NUMBER -> {
                if (ContractReader.isMobileNumber(value)) {
                    value = ContractReader.displayPhone(value)
                    true
                } else {
                    false
                }
            }
            CaptureFieldKeys.SUPPLY_ADDRESS ->
                PostalAddress.read(value) != null && value.length <= ContractReader.ADDRESS_MAX_LENGTH
            CaptureFieldKeys.DIRECT_DEBIT -> ContractSupplyReader.statesDirectDebit(value)
            else -> true
        }
        if (valid) ctx.add(key, CaptureValue.Text(value), ctx.printedEvidence(value, key), ctx.isPrinted(value, key))
    }

    private fun addHolderNameIfMissing(ctx: Context) {
        if (!ctx.kind.isPersonalDocument || ctx.fields.any { it.key == CaptureFieldKeys.HOLDER_NAME }) return
        val surname = ctx.fields.firstOrNull { it.key == CaptureFieldKeys.SURNAME } ?: return
        val given = ctx.fields.firstOrNull { it.key == CaptureFieldKeys.GIVEN_NAMES }
        val full = listOfNotNull(given?.value?.text, surname.value.text).joinToString(" ")
        val conf = minOf(surname.confidence, given?.confidence ?: surname.confidence)
        ctx.fields.add(CaptureField(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text(full), conf, null, ctx.reader.tier))
    }

    fun isoDay(value: String): CalendarDay? {
        val parts = value.take(10).split('-').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        return printedCalendarDay(parts[0], parts[1], parts[2])
    }

    fun normalizedCurrency(value: String?): String = when (RomanianText.fold(value.orEmpty())) {
        "eur", "euro", "€" -> "EUR"
        "usd", "$" -> "USD"
        else -> "RON"
    }

    private fun JsonElement.stringValue(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content
}
