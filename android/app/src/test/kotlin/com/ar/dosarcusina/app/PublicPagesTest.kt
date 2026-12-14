package com.ar.dosarcusina.app

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI
import java.net.URLDecoder

/** The pages Settings › Despre opens are the ones in the list both apps share, on atelierul.de. */
class PublicPagesTest {
    /** The shared list, `shared/public-pages.json`. */
    private val shared: JsonObject by lazy {
        val folder = requireNotNull(System.getProperty("dosar.shared")) { "The test task sets dosar.shared" }
        MachineText.parse(File(folder, "public-pages.json").readText()).jsonObject
    }

    private fun page(name: String, language: String = "ro"): String =
        shared.getValue(name).jsonObject.getValue(language).jsonPrimitive.content

    @Test
    fun `the app opens the shared list's Romanian pages`() {
        assertEquals(page("privacyPolicy"), PublicPages.PRIVACY_POLICY)
        assertEquals(page("help"), PublicPages.HELP)
        assertEquals(page("reportProblem"), PublicPages.REPORT_FORM)
        assertEquals(shared.getValue("supportEmail").jsonPrimitive.content, PublicPages.SUPPORT_EMAIL)
    }

    @Test
    fun `every page is on the site over https and ends in a slash`() {
        for (address in PublicPages.all) {
            val uri = URI(address)
            assertEquals("https", uri.scheme, address)
            assertEquals("atelierul.de", uri.host, address)
            assertTrue(uri.path.endsWith("/"), "$address: without the slash, a redirect first")
        }
    }

    @Test
    fun `a report fills in the version and the phone, under the names the form reads`() {
        val report = shared.getValue("reportProblem").jsonObject
        val device = DeviceDescription("Google", "Pixel 9", "16")
        val address = PublicPages.reportProblem(versionName = "1.0", versionCode = 1, device = device)

        assertTrue(address.startsWith(PublicPages.REPORT_FORM + "?"), address)
        assertTrue(" " !in address && "+" !in address, address)
        val items = address.substringAfter("?").split("&").map { item ->
            val (name, value) = item.split("=", limit = 2)
            name to URLDecoder.decode(value, "UTF-8")
        }
        assertEquals(
            listOf(
                report.getValue("versionParameter").jsonPrimitive.content to "1.0 (1)",
                report.getValue("deviceParameter").jsonPrimitive.content to "Google Pixel 9 · Android 16",
            ),
            items,
        )
    }

    @Test
    fun `the maker is named once`() {
        assertEquals("samsung SM-S921B · Android 15", DeviceDescription("samsung", "SM-S921B", "15").summary)
        assertEquals("OnePlus CPH2449 · Android 14", DeviceDescription("OnePlus", "OnePlus CPH2449", "14").summary)
        assertEquals("Pixel 9 · Android 16", DeviceDescription("", "Pixel 9", "16").summary)
    }
}
