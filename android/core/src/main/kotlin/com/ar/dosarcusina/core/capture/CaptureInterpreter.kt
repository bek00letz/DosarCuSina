package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar

/**
 * Pure capture settlement and reinterpretation pipeline, mirroring the pure logic of iOS `CaptureEngine`:
 * settles phone patterns, optional on-device/cloud model fields, consistency checks, composite reconciliation,
 * routing suggestions/reminders, and card-number masking into a [CaptureResult].
 */
@Suppress("MagicNumber", "TooManyFunctions")
object CaptureInterpreter {
    private const val GOOD_READING_CONFIDENCE = 0.8

    data class Settled(
        val fields: List<CaptureField>,
        val alternatives: List<CaptureFieldAlternative>,
        val notices: List<CaptureNotice>,
    )

    fun interpret(
        source: CaptureReadingSource,
        document: CapturedDocumentRef? = null,
        extraNotices: List<CaptureNotice> = emptyList(),
        forcedKind: CaptureDocumentKind? = null,
        readWithCloudModel: Boolean = source.aiFields != null,
        onDeviceKindGuess: CaptureDocumentKind? = null,
        cloudKindGuess: CaptureDocumentKind? = null,
        componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    ): CaptureResult {
        val analyzer = CaptureAnalyzer.standard(componentResolver).learning(source.lessons)
        val analysis = if (source.pages.isEmpty()) {
            analyzer.analyze(source.text, source.barcodes, source.referenceAt, forcedKind)
        } else {
            analyzer.analyze(source.pages, source.barcodes, source.referenceAt, forcedKind)
        }
        val notices = extraNotices.toMutableList()
        notices.addAll(analysis.notices)
        if (readsPoorly(analysis) && CaptureNotice.LittleTextRecognized !in notices) {
            notices.add(CaptureNotice.LittleTextRecognized)
        }
        var reading = ReadingArbiter.KindReading(analysis.kind, analysis.kindConfidence, analysis.kindEvidence)
        var kindAlternatives: List<CaptureAlternative<CaptureDocumentKind>> = emptyList()
        if (onDeviceKindGuess != null) {
            reading = ReadingArbiter.kindFromOnDeviceModel(reading, onDeviceKindGuess)
        }
        if (cloudKindGuess != null) {
            val decided = ReadingArbiter.kindFromSecondOpinion(reading, cloudKindGuess)
            reading = decided.reading
            kindAlternatives = decided.alternatives
        }
        val sameKind = reading.kind == analysis.kind
        val settled = settle(source, reading.kind, if (sameKind) analysis else null, analyzer)
        notices.addAll(settled.notices)
        val routing = CaptureRouter.route(reading.kind, reading.confidence, settled.fields)
        return CaptureResult(
            kind = reading.kind,
            kindConfidence = reading.confidence,
            fields = settled.fields,
            suggestions = routing.suggestions,
            reminder = routing.reminder,
            recognizedText = analysis.readableText.ifEmpty { source.text },
            barcodes = source.barcodes,
            document = document,
            notices = notices.distinct(),
            kindEvidence = reading.evidence,
            kindAlternatives = kindAlternatives,
            fieldAlternatives = settled.alternatives,
            readWithCloudModel = readWithCloudModel,
            source = source,
        ).withoutCardNumbers()
    }

    fun withSecondOpinion(
        result: CaptureResult,
        cloudKind: CaptureDocumentKind?,
        aiFields: List<CaptureField>,
        componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    ): CaptureResult {
        val current = ReadingArbiter.KindReading(result.kind, result.kindConfidence, result.kindEvidence)
        val decided = ReadingArbiter.kindFromSecondOpinion(current, cloudKind)
        val reading = decided.reading
        val source = result.source?.copy(aiFields = aiFields)
        val settled = settleSecondOpinion(result.fields, source, reading.kind, aiFields, componentResolver)
        val structural = result.notices.filter {
            it != CaptureNotice.ValueFailedCheck && it != CaptureNotice.IdentityBackMissing
        }
        val routing = CaptureRouter.route(reading.kind, reading.confidence, settled.fields)
        val mergedAlts = (result.kindAlternatives + decided.alternatives)
            .filter { it.value != reading.kind }
            .distinct()
        return CaptureResult(
            id = result.id,
            kind = reading.kind,
            kindConfidence = reading.confidence,
            fields = settled.fields,
            suggestions = routing.suggestions,
            reminder = routing.reminder,
            recognizedText = result.recognizedText,
            barcodes = result.barcodes,
            document = result.document,
            notices = (structural + settled.notices).distinct(),
            kindEvidence = reading.evidence,
            kindAlternatives = mergedAlts,
            fieldAlternatives = settled.alternatives,
            readWithCloudModel = true,
            source = source,
            showedCardNumber = result.showedCardNumber,
        ).withoutCardNumbers()
    }

    private fun settleSecondOpinion(
        currentFields: List<CaptureField>,
        source: CaptureReadingSource?,
        kind: CaptureDocumentKind,
        aiFields: List<CaptureField>,
        componentResolver: CaptureComponentResolving,
    ): Settled {
        if (source != null) {
            val analyzer = CaptureAnalyzer.standard(componentResolver).learning(source.lessons)
            return settle(source, kind, analysis = null, analyzer = analyzer)
        }
        val merged = ReadingArbiter.secondOpinion(currentFields, aiFields)
        val (resolvedFields, _) = CaptureConsistency.resolve(merged.fields, kind, DosarCalendar.today())
        val finalFields = CaptureFieldRules.keepingServiceCodes(
            kind.profile,
            derived(resolvedFields).filter { kind.profile.allows(it.key) },
        )
        return Settled(finalFields, merged.alternatives, emptyList())
    }

    fun reinterpret(
        result: CaptureResult,
        asKind: CaptureDocumentKind,
        componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    ): CaptureResult {
        val src = result.source
        val settled = if (src != null) {
            val analyzer = CaptureAnalyzer.standard(componentResolver).learning(src.lessons)
            settle(src, asKind, analysis = null, analyzer = analyzer)
        } else {
            val reconciled = CompositeValue.reconcile(result.fields, asKind).filter { asKind.profile.allows(it.key) }
            Settled(
                fields = CaptureFieldRules.keepingServiceCodes(asKind.profile, reconciled),
                alternatives = result.fieldAlternatives.filter { asKind.profile.allows(it.key) },
                notices = emptyList(),
            )
        }
        val structural = result.notices.filter {
            it != CaptureNotice.ValueFailedCheck && it != CaptureNotice.IdentityBackMissing
        }
        val routing = CaptureRouter.route(asKind, 1.0, settled.fields)
        return CaptureResult(
            id = result.id,
            kind = asKind,
            kindConfidence = 1.0,
            fields = settled.fields,
            suggestions = routing.suggestions,
            reminder = routing.reminder,
            recognizedText = result.recognizedText,
            barcodes = result.barcodes,
            document = result.document,
            notices = (structural + settled.notices).distinct(),
            kindEvidence = result.kindEvidence,
            kindAlternatives = result.kindAlternatives.filter { it.value != asKind },
            fieldAlternatives = settled.alternatives,
            readWithCloudModel = result.readWithCloudModel,
            source = src,
            showedCardNumber = result.showedCardNumber,
        ).withoutCardNumbers()
    }

    fun settle(
        source: CaptureReadingSource,
        kind: CaptureDocumentKind,
        analysis: CaptureAnalyzer.Analysis? = null,
        analyzer: CaptureAnalyzer = CaptureAnalyzer.standard().learning(source.lessons),
    ): Settled {
        val today = DosarCalendar.day(source.referenceAt)
        val analyzed = analysis ?: analyzeSource(source, kind, analyzer)
        val mergedResult = mergeTiers(analyzed.fields, source.modelFields, source.aiFields, kind, today)
        val (resolvedFields, dropped) = CaptureConsistency.resolve(mergedResult.fields, kind, today)
        val failedCheck = hasCheckFailure(mergedResult, resolvedFields, dropped)
        val fields = pruneSettledFields(kind, resolvedFields)
        val alternatives = mergedResult.alternatives.filter { alt ->
            fields.any { it.key == alt.key && it.value != alt.alternative.value }
        }
        val notices = buildNotices(failedCheck, kind, analyzed.hasMachineReadableZone, source.isSinglePhoto)
        return Settled(fields, alternatives, notices)
    }

    private fun hasCheckFailure(
        mergedResult: MergedTiers,
        resolvedFields: List<CaptureField>,
        dropped: List<String>,
    ): Boolean {
        val demoted = resolvedFields.any { field ->
            mergedResult.fields.any {
                it.key == field.key && it.value == field.value && it.confidence > field.confidence
            }
        }
        return mergedResult.failedPlausibility || dropped.isNotEmpty() || demoted
    }

    private fun analyzeSource(
        source: CaptureReadingSource,
        kind: CaptureDocumentKind,
        analyzer: CaptureAnalyzer,
    ): CaptureAnalyzer.Analysis = if (source.pages.isEmpty()) {
        analyzer.analyze(source.text, source.barcodes, source.referenceAt, kind)
    } else {
        analyzer.analyze(source.pages, source.barcodes, source.referenceAt, kind)
    }

    private data class MergedTiers(
        val fields: List<CaptureField>,
        val alternatives: List<CaptureFieldAlternative>,
        val failedPlausibility: Boolean,
    )

    private fun mergeTiers(
        analyzedFields: List<CaptureField>,
        modelFields: List<CaptureField>,
        aiFields: List<CaptureField>?,
        kind: CaptureDocumentKind,
        today: CalendarDay,
    ): MergedTiers {
        var failed = false
        fun plausible(raw: List<CaptureField>): List<CaptureField> {
            val reconciled = CompositeValue.reconcile(raw, kind)
            val kept = CaptureConsistency.plausible(reconciled, kind, today)
            if (kept != reconciled) failed = true
            return kept
        }
        var fields = FieldMerger.merge(plausible(analyzedFields), plausible(modelFields))
        var alternatives: List<CaptureFieldAlternative> = emptyList()
        aiFields?.let { ai ->
            val merged = ReadingArbiter.secondOpinion(fields, plausible(ai))
            fields = merged.fields
            alternatives = merged.alternatives
        }
        return MergedTiers(fields, alternatives, failed)
    }

    private fun buildNotices(
        failedCheck: Boolean,
        kind: CaptureDocumentKind,
        hasMachineReadableZone: Boolean,
        isSinglePhoto: Boolean,
    ): List<CaptureNotice> = buildList {
        if (failedCheck) add(CaptureNotice.ValueFailedCheck)
        if (kind.profile.hasMachineReadableBack && !hasMachineReadableZone && isSinglePhoto) {
            add(CaptureNotice.IdentityBackMissing)
        }
    }

    private fun pruneSettledFields(
        kind: CaptureDocumentKind,
        resolved: List<CaptureField>,
    ): List<CaptureField> {
        val derivedWithCodes = CaptureFieldRules.keepingServiceCodes(
            kind.profile,
            derived(resolved).filter { kind.profile.allows(it.key) },
        )
        return derivedWithCodes.mapNotNull { field ->
            val items = field.value.lineItems ?: return@mapNotNull field
            val real = CaptureFieldRules.realLineItems(items)
            if (real.isEmpty()) null else field.copy(value = CaptureValue.LineItems(real))
        }
    }

    fun isPhoneReadingComplete(
        kind: CaptureDocumentKind,
        kindConfidence: Double,
        fields: List<CaptureField>,
        today: CalendarDay,
    ): Boolean {
        val known = CaptureConsistency.plausible(fields, kind, today)
        return kindConfidence >= GOOD_READING_CONFIDENCE && CaptureFieldRules.isComplete(kind, known)
    }

    fun readsPoorly(analysis: CaptureAnalyzer.Analysis): Boolean {
        if (CaptureNotice.LittleTextRecognized in analysis.notices) return true
        return analysis.kind.isIdentityDocument && CaptureFieldRules.lacksExpectedFields(analysis.kind, analysis.fields)
    }

    fun readingScore(analysis: CaptureAnalyzer.Analysis): Int {
        val checked = analysis.fields.count { it.tier == CaptureTier.DETERMINISTIC }
        val chars = analysis.text.joinedOriginal.count { it.isLetterOrDigit() }
        return checked * 1_000 + analysis.fields.size * 100 + minOf(chars, 99)
    }

    fun derived(fields: List<CaptureField>): List<CaptureField> {
        val result = fields.toMutableList()
        val lookup = linkedMapOf<String, CaptureField>()
        for (field in fields) lookup.putIfAbsent(field.key, field)

        deriveEndDate(
            lookup = lookup,
            result = result,
            targetKey = CaptureFieldKeys.WARRANTY_UNTIL,
            startKey = CaptureFieldKeys.PURCHASE_DATE,
            monthsKey = CaptureFieldKeys.WARRANTY_MONTHS,
        )
        deriveEndDate(
            lookup = lookup,
            result = result,
            targetKey = CaptureFieldKeys.MINIMUM_PERIOD_END,
            startKey = CaptureFieldKeys.START_DATE,
            monthsKey = CaptureFieldKeys.MINIMUM_MONTHS,
        )
        if (lookup[CaptureFieldKeys.PURCHASE_PRICE] == null) {
            val total = lookup[CaptureFieldKeys.TOTAL]
            if (total?.value is CaptureValue.MoneyValue && lookup[CaptureFieldKeys.PURCHASE_DATE] != null) {
                result.add(total.copy(key = CaptureFieldKeys.PURCHASE_PRICE))
            }
        }
        return result
    }

    private fun deriveEndDate(
        lookup: Map<String, CaptureField>,
        result: MutableList<CaptureField>,
        targetKey: String,
        startKey: String,
        monthsKey: String,
    ) {
        if (lookup[targetKey] != null) return
        val startField = lookup[startKey] ?: return
        val startDay = startField.value.day ?: return
        val monthsField = lookup[monthsKey] ?: return
        val count = (monthsField.value as? CaptureValue.NumberValue)?.value?.toInt() ?: return
        val endDay = startDay.printedAddingMonths(count) ?: return
        val worseTier = if (startField.tier.rank > monthsField.tier.rank) startField.tier else monthsField.tier
        result.add(
            CaptureField(
                key = targetKey,
                value = CaptureValue.Day(endDay),
                confidence = minOf(startField.confidence, monthsField.confidence),
                sourceText = null,
                tier = worseTier,
            ),
        )
    }
}
