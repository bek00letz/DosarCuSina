package com.ar.dosarcusina.ui.locks

/**
 * How long the app was away, for the unlock session ([UnlockSession]): counted on [clock], a clock
 * the phone's settings don't move, from the moment the app [left] the front until it [cameBack].
 *
 * Time in a picker the app opened and waits on (the camera, photos, files, contacts, a permission)
 * isn't time away, as on the iPhone, where pickers open inside the app: up to [PICKER_GRACE_MILLIS],
 * once per opening, and never once the screen went off meanwhile. Past that, the whole stay counts.
 * A screen going off that Android tells the app of only once it is back ([screenOff]) still counts.
 */
class AwayTime(private val clock: () -> Long) {
    private var leftAt: Long? = null

    /** When a picker the app opened and still waits on was opened ([pickerOpened]), else none. */
    private var pickerOpenedAt: Long? = null

    /** The screen went off since the app left the front ([screenOff]). */
    private var screenWentOff = false

    /**
     * When the app came back from a stay of a minute or more that a picker alone excused, until the
     * app next leaves: a screen going off that Android tells of late belongs to that stay ([screenOff]).
     */
    private var excusedBackAt: Long? = null

    /** The app left the front. A second call before it came back keeps the first moment. */
    fun left() {
        if (leftAt == null) leftAt = clock()
        excusedBackAt = null
    }

    /**
     * The app is back in front: whether it was away long enough to close the session ([AWAY_GRACE_MILLIS],
     * or [PICKER_GRACE_MILLIS] for a stay in a picker). False when it never left. A picker's stay is
     * settled here, once.
     */
    fun cameBack(): Boolean {
        val since = leftAt ?: return false
        val inPicker = pickerOpenedAt != null && !screenWentOff
        leftAt = null
        pickerOpenedAt = null
        screenWentOff = false
        val stay = clock() - since
        val allowed = if (inPicker) maxOf(PICKER_GRACE_MILLIS, AWAY_GRACE_MILLIS) else AWAY_GRACE_MILLIS
        excusedBackAt = clock().takeIf { inPicker && stay in AWAY_GRACE_MILLIS until allowed }
        return stay >= allowed
    }

    /** Forgets a stay away: the session was closed by hand, or the phone's lock just said yes. */
    fun forget() {
        leftAt = null
        pickerOpenedAt = null
        screenWentOff = false
        excusedBackAt = null
    }

    /**
     * A picker the app opened and will wait on has started. A second one opened while the first is still
     * waited on keeps the first one's start, so the limit holds for the whole stay.
     */
    fun pickerOpened() {
        if (pickerOpenedAt == null) pickerOpenedAt = clock()
    }

    /**
     * The picker answered. With the app in front its time is settled; while the app is still away (an
     * answer may arrive before the app is back in front) it stays for [cameBack].
     */
    fun pickerAnswered() {
        if (leftAt == null) pickerOpenedAt = null
    }

    /**
     * The screen went off: the stay away counts in full, whatever was open. Whether that closes the
     * session now, for a stay already settled.
     *
     * Since Android 14 an app waiting behind a picker can be held as cached, and is told of the screen
     * going off only as it comes back, after [cameBack] settled the stay. So word of it with the app in
     * front and the screen on ([screenIsOn]), within [LATE_SCREEN_OFF_MILLIS] of a return that a
     * picker alone excused, belongs to that stay: it closes the session then.
     */
    fun screenOff(screenIsOn: Boolean): Boolean {
        if (leftAt != null) {
            screenWentOff = true
            return false
        }
        val backAt = excusedBackAt
        excusedBackAt = null
        return screenIsOn && backAt != null && clock() - backAt <= LATE_SCREEN_OFF_MILLIS
    }

    companion object {
        /** One minute away before the session closes, matching iOS `BiometricVaultManager`. */
        const val AWAY_GRACE_MILLIS: Long = 60_000L

        /**
         * The longest stay in a picker the app opened that isn't counted as time away: five minutes,
         * enough to find a file or take a photo; longer, and the person has likely gone elsewhere.
         */
        const val PICKER_GRACE_MILLIS: Long = 5 * 60_000L

        /**
         * How soon after the app is back a screen going off is still word held back from the stay
         * ([screenOff]): Android hands a cached app what it held as the app starts, within moments.
         * Later, the screen went off with the app in front, which isn't time away.
         */
        const val LATE_SCREEN_OFF_MILLIS: Long = 5_000L
    }
}
