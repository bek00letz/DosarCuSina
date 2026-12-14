package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.core.capture.BillReader
import com.ar.dosarcusina.core.capture.CaptureText
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.SwiftNumber
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.measurementUnit
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.MeasurementLog

/**
 * Bills whose index was estimated, filed before readings said so, as the iOS app's `EstimatedBillReadingsStep`.
 * Before database version 14 a reading didn't keep how it was taken, so a bill's estimated index was kept like a real
 * one, and the real index that corrected it later looked like a drop. A reading on a counter whose readings may be
 * estimated ([MeasurementKind.mayBeEstimated]), not yet said to be anything, recorded by a bill whose kept text says
 * its index was estimated (read again by the bill's own reader, [BillReader.readingBasis]) and prints that same index,
 * is offered to be marked as an estimate. Only the reading's own papers say it; nothing else is guessed: a bill that
 * doesn't say, or whose text is gone, stays as it is.
 */
object EstimatedBillReadingsStep : DataRepairStep {
    override val id = DataRepairStepId.ESTIMATED_BILL_READINGS
    override val group = DataRepairGroup.ESTIMATED_INDEXES

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view).mapNotNull { log ->
            val asset = log.asset?.let { scan.view.row(Tables.assets, it) } ?: return@mapNotNull null
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(log.id), SwiftNumber.description(log.value)),
                id,
                DataRepairSubject.ReadingEstimate(
                    logId = log.id,
                    value = log.value,
                    unit = log.measurementUnit,
                    section = asset.name,
                    day = CalendarDay.of(log.recordedAt, scan.context.zone),
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { (it.subject as? DataRepairSubject.ReadingEstimate)?.logId }.toSet()
        if (approved.isEmpty()) return
        for (log in candidates(step).filter { it.id in approved }) {
            step.update(log.copy(basisRaw = ReadingBasis.ESTIMATED.raw))
            log.asset?.let { HeroMetric.sync(step, it) }
        }
    }

    /**
     * The readings to offer: on a counter whose readings may be estimated, of a section that isn't an example,
     * recorded by a bill whose kept text says the index it prints, this one, was estimated.
     */
    private fun candidates(view: BinderView): List<MeasurementLog> =
        view.all(Tables.readings).filter { log ->
            val asset = log.asset?.let { view.row(Tables.assets, it) }
            log.basisRaw == null && MeasurementKind.stored(log.kindRaw).mayBeEstimated && asset?.isExample == false &&
                view.pointingAt(Tables.attachments, "measurement", log.pk)
                    .mapNotNull { view.row(Tables.attachments, it) }
                    .any { billSaysEstimated(it, log.value) }
        }

    /** Whether [document]'s kept text says its index is [value] and that it was estimated. */
    private fun billSaysEstimated(document: Attachment, value: Double): Boolean {
        val kept = document.extractedText?.takeIf { it.isNotEmpty() } ?: return false
        val text = CaptureText(kept)
        val layout = BillReader.layout(text)
        val index = BillReader.meterIndex(layout)?.let { number(it.value) }
        return index == value &&
            BillReader.readingBasis(text, layout)?.value?.text == ReadingBasis.ESTIMATED.raw
    }

    /** A meter index as a reading keeps it (the iOS app's `SubscriptionMeter.number`). */
    private fun number(value: CaptureValue): Double? = when (value) {
        is CaptureValue.NumberValue -> value.value.toDouble()
        is CaptureValue.Metric -> value.value.toDouble()
        else -> null
    }
}
