package com.ar.dosarcusina.core.reminders

import com.ar.dosarcusina.core.wording.Word

/**
 * A reminder's buttons, as the iOS app's `ReminderActions`: „Amână 3 zile” brings the deadline
 * back [SNOOZE_DAYS] days later. The one definition the notification's button, its receiver and
 * the action it starts read; the button's words name the same number of days.
 */
object ReminderActions {
    /** How many days a reminder's „Amână” moves its deadline: `ReminderActions.snoozeDays`. */
    const val SNOOZE_DAYS: Int = 3

    /** The snooze button's words, which say [SNOOZE_DAYS]. */
    val snoozeTitle: String get() = Word.app("Amână 3 zile").written()
}
