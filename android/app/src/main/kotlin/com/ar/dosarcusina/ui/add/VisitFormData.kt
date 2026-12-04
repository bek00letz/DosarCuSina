package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.core.history.HistoryItemSnapshot
import com.ar.dosarcusina.core.readings.ReadingSeries
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.history.VisitFiling
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.HouseholdReadings
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Provider
import java.time.Instant
import kotlin.math.roundToLong

/** Store/data resolution helpers for [com.ar.dosarcusina.ui.dosar.AddVisitFlow]. */
object VisitFormData {
    private const val MIN_ELAPSED_DAYS = 1.0

    fun estimateCounterOn(snap: BinderSnapshot, asset: Asset, on: Instant): Pair<Double?, MeasurementUnit?> {
        val fields = HeroMetric.categoryFields(snap, asset)
        val unit = HeroMetric.unit(fields) ?: return null to null
        val series = HouseholdReadings.readingSeries(snap, asset.pk, unit)
        val latest = series.latest ?: return null to unit
        val progress = series.progress()
        val ratePerDay = if (progress != null && progress.days >= MIN_ELAPSED_DAYS) {
            progress.distance / progress.days
        } else {
            0.0
        }
        val deltaDays = ReadingSeries.daysBetween(latest.at, on).coerceAtLeast(0.0)
        val projected = (latest.metric + ratePerDay * deltaDays).roundToLong().toDouble()
        return projected to unit
    }

    fun providersFor(snap: BinderSnapshot): List<Provider> =
        snap.all(Tables.providers)
            .filterNot { it.isExample }
            .sortedBy { it.name.lowercase() }

    fun resolveProviderWho(
        choice: VisitProviderChoice,
        newName: String,
        newTaxId: String,
        trade: ProviderTrade?,
    ): VisitFiling.Who = when (choice) {
        VisitProviderChoice.None -> VisitFiling.Who.None
        is VisitProviderChoice.Existing -> VisitFiling.Who.Existing(choice.provider)
        VisitProviderChoice.NewNamed -> {
            val clean = newName.trim()
            if (clean.isEmpty() || trade == null) {
                VisitFiling.Who.None
            } else {
                VisitFiling.Who.Named(clean, trade, newTaxId.trim().ifEmpty { null })
            }
        }
    }

    fun snapshots(snap: BinderSnapshot, asset: Asset): List<HistoryItemSnapshot> =
        HistoryRecords.snapshots(snap, asset)

    fun formatEstimate(value: Double?, unit: MeasurementUnit?): String? =
        value?.let { v -> unit?.let { UnitWording.written(v, it) } ?: v.toLong().toString() }
}
