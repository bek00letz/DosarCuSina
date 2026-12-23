package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.security.codes.ClosedWhy
import com.ar.dosarcusina.app.security.codes.CodeNotOpened
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.ui.codes.RecoveryScreen
import com.ar.dosarcusina.ui.codes.RecoveryWording
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * What a code row says when its code doesn't open here, and the recovery code's screen its „Deschide”
 * opens: the code to type once the phone's key is gone, the old code for a code sealed before a new one,
 * the page for keys that can't be read; nothing to open for keys a later build wrote, a try that may work
 * again, or a code no key here knows.
 */
class SecretRevealRecoveryTest {
    private val opened = mutableListOf<RecoveryScreen>()

    private fun says(why: CodeNotOpened, closed: ClosedWhy? = null) =
        SecretReveal.notOpened(why, closed) { opened += it }

    private fun assertOpens(why: CodeNotOpened, closed: ClosedWhy?, message: String, screen: RecoveryScreen) {
        val failed = says(why, closed)
        assertEquals(message, failed.message)
        val action = checkNotNull(failed.action) { "$why offers the screen that opens it" }
        assertEquals(RecoveryWording.open, action.title)
        action.onClick()
        assertEquals(listOf(screen), opened)
        opened.clear()
    }

    @Test
    fun `a code the recovery code opens offers the screen that opens it`() {
        assertOpens(CodeNotOpened.KEY_LOST, null, RecoveryWording.opensWithCode, RecoveryScreen.TYPE)
        assertOpens(CodeNotOpened.OLDER_PAIR, null, RecoveryWording.opensWithOldCode, RecoveryScreen.TYPE_OLD)
        assertOpens(CodeNotOpened.CLOSED_HERE, ClosedWhy.LOST, RecoveryWording.closedHere, RecoveryScreen.PAGE)
    }

    @Test
    fun `a code nothing here opens offers nothing to open`() {
        val unreadable = SaveFailureWording.secretMessage(SecretFieldError.Unreadable())
        val cases = listOf(
            says(CodeNotOpened.TRY_AGAIN) to RecoveryWording.tryAgain,
            says(CodeNotOpened.CLOSED_HERE, ClosedWhy.NOT_NOW) to RecoveryWording.tryAgain,
            says(CodeNotOpened.CLOSED_HERE, null) to RecoveryWording.tryAgain,
            says(CodeNotOpened.CLOSED_HERE, ClosedWhy.NEWER) to RecoveryWording.closedHere,
            says(CodeNotOpened.UNKNOWN) to unreadable,
        )
        cases.forEach { (failed, message) ->
            assertEquals(message, failed.message)
            assertNull(failed.action)
        }
        assertEquals(emptyList<RecoveryScreen>(), opened)
    }
}
