package com.ar.dosarcusina.ui.ds.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.core.readiness.ReadinessStatus
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSReadinessRow
import com.ar.dosarcusina.ui.ds.DSReminderTimeField
import com.ar.dosarcusina.ui.ds.DSRepeatField
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecretValueRow
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStarRating
import com.ar.dosarcusina.ui.ds.DSStarStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.RepeatChoice
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import java.math.BigDecimal

/** Gallery entries for typed form inputs, schedules, value rows, readiness rows, ratings, and bars. */
internal object GalleryMoreComponents {
    val all: List<GalleryEntry> = listOf(
        GalleryEntry("DSDateField, DSNumberField, DSMoneyField") { TypedFields() },
        GalleryEntry("DSRepeatField, DSReminderTimeField") { ScheduleFields() },
        GalleryEntry("DSReadOnlyValueRow, DSActionValueRow, DSSecretValueRow") { ValueRows() },
        GalleryEntry("DSReadinessRow, DSStarRating, DSTopBar") { IndicatorsAndBars() },
    )
}

@Composable
private fun TypedFields() {
    var day by remember { mutableStateOf<CalendarDay?>(GalleryEntries.today) }
    var amount by remember { mutableStateOf<BigDecimal?>(BigDecimal(SAMPLE_AMOUNT)) }
    var currency by remember { mutableStateOf(Money.COMMON_CURRENCIES.first()) }
    var km by remember { mutableStateOf<Double?>(SAMPLE_KM) }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSDateField(Word.app("Data").written(), day, { day = it })
        DSMoneyField(Word.app("Cât a costat").written(), amount, { amount = it }, currency, { currency = it })
        DSNumberField(Word.app("Kilometraj").written(), km, { km = it }, MeasurementUnit.KILOMETRES)
    }
}

@Composable
private fun ScheduleFields() {
    var choice by remember { mutableStateOf(RepeatChoice(RepeatChoice.Frequency.YEAR, 1)) }
    var minute by remember { mutableStateOf<Int?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSRepeatField(choice, { choice = it })
        DSReminderTimeField(minute, { minute = it }, usualMinuteOfDay = USUAL_MINUTE)
    }
}

@Composable
private fun ValueRows() {
    DSCard {
        DSReadOnlyValueRow(GallerySamples.SECTION, GallerySamples.ODOMETER)
        DSRowSeparator()
        DSActionValueRow(GallerySamples.FIRM, GallerySamples.PHONE, DSValueAction.CALL, note = GallerySamples.NOTE)
        DSRowSeparator()
        DSSecretValueRow(
            title = GallerySamples.KEY,
            isSet = true,
            onOpen = { SecretRevealOutcome.Revealed(GallerySamples.PIN) },
        )
    }
}

@Composable
private fun IndicatorsAndBars() {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSTopBar(GallerySamples.CAR, onBack = {}, trailing = {
            DSCompactButton(Word.app("Adaugă").written(), onClick = {})
        })
        DSCard {
            DSReadinessRow(ReadinessStatus.OK, GallerySamples.CAR, GallerySamples.ALL_GOOD)
            DSRowSeparator()
            DSReadinessRow(ReadinessStatus.PROBLEM, GallerySamples.HOME, GallerySamples.STATUS_LINE)
        }
        DSStarRating(SAMPLE_RATING, style = DSStarStyle.COMPACT)
        DSStarRating(SAMPLE_RATING, onRate = {})
    }
}

private const val SAMPLE_AMOUNT = "450"
private const val SAMPLE_KM = 84_200.0
private const val USUAL_MINUTE = 9 * 60
private const val SAMPLE_RATING = 4.5
