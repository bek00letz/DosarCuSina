package com.ar.dosarcusina.app

import com.ar.dosarcusina.app.ai.SharedPreferencesKeyBlobStorage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/**
 * What Android's backup and phone-to-phone transfer take (res/xml): nothing for the cloud, everything
 * for a new phone except what only this phone can use. The AI providers' keys stay: the Keystore key that
 * opens them never moves, so the new phone asks for them again rather than keep what it can't open.
 */
class TransferRulesTest {
    private val aiKeys = "shared_prefs/${SharedPreferencesKeyBlobStorage.PREFS_NAME}.xml"

    private fun entries(element: Element, tag: String): List<Pair<String, String>> {
        val tags = element.getElementsByTagName(tag)
        return (0 until tags.length).map { tags.item(it) as Element }
            .map { it.getAttribute("domain") to it.getAttribute("path") }
    }

    @Test
    fun `a transfer to a new phone leaves out the AI keys, and the cloud takes nothing`() {
        val document = AppSources.xml("res/xml/data_extraction_rules.xml")
        val transfer = document.getElementsByTagName("device-transfer").item(0) as Element
        assertTrue(("root" to ".") in entries(transfer, "include"), "a transfer takes the app's files")
        assertTrue(("root" to aiKeys) in entries(transfer, "exclude"))

        val cloud = document.getElementsByTagName("cloud-backup").item(0) as Element
        assertEquals(emptyList<Pair<String, String>>(), entries(cloud, "include"))
        assertTrue(entries(cloud, "exclude").containsAll(listOf("root" to ".", "sharedpref" to ".")))
    }

    @Test
    fun `Android 11's rules leave out the AI keys too, and take the rest only for a new phone`() {
        val android11 = AppSources.xml("res/xml/backup_rules.xml").documentElement
        assertTrue(("root" to aiKeys) in entries(android11, "exclude"))
        val includes = android11.getElementsByTagName("include")
        val flags = (0 until includes.length).map { (includes.item(it) as Element).getAttribute("requireFlags") }
        assertTrue(flags.isNotEmpty() && flags.all { it == "deviceToDeviceTransfer" })
    }
}
