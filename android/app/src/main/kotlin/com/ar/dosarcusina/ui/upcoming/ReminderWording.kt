package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.Word
import java.time.Instant
import java.time.ZoneId

/**
 * The reminder presets offered when editing a deadline: each lead day choice toggled on or off,
 * matching iOS `ReminderPresets`.
 */
object ReminderPreset {
    private const val ONE_WEEK = 7
    private const val TWO_WEEKS = 14
    private const val ONE_MONTH = 30
    private const val THREE_MONTHS = 90
    private const val SIX_MONTHS = 180
    private const val MIN_CUSTOM_DAY = 1
    private const val MAX_CUSTOM_DAY = 365

    /** Standard lead day presets in descending order (longest first, then 0 for the due day). */
    val PRESET_DAYS: List<Int> = listOf(SIX_MONTHS, THREE_MONTHS, ONE_MONTH, TWO_WEEKS, ONE_WEEK, 1, 0)

    /** Preset rows including any custom lead days the deadline currently carries. */
    fun rows(selectedDays: List<Int>): List<Int> {
        val custom = selectedDays.filter { it > 0 && it !in PRESET_DAYS }
        val all = (PRESET_DAYS + custom).distinct()
        return all.sortedDescending()
    }

    /** Toggles [day] in [current], keeping descending unique lead days. */
    fun toggling(day: Int, current: List<Int>): List<Int> =
        if (day in current) current.filterNot { it == day }
        else (current + day).distinct().sortedDescending()

    /** Any custom positive days outside [PRESET_DAYS]. */
    fun customDays(selectedDays: List<Int>): List<Int> =
        selectedDays.filter { it > 0 && it !in PRESET_DAYS }.sortedDescending()

    /** Allowed custom lead day bounds when picking „Altă zi”. */
    val customRange: IntRange = MIN_CUSTOM_DAY..MAX_CUSTOM_DAY
}

/**
 * Human-readable Romanian sentences for a deadline's reminder schedule and time,
 * matching iOS `ReminderWording`.
 */
object ReminderWording {
    /**
     * One lead day row title: „În ziua termenului” for 0, or „Cu … înainte”. A deadline known only by
     * its month ([precision]) is reminded from its month's first day: „În prima zi a lunii”.
     */
    fun rowTitle(day: Int, precision: DuePrecision = DuePrecision.DAY): String = when {
        day != 0 -> Word.app("Cu %@ înainte", Word.text(DurationWording.lead(day))).written()
        precision == DuePrecision.MONTH -> Word.app("În prima zi a lunii").written()
        else -> Word.app("În ziua termenului").written()
    }

    /** Short lead phrase inside a sentence: „7 zile”, „o lună”, or „în ziua termenului”. */
    fun leadPhrase(day: Int, precision: DuePrecision = DuePrecision.DAY): String = when {
        day != 0 -> DurationWording.lead(day)
        precision == DuePrecision.MONTH -> Word.app("în prima zi a lunii").written()
        else -> Word.app("în ziua termenului").written()
    }

    /**
     * Comma/și list of reminder leads: „o lună și 7 zile înainte și în ziua termenului”; for a deadline
     * known only by its month, „7 zile înainte de începutul lunii și în prima ei zi”.
     */
    fun summary(leadDays: List<Int>, precision: DuePrecision = DuePrecision.DAY): String {
        val sorted = leadDays.distinct().sortedDescending()
        val before = sorted.filter { it > 0 }.map { DurationWording.lead(it) }
        val hasOnDay = 0 in sorted
        val list = Word.text(AppFieldFormatter.formatList(before))
        val byMonth = precision == DuePrecision.MONTH
        return when {
            before.isEmpty() && hasOnDay -> rowTitle(0, precision)
            before.isEmpty() -> Word.app("Nu te anunț dinainte").written()
            byMonth && hasOnDay -> Word.app("%@ înainte de începutul lunii și în prima ei zi", list).written()
            byMonth -> Word.app("%@ înainte de începutul lunii", list).written()
            hasOnDay -> Word.app("%@ înainte și în ziua termenului", list).written()
            else -> Word.app("%@ înainte", list).written()
        }
    }

    /** Full sentence for a deadline's reminders and time of day, its day known with [precision]. */
    fun sentence(
        profile: ReminderProfile,
        ownMinuteOfDay: Int?,
        usualMinuteOfDay: Int,
        precision: DuePrecision = DuePrecision.DAY,
    ): String {
        val leadsText = summary(profile.leadDays, precision)
        val hasReminders = profile.leadDays.isNotEmpty()
        val followUp = followUpNote(profile)
        val main = if (!hasReminders) {
            leadsText
        } else {
            val timePart = timeLabel(ownMinuteOfDay, usualMinuteOfDay)
            if (ownMinuteOfDay == null) {
                Word.app(
                    "Îți amintesc %@, la ora obișnuită (%@)",
                    Word.text(leadsText.lowercase()),
                    Word.text(timePart),
                ).written()
            } else {
                Word.app("Îți amintesc %@, la %@", Word.text(leadsText.lowercase()), Word.text(timePart))
                    .written()
            }
        }
        return if (followUp != null) "$main. $followUp" else "$main."
    }

    /** Just the time portion shown on edit/detail rows: „Ora obișnuită (09:00)” or „08:30”. */
    fun time(ownMinuteOfDay: Int?, usualMinuteOfDay: Int): String =
        if (ownMinuteOfDay == null) {
            Word.app("Ora obișnuită (%@)", Word.text(DosarFormat.time(usualMinuteOfDay))).written()
        } else {
            DosarFormat.time(ownMinuteOfDay)
        }

    /** Note when a reminder's chosen time falls inside the spring-forward clock jump within a year. */
    fun springForward(
        minuteOfDay: Int,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): String? {
        val skipped = ReminderClock.springForward(minuteOfDay, now, zone) ?: return null
        return Word.app(
            "Pe %@, când se trece la ora de vară, îți amintesc la %@.",
            Word.text(DosarFormat.dayMonth(skipped.day)),
            Word.text(DosarFormat.time(skipped.remindsAt)),
        ).written()
    }

    /** Optional follow-up note when the reminder repeats one day after the deadline. */
    fun followUpNote(profile: ReminderProfile): String? =
        if (profile.followUpAfterLapse) Word.app("Amintește-mi și a doua zi după termen").written() else null

    private fun timeLabel(ownMinuteOfDay: Int?, usualMinuteOfDay: Int): String =
        DosarFormat.time(ownMinuteOfDay ?: usualMinuteOfDay)
}
