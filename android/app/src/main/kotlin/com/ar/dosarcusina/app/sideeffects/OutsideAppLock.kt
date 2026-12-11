package com.ar.dosarcusina.app.sideeffects

/**
 * What the whole-app lock protects outside the app: nothing the iPhone doesn't. A reminder, the
 * widget and closing from them name and close a deadline as they would without it; only a locked
 * category keeps its deadlines generic and asks first (iOS: `ReminderPlanner` plans
 * `isProtected: obligation.isSensitive`, `IntentEngine` asks Face ID only for `isSensitive`, and the
 * widget reads each item's `isSensitive`). The app lock still covers the app itself.
 */
internal object OutsideAppLock {
    /**
     * The app lock made every reminder generic, sent „Am rezolvat” to the app, and blanked the widget.
     * Switched off; kept as the way back.
     */
    const val PROTECTS_OUTSIDE: Boolean = false

    /** Whether the app lock, on as [appLockOn] says, protects what shows or closes outside the app. */
    fun protects(appLockOn: Boolean): Boolean = PROTECTS_OUTSIDE && appLockOn
}
