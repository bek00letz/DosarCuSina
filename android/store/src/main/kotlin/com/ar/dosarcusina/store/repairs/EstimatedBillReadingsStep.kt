package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.measurementUnit
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.MeasurementLog
import java.time.ZoneId
import kotlin.math.abs

/**
 * Meter readings filed from estimated bills before the store marked `ReadingBasis.ESTIMATED` on
 * [MeasurementLog.basisRaw]. Marks matching readings as estimated so later real readings are not
 * shadowed.
 */
object EstimatedBillReadingsStep : DataRepairStep {
    override val id = DataRepairStepId.ESTIMATED_BILL_READINGS
    override val group = DataRepairGroup.ESTIMATED_INDEXES

    private const val READING_EPSILON = 0.0001
    private val estimatedWords = setOf("estimat", "estimata", "estimated")

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        findEstimated(scan.view, scan.context.zone).mapNotNull { log ->
            val assetPk = log.asset ?: return@mapNotNull null
            val asset = scan.view.row(Tables.assets, assetPk) ?: return@mapNotNull null
            val day = CalendarDay.of(log.recordedAt, scan.context.zone)
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(log.id)),
                id,
                DataRepairSubject.ReadingEstimate(log.id, log.value, log.measurementUnit, asset.name, day),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { (it.subject as? DataRepairSubject.ReadingEstimate)?.logId }.toSet()
        if (approved.isEmpty()) return
        val current = findEstimated(step, context.zone).filter { it.id in approved }
        val touchedAssets = HashSet<Long>()
        for (log in current) {
            step.update(log.copy(basisRaw = ReadingBasis.ESTIMATED.raw))
            log.asset?.let { touchedAssets += it }
        }
        for (assetPk in touchedAssets) {
            HeroMetric.sync(step, assetPk)
        }
    }

    private fun findEstimated(view: BinderView, zone: ZoneId): List<MeasurementLog> {
        val analyzer = CaptureAnalyzer.standard()
        val logs = view.all(Tables.readings).filter { !it.isExample && it.basisRaw == null }
        if (logs.isEmpty()) return emptyList()

        return logs.filter { log ->
            val assetPk = log.asset ?: return@filter false
            val linkedPaper = view.pointingAt(Tables.attachments, "measurement", log.pk)
                .mapNotNull { view.row(Tables.attachments, it) }
            val day = CalendarDay.of(log.recordedAt, zone)
            val candidatePapers = if (linkedPaper.isNotEmpty()) {
                linkedPaper
            } else {
                view.pointingAt(Tables.attachments, "asset", assetPk)
                    .mapNotNull { view.row(Tables.attachments, it) }
                    .filter { !it.isArchived && it.kindRaw == DocumentKind.INVOICE.raw }
                    .filter { paper -> CalendarDay.of(paper.createdAt, zone) == day }
            }
            candidatePapers.any { paper -> isEstimatedPaper(analyzer, paper, log.value) }
        }
    }

    private fun isEstimatedPaper(analyzer: CaptureAnalyzer, paper: Attachment, logValue: Double): Boolean {
        val text = paper.extractedText?.takeIf { it.isNotBlank() } ?: return false
        val analysis = analyzer.analyze(
            text, emptyList(), paper.createdAt, asKind = CaptureDocumentKind.UTILITY_INVOICE,
        )
        val basisRaw = analysis.fields.firstOrNull { it.key == CaptureFieldKeys.METER_READING }?.value?.text
        val basis = basisRaw?.let(RomanianText::fold) ?: return false
        if (basis !in estimatedWords) return false
        val index = analysis.fields.firstOrNull { it.key == CaptureFieldKeys.METER_INDEX }?.value
        val number = when (index) {
            is CaptureValue.Metric -> index.value.toDouble()
            is CaptureValue.NumberValue -> index.value.toDouble()
            else -> null
        } ?: return false
        return abs(number - logValue) < READING_EPSILON
    }
}
