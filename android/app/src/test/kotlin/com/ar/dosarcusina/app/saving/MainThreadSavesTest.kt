package com.ar.dosarcusina.app.saving

import com.ar.dosarcusina.store.PersistenceLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** A step on the main thread is logged; a build that can be debugged stops there too. */
class MainThreadSavesTest {
    private val logged = mutableListOf<PersistenceLog.Entry>()
    private val log = PersistenceLog { logged += it }

    @Test
    fun `a step off the main thread goes on, with nothing logged`() {
        MainThreadSaves(log, stops = true) { false }.check()
        assertEquals(emptyList<PersistenceLog.Entry>(), logged)
    }

    @Test
    fun `a step on the main thread is logged by its kind and goes on in the build people get`() {
        MainThreadSaves(log, stops = false) { true }.check()
        assertEquals(listOf(MainThreadSaves.STEP to MainThreadSaves.KIND), logged.map { it.step to it.kind })
    }

    @Test
    fun `a step on the main thread stops a build that can be debugged, once it is logged`() {
        assertThrows(IllegalStateException::class.java) { MainThreadSaves(log, stops = true) { true }.check() }
        assertEquals(1, logged.size)
    }
}
