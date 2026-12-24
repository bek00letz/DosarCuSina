package com.ar.dosarcusina.ui.codes

import com.ar.dosarcusina.app.security.codes.RecoveryCode
import com.ar.dosarcusina.app.security.codes.RecoveryOpening
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom

/** What typing a recovery code says: opened only when something opened, and why under the field otherwise. */
class RecoveryTypingTest {
    private val code = RecoveryCode.random(SecureRandom())

    private fun typing(older: Boolean, answer: RecoveryOpening, made: RecoveryCode? = null) =
        RecoveryTyping(older, openWith = { answer }, makeCode = { made }).also { it.type(code.grouped) }

    @Test
    fun `the old code with nothing to move never reads as opened`() = runBlocking {
        val old = typing(older = true, answer = RecoveryOpening.NOT_NEEDED)
        old.open()
        assertFalse(old.opened)
        assertEquals(RecoveryWording.tryAgain, old.problem)

        val current = typing(older = false, answer = RecoveryOpening.NOT_NEEDED)
        current.open()
        assertTrue(current.opened, "The codes open here already")
    }

    @Test
    fun `each answer says what it is`() = runBlocking {
        for ((answer, problem) in listOf(
            RecoveryOpening.WRONG_CODE to RecoveryWording.wrongCode,
            RecoveryOpening.TRY_AGAIN to RecoveryWording.tryAgain,
        )) {
            val typed = typing(older = true, answer = answer)
            typed.open()
            assertFalse(typed.opened)
            assertEquals(problem, typed.problem)
        }
        val opened = typing(older = true, answer = RecoveryOpening.OPENED)
        opened.open()
        assertTrue(opened.opened)
        assertNull(opened.problem)
    }

    @Test
    fun `a new code that couldn't be kept says so, never that a code didn't open`() = runBlocking {
        val lost = typing(older = false, answer = RecoveryOpening.TRY_AGAIN)
        lost.makeNew()
        assertNull(lost.newCode)
        assertEquals(RecoveryWording.notKept, lost.problem)

        val made = typing(older = false, answer = RecoveryOpening.TRY_AGAIN, made = code)
        made.makeNew()
        assertEquals(code, made.newCode)
    }
}
