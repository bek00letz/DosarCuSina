package com.ar.dosarcusina.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/**
 * What the manifest promises: the app that opens the binder, its name from the strings,
 * BYOK internet, and optional camera hardware.
 */
class ManifestTest {
    private val document = AppSources.xml("AndroidManifest.xml")
    private val application = document.getElementsByTagName("application").item(0) as Element

    @Test
    fun `the application opens the binder, in the app's one language, under its name`() {
        assertEquals(".DosarApplication", application.getAttribute("android:name"))
        assertEquals("@xml/locales_config", application.getAttribute("android:localeConfig"))
        assertEquals("@string/app_name", application.getAttribute("android:label"))
    }

    @Test
    fun `turning the phone, dark mode or a new text size keep the app's activities and what they show`() {
        val kept = setOf(
            "orientation", "screenSize", "screenLayout", "smallestScreenSize", "density", "uiMode", "fontScale",
            "keyboard", "keyboardHidden", "navigation", "touchscreen",
        )
        val activities = document.getElementsByTagName("activity")
        val byName = (0 until activities.length).map { activities.item(it) as Element }
            .associateBy { it.getAttribute("android:name") }
        for (name in listOf(".MainActivity", ".share.ShareReceiveActivity")) {
            val changes = byName.getValue(name).getAttribute("android:configChanges").split('|').toSet()
            assertEquals(kept, changes, name)
        }
    }

    @Test
    fun `backups go only to a new phone`() {
        assertEquals("@xml/data_extraction_rules", application.getAttribute("android:dataExtractionRules"))
        assertEquals("@xml/backup_rules", application.getAttribute("android:fullBackupContent"))
    }

    @Test
    fun `manifest declares exact permissions and optional camera feature`() {
        val permissions = document.getElementsByTagName("uses-permission")
        val (removed, asked) = (0 until permissions.length).map { permissions.item(it) as Element }
            .partition { it.getAttribute("tools:node") == "remove" }
        assertEquals(
            listOf(
                "android.permission.INTERNET",
                "android.permission.CAMERA",
                // Reminders: asked for after Setări's explanation, on Android 13 and later.
                "android.permission.POST_NOTIFICATIONS",
                // Reminders planned again after the phone restarts.
                "android.permission.RECEIVE_BOOT_COMPLETED",
                // Face or fingerprint for the app's and the sections' locks.
                "android.permission.USE_BIOMETRIC",
            ),
            asked.map { it.getAttribute("android:name") },
        )
        assertTrue(asked.all { it.getAttribute("tools:node").isEmpty() })
        // What a library adds that the app never uses is taken out of the merged manifest.
        assertEquals(
            listOf("android.permission.ACCESS_NETWORK_STATE"),
            removed.map { it.getAttribute("android:name") },
        )

        val features = document.getElementsByTagName("uses-feature")
        val featureElements = (0 until features.length).map { features.item(it) as Element }
        assertEquals(listOf("android.hardware.camera"), featureElements.map { it.getAttribute("android:name") })
        assertEquals("false", featureElements.single().getAttribute("android:required"))
    }

    @Test
    fun `deep links and share file provider are declared once`() {
        val dataTags = document.getElementsByTagName("data")
        val schemes = (0 until dataTags.length).map { (dataTags.item(it) as Element).getAttribute("android:scheme") }
        assertTrue("dosarcusina" in schemes)
        val providers = document.getElementsByTagName("provider")
        assertEquals(1, providers.length)
        assertEquals(".phone.ShareFileProvider", (providers.item(0) as Element).getAttribute("android:name"))
    }

    @Test
    fun `the share sheet offers the app for photos, PDFs, text and backups, in a task of its own`() {
        val activities = document.getElementsByTagName("activity")
        val share = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttribute("android:name") == ".share.ShareReceiveActivity" }
        assertEquals("true", share.getAttribute("android:exported"))
        assertEquals("true", share.getAttribute("android:excludeFromRecents"))
        assertEquals("", share.getAttribute("android:taskAffinity"))
        assertTrue(share.hasAttribute("android:taskAffinity"))

        val filter = share.getElementsByTagName("intent-filter").item(0) as Element
        val actions = filter.getElementsByTagName("action")
        assertEquals(
            listOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE"),
            (0 until actions.length).map { (actions.item(it) as Element).getAttribute("android:name") },
        )
        val types = filter.getElementsByTagName("data")
        // Never every type („*/*”): a file the inbox can't take is left before it is copied. Zips and
        // files whose type says nothing are known by their first bytes (a backup is one or the other).
        assertEquals(
            listOf(
                "image/*", "application/pdf", "text/plain", "application/octet-stream",
                "application/zip", "application/x-zip-compressed",
            ),
            (0 until types.length).map { (types.item(it) as Element).getAttribute("android:mimeType") },
        )
    }

    @Test
    fun `another app's file opens in the share, never in the binder's screens, and never for every type`() {
        val activities = document.getElementsByTagName("activity")
        val byName = (0 until activities.length).map { activities.item(it) as Element }
            .associateBy { it.getAttribute("android:name") }
        fun Element.filters(): List<Element> = getElementsByTagName("intent-filter").let { list ->
            (0 until list.length).map { list.item(it) as Element }
        }
        fun Element.values(tag: String, attribute: String): List<String> = getElementsByTagName(tag).let { list ->
            (0 until list.length).map { (list.item(it) as Element).getAttribute(attribute) }.filter(String::isNotEmpty)
        }
        // The binder's screens take only the app's own links: a file opened there without a task of its
        // own would open a second copy of them inside the app that sent it.
        val main = byName.getValue(".MainActivity").filters()
        assertTrue(main.none { "content" in it.values("data", "android:scheme") })
        assertTrue(main.flatMap { it.values("data", "android:mimeType") }.isEmpty())

        val files = byName.getValue(".share.ShareReceiveActivity").filters()
            .filter { "android.intent.action.VIEW" in it.values("action", "android:name") }
        assertEquals(2, files.size)
        for (filter in files) {
            assertEquals(listOf("android.intent.action.VIEW"), filter.values("action", "android:name"))
            assertEquals(listOf("content"), filter.values("data", "android:scheme"))
        }
        assertEquals(
            listOf("application/octet-stream", "application/zip", "application/x-zip-compressed"),
            files[0].values("data", "android:mimeType"),
        )
        // A file its sender gives no type at all, known by its name.
        assertTrue(files[1].values("data", "android:mimeType").isEmpty())
        val patterns = files[1].values("data", "android:pathPattern")
        assertTrue(patterns.isNotEmpty() && patterns.all { it.endsWith("\\.dosar") }, patterns.toString())
        val everyType = byName.values.flatMap { it.filters() }.flatMap { it.values("data", "android:mimeType") }
        assertTrue("*/*" !in everyType)
    }

    @Test
    fun `the app's links from another app arrive through a screenless entry in a task of its own`() {
        val activities = document.getElementsByTagName("activity")
        val byName = (0 until activities.length).map { activities.item(it) as Element }
            .associateBy { it.getAttribute("android:name") }
        fun Element.schemes(): List<String> = getElementsByTagName("data").let { list ->
            (0 until list.length).map { (list.item(it) as Element).getAttribute("android:scheme") }
        }
        // Never on the binder's screens: a link opened there without a task of its own would open a
        // second copy of them inside the app that sent it.
        assertTrue("dosarcusina" !in byName.getValue(".MainActivity").schemes())
        val entry = byName.getValue(".LinkEntryActivity")
        assertEquals(listOf("dosarcusina"), entry.schemes())
        assertEquals("true", entry.getAttribute("android:exported"))
        assertEquals("true", entry.getAttribute("android:excludeFromRecents"))
        assertEquals("true", entry.getAttribute("android:noHistory"))
        assertTrue(entry.hasAttribute("android:taskAffinity"))
        assertEquals("", entry.getAttribute("android:taskAffinity"))
        assertEquals("@android:style/Theme.NoDisplay", entry.getAttribute("android:theme"))
    }

    @Test
    fun `the day changing is heard through the midnight alarm, never the manifest's date broadcast`() {
        val receivers = document.getElementsByTagName("receiver")
        val all = (0 until receivers.length).map { receivers.item(it) as Element }
        val actions = all.flatMap { receiver ->
            val tags = receiver.getElementsByTagName("action")
            (0 until tags.length).map { (tags.item(it) as Element).getAttribute("android:name") }
        }
        // Android 8 and later deliver it to no receiver in the manifest.
        assertTrue("android.intent.action.DATE_CHANGED" !in actions)
        assertTrue("android.intent.action.TIME_SET" in actions)
        assertTrue("android.intent.action.TIMEZONE_CHANGED" in actions)
        val newDay = all.single { it.getAttribute("android:name") == ".sideeffects.NewDayReceiver" }
        assertEquals("false", newDay.getAttribute("android:exported"))
    }
}
