@file:Suppress("MatchingDeclarationName") // RepeatChoice, RepeatWording, DSRepeatField, DSReminderTimeField live here.

package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.RecurrenceInterval
import com.ar.dosarcusina.core.wording.CalendarCount
import com.ar.dosarcusina.core.wording.DayCount
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.shell.DSSheet

/** Where a repeating step counts its next date from: the previous due date or when it was done. */
enum class RepeatAnchor(val raw: String) {
    DUE_DATE("dueDate"),
    COMPLETION("completion"),
    ;

    companion object {
        fun of(raw: String): RepeatAnchor = entries.firstOrNull { it.raw == raw } ?: DUE_DATE
    }
}

/**
 * What „Se repetă” edits ([DSRepeatField]), matching the iOS app's `RepeatChoice`: never, or every
 * so many days, weeks, months or years, counted from the due day or from the day it was done.
 */
data class RepeatChoice(
    val frequency: Frequency,
    val every: Int = 1,
    val anchor: RepeatAnchor = frequency.unit?.let(::usualAnchor) ?: RepeatAnchor.DUE_DATE,
) {
    enum class Frequency(val unit: RecurrenceInterval.Unit?) {
        NEVER(null),
        DAY(RecurrenceInterval.Unit.DAY),
        WEEK(RecurrenceInterval.Unit.WEEK),
        MONTH(RecurrenceInterval.Unit.MONTH),
        YEAR(RecurrenceInterval.Unit.YEAR),
    }

    val repeats: Boolean get() = frequency != Frequency.NEVER

    val rule: RecurrenceRule
        get() = frequency.unit?.let { unit ->
            RecurrenceRule.Interval(every.coerceIn(1, upperBound(unit)), unit.raw, anchor.raw)
        } ?: RecurrenceRule.None

    val everyRange: IntRange
        get() = frequency.unit?.let { 1..maxOf(upperBound(it), every) } ?: 1..1

    fun choosing(next: Frequency): RepeatChoice {
        if (next == frequency) return this
        val unit = next.unit ?: return RepeatChoice(Frequency.NEVER, 1, anchor)
        if (!repeats) return RepeatChoice(next)
        return RepeatChoice(next, every.coerceAtMost(upperBound(unit)), anchor)
    }

    companion object {
        val NEVER: RepeatChoice = RepeatChoice(Frequency.NEVER, 1, RepeatAnchor.DUE_DATE)

        private const val YEAR_OF_DAYS = 365
        private const val TWO_YEARS_OF_WEEKS = 104
        private const val TEN_YEARS_OF_MONTHS = 120
        private const val TWENTY_YEARS = 20
        private const val DAYS_DAILY_END = 13
        private const val DAYS_WEEKLY_START = 14
        private const val DAYS_WEEKLY_END = 56
        private const val DAYS_WEEK_STEP = 7
        private const val DAYS_MONTHLY_START = 60
        private const val DAYS_MONTHLY_END = 360
        private const val DAYS_MONTH_STEP = 30
        private const val WEEKS_DIRECT_END = 12
        private const val WEEKS_MONTHLY_START = 16
        private const val WEEKS_YEAR = 52
        private const val WEEKS_FOUR_STEP = 4
        private const val WEEKS_EIGHTEEN_MONTHS = 78
        private const val MONTHS_DIRECT_END = 12
        private const val MONTHS_FIFTEEN = 15
        private const val MONTHS_EIGHTEEN = 18
        private const val MONTHS_TWENTY_ONE = 21
        private const val MONTHS_TWO_YEARS = 24
        private const val MONTHS_THREE_YEARS = 36
        private const val MONTHS_YEAR_STEP = 12

        fun fromRule(rule: RecurrenceRule): RepeatChoice? = when (rule) {
            RecurrenceRule.None -> NEVER
            is RecurrenceRule.Interval -> RecurrenceInterval.Unit.stored(rule.unit)?.let { unit ->
                RepeatChoice(
                    frequency = when (unit) {
                        RecurrenceInterval.Unit.DAY -> Frequency.DAY
                        RecurrenceInterval.Unit.WEEK -> Frequency.WEEK
                        RecurrenceInterval.Unit.MONTH -> Frequency.MONTH
                        RecurrenceInterval.Unit.YEAR -> Frequency.YEAR
                    },
                    every = rule.every,
                    anchor = RepeatAnchor.of(rule.anchor),
                )
            }
            is RecurrenceRule.FixedDates, is RecurrenceRule.Metric,
            is RecurrenceRule.Legal, is RecurrenceRule.Unreadable,
            -> null
        }

        fun usualAnchor(unit: RecurrenceInterval.Unit): RepeatAnchor = when (unit) {
            RecurrenceInterval.Unit.DAY, RecurrenceInterval.Unit.WEEK -> RepeatAnchor.COMPLETION
            RecurrenceInterval.Unit.MONTH, RecurrenceInterval.Unit.YEAR -> RepeatAnchor.DUE_DATE
        }

        fun upperBound(unit: RecurrenceInterval.Unit): Int = when (unit) {
            RecurrenceInterval.Unit.DAY -> YEAR_OF_DAYS
            RecurrenceInterval.Unit.WEEK -> TWO_YEARS_OF_WEEKS
            RecurrenceInterval.Unit.MONTH -> TEN_YEARS_OF_MONTHS
            RecurrenceInterval.Unit.YEAR -> TWENTY_YEARS
        }

        fun ladder(unit: RecurrenceInterval.Unit): List<Int> = when (unit) {
            RecurrenceInterval.Unit.DAY -> (1..DAYS_DAILY_END).toList() +
                (DAYS_WEEKLY_START..DAYS_WEEKLY_END step DAYS_WEEK_STEP).toList() +
                (DAYS_MONTHLY_START..DAYS_MONTHLY_END step DAYS_MONTH_STEP).toList()
            RecurrenceInterval.Unit.WEEK -> (1..WEEKS_DIRECT_END).toList() +
                (WEEKS_MONTHLY_START..WEEKS_YEAR step WEEKS_FOUR_STEP).toList() +
                listOf(WEEKS_EIGHTEEN_MONTHS, TWO_YEARS_OF_WEEKS)
            RecurrenceInterval.Unit.MONTH -> (1..MONTHS_DIRECT_END).toList() +
                listOf(MONTHS_FIFTEEN, MONTHS_EIGHTEEN, MONTHS_TWENTY_ONE, MONTHS_TWO_YEARS) +
                (MONTHS_THREE_YEARS..TEN_YEARS_OF_MONTHS step MONTHS_YEAR_STEP).toList()
            RecurrenceInterval.Unit.YEAR -> (1..TWENTY_YEARS).toList()
        }

        fun stepped(value: Int, up: Boolean, unit: RecurrenceInterval.Unit, range: IntRange): Int {
            val stops = ladder(unit) + listOf(range.first, range.last)
            val next = if (up) stops.filter { it > value }.minOrNull() else stops.filter { it < value }.maxOrNull()
            return (next ?: value).coerceIn(range.first, range.last)
        }
    }
}

/** How a deadline repeats in plain Romanian, matching iOS `RepeatWording`. */
object RepeatWording {
    private const val LEAP_YEAR = 2000

    fun title(frequency: RepeatChoice.Frequency): String = when (frequency) {
        RepeatChoice.Frequency.NEVER -> Word.app("Nu se repetă").written()
        RepeatChoice.Frequency.DAY -> Word.app("Zilnic").written()
        RepeatChoice.Frequency.WEEK -> Word.app("Săptămânal").written()
        RepeatChoice.Frequency.MONTH -> Word.app("Lunar").written()
        RepeatChoice.Frequency.YEAR -> Word.app("Anual").written()
    }

    fun every(count: Int, unit: RecurrenceInterval.Unit): String {
        val n = maxOf(1, count)
        val key = when (unit) {
            RecurrenceInterval.Unit.DAY -> "La fiecare %lld zile"
            RecurrenceInterval.Unit.WEEK -> "La fiecare %lld săptămâni"
            RecurrenceInterval.Unit.MONTH -> "La fiecare %lld luni"
            RecurrenceInterval.Unit.YEAR -> "La fiecare %lld ani"
        }
        return Word.app(key, Word.count(n)).written()
    }

    fun step(count: Int, unit: RecurrenceInterval.Unit): String = when (unit) {
        RecurrenceInterval.Unit.DAY -> DayCount.phrase(count)
        RecurrenceInterval.Unit.WEEK -> CalendarCount.weeks(count)
        RecurrenceInterval.Unit.MONTH -> CalendarCount.months(count)
        RecurrenceInterval.Unit.YEAR -> CalendarCount.years(count)
    }

    val anchors: List<RepeatAnchor> = listOf(RepeatAnchor.DUE_DATE, RepeatAnchor.COMPLETION)

    fun title(anchor: RepeatAnchor): String = when (anchor) {
        RepeatAnchor.DUE_DATE -> Word.app("De la data termenului").written()
        RepeatAnchor.COMPLETION -> Word.app("De la data rezolvării").written()
    }

    fun detail(anchor: RepeatAnchor, every: Int, unit: RecurrenceInterval.Unit): String {
        val duration = step(every, unit)
        val key = when (anchor) {
            RepeatAnchor.DUE_DATE -> "Următorul e la %@ după termen, nu după rezolvare."
            RepeatAnchor.COMPLETION -> "Următorul e la %@ după rezolvare."
        }
        return Word.app(key, Word.text(duration)).written()
    }

    fun sentence(rule: RecurrenceRule): String = Word.app("%@.", Word.text(phrase(rule))).written()

    @Suppress("MaxLineLength") // Romanian String Catalog keys cannot be split without breaking UiWordsTest lookup.
    fun phrase(rule: RecurrenceRule): String = when (rule) {
        RecurrenceRule.None -> Word.app("Nu se repetă").written()
        is RecurrenceRule.Interval -> intervalPhrase(rule)
        is RecurrenceRule.FixedDates -> {
            val days = rule.dates.sortedWith(compareBy({ it.month }, { it.day })).map { md ->
                val day = DosarFormat.dayMonth(CalendarDay(LEAP_YEAR, md.month, md.day))
                Word.app("pe %@", Word.text(day)).written()
            }
            Word.app("În fiecare an, %@", Word.text(AppFieldFormatter.formatList(days))).written()
        }
        is RecurrenceRule.Metric -> metricPhrase(rule)
        is RecurrenceRule.Legal -> when (rule.rule) {
            LEGAL_VEHICLE_ITP ->
                Word.app("Cum cere legea pentru ITP, după vârsta mașinii și cum o folosești").written()
            else -> Word.app("Se repetă").written()
        }
        is RecurrenceRule.Unreadable -> Word.app(
            "Se repetă după o regulă pe care o știe o versiune mai nouă a aplicației. Actualizează aplicația ca s-o vezi",
        ).written()
    }

    private fun intervalPhrase(rule: RecurrenceRule.Interval): String {
        val unit = RecurrenceInterval.Unit.stored(rule.unit) ?: return Word.app("Se repetă").written()
        val often = every(rule.every, unit)
        val key = when (RepeatAnchor.of(rule.anchor)) {
            RepeatAnchor.DUE_DATE -> "%@, de la data termenului"
            RepeatAnchor.COMPLETION -> "%@, de la data rezolvării"
        }
        return Word.app(key, Word.text(often)).written()
    }

    private fun metricPhrase(rule: RecurrenceRule.Metric): String {
        val unit = MeasurementUnit.of(rule.unit)
        val counter = UnitWording.written(rule.every, unit, 0, 0)
        val fbEvery = rule.fallbackEvery
        val fbUnit = rule.fallbackUnit?.let(RecurrenceInterval.Unit::stored)
        return if (fbEvery == null || fbUnit == null) {
            Word.app("La fiecare %@", Word.text(counter)).written()
        } else {
            val often = every(fbEvery, fbUnit).replaceFirstChar { it.lowercase() }
            Word.app("La fiecare %@ sau %@, ce vine mai întâi", Word.text(counter), Word.text(often)).written()
        }
    }

    private const val LEGAL_VEHICLE_ITP = "vehicleITP"
}

/** „Se repetă” editor control over [RepeatChoice], matching iOS `DSRepeatField`. */
@Composable
fun DSRepeatField(
    choice: RepeatChoice,
    onChoiceChange: (RepeatChoice) -> Unit,
    modifier: Modifier = Modifier,
    title: String = Word.app("Se repetă").written(),
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSChoiceField(
            title = title,
            options = RepeatChoice.Frequency.entries,
            optionTitle = RepeatWording::title,
            selection = choice.frequency,
            onChoose = { freq -> freq?.let { onChoiceChange(choice.choosing(it)) } },
        )
        val unit = choice.frequency.unit
        DSAnimatedVisibility(visible = unit != null, edge = DSEdge.TOP) {
            if (unit != null) {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                    DSStepsStepper(
                        value = choice.every,
                        onValueChange = { onChoiceChange(choice.copy(every = it)) },
                        range = choice.everyRange,
                        unit = unit,
                        label = Word.app("Cât de des").written(),
                        valueText = RepeatWording.every(choice.every, unit),
                    )
                    DSHairline()
                    RepeatWording.anchors.forEach { anchor ->
                        DSCheckRow(
                            title = RepeatWording.title(anchor),
                            subtitle = RepeatWording.detail(anchor, choice.every, unit),
                            isOn = choice.anchor == anchor,
                            isRadio = true,
                            onToggle = { onChoiceChange(choice.copy(anchor = anchor)) },
                        )
                    }
                }
            }
        }
    }
}

/** „Ora amintirii”: general Settings time or a deadline's own minute of day. */
@Composable
fun DSReminderTimeField(
    minuteOfDay: Int?,
    onMinuteChange: (Int?) -> Unit,
    usualMinuteOfDay: Int,
    modifier: Modifier = Modifier,
    startsCollapsed: Boolean = false,
) {
    var isOpen by remember(minuteOfDay != null) { mutableStateOf(!startsCollapsed || minuteOfDay != null) }
    var pickingTime by remember { mutableStateOf(false) }
    val usualTime = DosarFormat.time(usualMinuteOfDay)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        if (!isOpen && minuteOfDay == null) {
            DSListRow(
                title = Word.app("Ora amintirii").written(),
                subtitle = Word.app("Ora obișnuită (%@)", Word.text(usualTime)).written(),
                symbol = DSSymbol.SOON,
                modifier = Modifier.clickable(role = Role.Button) { isOpen = true },
                trailing = {
                    DSText(Word.app("Schimbă").written(), DSTextStyle.SUBHEADLINE, color = DS.colors.accent)
                },
            )
        } else {
            DSText(Word.app("Ora amintirii").written(), DSTextStyle.CAPTION, color = DS.colors.secondaryLabel)
            DSCheckRow(
                title = Word.app("Ora obișnuită (%@)", Word.text(usualTime)).written(),
                subtitle = Word.app("Cea din Setări. Dacă o schimbi acolo, se schimbă și aici.").written(),
                isOn = minuteOfDay == null,
                isRadio = true,
                onToggle = { onMinuteChange(null) },
            )
            DSCheckRow(
                title = Word.app("Altă oră").written(),
                isOn = minuteOfDay != null,
                isRadio = true,
                onToggle = { if (minuteOfDay == null) onMinuteChange(usualMinuteOfDay) },
            ) {
                val activeMinute = minuteOfDay ?: usualMinuteOfDay
                DSListRow(
                    title = Word.app("Ora").written(),
                    modifier = Modifier.clickable(role = Role.Button) { pickingTime = true },
                    trailing = { DSRowValue(DosarFormat.time(activeMinute)) },
                )
            }
        }
    }

    DSSheet(visible = pickingTime, onDismissRequest = { pickingTime = false }) {
        ReminderTimePickerSheet(
            initialMinute = minuteOfDay ?: usualMinuteOfDay,
            onConfirm = { chosen ->
                pickingTime = false
                onMinuteChange(chosen)
            },
            onCancel = { pickingTime = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimePickerSheet(
    initialMinute: Int,
    onConfirm: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val clamped = ReminderClock.clamped(initialMinute)
    val state = rememberTimePickerState(
        initialHour = clamped / MINUTES_IN_HOUR,
        initialMinute = clamped % MINUTES_IN_HOUR,
        is24Hour = true,
    )
    Column(
        modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSText(Word.app("Ora amintirii").written(), DSTextStyle.HEADLINE, Modifier.fillMaxWidth())
        TimePicker(state = state)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            Box(Modifier.weight(1f)) { DSSecondaryButton(Word.app("Renunță").written(), onClick = onCancel) }
            Box(Modifier.weight(1f)) {
                DSPrimaryButton(Word.app("Salvează").written(), onClick = {
                    onConfirm(state.hour * MINUTES_IN_HOUR + state.minute)
                })
            }
        }
    }
}

private const val MINUTES_IN_HOUR = 60
