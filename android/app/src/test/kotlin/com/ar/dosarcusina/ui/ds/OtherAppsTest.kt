package com.ar.dosarcusina.ui.ds

import android.content.ActivityNotFoundException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The one way the app hands something to another app or starts a system picker: a device with no
 * app for it is told so, never stopped, and the next way is tried first where there is one.
 */
class OtherAppsTest {
    @Test
    fun `the first way the device has an app for opens, and the rest aren't tried`() {
        val tried = mutableListOf<String>()
        val opened = OtherApps.firstThatOpens(listOf("security settings", "settings")) { tried += it }
        assertTrue(opened)
        assertEquals(listOf("security settings"), tried)
    }

    @Test
    fun `a way with no app for it passes to the next`() {
        val tried = mutableListOf<String>()
        val opened = OtherApps.firstThatOpens(listOf("security settings", "settings")) { target ->
            tried += target
            if (target == "security settings") throw ActivityNotFoundException("no app")
        }
        assertTrue(opened)
        assertEquals(listOf("security settings", "settings"), tried)
    }

    @Test
    fun `a way the app may not start passes to the next`() {
        val opened = OtherApps.firstThatOpens(listOf("notifications", "app details")) { target ->
            if (target == "notifications") throw SecurityException("not allowed")
        }
        assertTrue(opened)
    }

    @Test
    fun `with no app for any way, nothing opens and nothing stops`() {
        val opened = OtherApps.firstThatOpens(listOf("tel:", "smsto:")) { throw ActivityNotFoundException("no app") }
        assertFalse(opened)
        assertFalse(OtherApps.firstThatOpens(emptyList<String>()) { })
    }

    @Test
    fun `any other failure isn't hidden`() {
        assertThrows<IllegalStateException> {
            OtherApps.firstThatOpens(listOf("page")) { error("not a missing app") }
        }
    }

    @Test
    fun `a picker starts with what it was given, and says nothing`() {
        val started = mutableListOf<String>()
        var toldNoApp = 0
        val picker = OtherAppLauncher<String>(start = { started += it }, noApp = { toldNoApp += 1 })
        assertTrue(picker.launch("application/pdf"))
        assertEquals(listOf("application/pdf"), started)
        assertEquals(0, toldNoApp)
    }

    @Test
    fun `a picker with no app for it, or turned off, says so once and doesn't stop the app`() {
        for (failure in listOf(ActivityNotFoundException("no Files"), SecurityException("turned off"))) {
            var toldNoApp = 0
            val picker = OtherAppLauncher<String>(start = { throw failure }, noApp = { toldNoApp += 1 })
            assertFalse(picker.launch("image/*"))
            assertEquals(1, toldNoApp, "${failure.javaClass.simpleName} is said once")
        }
    }

    @Test
    fun `a picker with several ways tries each in turn, and says so only when none opens`() {
        val tried = mutableListOf<String>()
        var toldNoApp = 0
        val settings = OtherAppLauncher<String>(
            start = { page ->
                tried += page
                if (page == "unused-app page") throw ActivityNotFoundException(page)
            },
            noApp = { toldNoApp += 1 },
        )
        assertTrue(settings.launchFirst(listOf("unused-app page", "app details")))
        assertEquals(listOf("unused-app page", "app details"), tried)
        assertEquals(0, toldNoApp, "the next way opened, so nothing is said")

        val none = OtherAppLauncher<String>(start = { throw ActivityNotFoundException(it) }, noApp = { toldNoApp += 1 })
        assertFalse(none.launchFirst(listOf("unused-app page", "app details")))
        assertEquals(1, toldNoApp, "said once, after every way")
    }

    @Test
    fun `a picker's other failures aren't hidden`() {
        val picker = OtherAppLauncher<String>(start = { error("not a missing app") }, noApp = { })
        assertThrows<IllegalStateException> { picker.launch("*/*") }
    }

    @Test
    fun `the app's own screens open only by an intent that names the app's own class`() {
        val app = "com.ar.dosarcusina"
        assertTrue(OwnScreens.isOwn(appPackage = app, target = app))
        assertFalse(OwnScreens.isOwn(appPackage = app, target = null), "an implicit intent goes to another app")
        assertFalse(OwnScreens.isOwn(appPackage = app, target = "com.example.other"))
        assertFalse(OwnScreens.isOwn(appPackage = app, target = "$app.debug"), "another build is another app")
    }

    @Test
    fun `every task says what happened and what to do next`() {
        for (task in OtherAppTask.entries) {
            val sentences = OtherAppWording.noApp(task).split(". ")
            assertEquals(2, sentences.size, "$task: what happened, then what to do")
            assertTrue(sentences.last().endsWith("."), "$task ends its sentence")
        }
        assertEquals(OtherAppTask.entries.size, OtherAppTask.entries.map(OtherAppWording::noApp).toSet().size)
    }

    @Test
    fun `a number or an address can be copied, and the toast says what was`() {
        val copies = OtherAppTask.entries.filter(OtherAppWording::offersCopy).toSet()
        assertEquals(setOf(OtherAppTask.CALL, OtherAppTask.MESSAGE, OtherAppTask.WEB_PAGE), copies)
        assertEquals("Copiază", OtherAppWording.copy)
        assertEquals("Am copiat numărul", OtherAppWording.copied(OtherAppTask.CALL, Clipboard.Kind.ORDINARY))
        assertEquals("Copiat", OtherAppWording.copied(OtherAppTask.WEB_PAGE, Clipboard.Kind.ORDINARY))
        assertEquals(
            "Copiat. Se șterge din memorie când revii în aplicație.",
            OtherAppWording.copied(OtherAppTask.CALL, Clipboard.Kind.PERSONAL),
            "a personal copy is said as every personal copy is on Android (PersonalCopies)",
        )
    }

    @Test
    fun `a phone number is dialled by its digits and a leading plus`() {
        assertEquals("+40721000000", OtherApps.dialable("+40 721 000 000"))
        assertEquals("0212000000", OtherApps.dialable("021 200 00 00 (centrală)"))
        assertEquals("", OtherApps.dialable("—"))
    }
}
