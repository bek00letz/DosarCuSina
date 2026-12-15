package com.ar.dosarcusina.app

import android.os.Build
import java.net.URLEncoder

/**
 * The app's public pages on atelierul.de: the privacy policy, help, and the form for reporting a
 * problem. Settings › Despre opens them, and the Play listing is given the same policy. The list
 * both apps link from is `shared/public-pages.json` (iOS: `PublicPages.swift`); `PublicPagesTest`
 * checks these against it. The app speaks Romanian, so it opens the Romanian pages; each links to
 * its English version.
 */
object PublicPages {
    /** „Politica de confidențialitate”. */
    const val PRIVACY_POLICY = "https://atelierul.de/apps/dosarcusina/confidentialitate/"

    /** „Ajutor”: what the app is, how to ask for help and how to report a problem. */
    const val HELP = "https://atelierul.de/apps/dosarcusina/ajutor/"

    /** The form for reporting a problem, without the app's details: [reportProblem] adds them. */
    const val REPORT_FORM = "https://atelierul.de/apps/dosarcusina/scrie/"

    /** Every page the app or the Play listing links to. */
    val all = listOf(PRIVACY_POLICY, HELP, REPORT_FORM)

    /** The support address, a contact that needs no account, written on the help page. */
    const val SUPPORT_EMAIL = "ar6development@gmail.com"

    /** The names the form reads its details from. */
    object ReportParameter {
        const val VERSION = "v"
        const val DEVICE = "d"
    }

    /**
     * The form, with the version and the phone filled in, so a report says which build and which
     * phone without the person looking them up. Only these two go: nothing from the binder. It
     * sends nothing itself; the person writes and sends the form.
     */
    fun reportProblem(
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        device: DeviceDescription = DeviceDescription.current(),
    ): String {
        val query = listOf(
            ReportParameter.VERSION to "$versionName ($versionCode)",
            ReportParameter.DEVICE to device.summary,
        ).joinToString("&") { (name, value) -> "$name=${encoded(value)}" }
        return "$REPORT_FORM?$query"
    }

    /** A query value percent-encoded as a URL writes it, a space as `%20` (iOS writes the same). */
    private fun encoded(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/**
 * Which phone and system the app runs on, as a report needs them: „Google Pixel 9 · Android 16”.
 * The maker and model are the hardware's, never the name the person gave the phone.
 */
data class DeviceDescription(val manufacturer: String, val model: String, val release: String) {
    /** The maker once: a model that already starts with it („OnePlus CPH2449”) isn't prefixed again. */
    val summary: String
        get() {
            val phone = if (manufacturer.isBlank() || model.startsWith(manufacturer, ignoreCase = true)) {
                model
            } else {
                "$manufacturer $model"
            }
            return "$phone · Android $release"
        }

    companion object {
        fun current(): DeviceDescription =
            DeviceDescription(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(), Build.VERSION.RELEASE.orEmpty())
    }
}
