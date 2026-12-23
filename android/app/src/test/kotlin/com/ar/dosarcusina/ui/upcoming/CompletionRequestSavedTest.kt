package com.ar.dosarcusina.ui.upcoming

import androidx.compose.runtime.saveable.SaverScope
import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * „Am rezolvat” open on a cycle comes back on that cycle when Android makes the screen again: the
 * request is kept whole, never a flag with a day worked out again after a save moved the due day.
 */
class CompletionRequestSavedTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `the request comes back with its deadline and the cycle tapped`() {
        val request = CompletionRequest(UUID.randomUUID(), CalendarDay(2027, 2, 28))
        val saved = with(CompletionRequest.saver) { scope.save(request) }
        assertEquals(request, saved?.let(CompletionRequest.saver::restore))
    }

    @Test
    fun `nothing open saves nothing, and what can't be read opens nothing`() {
        assertNull(with(CompletionRequest.saver) { scope.save(null) })
        assertNull(CompletionRequest.saver.restore("not a request"))
        assertNull(CompletionRequest.saver.restore("${UUID.randomUUID()} mâine"))
    }
}
