package com.ar.dosarcusina.app.paths

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.appGraph
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.templates.byKey
import java.io.ByteArrayOutputStream

/**
 * What the tests of the app's main paths share: the app as it started on the phone (its graph and
 * binder, opened by `DosarApplication`, never one of their own), placeholder records in it, the
 * fixtures the test APK carries, and the phone's shell. They run against the debug build and against
 * the release build shrunk as Google Play gets it (`-PandroidTestBuildType=release`).
 */
internal object OnThePhone {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    /** The app under test. */
    val app: Context get() = instrumentation.targetContext.applicationContext

    val graph: AppGraph get() = app.appGraph

    /** A fixture in the test APK's own assets (src/androidTest/assets). */
    fun fixture(name: String): ByteArray = instrumentation.context.assets.open(name).use { it.readBytes() }

    /** The binder the app opened as it started, once its built-in categories are in. */
    fun binder(): OpenBinder {
        waitFor("the binder to open") { graph.binder.value is BinderState.Ready }
        val binder = (graph.binder.value as BinderState.Ready).binder
        waitFor("the built-in categories") {
            binder.snapshot.value.all(Tables.templates).byKey().containsKey(BuiltInTemplates.Key.VEHICLE)
        }
        return binder
    }

    /** A placeholder car with a deadline of its own, due [inDays] from today, as the person would add it. */
    fun carWithDeadline(binder: OpenBinder, title: String, inDays: Int): Pair<Asset, Obligation> {
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
        val deadline = binder.obligations.create(title, ObligationKind.LEGAL, today().addingDays(inDays), car)
        binder.refreshSnapshot()
        return car to deadline
    }

    fun today(): CalendarDay = DosarCalendar.today()

    /** The deadline [id] as the binder has it now. */
    fun deadline(binder: OpenBinder, id: java.util.UUID): Obligation? {
        binder.refreshSnapshot()
        return binder.snapshot.value.all(Tables.obligations).firstOrNull { it.id == id }
    }

    /** Lets the app post its reminders (asked on Android 13 and later). */
    fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, POST_NOTIFICATIONS)
        }
    }

    /** Runs [command] in the phone's shell and gives what it printed. */
    fun shell(command: String): String {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
    }

    /** Puts [bytes] in the phone's Downloads, as another app's file the app may be shared. */
    fun download(name: String, mimeType: String, bytes: ByteArray): Uri {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) { "No room in Downloads" }
        checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    /**
     * Waits for [condition], a bound only: the paths take a fraction of it. Waited in vain, it fails
     * with what the app held then ([state]) and every thread's stack, so the failure says whether the
     * app never started, or started and never ended.
     */
    inline fun waitFor(
        what: String,
        timeoutMs: Long = WAIT_MS,
        noinline state: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                waitedInVain("Waited ${timeoutMs / MS_PER_S} s for $what", state)
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    /** Fails a wait, with [state] and every thread's stack, also written to the phone's log. */
    fun waitedInVain(message: String, state: () -> String): Nothing {
        val report = buildString {
            append(message).append('\n')
            runCatching(state).onSuccess { if (it.isNotEmpty()) append(it).append('\n') }
            for ((thread, stack) in Thread.getAllStackTraces().entries.sortedBy { it.key.name }) {
                append('\n').append('"').append(thread.name).append("\" ").append(thread.state).append('\n')
                stack.forEach { append("    at ").append(it).append('\n') }
            }
        }
        report.lineSequence().forEach { Log.e(LOG_TAG, it) }
        throw AssertionError(report)
    }

    const val WAIT_MS = 60_000L
    const val POLL_MS = 100L
    const val MS_PER_S = 1_000L
    private const val LOG_TAG = "DosarPhoneTests"
    private const val TIRAMISU = 33
    private const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
}

/** A one-page invoice typed in Helvetica, placeholder words only, as a bill's PDF is. */
internal object PlaceholderPdf {
    val lines: List<String> = listOf("ENGIE Romania S.A.", "Factura seria AB nr. 123456", "Total de plata: 245,80 lei")

    fun invoice(withDetails: Boolean = false): ByteArray {
        val stream = buildString {
            append("BT\n/F1 12 Tf\n40 760 Td\n")
            lines.forEachIndexed { index, line ->
                if (index > 0) append("0 -24 Td\n")
                append("($line) Tj\n")
            }
            append("ET")
        }
        val objects = mutableListOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
        )
        if (withDetails) objects.add("<< /Title (Factura) /Author (Nume Exemplu) >>")
        val out = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        out.write("%PDF-1.4\n".toByteArray())
        objects.forEachIndexed { index, body ->
            offsets.add(out.size())
            out.write("${index + 1} 0 obj\n$body\nendobj\n".toByteArray())
        }
        val xref = out.size()
        out.write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n".toByteArray())
        offsets.forEach { out.write("${it.toString().padStart(10, '0')} 00000 n \n".toByteArray()) }
        val info = if (withDetails) " /Info ${objects.size} 0 R" else ""
        out.write("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R$info >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
        return out.toByteArray()
    }
}
