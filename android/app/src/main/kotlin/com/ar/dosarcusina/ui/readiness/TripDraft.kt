package com.ar.dosarcusina.ui.readiness

import com.ar.dosarcusina.core.readiness.TripPlan
import com.ar.dosarcusina.core.readiness.TripRegion
import com.ar.dosarcusina.core.readiness.TripTraveller
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSValidation
import java.util.UUID

/** Editable draft before saving a [TripPlan]. */
data class TripDraft(
    val start: CalendarDay? = null,
    val end: CalendarDay? = null,
    val region: TripRegion = TripRegion.EUROPEAN_UNION,
    val destination: String = "",
    val travellers: Set<TripTraveller> = emptySet(),
    val vehicles: Set<UUID> = emptySet(),
    val pets: Set<UUID> = emptySet(),
) {
    fun toPlan(id: UUID): TripPlan? {
        val s = start ?: return null
        val e = end ?: return null
        val plan = TripPlan(
            id = id,
            start = s,
            end = e,
            region = region,
            destination = destination.trim(),
            travellers = travellers,
            vehicles = vehicles,
            pets = pets,
        )
        return plan.takeIf { it.isValid }
    }

    /** A return day [end] before the day of leaving is refused, with the first day it may be. */
    fun returnDayValidation(end: CalendarDay): DSValidation {
        val leaves = start
        return if (leaves != null && end < leaves) {
            DSValidation.Invalid(
                Word.app(
                    "Întoarcerea e înainte de plecare. Alege o zi de după %@.",
                    Word.text(DosarFormat.dayMonth(leaves)),
                ).written(),
            )
        } else {
            DSValidation.Valid
        }
    }

    companion object {
        fun of(plan: TripPlan, withDates: Boolean = true): TripDraft = TripDraft(
            start = if (withDates) plan.start else null,
            end = if (withDates) plan.end else null,
            region = plan.region,
            destination = plan.destination,
            travellers = plan.travellers,
            vehicles = plan.vehicles,
            pets = plan.pets,
        )
    }
}
