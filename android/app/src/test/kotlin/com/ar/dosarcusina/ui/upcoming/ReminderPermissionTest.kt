package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.sideeffects.AppStaysActive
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
    private class Phone(
        var enabled: Boolean = false,
        var asked: Boolean = false,
        systemAsks: Boolean = true,
        sdk: Int = RECENT_ANDROID,
        var stayActiveShown: Boolean = false,
    ) {
        var questions = 0
        val permission = ReminderPermission(
            notificationsEnabled = { enabled },
            asked = { asked },
            systemAsks = systemAsks,
            askTheSystem = {
                asked = true
                questions += 1
            },
            sdk = sdk,
            stayActiveShown = { stayActiveShown },
            keepStayActiveShown = { stayActiveShown = true },
        )
    }

    /** Android 12's phone: notifications allowed without a question, an unused app put to sleep. */
    private fun android12(sdk: Int = ANDROID_12) = Phone(enabled = true, systemAsks = false, sdk = sdk)

    private fun gate(phone: Phone, staysActive: AppStaysActive?) =
        ReminderPermissionGate(phone.permission, StayActiveHolder(staysActive) {})

    @Test
    fun `the phone's answer in the app's terms`() {
        val of = ReminderAuthorization.Companion::of
        assertEquals(ReminderAuthorization.AUTHORIZED, of(true, true, true))
        assertEquals(ReminderAuthorization.AUTHORIZED, of(true, false, false))
        assertEquals(ReminderAuthorization.NOT_DETERMINED, of(false, true, false))
        assertEquals(ReminderAuthorization.DENIED, of(false, true, true))
        // Before Android 13 the system never asks: notifications turned off are the phone's settings'.
        assertEquals(ReminderAuthorization.DENIED, of(false, false, false))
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

    @Test
    fun `notifications off say so where reminders are set up, as on the iPhone`() {
        val of = ReminderPermissionNoticeKind.Companion::of
        assertEquals(ReminderPermissionNoticeKind.TURNED_OFF_IN_THE_APP, of(ReminderAuthorization.AUTHORIZED, false))
        assertEquals(ReminderPermissionNoticeKind.REFUSED_ON_THE_PHONE, of(ReminderAuthorization.DENIED, true))
        assertEquals(ReminderPermissionNoticeKind.REFUSED_ON_THE_PHONE, of(ReminderAuthorization.DENIED, false))
        // Allowed and on: nothing. Undecided: the explanation asks at the first save instead.
        assertNull(of(ReminderAuthorization.AUTHORIZED, true))
        assertNull(of(ReminderAuthorization.NOT_DETERMINED, true))
        assertNull(of(ReminderAuthorization.NOT_DETERMINED, false))
    }

    @Test
    fun `what a save that reminds shows first, for each Android version`() {
        val of = ExplanationStep.Companion::of
        for (sdk in listOf(ANDROID_11, ANDROID_12, ANDROID_12L, ANDROID_13, RECENT_ANDROID)) {
            for (shown in listOf(true, false)) {
                for (staysActive in listOf(null, LETS_IT_STAY, PAUSES, BATTERY_ONLY)) {
                    // Undecided about notifications (Android 13 and later): the explanation, always.
                    assertEquals(ExplanationStep.NOTIFICATIONS, of(true, sdk, shown, staysActive))
                    val restricting = staysActive?.mayBePutToSleep == true
                    val alone = sdk in ANDROID_12..ANDROID_12L && !shown && restricting
                    assertEquals(
                        if (alone) ExplanationStep.STAY_ACTIVE else null,
                        of(false, sdk, shown, staysActive),
                        "Android $sdk, shown: $shown, $staysActive",
                    )
                }
            }
        }
    }

    @Test
    fun `on Android 12 the stay-active sheet comes once, before the save, while a switch holds the app back`() {
        for (sdk in listOf(ANDROID_12, ANDROID_12L)) {
            val phone = android12(sdk)
            val gate = gate(phone, PAUSES)
            val saved = mutableListOf<String>()

            gate.beforeSaving { saved += "ITP" }
            assertEquals(ExplanationStep.STAY_ACTIVE, gate.step)
            assertEquals(emptyList<String>(), saved)
            assertEquals(true, phone.stayActiveShown)

            gate.proceed()
            assertEquals(listOf("ITP"), saved)
            assertEquals(0, phone.questions)

            // Shown once: the next save just saves, the switch still on.
            gate.beforeSaving { saved += "RCA" }
            assertEquals(listOf("ITP", "RCA"), saved)
            assertNull(gate.waiting)
        }
    }

    @Test
    fun `on Android 12 nothing comes first once both switches let the app stay, or before the phone answers`() {
        for (staysActive in listOf(LETS_IT_STAY, null)) {
            val phone = android12()
            val gate = gate(phone, staysActive)
            var saved = 0
            gate.beforeSaving { saved += 1 }
            assertEquals(1, saved)
            assertNull(gate.waiting)
            assertEquals(false, phone.stayActiveShown)
        }
    }

    @Test
    fun `on Android 11 and from Android 13 the sheet of its own never comes`() {
        val older = Phone(enabled = true, systemAsks = false, sdk = ANDROID_11)
        var saved = 0
        gate(older, BATTERY_ONLY).beforeSaving { saved += 1 }
        assertEquals(1, saved)

        // Android 13 and later, decided about notifications: the explanation has passed, nothing else comes.
        val newer = Phone(enabled = true, asked = true)
        gate(newer, PAUSES).beforeSaving { saved += 1 }
        assertEquals(2, saved)
        assertEquals(false, newer.stayActiveShown)

        // Undecided: the explanation, with the stay-active step inside it.
        val undecided = Phone()
        val gate = gate(undecided, PAUSES)
        gate.beforeSaving { saved += 1 }
        assertEquals(ExplanationStep.NOTIFICATIONS, gate.step)
        assertEquals(false, undecided.stayActiveShown)
    }

    @Test
    fun `the step is decided as its sheet opens and held until it closes`() {
        // Android 12's sheet of its own, and Android 13's explanation, alike.
        for (phone in listOf(android12(), Phone())) {
            val holder = StayActiveHolder(PAUSES) {}
            val gate = ReminderPermissionGate(phone.permission, holder)
            gate.beforeSaving {}
            assertEquals(PAUSES, gate.stayActiveShown)

            // The person changes both switches and comes back: the open sheet keeps its step.
            holder.state = LETS_IT_STAY
            assertEquals(PAUSES, gate.stayActiveShown)
            gate.proceed()
            assertEquals(PAUSES, gate.stayActiveShown)
        }
    }

    @Test
    fun `an explanation opened with nothing holding the app back has no step, even if a switch turns on`() {
        for (read in listOf(LETS_IT_STAY, null)) {
            val holder = StayActiveHolder(read) {}
            val gate = ReminderPermissionGate(Phone().permission, holder)
            gate.beforeSaving {}
            assertEquals(ExplanationStep.NOTIFICATIONS, gate.step)
            assertNull(gate.stayActiveShown)
            holder.state = PAUSES
            assertNull(gate.stayActiveShown)
        }
    }

    private companion object {
        const val ANDROID_11 = 30
        const val ANDROID_12 = 31
        const val ANDROID_12L = 32
        const val ANDROID_13 = 33
        const val RECENT_ANDROID = 36

        val LETS_IT_STAY = AppStaysActive(AppStaysActive.Switch.LETS_IT_STAY, AppStaysActive.Switch.LETS_IT_STAY)
        val PAUSES = AppStaysActive(AppStaysActive.Switch.RESTRICTS, AppStaysActive.Switch.LETS_IT_STAY)
        val BATTERY_ONLY = AppStaysActive(
            AppStaysActive.Switch.ABSENT,
            AppStaysActive.Switch.RESTRICTS,
            AppStaysActive.BatteryChoice.NOT_OPTIMIZED,
        )
    }
}
