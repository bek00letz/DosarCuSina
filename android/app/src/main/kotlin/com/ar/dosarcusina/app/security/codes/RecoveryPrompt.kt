package com.ar.dosarcusina.app.security.codes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * When the recovery code's sheet („Păstrează codul de recuperare”) is offered: once a step of the
 * person's saved a code sealed to the pair ([codeSaved], told by the unit of work after the commit), while
 * its recovery code isn't noted yet, and at most once a run. The app's own steps and an import never offer
 * it; Urmează's note stands for those. The shell shows it once nothing is open over the tabs and the app
 * isn't locked or covered, and tells [offered] when it is up.
 */
class RecoveryPrompt(private val status: () -> RecoveryStatus?) {
    private val wanted = MutableStateFlow(false)
    private var wasOffered = false

    /** Whether the sheet waits to be shown. */
    val isWanted: StateFlow<Boolean> = wanted.asStateFlow()

    /** A step of the person's saved a code sealed to the pair. */
    fun codeSaved() {
        synchronized(this) {
            if (!wasOffered && status() == RecoveryStatus.Kept(codeSeen = false)) wanted.value = true
        }
    }

    /** Whether the sheet is to show now: still wanted, and its code still not noted. */
    fun showsNow(): Boolean = isWanted.value && status() == RecoveryStatus.Kept(codeSeen = false)

    /** The sheet is up: it isn't offered again this run, whatever the person does with it. */
    fun offered() {
        synchronized(this) {
            wasOffered = true
            wanted.value = false
        }
    }
}
