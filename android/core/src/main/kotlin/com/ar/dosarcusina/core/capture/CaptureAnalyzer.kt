package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.TextRules
import java.math.BigDecimal
import java.time.Instant
import kotlin.math.min

/**
 * Specialized document family parser that can claim a document with deterministic fields.
 */
fun interface CaptureSpecializedParser {
    fun parse(text: CaptureText): CaptureAnalyzer.SpecializedParse?
}

/**
 * Claims utility bills from providers the phone knows by name ([UtilityProviders]),
 * matching iOS `UtilityInvoiceParser`.
 */
class UtilityInvoiceParser : CaptureSpecializedParser {
    override fun parse(text: CaptureText): CaptureAnalyzer.SpecializedParse? {
        val provider = UtilityProviders.named(text) ?: return null
        return CaptureAnalyzer.SpecializedParse(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            fields = listOf(
                CaptureField(
                    key = CaptureFieldKeys.PROVIDER,
                    value = CaptureValue.Text(provider.name),
                    confidence = PROVIDER_CONFIDENCE,
                    sourceText = null,
                    tier = CaptureTier.DETERMINISTIC,
                ),
            ),
        )
    }

    private companion object {
        const val PROVIDER_CONFIDENCE = 0.95
    }
}

/**
 * Combines fields from several readers into one best answer per key, backed by [ReadingArbiter].
 */
object FieldMerger {
    fun prefers(candidate: CaptureField, over: CaptureField): Boolean =
        ReadingArbiter.prefers(candidate, over)

    fun merge(base: List<CaptureField>, incoming: List<CaptureField>): List<CaptureField> {
        val result = base.toMutableList()
        for (candidate in incoming) {
            val index = result.indexOfFirst { it.key == candidate.key }
            if (index < 0) {
                result.add(candidate)
                continue
            }
            val existing = result[index]
            val agreed = ReadingArbiter.agreedValue(existing, candidate)
            if (agreed != null) {
                result[index] = ReadingArbiter.agreeing(existing, candidate, agreed)
            } else if (prefers(candidate, existing)) {
                result[index] = candidate
            }
        }
        return result
    }
}

/**
 * Deterministic and heuristic extraction tiers running locally before optional model assistance,
 * mirroring iOS `CaptureAnalyzer`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
class CaptureAnalyzer(
    private val specializedParsers: List<CaptureSpecializedParser> = emptyList(),
    private val componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    private val insurers: List<InsurerSpec> = catalogInsurers,
    private val profiles: List<CaptureKindProfile> = CaptureCatalog.builtIn.profiles,
    private val lessons: LessonBook = LessonBook.EMPTY,
) {
    data class SpecializedParse(val kind: CaptureDocumentKind, val fields: List<CaptureField>)

    data class Analysis(
        val text: CaptureText,
        val kind: CaptureDocumentKind,
        val kindConfidence: Double,
        val kindEvidence: CaptureKindEvidence,
        val fields: List<CaptureField>,
        val notices: List<CaptureNotice>,
        val hasMachineReadableZone: Boolean,
        val readableText: String,
        val issuer: IssuerKey?,
        /**
         * What was read at the labels learned of the issuer, kept or not ([ReadingArbiter.admitsLearned]): what the
         * lessons themselves say, apart from what the page's reading settled on.
         */
        val learnedValues: Map<String, CaptureValue> = emptyMap(),
    )

    private sealed interface TaughtLabel {
        data class Learned(val key: String, val own: Boolean) : TaughtLabel
        data class Known(val key: String) : TaughtLabel
    }

    private class FieldSet {
        private val mutable = mutableListOf<CaptureField>()
        val fields: List<CaptureField> get() = mutable

        fun add(newFields: List<CaptureField>) {
            for (field in newFields) add(field)
        }

        fun add(field: CaptureField) {
            val merged = FieldMerger.merge(mutable, listOf(field))
            mutable.clear()
            mutable.addAll(merged)
        }

        fun add(
            key: String,
            value: CaptureValue,
            confidence: Double,
            source: String?,
            tier: CaptureTier = CaptureTier.HEURISTIC,
        ) = add(CaptureField(key, value, confidence, source, tier))

        fun field(key: String): CaptureField? = mutable.firstOrNull { it.key == key }
        fun day(key: String): CalendarDay? = field(key)?.value?.day
    }

    fun readingLabelsOf(profiles: List<CaptureKindProfile>): CaptureAnalyzer =
        CaptureAnalyzer(specializedParsers, componentResolver, insurers, profiles, lessons)

    fun learning(book: LessonBook): CaptureAnalyzer =
        CaptureAnalyzer(specializedParsers, componentResolver, insurers, profiles, book)

    fun profileOf(kind: CaptureDocumentKind): CaptureKindProfile =
        profiles.firstOrNull { it.kind == kind } ?: kind.profile

    fun analyze(
        text: String,
        barcodes: List<CaptureBarcode> = emptyList(),
        referenceAt: Instant = Instant.now(),
        asKind: CaptureDocumentKind? = null,
    ): Analysis = analyze(CaptureText(text), text, barcodes, referenceAt, asKind)

    fun analyze(
        pages: List<List<RecognizedLine>>,
        barcodes: List<CaptureBarcode> = emptyList(),
        referenceAt: Instant = Instant.now(),
        asKind: CaptureDocumentKind? = null,
    ): Analysis {
        val captureText = CaptureText(pages)
        return analyze(captureText, captureText.joinedOriginal, barcodes, referenceAt, asKind)
    }

    internal fun analyze(
        lines: CaptureText,
        rawText: String,
        barcodes: List<CaptureBarcode>,
        referenceAt: Instant,
        knownKind: CaptureDocumentKind? = null,
    ): Analysis {
        val notices = mutableListOf<CaptureNotice>()
        val fields = FieldSet()
        var text = lines.joiningRows()
        val today = DosarCalendar.day(referenceAt)
        val years = DateWindow.around(today)
        val mrz = MRZParser.parse(rawText, referenceAt)

        val (kind, kindConfidence, initialEvidence) = resolveKind(text, mrz, knownKind, fields)
        val kindEvidence = refineEvidence(initialEvidence, kind, mrz, barcodes)

        if (mrz != null) {
            fields.add(machineReadableFields(mrz))
            if (!mrz.allChecksValid) notices.add(CaptureNotice.MachineReadableZoneUnverified)
        }

        val template = IdentityTemplates.template(kind, text, mrz?.format)
        if (template != null) text = lines

        val issuer = IssuerKey.read(text, kind)
        val profile = lessons.teaching(profileOf(kind), issuer)
        val learnedValues = linkedMapOf<String, CaptureValue>()
        addLearned(lines, profile, years, underOwnLabels = true, fields, learnedValues)
        extractKindFields(kind, text, profile, template, today, years, fields)
        addLearned(lines, profile, years, underOwnLabels = false, fields, learnedValues)

        if (profile.readsPaymentCode) {
            barcodes.firstOrNull { it.payload.isNotEmpty() }?.let { barcode ->
                fields.add(
                    CaptureFieldKeys.PAYMENT_CODE,
                    CaptureValue.Text(barcode.payload),
                    0.95,
                    null,
                    CaptureTier.DETERMINISTIC,
                )
            }
        }
        if (mrz == null && text.joinedOriginal.count { it.isLetter() } < LITTLE_TEXT_LETTERS) {
            notices.add(CaptureNotice.LittleTextRecognized)
        }
        val readable = if (template != null) {
            LabelledLayout(text, template.labelTable).readableLines()
        } else {
            text.original
        }
        return Analysis(
            text = text,
            kind = kind,
            kindConfidence = kindConfidence,
            kindEvidence = kindEvidence,
            fields = fields.fields,
            notices = notices,
            hasMachineReadableZone = mrz != null,
            readableText = readable.joinToString("\n"),
            issuer = issuer,
            learnedValues = learnedValues,
        )
    }

    private fun resolveKind(
        text: CaptureText,
        mrz: MRZParser.Result?,
        knownKind: CaptureDocumentKind?,
        fields: FieldSet,
    ): Triple<CaptureDocumentKind, Double, CaptureKindEvidence> {
        val classification = knownKind?.let { DocumentClassifier.Classification(it, 1.0) }
            ?: DocumentClassifier.classify(text, mrz)
        val specialized = specializedParsers.asSequence()
            .mapNotNull { it.parse(text) }
            .firstOrNull { parse ->
                parse.kind == classification.kind ||
                    (knownKind == null &&
                        classification.confidence < SPECIALIZED_CLAIM_BELOW &&
                        classification.kind != CaptureDocumentKind.CONTRACT)
            }
        return if (specialized != null) {
            fields.add(specialized.fields)
            val ev = if (specialized.kind == classification.kind) {
                CaptureKindEvidence.PROVIDER_FORMAT
            } else {
                CaptureKindEvidence.PROVIDER_FORMAT_ALONE
            }
            Triple(specialized.kind, 0.95, ev)
        } else {
            Triple(classification.kind, classification.confidence, CaptureKindEvidence.CLASSIFIER)
        }
    }

    private fun refineEvidence(
        initial: CaptureKindEvidence,
        kind: CaptureDocumentKind,
        mrz: MRZParser.Result?,
        barcodes: List<CaptureBarcode>,
    ): CaptureKindEvidence {
        if (mrz != null && mrz.allChecksValid && kind.isIdentityDocument) {
            return CaptureKindEvidence.MACHINE_READABLE_ZONE
        }
        if (kind.profile.isBill && !initial.isDeterministic && barcodes.any { it.isPaymentCode }) {
            return CaptureKindEvidence.PAYMENT_BARCODE
        }
        return initial
    }

    private fun extractKindFields(
        kind: CaptureDocumentKind,
        text: CaptureText,
        profile: CaptureKindProfile,
        template: IdentityTemplate?,
        today: CalendarDay,
        years: DateWindow,
        fields: FieldSet,
    ) {
        when {
            kind.isIdentityDocument || kind.isPersonalDocument -> extractIdentityFields(template, text, today, fields)
            kind == CaptureDocumentKind.VEHICLE_REGISTRATION -> extractRegistrationFields(text, profile, fields)
            kind == CaptureDocumentKind.RCA_POLICY || kind == CaptureDocumentKind.INSURANCE_POLICY ->
                addInsurance(text, profile, years, fields)
            kind == CaptureDocumentKind.UTILITY_INVOICE -> extractUtilityInvoiceFields(text, profile, years, fields)
            kind == CaptureDocumentKind.CONTRACT -> {
                addContractProvider(text, profile, fields)
                fields.add(ContractReader.contractFields(text, years))
            }
            kind == CaptureDocumentKind.SERVICE_INVOICE -> {
                addInvoiceBasics(text, profile, years, fields)
                addVehicleIdentity(text, profile, fields)
                addLineItems(text, fields)
                addOdometer(text, profile, fields)
            }
            kind == CaptureDocumentKind.FISCAL_RECEIPT || kind == CaptureDocumentKind.WARRANTY_CERTIFICATE ->
                addPurchase(text, profile, years, fields)
            kind == CaptureDocumentKind.ITP_REPORT -> {
                addVehicleIdentity(text, profile, fields)
                RomanianFieldExtractor.labelledDate(profile.labelsFor(CaptureFieldKeys.EXPIRY_DATE), text, years)
                    ?.let { fields.add(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(it.first), 0.8, it.second) }
                addOdometer(text, profile, fields)
                addIssuer(text, profile, fields)
                addIssueDate(text, profile.labelsFor(CaptureFieldKeys.ISSUE_DATE), years, fields)
            }
            kind == CaptureDocumentKind.VETERINARY_RECORD -> extractVetFields(text, profile, years, fields)
            kind == CaptureDocumentKind.MEDICAL_RESULT -> {
                addIssuer(text, profile, fields)
                addIssueDate(text, profile.labelsFor(CaptureFieldKeys.ISSUE_DATE), years, fields)
            }
            else -> addInvoiceBasics(text, profile, years, fields)
        }
    }

    private fun extractIdentityFields(
        template: IdentityTemplate?,
        text: CaptureText,
        today: CalendarDay,
        fields: FieldSet,
    ) {
        if (template == null) return
        fields.add(IdentityDocumentReader.read(text, template, today))
        template.documentVariant?.let {
            fields.add(
                CaptureFieldKeys.DOCUMENT_VARIANT,
                CaptureValue.Text(it),
                0.9,
                null,
                CaptureTier.DETERMINISTIC,
            )
        }
    }

    private fun extractRegistrationFields(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        addVehicleIdentity(text, profile, fields)
        RomanianFieldExtractor.civNumber(text, profile.labelsFor(CaptureFieldKeys.CIV_NUMBER))?.let { civ ->
            fields.add(
                CaptureFieldKeys.CIV_NUMBER,
                CaptureValue.Text(civ.value),
                civ.quality.confidence,
                civ.source,
            )
        }
        val entries = RomanianFieldExtractor.registrationFields(text, profile.labels).entries.sortedBy { it.key }
        for ((k, entry) in entries) {
            fields.add(k, entry.first, 0.65, entry.second)
        }
    }

    private fun extractUtilityInvoiceFields(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        addIssuer(text, profile, fields)
        addInvoiceNumberAndTotal(text, profile, fields)
        fields.add(BillReader.fields(text, years, profile.labels))
        if (fields.day(CaptureFieldKeys.ISSUE_DATE) == null) {
            addIssueDate(
                text,
                CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.ISSUE_DATE),
                years,
                fields,
            )
        }
        fields.add(ContractReader.identifierFields(text))
    }

    private fun extractVetFields(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        RomanianFieldExtractor.microchip(text, profile.labelsFor(CaptureFieldKeys.MICROCHIP))
            ?.let { fields.add(CaptureFieldKeys.MICROCHIP, CaptureValue.Text(it.first), 0.85, it.second) }
        text.lines(profile.labelsFor(CaptureFieldKeys.VACCINE_NAME)).firstOrNull()?.let { idx ->
            fields.add(
                CaptureFieldKeys.VACCINE_NAME,
                CaptureValue.Text(text.original[idx]),
                0.55,
                text.original[idx],
            )
        }
        RomanianFieldExtractor.labelledDate(profile.labelsFor(CaptureFieldKeys.NEXT_DOSE_DATE), text, years)
            ?.let { fields.add(CaptureFieldKeys.NEXT_DOSE_DATE, CaptureValue.Day(it.first), 0.75, it.second) }
        addIssuer(text, profile, fields)
        addIssueDate(text, profile.labelsFor(CaptureFieldKeys.ISSUE_DATE), years, fields)
    }

    /** Adds what the learned labels read to [fields] where it counts, and to [said] either way. */
    @Suppress("LongParameterList")
    private fun addLearned(
        lines: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        underOwnLabels: Boolean,
        fields: FieldSet,
        said: MutableMap<String, CaptureValue>,
    ) {
        if (profile.learnedLabels.isEmpty()) return
        val learnedWords = profile.learnedLabels.flatMapTo(mutableSetOf()) { it.second }
        val known: List<Pair<TaughtLabel, List<String>>> =
            (profile.labels + CaptureCatalog.builtIn.commonLabels).map { (k, words) ->
                TaughtLabel.Known(k) to words.filter { it !in learnedWords }
            }
        val taught: List<Pair<TaughtLabel, List<String>>> =
            profile.learnedLabels.flatMap { (k, words) ->
                val own = profile.wordingsOf(k)
                listOf(
                    TaughtLabel.Learned(k, own = true) to words.filter { it in own },
                    TaughtLabel.Learned(k, own = false) to words.filter { it !in own },
                )
            }
        val layout = LabelledLayout.ofWords(lines, taught + known, LessonBook.ROW_REACH)
        val currency = RomanianFieldExtractor.dominantCurrency(lines)
        for ((key, _) in profile.learnedLabels) {
            val found = LabelledLayoutFields.field(
                layout = layout,
                key = TaughtLabel.Learned(key, own = underOwnLabels),
                asField = key,
                kind = profile.kind,
                window = years,
                currency = currency,
                confidence = LessonBook.READING_CONFIDENCE,
            ) ?: continue
            said.putIfAbsent(key, found.value)
            if (underOwnLabels ||
                ReadingArbiter.admitsLearned(found, fields.field(key), profile.wordingsOf(key))
            ) {
                fields.add(found)
            }
        }
    }

    private fun addInvoiceBasics(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        addIssuer(text, profile, fields)
        addInvoiceNumberAndTotal(text, profile, fields)
        addIssueDate(text, profile.labelsFor(CaptureFieldKeys.ISSUE_DATE), years, fields)
    }

    private fun addInvoiceNumberAndTotal(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        RomanianFieldExtractor.invoiceNumber(text, profile.labelsFor(CaptureFieldKeys.INVOICE_NUMBER))?.let { inv ->
            fields.add(
                CaptureFieldKeys.INVOICE_NUMBER,
                CaptureValue.Text(inv.value),
                inv.quality.confidence,
                inv.source,
            )
        }
        RomanianFieldExtractor.total(text, profile.labelsFor(CaptureFieldKeys.TOTAL))?.let { total ->
            fields.add(
                CaptureFieldKeys.TOTAL,
                CaptureValue.MoneyValue(total.money),
                confidence(if (total.strong) 0.8 else 0.6, total.ambiguous),
                total.source,
            )
        }
    }

    private fun addIssuer(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        RomanianFieldExtractor.taxID(text, profile.labelsFor(CaptureFieldKeys.PROVIDER_TAX_ID))?.let { taxID ->
            fields.add(
                CaptureFieldKeys.PROVIDER_TAX_ID,
                CaptureValue.Text(taxID.value),
                if (taxID.valid) 0.97 else 0.5,
                text.original[taxID.line],
                if (taxID.valid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC,
            )
        }
        RomanianFieldExtractor.issuerName(text)?.let { (name, line) ->
            fields.add(CaptureFieldKeys.PROVIDER, CaptureValue.Text(name), 0.65, text.original[line])
        }
    }

    private fun addContractProvider(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        UtilityProviders.named(text)?.let { known ->
            fields.add(CaptureFieldKeys.PROVIDER, CaptureValue.Text(known.name), 0.85, null)
        }
        addIssuer(text, profile, fields)
    }

    private fun addIssueDate(
        text: CaptureText,
        labels: List<String>,
        years: DateWindow,
        fields: FieldSet,
    ) {
        val labelled = RomanianFieldExtractor.labelledDate(labels, text, years)
        if (labelled != null) {
            fields.add(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(labelled.first), 0.7, labelled.second)
        } else {
            RomanianFieldExtractor.allDates(text, years).firstOrNull()?.let { first ->
                fields.add(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(first.day), 0.45, text.original[first.line])
            }
        }
    }

    private fun addVehicleIdentity(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        RomanianFieldExtractor.licensePlate(text)?.let { (plate, source) ->
            fields.add(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text(plate), 0.8, source)
        }
        RomanianFieldExtractor.vin(text, profile.labelsFor(CaptureFieldKeys.VIN))?.let { vin ->
            fields.add(
                CaptureFieldKeys.VIN,
                CaptureValue.Text(vin.value),
                if (vin.checksumValid) 0.97 else 0.75,
                vin.source,
                if (vin.checksumValid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC,
            )
        }
    }

    private fun addOdometer(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        RomanianFieldExtractor.odometer(text, profile.labelsFor(CaptureFieldKeys.ODOMETER))?.let { odo ->
            fields.add(
                CaptureFieldKeys.ODOMETER,
                CaptureValue.Metric(odo.km, com.ar.dosarcusina.core.values.MeasurementUnit.KILOMETRES),
                if (odo.labelled) 0.8 else 0.55,
                odo.source,
            )
        }
    }

    private fun addLineItems(text: CaptureText, fields: FieldSet) {
        val currency = RomanianFieldExtractor.dominantCurrency(text)
        val items = RomanianFieldExtractor.lineItems(text, currency, componentResolver)
        if (items.isNotEmpty()) {
            fields.add(CaptureFieldKeys.LINE_ITEMS, CaptureValue.LineItems(items), 0.6, null)
        }
    }

    private fun addInsurance(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        val cover = profile.defaultCover ?: InsuranceCover.read(text.joinedFolded, profile.covers)
        if (cover != null) {
            fields.add(CaptureFieldKeys.COVERAGE_TYPE, CaptureValue.Text(cover), 0.7, null)
        }
        addInsurer(text, cover, profile, fields)
        RomanianFieldExtractor.policyNumber(
            text,
            profile.labelsFor(CaptureFieldKeys.POLICY_NUMBER),
            profile.labelsFor(CaptureFieldKeys.RENEWED_POLICY),
        )?.let { policy ->
            fields.add(
                CaptureFieldKeys.POLICY_NUMBER,
                CaptureValue.Text(policy.value),
                policy.quality.confidence,
                policy.source,
            )
        }
        RomanianFieldExtractor.claimsPhone(text, profile.labelsFor(CaptureFieldKeys.CLAIMS_PHONE))?.let { (p, s) ->
            fields.add(CaptureFieldKeys.CLAIMS_PHONE, CaptureValue.Text(p), 0.75, s)
        }
        val period = RomanianFieldExtractor.validityPeriod(
            text,
            profile.labelsFor(CaptureFieldKeys.VALIDITY_PERIOD),
            years,
        )
        if (period != null) {
            fields.add(CaptureFieldKeys.START_DATE, CaptureValue.Day(period.first), 0.75, period.third)
            fields.add(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(period.second), 0.8, period.third)
        } else {
            RomanianFieldExtractor.labelledDate(profile.labelsFor(CaptureFieldKeys.EXPIRY_DATE), text, years)
                ?.let { fields.add(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(it.first), 0.65, it.second) }
        }
        RomanianFieldExtractor.total(text, profile.labelsFor(CaptureFieldKeys.TOTAL))?.let { prem ->
            fields.add(
                CaptureFieldKeys.TOTAL,
                CaptureValue.MoneyValue(prem.money),
                confidence(if (prem.strong) 0.75 else 0.5, prem.ambiguous),
                prem.source,
            )
        }
        RomanianFieldExtractor.labelledAmount(text, profile.labelsFor(CaptureFieldKeys.INSURED_SUM))?.let { sum ->
            fields.add(
                CaptureFieldKeys.INSURED_SUM,
                CaptureValue.MoneyValue(sum.money),
                confidence(0.75, sum.ambiguous),
                sum.source,
            )
        }
        ContractSupplyReader.address(CaptureFieldKeys.INSURED_ADDRESS, text, profile.insuredAddressLabels)
            ?.let { fields.add(it) }
        RomanianFieldExtractor.bonusMalus(text, profile.labelsFor(CaptureFieldKeys.BONUS_MALUS_CLASS))
            ?.let { fields.add(CaptureFieldKeys.BONUS_MALUS_CLASS, CaptureValue.Text(it), 0.7, null) }
        fields.add(PolicyholderReader.fields(text))
        addVehicleIdentity(text, profile, fields)
    }

    private fun addInsurer(
        text: CaptureText,
        cover: String?,
        profile: CaptureKindProfile,
        fields: FieldSet,
    ) {
        val named = insurers.mapNotNull { insurer ->
            text.lines(insurer.words).firstOrNull()?.let { insurer to it }
        }
        val sole = cover?.let { InsuranceCover.soleInsurers[it] }
            ?.let { id -> insurers.firstOrNull { it.id == id } }
        val chosen = resolveChosenInsurer(sole, named)
        if (chosen == null) {
            addFallbackInsurer(text, profile, fields)
            return
        }
        val (spec, line) = chosen
        fields.add(
            CaptureFieldKeys.PROVIDER,
            CaptureValue.Text(spec.name),
            if (sole == null) 0.85 else 0.9,
            line?.let { text.original[it] },
        )
        addInsurerTaxID(text, spec, line, named, profile, fields)
    }

    private fun resolveChosenInsurer(
        sole: InsurerSpec?,
        named: List<Pair<InsurerSpec, Int>>,
    ): Pair<InsurerSpec, Int?>? = sole?.let { s ->
        s to named.firstOrNull { it.first.id == s.id }?.second
    } ?: named.firstOrNull()?.let { it.first to it.second }

    private fun addFallbackInsurer(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        addIssuer(text, profile, fields)
        RomanianFieldExtractor.taxID(text, profile.labelsFor(CaptureFieldKeys.PROVIDER_TAX_ID))
            ?.takeIf { it.valid }
            ?.let { taxID ->
                fields.add(
                    CaptureFieldKeys.PROVIDER_TAX_ID,
                    CaptureValue.Text(taxID.value),
                    0.97,
                    text.original[taxID.line],
                    CaptureTier.DETERMINISTIC,
                )
            }
    }

    private fun addInsurerTaxID(
        text: CaptureText,
        spec: InsurerSpec,
        line: Int?,
        named: List<Pair<InsurerSpec, Int>>,
        profile: CaptureKindProfile,
        fields: FieldSet,
    ) {
        val labels = profile.labelsFor(CaptureFieldKeys.PROVIDER_TAX_ID)
        val ownBlock = line?.let { start ->
            val end = min(text.folded.size, start + INSURER_BLOCK_LINES + 1) - 1
            if (end >= start) RomanianFieldExtractor.taxID(text, labels, start..end) else null
        }
        val othersNamed = named.any { it.first.id != spec.id }
        val anywhere = if (othersNamed) null else RomanianFieldExtractor.taxID(text, labels)
        listOfNotNull(ownBlock, anywhere).firstOrNull { it.valid }?.let { taxID ->
            fields.add(
                CaptureFieldKeys.PROVIDER_TAX_ID,
                CaptureValue.Text(taxID.value),
                0.97,
                text.original[taxID.line],
                CaptureTier.DETERMINISTIC,
            )
        }
    }

    private fun addPurchase(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        addPurchaseHeader(text, profile, years, fields)
        addPurchaseItems(text, profile, fields)
    }

    private fun addPurchaseHeader(
        text: CaptureText,
        profile: CaptureKindProfile,
        years: DateWindow,
        fields: FieldSet,
    ) {
        RomanianFieldExtractor.taxID(text, profile.labelsFor(CaptureFieldKeys.PROVIDER_TAX_ID))?.let { taxID ->
            fields.add(
                CaptureFieldKeys.PROVIDER_TAX_ID,
                CaptureValue.Text(taxID.value),
                if (taxID.valid) 0.97 else 0.5,
                text.original[taxID.line],
                if (taxID.valid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC,
            )
        }
        RomanianFieldExtractor.issuerName(text)?.let { (name, line) ->
            fields.add(CaptureFieldKeys.RETAILER, CaptureValue.Text(name), 0.65, text.original[line])
            fields.add(CaptureFieldKeys.PROVIDER, CaptureValue.Text(name), 0.6, text.original[line])
        }
        val labelledPurchase = RomanianFieldExtractor.labelledDate(
            profile.labelsFor(CaptureFieldKeys.PURCHASE_DATE),
            text,
            years,
        )?.let { Triple(it.first, it.second, 0.75) }
            ?: RomanianFieldExtractor.allDates(text, years).firstOrNull()
                ?.let { Triple(it.day, text.original[it.line], 0.55) }
        labelledPurchase?.let { (day, src, conf) ->
            fields.add(CaptureFieldKeys.PURCHASE_DATE, CaptureValue.Day(day), conf, src)
        }
    }

    private fun addPurchaseItems(text: CaptureText, profile: CaptureKindProfile, fields: FieldSet) {
        RomanianFieldExtractor.total(text, profile.labelsFor(CaptureFieldKeys.TOTAL))?.let { total ->
            fields.add(
                CaptureFieldKeys.PURCHASE_PRICE,
                CaptureValue.MoneyValue(total.money),
                confidence(if (total.strong) 0.8 else 0.65, total.ambiguous),
                total.source,
            )
        }
        RomanianFieldExtractor.serialNumber(text, profile.labelsFor(CaptureFieldKeys.SERIAL_NUMBER))?.let { (s, src) ->
            fields.add(CaptureFieldKeys.SERIAL_NUMBER, CaptureValue.Text(s), 0.7, src)
        }
        val items = RomanianFieldExtractor.lineItems(
            text,
            RomanianFieldExtractor.dominantCurrency(text),
            componentResolver,
        )
        if (items.isNotEmpty()) {
            fields.add(CaptureFieldKeys.LINE_ITEMS, CaptureValue.LineItems(items), 0.55, null)
            items.maxByOrNull { it.amount?.amount ?: BigDecimal.ZERO }?.let { biggest ->
                val conf = if (items.size == 1) 0.65 else 0.45
                fields.add(CaptureFieldKeys.PRODUCT_NAME, CaptureValue.Text(biggest.description), conf, null)
            }
        }
        RomanianFieldExtractor.warrantyMonths(text, profile.labelsFor(CaptureFieldKeys.WARRANTY_MONTHS))
            ?.let { (m, src) ->
                fields.add(CaptureFieldKeys.WARRANTY_MONTHS, CaptureValue.NumberValue(BigDecimal(m)), 0.75, src)
                fields.day(CaptureFieldKeys.PURCHASE_DATE)?.printedAddingMonths(m)?.let { until ->
                    fields.add(CaptureFieldKeys.WARRANTY_UNTIL, CaptureValue.Day(until), 0.7, src)
                }
            }
    }

    companion object {
        const val INSURER_BLOCK_LINES = 3
        const val SPECIALIZED_CLAIM_BELOW = 0.6
        private const val LITTLE_TEXT_LETTERS = 20

        val catalogInsurers: List<InsurerSpec>
            get() = CaptureCatalog.builtIn.insurers.filter { it.id != "other" }

        val machineReadableKeys: Set<String> = setOf(
            CaptureFieldKeys.DOCUMENT_CODE,
            CaptureFieldKeys.ISSUING_COUNTRY,
            CaptureFieldKeys.DOCUMENT_NUMBER,
            CaptureFieldKeys.NATIONALITY,
            CaptureFieldKeys.SURNAME,
            CaptureFieldKeys.GIVEN_NAMES,
            CaptureFieldKeys.HOLDER_NAME,
            CaptureFieldKeys.BIRTH_DATE,
            CaptureFieldKeys.EXPIRY_DATE,
            CaptureFieldKeys.SEX,
            CaptureFieldKeys.PERSONAL_NUMBER,
        )

        fun standard(componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE): CaptureAnalyzer =
            CaptureAnalyzer(specializedParsers = listOf(UtilityInvoiceParser()), componentResolver = componentResolver)

        fun confidence(confidence: Double, ambiguous: Boolean): Double =
            if (ambiguous) min(confidence, CaptureField.CHECK_THRESHOLD - 0.1) else confidence

        fun machineReadableFields(mrz: MRZParser.Result): List<CaptureField> {
            val tier = if (mrz.allChecksValid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC
            val src = CaptureField.MACHINE_READABLE_SOURCE
            val holder = TextRules.trimming("${mrz.givenNames} ${mrz.surname}", TextRules::isWhitespace)
            val result = mutableListOf(
                CaptureField(
                    CaptureFieldKeys.DOCUMENT_CODE,
                    CaptureValue.Text(mrz.documentCode),
                    0.99,
                    src,
                    CaptureTier.DETERMINISTIC,
                ),
                CaptureField(CaptureFieldKeys.ISSUING_COUNTRY, CaptureValue.Text(mrz.issuingCountry), 0.95, src, tier),
                CaptureField(
                    CaptureFieldKeys.DOCUMENT_NUMBER,
                    CaptureValue.Text(mrz.documentNumber),
                    if (mrz.documentNumberValid) 0.99 else 0.5,
                    src,
                    if (mrz.documentNumberValid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC,
                ),
                CaptureField(CaptureFieldKeys.NATIONALITY, CaptureValue.Text(mrz.nationality), 0.95, src, tier),
                CaptureField(CaptureFieldKeys.SURNAME, CaptureValue.Text(mrz.surname), 0.9, src, tier),
                CaptureField(CaptureFieldKeys.GIVEN_NAMES, CaptureValue.Text(mrz.givenNames), 0.9, src, tier),
                CaptureField(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text(holder), 0.9, src, tier),
            )
            addMrzDatesAndNumbers(mrz, src, tier, result)
            return result
        }

        private fun addMrzDatesAndNumbers(
            mrz: MRZParser.Result,
            src: String,
            tier: CaptureTier,
            result: MutableList<CaptureField>,
        ) {
            mrz.birthDate?.let { b ->
                val t = if (mrz.birthDateValid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC
                val conf = if (mrz.birthDateValid) 0.99 else 0.5
                result.add(CaptureField(CaptureFieldKeys.BIRTH_DATE, CaptureValue.Day(b), conf, src, t))
            }
            mrz.expiryDate?.let { e ->
                val t = if (mrz.expiryDateValid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC
                val conf = if (mrz.expiryDateValid) 0.99 else 0.5
                result.add(CaptureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(e), conf, src, t))
            }
            mrz.sex?.let { s ->
                result.add(CaptureField(CaptureFieldKeys.SEX, CaptureValue.Text(s), 0.95, src, tier))
            }
            val personal = mrz.optionalData.filter { it.isDigit() }
            if (personal.length == 13) {
                val conf = if (mrz.compositeValid) 0.95 else 0.5
                result.add(CaptureField(CaptureFieldKeys.PERSONAL_NUMBER, CaptureValue.Text(personal), conf, src, tier))
            }
        }
    }
}
