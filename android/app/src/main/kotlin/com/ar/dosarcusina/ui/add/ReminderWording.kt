@file:Suppress("MatchingDeclarationName") // ReminderPreset and ReminderWording live together.

package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.core.attention.DueDate
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.CalendarCount
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.Word

private const val DAYS_DUE_DAY = 0
private const val DAYS_ONE_DAY = 1
private const val DAYS_ONE_WEEK = 7
private const val DAYS_TWO_WEEKS = 14
private const val DAYS_ONE_MONTH = 30
private const val DAYS_TWO_MONTHS = 60

/**
 * Simple lead-day presets for „Când te anunț”, matching iOS `ReminderPreset`.
 */
enum class ReminderPreset(val days: Int) {
    DUE_DAY(DAYS_DUE_DAY),
    ONE_DAY(DAYS_ONE_DAY),
    ONE_WEEK(DAYS_ONE_WEEK),
    TWO_WEEKS(DAYS_TWO_WEEKS),
    ONE_MONTH(DAYS_ONE_MONTH),
    TWO_MONTHS(DAYS_TWO_MONTHS),
    ;

    companion object {
        /** Offered lead-day rows, largest first, preserving any custom leads in [leadDays]. */
        fun rows(leadDays: List<Int>): List<Int> =
            (entries.map { it.days } + leadDays).distinct().sortedDescending()

        /** Returns [leadDays] with [days] toggled on or off, sorted largest first. */
        fun toggling(days: Int, leadDays: List<Int>): List<Int> {
            val next = leadDays.toMutableSet()
            if (!next.add(days)) next.remove(days)
            return next.sortedDescending()
        }
    }
}

/**
 * Plain Romanian wording for reminder schedules, matching iOS `ReminderWording`.
 */
object ReminderWording {
    /**
     * The day a profile's leads count back from, as the person reads it: the due day, for a document
     * with a travel cut-off (a passport) the last day it is good for travel, and for a deadline known
     * only by its month (a first-aid kit) the month's first day.
     */
    enum class Anchor {
        DUE_DAY,
        TRAVEL_CUTOFF,
        MONTH_START,
        ;

        companion object {
            fun of(profile: ReminderProfile): Anchor = when {
                profile.hasTravelCutoff -> TRAVEL_CUTOFF
                profile.duePrecision == DuePrecision.MONTH -> MONTH_START
                else -> DUE_DAY
            }
        }
    }

    fun phrase(days: Int): String = DurationWording.lead(days)

    fun rowTitle(days: Int, anchor: Anchor): String {
        if (days != 0) {
            return Word.app("Cu %@ înainte", Word.text(phrase(days))).written()
        }
        return when (anchor) {
            Anchor.DUE_DAY -> Word.app("În ziua termenului").written()
            Anchor.TRAVEL_CUTOFF -> Word.app("În ultima zi bună de călătorit").written()
            Anchor.MONTH_START -> Word.app("În prima zi a lunii").written()
        }
    }

    fun sentence(profile: ReminderProfile): String {
        val whenText = whenPhrase(profile)
            ?: return Word.app("Nu te anunț dinainte.").written()
        return Word.app("Te anunț %@.", Word.text(whenText)).written()
    }

    val alreadyLate: String
        get() = Word.app("Data a trecut, așa că termenul apare de acum în Urmează.").written()

    fun travelLine(expiring: CalendarDay, profile: ReminderProfile, today: CalendarDay): String? {
        val cutoff = profile.urgencyRule.travelCutoff(expiring) ?: return null
        val date = DueWording.date(DueDate.of(cutoff, today))
        return if (cutoff < today) {
            Word.app("A fost bun de călătorit până pe %@.", Word.text(date)).written()
        } else {
            Word.app("Bun de călătorit până pe %@.", Word.text(date)).written()
        }
    }

    fun expiryLine(
        day: CalendarDay,
        profile: ReminderProfile,
        today: CalendarDay,
        validityMonths: Int? = null,
    ): String {
        val passed = day < today
        val opening = when {
            validityMonths != null -> validityOpening(day, validityMonths, today)
            // Known only by its month (a first-aid kit): „Expiră în mai 2028.”
            profile.duePrecision == DuePrecision.MONTH -> {
                val month = DueWording.date(DueDate.of(day, today, DuePrecision.MONTH))
                if (passed) {
                    Word.app("A expirat în %@.", Word.text(month)).written()
                } else {
                    Word.app("Expiră în %@.", Word.text(month)).written()
                }
            }
            else -> {
                val date = DueWording.date(DueDate.of(day, today))
                if (passed) {
                    Word.app("A expirat pe %@.", Word.text(date)).written()
                } else {
                    Word.app("Expiră pe %@.", Word.text(date)).written()
                }
            }
        }
        val tail = if (passed) alreadyLate else sentence(profile)
        return listOfNotNull(opening, travelLine(day, profile, today), tail).joinToString(" ")
    }

    fun validityOpening(day: CalendarDay, months: Int, today: CalendarDay): String {
        val date = DueWording.date(DueDate.of(day, today))
        val after = CalendarCount.months(months)
        return if (day < today) {
            Word.app(
                "A fost valabil până pe %@, la %@ de la eliberare.",
                Word.text(date),
                Word.text(after),
            ).written()
        } else {
            Word.app(
                "E valabil până pe %@, la %@ de la eliberare.",
                Word.text(date),
                Word.text(after),
            ).written()
        }
    }

    private fun whenPhrase(profile: ReminderProfile): String? {
        val before = profile.leadDays.filter { it > 0 }.sortedDescending().map {
            Word.app("cu %@", Word.text(phrase(it))).written()
        }
        val onTheDay = 0 in profile.leadDays
        val anchor = Anchor.of(profile)
        return if (before.isEmpty()) {
            if (!onTheDay) {
                null
            } else {
                when (anchor) {
                    Anchor.DUE_DAY -> Word.app("în ziua termenului").written()
                    Anchor.TRAVEL_CUTOFF -> Word.app("în ultima zi bună de călătorit").written()
                    Anchor.MONTH_START -> Word.app("în prima zi a lunii").written()
                }
            }
        } else {
            val list = AppFieldFormatter.formatList(before)
            when (anchor) {
                Anchor.DUE_DAY -> if (onTheDay) {
                    Word.app("%@ înainte și în ziua termenului", Word.text(list)).written()
                } else {
                    Word.app("%@ înainte", Word.text(list)).written()
                }
                Anchor.TRAVEL_CUTOFF -> if (onTheDay) {
                    Word.app("%@ înainte de ultima zi bună de călătorit și în ziua aceea", Word.text(list)).written()
                } else {
                    Word.app("%@ înainte de ultima zi bună de călătorit", Word.text(list)).written()
                }
                Anchor.MONTH_START -> if (onTheDay) {
                    Word.app("%@ înainte de începutul lunii și în prima ei zi", Word.text(list)).written()
                } else {
                    Word.app("%@ înainte de începutul lunii", Word.text(list)).written()
                }
            }
        }
    }
}
