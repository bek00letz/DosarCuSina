package com.ar.dosarcusina.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.graphics.createBitmap
import androidx.lifecycle.lifecycleScope
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.readiness.ReadinessRoute
import com.ar.dosarcusina.core.readiness.TripPlan
import com.ar.dosarcusina.core.readiness.TripPlans
import com.ar.dosarcusina.core.readiness.TripTraveller
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.view
import com.ar.dosarcusina.ui.capture.CaptureFlowInput
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.shell.AppNavigator
import com.ar.dosarcusina.ui.shell.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Google Play's screenshots, in debug builds only (src/release has a stage that does nothing), as the
 * iPhone app's `ScreenshotStage`: `scripts/play-screenshots.sh` leaves a file naming the run in the
 * app's own folder ([RUN_FILE]), and while it is there the app keeps everything in a folder of that
 * run's ([places]), never the binder of the person using the build. The script then opens the app at
 * each scene ([EXTRA_SCENE]); at the run's first launch the stage fills the run's empty binder with
 * the screenshots' made-up household ([ScreenshotHousehold]), through the same steps the examples
 * take but as the person's own, with the pictures the script left in the run's [PICTURES] folder,
 * keeps its trip, and opens the scene's screen; the capture scene's invoice is opened from Add's
 * root ([captureInput]), as a file just picked. [Scene.ICON] draws the launcher icon for the
 * listing instead.
 */
object ScreenshotStage {
    /** Each screen the listing shows, by the name the script opens it with, and the listing's icon. */
    enum class Scene(val raw: String) {
        BINDER("binder"),
        UPCOMING("upcoming"),
        CAR("car"),
        DOCUMENT("document"),
        CAPTURE("capture"),
        TRIP("trip"),
        SEARCH("search"),
        ICON("icon"),
        ;

        companion object {
            fun of(raw: String?): Scene? = entries.firstOrNull { it.raw == raw }
        }
    }

    /** The intent's extra naming the scene. */
    const val EXTRA_SCENE = "dosar.screenshots.scene"

    /** The file, in the app's files folder, naming the run while one is under way. */
    private const val RUN_FILE = "screenshot-run"

    /** The folder, in the run's, where the script leaves the household's pictures. */
    const val PICTURES = "pictures"

    /** The listing's icon, in the run's folder: 512 pixels square, as Play asks. */
    const val ICON_FILE = "play-icon-512.png"
    private const val ICON_SIZE = 512

    private const val TAG = "DosarScreenshots"

    /** The scene this launch opened; the capture scene's invoice is read once ([captureInput]). */
    @Volatile private var scene: Scene? = null

    @Volatile private var hasOpenedCapture = false

    /** The run's places while a run is under way; null in every other launch. */
    private fun sinceStart(): Long = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()

    fun places(context: Context): AppPlaces? {
        val folder = runFolder(context) ?: return null
        return AppPlaces.under(files = folder, cache = File(context.cacheDir, folder.relativeTo(context.filesDir).path))
    }

    /** Opens [intent]'s scene, in a screenshot run only; does nothing in any other launch. */
    fun prepare(activity: ComponentActivity, intent: Intent?, navigator: AppNavigator) {
        val scene = Scene.of(intent?.getStringExtra(EXTRA_SCENE)) ?: return
        val run = runFolder(activity) ?: return Unit.also { Log.w(TAG, "No screenshot run: ${scene.raw} left") }
        this.scene = scene
        activity.lifecycleScope.launch {
            if (scene == Scene.ICON) {
                withContext(Dispatchers.IO) { drawIcon(activity, File(run, ICON_FILE)) }
                Log.i(TAG, "ready ${scene.raw}")
                return@launch
            }
            val graph = activity.appGraph
            Log.i(TAG, "timing: activity at ${sinceStart()} ms")
            val binder = graph.ready() ?: return@launch Unit.also { Log.e(TAG, "The run's binder didn't open") }
            Log.i(TAG, "timing: binder open at ${sinceStart()} ms")
            val stage = withContext(Dispatchers.IO) { ScreenshotHousehold.declared(activity) }
            val sections = withContext(Dispatchers.IO) {
                if (binder.unit.view().all(Tables.assets).isEmpty()) {
                    stage.fill(binder, File(run, PICTURES))
                    Log.i(TAG, "timing: household made at ${sinceStart()} ms")
                    keepTrip(graph.trips, stage.trip, binder.unit.view().all(Tables.assets))
                    Log.i(TAG, "timing: trip kept at ${sinceStart()} ms")
                }
                binder.unit.view().all(Tables.assets)
            }
            route(scene, stage, sections)?.let(navigator::open)
            Log.i(TAG, "timing: ready at ${sinceStart()} ms")
            Log.i(TAG, "ready ${scene.raw}")
        }
    }

    /**
     * The capture scene's invoice (the iPhone app's practice invoice in the household's names), read
     * as if just picked; null in every other launch, and after the first time. Add's root opens it.
     */
    fun captureInput(context: Context): CaptureFlowInput? {
        if (scene != Scene.CAPTURE || hasOpenedCapture) return null
        val invoice = runFolder(context)?.let { File(it, "$PICTURES/${ScreenshotHousehold.INVOICE}") }
            ?.takeIf(File::isFile) ?: return null
        hasOpenedCapture = true
        return CaptureFlowInput(payload = CapturePayload.Pdf(bytes = invoice.readBytes(), displayName = "factura.pdf"))
    }

    /** The run's folder in the app's files, while the script's file names one. */
    private fun runFolder(context: Context): File? {
        val file = File(context.filesDir, RUN_FILE)
        if (!file.isFile) return null
        val run = file.readText().filter(Char::isLetterOrDigit)
        return File(context.filesDir, "screenshots/${run.ifEmpty { "run" }}")
    }

    /** Where the scene opens. */
    private fun route(scene: Scene, stage: ScreenshotHousehold, sections: List<Asset>): AppRoute? {
        fun section(ref: String): AppRoute? = stage.section(ref, sections)?.let { AppRoute.Asset(it.id) }
        return when (scene) {
            Scene.BINDER -> AppRoute.Home
            Scene.UPCOMING -> AppRoute.Upcoming
            Scene.CAR -> section(ScreenshotHousehold.CAR)
            Scene.DOCUMENT -> section(ScreenshotHousehold.PASSPORT)
            Scene.CAPTURE -> AppRoute.Intake
            Scene.TRIP -> AppRoute.Readiness(ReadinessRoute.Trip(holderID = null))
            Scene.SEARCH -> AppRoute.Search
            Scene.ICON -> null
        }
    }

    /** The household's trip, in place of any kept before: everyone, by car. */
    private fun keepTrip(trips: TripPlans, trip: ScreenshotHousehold.Trip, sections: List<Asset>) {
        val today = CalendarDay.of(Instant.now(), DosarCalendar.zone())
        trips.clear()
        trips.save(
            TripPlan(
                id = UUID.randomUUID(),
                start = today.addingDays(trip.startsInDays),
                end = today.addingDays(trip.endsInDays),
                region = trip.region,
                destination = trip.destination,
                travellers = sections.filter { it.templateKey == BuiltInTemplates.Key.MEMBER }
                    .map { TripTraveller.Member(it.id) }.toSet(),
                vehicles = sections.filter { it.templateKey == BuiltInTemplates.Key.VEHICLE }.map { it.id }.toSet(),
            ),
        )
    }

    /**
     * The launcher icon as Play shows it: its two layers drawn as the launcher draws them, the
     * middle 72 of their 108 units filling the square (Play rounds the corners itself), on a
     * 32-bit picture.
     */
    private fun drawIcon(context: Context, file: File) {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val bitmap = createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // The layers are 108 units across; the launcher shows the middle 72.
        val bleed = ICON_SIZE * (LAYER_UNITS - VISIBLE_UNITS) / VISIBLE_UNITS / 2
        for (layer in listOfNotNull(icon.background, icon.foreground)) {
            layer.setBounds(-bleed, -bleed, ICON_SIZE + bleed, ICON_SIZE + bleed)
            layer.draw(canvas)
        }
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private const val LAYER_UNITS = 108
    private const val VISIBLE_UNITS = 72
}
