package com.ar.dosarcusina.core.urgency

import com.ar.dosarcusina.core.values.CalendarDay

/**
 * How exactly a deadline's day is known, as the iOS app's `DuePrecision` (ios/Shared/DuePrecision.swift):
 * the day itself, or only its month and year (a car's first-aid kit and extinguisher print
 * „EXP 05/2028”). Declared by the kind of deadline, never by a date (the blueprint's `duePrecision`),
 * and read wherever its day is picked, written or reminded about: a month-only deadline is picked as a
 * month and a year, stored as the month's last day (good through it), written as „mai 2028”, reminds
 * from the month's first day and is late only once its last day has passed ([UrgencyRule.duePrecision]).
 */
enum class DuePrecision(val stored: String) {
    /** A day: „7 noiembrie 2027”. */
    DAY("day"),

    /** A month and a year: „noiembrie 2027”. */
    MONTH("month"),
    ;

    /**
     * The day a day picked with this precision is stored as: the month's last day for a month
     * ([CalendarDay.lastDayOfMonth]), the day itself otherwise.
     */
    fun storedDay(day: CalendarDay): CalendarDay = when (this) {
        DAY -> day
        MONTH -> day.lastDayOfMonth
    }

    /**
     * The day reminders count back from, for a deadline due on [due]: the month's first day for a
     * month, so its reminders come before the month starts and as it starts; the day itself
     * otherwise. A day typed before the precision was declared stays as stored and reminds from its
     * own month's first day, never later.
     */
    fun reminderAnchor(due: CalendarDay): CalendarDay = when (this) {
        DAY -> due
        MONTH -> due.firstDayOfMonth
    }

    /**
     * Whether a day picked with this precision is still ahead on [today], for a deadline that goes on
     * from it (a new kit's expiry): a day after today, or a month that isn't over yet, today's own
     * included, through its last day.
     */
    fun isAhead(day: CalendarDay, today: CalendarDay): Boolean = when (this) {
        DAY -> day > today
        MONTH -> day.firstDayOfMonth >= today.firstDayOfMonth
    }

    /**
     * Whether [old], picked again with this precision as [new], is the same choice: for a month, the
     * same month and year. A picker that hands back the month already chosen leaves a day typed
     * before as it was, never moved to the month's end.
     */
    fun isSame(old: CalendarDay, new: CalendarDay): Boolean = when (this) {
        DAY -> old == new
        MONTH -> old.year == new.year && old.month == new.month
    }

    companion object {
        /**
         * A stored value: an unknown one (from a newer build), or none, reads as a day, which shows and
         * reminds as before.
         */
        fun stored(raw: String?): DuePrecision = entries.firstOrNull { it.stored == raw } ?: DAY
    }
}
