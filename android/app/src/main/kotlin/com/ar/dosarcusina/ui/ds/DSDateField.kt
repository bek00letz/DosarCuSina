package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarLocale
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.shell.DSSheet
import java.time.Instant
import java.time.ZoneOffset

/**
 * A date field over [CalendarDay] (never a `Date`, so time zones never shift the chosen day),
 * opening Material 3's [DatePicker] inside a router-known [DSSheet]. A date known only by its month
 * ([precision] [DuePrecision.MONTH]: a first-aid kit's „EXP 05/2028”) is shown as „mai 2028” and
 * picked as a month and a year ([DSMonthYear]), stored as the month's last day; [minDay] and [maxDay]
 * then say the first and the last month offered.
 */
@Composable
fun DSDateField(
    title: String,
    day: CalendarDay?,
    onDayChange: (CalendarDay?) -> Unit,
    modifier: Modifier = Modifier,
    minDay: CalendarDay? = null,
    maxDay: CalendarDay? = null,
    isRequired: Boolean = false,
    allowsClearing: Boolean = true,
    urgencyRule: UrgencyRule? = null,
    footnote: String? = null,
    validator: ((CalendarDay) -> DSValidation)? = null,
    precision: DuePrecision = DuePrecision.DAY,
) {
    val reveals = LocalRevealsValidation.current
    val validation = when {
        day == null -> if (isRequired && reveals) DSValidation.requiredMissing else DSValidation.Valid
        else -> validator?.invoke(day) ?: DSValidation.Valid
    }
    var isPicking by remember { mutableStateOf(false) }
    val today = LocalToday.current.day
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        DSText(title, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
        DateRowContent(
            day = day,
            today = today,
            urgencyRule = urgencyRule,
            allowsClearing = allowsClearing,
            precision = precision,
            onPick = { isPicking = true },
            onClear = { onDayChange(null) },
            modifier = Modifier.dsValidationTarget((validation as? DSValidation.Invalid)?.message),
        )
        val message = (validation as? DSValidation.Invalid)?.message
            ?: (validation as? DSValidation.Warning)?.message
            ?: footnote
        if (message != null) {
            val ink = if (validation is DSValidation.Invalid) DS.colors.statusText.overdue else DS.colors.secondaryLabel
            DSText(message, DSTextStyle.FOOTNOTE, color = ink)
        }
    }
    DSSheet(visible = isPicking, onDismissRequest = { isPicking = false }) {
        val onConfirm: (CalendarDay) -> Unit = { chosen ->
            isPicking = false
            onDayChange(chosen)
        }
        if (precision == DuePrecision.MONTH) {
            MonthYearSheetContent(
                title = title,
                // A month starts as its last day, the day a month-only date is stored as.
                initialDay = day ?: precision.storedDay(clampedDay(today, minDay, maxDay)),
                today = today,
                limits = DSMonthYear.Limits(minDay, maxDay),
                onConfirm = onConfirm,
                onCancel = { isPicking = false },
            )
        } else {
            DatePickerSheetContent(
                title = title,
                initialDay = day ?: clampedDay(today, minDay, maxDay),
                minDay = minDay,
                maxDay = maxDay,
                onConfirm = onConfirm,
                onCancel = { isPicking = false },
            )
        }
    }
}

@Composable
private fun DateRowContent(
    day: CalendarDay?,
    today: CalendarDay,
    urgencyRule: UrgencyRule?,
    allowsClearing: Boolean,
    precision: DuePrecision,
    onPick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DS.colors
    val pickLabel = if (precision == DuePrecision.MONTH) Word.app("Alege luna și anul.").written() else null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(role = Role.Button, onClickLabel = pickLabel, onClick = onPick)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (day != null) {
            DSIcon(DSSymbol.CALENDAR, colors.accent)
            DSText(DosarFormat.longDay(day, precision), DSTextStyle.BODY, Modifier.weight(1f), numeric = true)
            if (urgencyRule != null) {
                val urgency = urgencyRule.urgency(day, today)
                val remaining = today.daysTo(day)
                DSExpiryBadge(urgency = urgency, daysRemaining = remaining, today = today)
            }
            if (allowsClearing) {
                val clearLabel = Word.app("Șterge data").written()
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.semantics { contentDescription = clearLabel },
                ) {
                    DSIcon(DSSymbol.CLEAR, colors.tertiaryLabel)
                }
            }
        } else {
            DSIcon(DSSymbol.CALENDAR_ADD, colors.accent)
            DSText(Word.app("Adaugă data").written(), DSTextStyle.BODY, Modifier.weight(1f), color = colors.accent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerSheetContent(
    title: String,
    initialDay: CalendarDay,
    minDay: CalendarDay?,
    maxDay: CalendarDay?,
    onConfirm: (CalendarDay) -> Unit,
    onCancel: () -> Unit,
) {
    val minMillis = minDay?.let(::toUtcMillis)
    val maxMillis = maxDay?.let(::toUtcMillis)
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = toUtcMillis(initialDay),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val afterMin = minMillis == null || utcTimeMillis >= minMillis
                val beforeMax = maxMillis == null || utcTimeMillis <= maxMillis
                return afterMin && beforeMax
            }
        },
    )
    // The calendar scrolls and the buttons stay pinned under it, so a phone held sideways, a short
    // window or a large text size never pushes „Salvează” out of the sheet.
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                Word.app("Salvează").written(),
                onClick = {
                    val chosen = pickerState.selectedDateMillis?.let(::fromUtcMillis) ?: initialDay
                    onConfirm(chosen)
                },
            )
        },
        secondary = { DSSecondaryButton(Word.app("Renunță").written(), onClick = onCancel) },
    ) { clearOfBar ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(clearOfBar)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSText(title, DSTextStyle.HEADLINE, Modifier.padding(horizontal = DSSpace.m))
            DatePicker(state = pickerState, title = null, showModeToggle = true)
        }
    }
}

/**
 * A month and a year, for a date known only by its month: the year with `−` and `+`, then the twelve
 * months, one pick out of twelve, the whole row the target. Salvează keeps what is chosen, pinned under
 * the list so it shows at any text size.
 */
@Composable
private fun MonthYearSheetContent(
    title: String,
    initialDay: CalendarDay,
    today: CalendarDay,
    limits: DSMonthYear.Limits,
    onConfirm: (CalendarDay) -> Unit,
    onCancel: () -> Unit,
) {
    // The day the sheet opened with comes back with its own month, whatever was looked at meanwhile.
    var day by remember { mutableStateOf(initialDay) }
    val years = DSMonthYear.years(day, today, limits)
    fun pick(month: Int, year: Int) {
        day = DSMonthYear.picking(month, year, initialDay, limits)
    }
    DSPinnedActionScaffold(
        action = { DSPrimaryButton(Word.app("Salvează").written(), onClick = { onConfirm(day) }) },
        secondary = { DSSecondaryButton(Word.app("Renunță").written(), onClick = onCancel) },
    ) { clearOfBar ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(clearOfBar)
                .dsReadableWidth()
                .padding(horizontal = DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSText(title, DSTextStyle.HEADLINE)
            DSText(Word.app("An").written(), DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
            DSCard {
                DSValueStepper(
                    valueText = day.year.toString(),
                    label = Word.app("An").written(),
                    canStepDown = day.year > years.first,
                    canStepUp = day.year < years.last,
                    onStepDown = { pick(day.month, day.year - 1) },
                    onStepUp = { pick(day.month, day.year + 1) },
                )
            }
            DSText(Word.app("Lună").written(), DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
            DSCard {
                Column {
                    DSMonthYear.months(day, limits).forEachIndexed { index, month ->
                        if (index > 0) DSRowSeparator()
                        DSCheckRow(
                            title = DSMonthYear.monthTitle(month),
                            isOn = day.month == month,
                            onToggle = { pick(month, day.year) },
                            isRadio = true,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The rules of the month-and-year picker, as the iOS app's `DSMonthYearPicker`: the years offered and
 * the day a month picked is stored as.
 */
object DSMonthYear {
    private const val YEARS_BACK = 5
    private const val YEARS_AHEAD = 20

    /** The earliest and the latest month that can be picked, those of the days given; null for no limit. */
    class Limits(first: CalendarDay? = null, last: CalendarDay? = null) {
        val first: CalendarDay? = first?.firstDayOfMonth
        val last: CalendarDay? = last?.firstDayOfMonth

        fun allows(month: CalendarDay): Boolean = month == nearest(month)

        /** The first day of [month], or of the nearest month allowed. */
        fun nearest(month: CalendarDay): CalendarDay = clampedDay(month.firstDayOfMonth, first, last)
    }

    /**
     * The years offered: from a few back (a date already passed) to well past any kit's life, within
     * the [limits], and always the one shown.
     */
    fun years(around: CalendarDay, today: CalendarDay, limits: Limits = Limits()): IntRange {
        val first = maxOf(today.year - YEARS_BACK, limits.first?.year ?: Int.MIN_VALUE)
        val last = minOf(today.year + YEARS_AHEAD, limits.last?.year ?: Int.MAX_VALUE)
        return minOf(around.year, first)..maxOf(around.year, last)
    }

    /** The months of [around]'s year that can be picked, and always the one shown. */
    fun months(around: CalendarDay, limits: Limits = Limits()): List<Int> =
        (1..MONTHS_IN_YEAR).filter { it == around.month || limits.allows(CalendarDay(around.year, it, 1)) }

    /**
     * The day [month] of [year] is stored as: [opened], the day the picker opened with, when it is that
     * month's (a day typed before the precision was declared is never moved later), else the month's
     * last day; the nearest month allowed when it is outside the [limits].
     */
    fun picking(month: Int, year: Int, opened: CalendarDay, limits: Limits = Limits()): CalendarDay {
        val picked = DuePrecision.MONTH.storedDay(limits.nearest(CalendarDay(year, month, 1)))
        return if (DuePrecision.MONTH.isSame(opened, picked)) opened else picked
    }

    /** A month's name as a row's title, in sentence case: „Mai”. */
    fun monthTitle(month: Int): String =
        DosarFormat.monthName(month).replaceFirstChar { it.titlecase(DosarLocale.locale) }
}

internal fun toUtcMillis(day: CalendarDay): Long =
    day.startOfDay(ZoneOffset.UTC).toEpochMilli()

internal fun fromUtcMillis(millis: Long): CalendarDay =
    CalendarDay.of(Instant.ofEpochMilli(millis), ZoneOffset.UTC)

private const val MONTHS_IN_YEAR = 12

private fun clampedDay(day: CalendarDay, minDay: CalendarDay?, maxDay: CalendarDay?): CalendarDay {
    var result = day
    if (minDay != null && result < minDay) result = minDay
    if (maxDay != null && result > maxDay) result = maxDay
    return result
}
