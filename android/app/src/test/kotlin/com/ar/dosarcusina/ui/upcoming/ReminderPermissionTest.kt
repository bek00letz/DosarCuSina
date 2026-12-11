package com.ar.dosarcusina.ui.upcoming

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Notification permission is asked in context, as on the iPhone: the first save that reminds
 * explains first, then saves and the system asks, once; once the person has decided, saves never
 * ask, and a save that reminds of nothing never explains.
 */
class ReminderPermissionTest {
    /** A phone where the system asks (Android 13 and later), counting its questions. */
    private class Phone(var enabled: Boolean = false, var asked: Boolean = false, systemAsks: Boolean = true) {
        var questions = 0
        val permission = ReminderPermission(
            notificationsEnabled = { enabled },
            asked = { asked },
            systemAsks = systemAsks,
            askTheSystem = {
                asked = true
                questions += 1
            },
        )
    }

    @Test
    fun `the phone's answer in the app's terms`() {
        assertEquals(ReminderAuthorization.AUTHORIZED, ReminderAuthorization.of(true, systemAsks = true, asked = true))
        assertEquals(ReminderAuthorization.AUTHORIZED, ReminderAuthorization.of(true, systemAsks = false, asked = false))
        assertEquals(ReminderAuthorization.NOT_DETERMINED, ReminderAuthorization.of(false, systemAsks = true, asked = false))
        assertEquals(ReminderAuthorization.DENIED, ReminderAuthorization.of(false, systemAsks = true, asked = true))
        // Before Android 13 the system never asks: notifications turned off are the phone's settings'.
        assertEquals(ReminderAuthorization.DENIED, ReminderAuthorization.of(false, systemAsks = false, asked = false))
    }

    @Test
    fun `the first save that reminds explains, then saves, then the system asks once`() {
        val phone = Phone()
        val gate = ReminderPermissionGate(phone.permission)
        val saved = mutableListOf<String>()

        gate.beforeSaving { saved += "ITP" }
        assertEquals(emptyList<String>(), saved)
        assertNotNull(gate.waiting)
        assertEquals(0, phone.questions)

        gate.proceed()
        assertEquals(listOf("ITP"), saved)
        assertNull(gate.waiting)
        assertEquals(1, phone.questions)

        // Refused or allowed, the person has decided: the next save just saves.
        gate.beforeSaving { saved += "RCA" }
        assertEquals(listOf("ITP", "RCA"), saved)
        assertEquals(1, phone.questions)
    }

    @Test
    fun `a save that reminds of nothing never explains`() {
        val phone = Phone()
        val gate = ReminderPermissionGate(phone.permission)
        var saved = 0
        gate.beforeSaving(reminds = false) { saved += 1 }
        assertEquals(1, saved)
        assertNull(gate.waiting)
        assertEquals(0, phone.questions)
    }

    @Test
    fun `allowed notifications save at once, and a phone allowed meanwhile is read again`() {
        val phone = Phone()
        val gate = ReminderPermissionGate(phone.permission)
        phone.enabled = true
        var saved = 0
        gate.beforeSaving { saved += 1 }
        assertEquals(1, saved)
        assertEquals(ReminderAuthorization.AUTHORIZED, phone.permission.status)
        assertEquals(0, phone.questions)
    }

    @Test
    fun `asking from Settings asks only while undecided`() {
        val phone = Phone()
        phone.permission.ask()
        phone.permission.ask()
        assertEquals(1, phone.questions)
        assertEquals(ReminderAuthorization.DENIED, phone.permission.status)

        val older = Phone(systemAsks = false)
        older.permission.ask()
        assertEquals(0, older.questions)
    }

    @Test
    fun `outside the app, with no permission to ask, a save just saves`() {
        val gate = ReminderPermissionGate(null)
        var saved = 0
        gate.beforeSaving { saved += 1 }
        assertEquals(1, saved)
    }
}
