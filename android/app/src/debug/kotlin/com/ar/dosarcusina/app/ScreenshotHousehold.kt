package com.ar.dosarcusina.app

import android.content.Context
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.catalog.ExampleHousehold
import com.ar.dosarcusina.catalog.ExampleStep
import com.ar.dosarcusina.core.readiness.TripRegion
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.view
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.InputStream

/**
 * The store screenshots' household, declared once by the iPhone app (`ExampleHousehold.screenshots`
 * and `ScreenshotTrip`) and written to shared/catalog/examples/screenshots.json, which reaches the
 * debug build alone as an asset (app/build.gradle.kts). Its steps are made by the examples' loader
 * as the person's own ([com.ar.dosarcusina.store.examples.ExampleDataService.loadAsOwn]); its
 * pictures (the passport's specimen page, PawPaw's photo) are the iPhone app's drawing, made on a
 * Mac by scripts/screenshot-pictures.sh and handed to the run by scripts/play-screenshots.sh.
 */
internal class ScreenshotHousehold(val household: ExampleHousehold, val trip: Trip) {
    /** The trip the checklist opens on: everyone, by car, in a few weeks. */
    data class Trip(val startsInDays: Int, val endsInDays: Int, val region: TripRegion, val destination: String)

    /** The section a step made by [ref], by the name the step gave it. */
    fun section(ref: String, among: List<Asset>): Asset? {
        val name = household.steps.filterIsInstance<ExampleStep.Section>().firstOrNull { it.ref == ref }?.name
        return among.firstOrNull { it.name == name }
    }

    /** Makes the household in [binder], an empty one, then gives it the pictures in [pictures]. */
    fun fill(binder: OpenBinder, pictures: File) {
        binder.examples.loadAsOwn(household)
        val sections = binder.unit.view().all(Tables.assets)
        val page = File(pictures, PASSPORT_PAGE)
        section(PASSPORT, sections)?.takeIf { page.isFile }?.let { passport ->
            binder.attachments.file(
                DocumentDraft(
                    title = passport.name,
                    fileName = "pasaport.jpg",
                    kind = DocumentKind.IDENTITY,
                    contentType = DocumentDraft.CONTENT_JPEG,
                    pages = listOf(page.readBytes()),
                ),
                asset = passport,
            )
        }
        val photo = File(pictures, CAT_PHOTO)
        section(CAT, sections)?.takeIf { photo.isFile }?.let { binder.assets.setPhoto(it, stored(photo.readBytes())) }
    }

    companion object {
        /** The refs of the sections the scenes open and the pictures go on. */
        const val CAR = "car"
        const val PASSPORT = "passport"
        const val CAT = "cat"

        /** The pictures' files, as scripts/screenshot-pictures.sh names them. */
        const val PASSPORT_PAGE = "passport.jpg"
        const val CAT_PHOTO = "pawpaw.jpg"
        const val INVOICE = "invoice.pdf"

        private const val ASSET = "screenshots.json"

        /** The household as the iPhone app declared it. */
        fun declared(context: Context): ScreenshotHousehold {
            val text = context.assets.open(ASSET).use { it.readBytes().decodeToString() }
            val trip = Json.parseToJsonElement(text).jsonObject.getValue("trip").jsonObject
            fun field(name: String) = trip.getValue(name).jsonPrimitive
            return ScreenshotHousehold(
                household = ExampleHousehold.read(text),
                trip = Trip(
                    startsInDays = field("startsInDays").int,
                    endsInDays = field("endsInDays").int,
                    region = TripRegion.entries.first { it.raw == field("region").content },
                    destination = field("destination").content,
                ),
            )
        }

        private fun stored(bytes: ByteArray): StoredFile = object : StoredFile {
            override val sha256: String = Digests.sha256(bytes)
            override val size: Long = bytes.size.toLong()
            override fun open(): InputStream = bytes.inputStream()
        }
    }
}
