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
    fun `backups go only to a new phone`() {
        assertEquals("@xml/data_extraction_rules", application.getAttribute("android:dataExtractionRules"))
        assertEquals("@xml/backup_rules", application.getAttribute("android:fullBackupContent"))
    }

    @Test
    fun `manifest declares exact permissions and optional camera feature`() {
        val permissions = document.getElementsByTagName("uses-permission")
        val asked = (0 until permissions.length).map { permissions.item(it) as Element }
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
}
