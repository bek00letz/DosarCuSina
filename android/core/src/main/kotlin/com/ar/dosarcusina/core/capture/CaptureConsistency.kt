package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import java.time.Instant
import kotlin.math.min

private const val PRINTED_MIN_YEAR = 1900
private const val PRINTED_MAX_YEAR = 2200
private const val MAX_SHIFT_MONTHS = (PRINTED_MAX_YEAR - PRINTED_MIN_YEAR + 1) * 12
private const val MONTHS_PER_YEAR = 12
private const val YEAR_ORDINAL = 372
private const val MONTH_ORDINAL = 31
private const val CENTURY = 100
private const val MAX_TWO_DIGIT = 99
private const val FALLBACK_BACK_YEARS = -80
private const val FALLBACK_AHEAD_YEARS = 20

internal val CalendarDay.Companion.PRINTED_YEAR_MIN: Int get() = PRINTED_MIN_YEAR
internal val CalendarDay.Companion.PRINTED_YEAR_MAX: Int get() = PRINTED_MAX_YEAR

fun printedCalendarDay(year: Int, month: Int, day: Int): CalendarDay? =
    if (year in PRINTED_MIN_YEAR..PRINTED_MAX_YEAR) CalendarDay.valid(year, month, day) else null

fun CalendarDay.printedAddingMonths(months: Int): CalendarDay? {
    if (months !in -MAX_SHIFT_MONTHS..MAX_SHIFT_MONTHS) return null
    val shifted = addingMonths(months)
    return shifted.takeIf { it.year in PRINTED_MIN_YEAR..PRINTED_MAX_YEAR }
}

/** The days a date can plausibly fall on, inclusive. */
data class DateWindow(val earliest: CalendarDay, val latest: CalendarDay) {
    operator fun contains(day: CalendarDay): Boolean = earliest <= day && day <= latest

    fun resolveTwoDigitYear(yy: Int, month: Int, day: Int): CalendarDay? {
        if (yy !in 0..MAX_TWO_DIGIT) return null
        val earliestCentury = earliest.year / CENTURY
        val latestCentury = latest.year / CENTURY
        val centuries = listOf(earliestCentury, latestCentury, earliestCentury - 1, latestCentury + 1)
            .distinct().sorted()
        val candidates = centuries.mapNotNull { c -> printedCalendarDay(c * CENTURY + yy, month, day) }
        val inside = candidates.filter { it in this }.maxOrNull()
        return inside ?: candidates.minByOrNull { distance(it) }
    }

    private fun distance(day: CalendarDay): Int {
        fun ordinal(v: CalendarDay): Int = v.year * YEAR_ORDINAL + v.month * MONTH_ORDINAL + v.day
        return when {
            day < earliest -> ordinal(earliest) - ordinal(day)
            day > latest -> ordinal(day) - ordinal(latest)
            else -> 0
        }
    }

    companion object {
        val aroundToday: DateWindow get() = around(DosarCalendar.today())

        fun around(today: CalendarDay): DateWindow {
            val from = today.printedAddingMonths(FALLBACK_BACK_YEARS * MONTHS_PER_YEAR) ?: today
            val to = today.printedAddingMonths(FALLBACK_AHEAD_YEARS * MONTHS_PER_YEAR) ?: today
            return DateWindow(earliest = from, latest = to)
        }
    }
}

/** Checks a document's dates against each other once every tier has run. */
object CaptureConsistency {
    const val DISPUTED = 0.5
    private const val CNP_DERIVED_CONFIDENCE = 0.97

    fun rules(kind: CaptureDocumentKind): List<ConsistencyRule> {
        val catalog = CaptureCatalog.builtIn
        val agreements = catalog.identityTemplates
            .filter { it.kind == kind }
            .flatMap { it.agreements }
            .distinct()
        val extra = if (kind == CaptureDocumentKind.CONTRACT) catalog.contractRules else emptyList()
        return catalog.generalRules + agreements + extra
    }

    fun window(forKey: String, kind: CaptureDocumentKind, today: CalendarDay): DateWindow {
        for (rule in rules(kind)) {
            if (rule is ConsistencyRule.Within && rule.field == forKey) {
                rule.window.resolved(today)?.let { return it }
            }
        }
        return DateWindow.around(today)
    }

    fun isPlausible(day: CalendarDay, forKey: String, kind: CaptureDocumentKind, today: CalendarDay): Boolean {
        for (rule in rules(kind)) {
            if (rule is ConsistencyRule.Within && rule.field == forKey) {
                rule.window.resolved(today)?.let { return day in it }
            }
        }
        return true
    }

    fun plausible(fields: List<CaptureField>, kind: CaptureDocumentKind, today: CalendarDay): List<CaptureField> {
        var result = fields
        for (rule in rules(kind).filterIsInstance<ConsistencyRule.Within>()) {
            val resolved = rule.window.resolved(today) ?: continue
            result = result.mapNotNull { field ->
                val day = field.value.day
                if (field.key == rule.field && day != null && day !in resolved) {
                    when (rule.outside) {
                        ConsistencyOutcome.DROP -> null
                        ConsistencyOutcome.VERIFY -> field.copy(confidence = min(field.confidence, DISPUTED))
                    }
                } else {
                    field
                }
            }
        }
        return result
    }

    fun resolve(
        fields: List<CaptureField>,
        kind: CaptureDocumentKind,
        today: CalendarDay,
    ): Pair<List<CaptureField>, List<String>> {
        val checked = plausible(fields, kind, today)
        val dropped = fields.map { it.key }.filter { k -> checked.none { it.key == k } }.toMutableList()
        val current = preferPersonalNumberBirthDate(checked).toMutableList()

        fun drop(key: String) {
            current.removeAll { it.key == key }
            dropped.add(key)
        }

        fun settle(subject: CaptureField, anchor: CaptureField) {
            if (trust(subject) > trust(anchor)) {
                drop(anchor.key)
            } else {
                if (trust(subject) == trust(anchor) && anchor.tier != CaptureTier.DETERMINISTIC) {
                    val idx = current.indexOfFirst { it.key == anchor.key }
                    if (idx >= 0) {
                        current[idx] = anchor.copy(confidence = min(anchor.confidence, DISPUTED))
                    }
                }
                drop(subject.key)
            }
        }

        for (rule in rules(kind)) {
            applyRule(rule, current, today, ::drop, ::settle)
        }
        return current to dropped
    }

    private fun applyRule(
        rule: ConsistencyRule,
        current: List<CaptureField>,
        today: CalendarDay,
        drop: (String) -> Unit,
        settle: (CaptureField, CaptureField) -> Unit,
    ) {
        fun find(key: String): CaptureField? = current.firstOrNull { it.key == key }
        when (rule) {
            is ConsistencyRule.Differs -> {
                val subject = find(rule.field)
                val anchor = find(rule.anchor)
                if (subject?.value?.day != null && subject.value.day == anchor?.value?.day && anchor != null) {
                    settle(subject, anchor)
                }
            }
            is ConsistencyRule.NotInFuture -> {
                val day = find(rule.field)?.value?.day
                if (day != null && day > today) drop(rule.field)
            }
            is ConsistencyRule.AtLeastYearsAfter -> checkYearsAfter(
                find(rule.field), find(rule.anchor), rule.years, settle,
            )
            is ConsistencyRule.After -> checkAfter(find(rule.field), find(rule.anchor), settle)
            is ConsistencyRule.Within -> Unit
        }
    }

    private fun checkYearsAfter(
        subject: CaptureField?,
        anchor: CaptureField?,
        years: Int,
        settle: (CaptureField, CaptureField) -> Unit,
    ) {
        val day = subject?.value?.day ?: return
        val earliest = anchor?.value?.day?.printedAddingMonths(years * MONTHS_PER_YEAR) ?: return
        if (day < earliest) settle(subject, anchor)
    }

    private fun checkAfter(
        subject: CaptureField?,
        anchor: CaptureField?,
        settle: (CaptureField, CaptureField) -> Unit,
    ) {
        val day = subject?.value?.day ?: return
        val start = anchor?.value?.day ?: return
        if (day <= start) settle(subject, anchor)
    }

    fun trust(field: CaptureField): ReadingArbiter.Standing = ReadingArbiter.standing(field)

    fun preferPersonalNumberBirthDate(fields: List<CaptureField>): List<CaptureField> {
        val cnpField = fields.firstOrNull { it.key == CaptureFieldKeys.PERSONAL_NUMBER } ?: return fields
        val cnp = cnpField.value.text ?: return fields
        if (!RomanianFieldExtractor.isValidCNP(cnp)) return fields
        val birth = RomanianFieldExtractor.birthDate(fromCNP = cnp) ?: return fields
        val derived = CaptureField(
            key = CaptureFieldKeys.BIRTH_DATE,
            value = CaptureValue.Day(birth),
            confidence = CNP_DERIVED_CONFIDENCE,
            sourceText = cnpField.sourceText,
            tier = CaptureTier.DETERMINISTIC,
        )
        val index = fields.indexOfFirst { it.key == CaptureFieldKeys.BIRTH_DATE }
        if (index < 0) return fields + derived
        val existing = fields[index]
        val keepExisting = trust(existing) == ReadingArbiter.Standing.MACHINE_READABLE_ZONE ||
            (existing.value == derived.value && existing.tier == CaptureTier.DETERMINISTIC)
        if (keepExisting) return fields
        return fields.toMutableList().apply { this[index] = derived }
    }

    fun referenceDay(instant: Instant): CalendarDay = DosarCalendar.day(instant)
}
