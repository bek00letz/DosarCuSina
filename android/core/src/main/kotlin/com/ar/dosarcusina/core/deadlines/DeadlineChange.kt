package com.ar.dosarcusina.core.deadlines

/**
 * What a change to a deadline does, as far as its category's lock is concerned: the one rule every
 * way in reads (Urmează, the deadline's page, the reminder's buttons, the widget's „Gata”), as the
 * iPhone app's `DeadlineChange` (ios/Shared/DeadlineChange.swift).
 *
 * For a locked category, closing a deadline („Am rezolvat”, „Gata”) asks to unlock first, wherever it
 * starts; snoozing („Amână”) asks nothing, even from the lock screen, since it only moves a reminder
 * and shows nothing of the section. A surface that can't ask (a widget, in the background) doesn't
 * close such a deadline: it leaves it for the app.
 */
enum class DeadlineChange {
    /** „Am rezolvat”, „Gata”: the cycle closes. */
    CLOSE,

    /** „Amână”: the reminder comes back later; nothing else changes. */
    SNOOZE,
    ;

    /** Whether this change asks to unlock before it is made, for a deadline whose category is locked or not. */
    fun asksToUnlock(inLockedCategory: Boolean): Boolean = when (this) {
        CLOSE -> inLockedCategory
        SNOOZE -> false
    }
}
