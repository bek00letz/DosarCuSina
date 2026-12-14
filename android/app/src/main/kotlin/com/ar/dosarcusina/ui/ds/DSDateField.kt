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
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.shell.DSSheet
import java.time.Instant
import java.time.ZoneOffset

/**
 * A date field over [CalendarDay] (never a `Date`, so time zones never shift the chosen day),
 * opening Material 3's [DatePicker] inside a router-known [DSSheet].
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
) {
    val reveals = LocalRevealsValidation.current
    val validation = when {
        day == null -> if (isRequired && reveals) DSValidation.requiredMissing else DSValidation.Valid
        else -> validator?.invoke(day) ?: DSValidation.Valid
    }
    var isPicking by remember { mutableStateOf(false) }
    val today = remember { DosarCalendar.today() }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        DSText(title, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
        DateRowContent(
            day = day,
            today = today,
            urgencyRule = urgencyRule,
            allowsClearing = allowsClearing,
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
        DatePickerSheetContent(
            title = title,
            initialDay = day ?: clampedDay(today, minDay, maxDay),
            minDay = minDay,
            maxDay = maxDay,
            onConfirm = { chosen ->
                isPicking = false
                onDayChange(chosen)
            },
            onCancel = { isPicking = false },
        )
    }
}

@Composable
private fun DateRowContent(
    day: CalendarDay?,
    today: CalendarDay,
    urgencyRule: UrgencyRule?,
    allowsClearing: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DS.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(role = Role.Button, onClick = onPick)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (day != null) {
            DSIcon(DSSymbol.CALENDAR, colors.accent)
            DSText(DosarFormat.longDay(day), DSTextStyle.BODY, Modifier.weight(1f), numeric = true)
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

internal fun toUtcMillis(day: CalendarDay): Long =
    day.startOfDay(ZoneOffset.UTC).toEpochMilli()

internal fun fromUtcMillis(millis: Long): CalendarDay =
    CalendarDay.of(Instant.ofEpochMilli(millis), ZoneOffset.UTC)

private fun clampedDay(day: CalendarDay, minDay: CalendarDay?, maxDay: CalendarDay?): CalendarDay {
    var result = day
    if (minDay != null && result < minDay) result = minDay
    if (maxDay != null && result > maxDay) result = maxDay
    return result
}
