package com.ar.dosarcusina.ui.locks

/**
 * How long the app was away, for the unlock session ([UnlockSession]): counted on [clock], a clock
 * the phone's settings don't move, from the moment the app [left] the front until it [cameBack].
 *
 * Time in a picker the app opened and waits on (the camera, photos, files, contacts, a permission)
 * isn't time away, as on the iPhone, where pickers open inside the app: up to [PICKER_GRACE_MILLIS],
 * once per opening, and never once the screen went off meanwhile. Past that, the whole stay counts.
 */
class AwayTime(private val clock: () -> Long) {
    private var leftAt: Long? = null

    /** When a picker the app opened and still waits on was opened ([pickerOpened]), else none. */
    private var pickerOpenedAt: Long? = null

    /** The screen went off since the app left the front ([screenOff]). */
    private var screenWentOff = false

    /** The app left the front. A second call before it came back keeps the first moment. */
    fun left() {
        if (leftAt == null) leftAt = clock()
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
        val allowed = if (inPicker) maxOf(PICKER_GRACE_MILLIS, AWAY_GRACE_MILLIS) else AWAY_GRACE_MILLIS
        return clock() - since >= allowed
    }

    /** Forgets a stay away: the session was closed by hand. */
    fun forget() {
        leftAt = null
        pickerOpenedAt = null
        screenWentOff = false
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

    /** The screen went off: the stay away counts in full, whatever was open. */
    fun screenOff() {
        if (leftAt != null) screenWentOff = true
    }

    companion object {
        /** One minute away before the session closes, matching iOS `BiometricVaultManager`. */
        const val AWAY_GRACE_MILLIS: Long = 60_000L

        /**
         * The longest stay in a picker the app opened that isn't counted as time away: five minutes,
         * enough to find a file or take a photo; longer, and the person has likely gone elsewhere.
         */
        const val PICKER_GRACE_MILLIS: Long = 5 * 60_000L
    }
}
