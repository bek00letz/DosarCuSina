package com.ar.dosarcusina.app.capture

import android.content.ContextWrapper
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.capture.CaptureFilingError
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.capture.CaptureDestination
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Filing a capture goes through the locks of where it writes twice: before (opened with Face ID while
 * the review is on screen) and as it files, read again from the binder as it is then, so a lock that
 * came on between the two is never written through, whether or not the session is open.
 */
class CaptureFilingLocksTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")

    private fun openBinder(): OpenBinder {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return (state as BinderState.Ready).binder
    }

    private fun testContext() = object : ContextWrapper(null) {
        override fun getCacheDir(): File = File(tempDir, "cache").apply { mkdirs() }
    }

    private fun reading() = CaptureResult(
        id = UUID.randomUUID(),
        kind = CaptureDocumentKind.RCA_POLICY,
        kindConfidence = 0.9,
        fields = emptyList(),
        suggestions = emptyList(),
        reminder = null,
        recognizedText = "",
        barcodes = emptyList(),
        document = CapturedDocumentRef(
            storageKey = "doc-key",
            fileName = "polita.jpg",
            contentKind = "public.jpeg",
            pageCount = 1,
        ),
        notices = emptyList(),
        readWithCloudModel = false,
    )

    @Test
    fun `a category locked between the step before the save and the save itself refuses to file`() = runBlocking {
        val binder = openBinder()
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            binder.refreshSnapshot()
            val port = StoreCaptureFilingPort(binder = binder, stagingDocuments = CaptureDocumentStore())
            val read = CaptureReviewState.fromResult(reading(), port, binder.snapshot.value, preferredAssetId = car.id)
            val review = read.choosingPlace(CaptureDestination.ExistingAsset(car.id))
            val payload = CapturePayload.Images(listOf(CapturePayload.Images.Page(byteArrayOf(1))))

            var asked = 0
            val prepared = port.prepare(review, payload) {
                asked += 1
                true
            }
            assertEquals(0, asked, "nothing is locked yet: nothing to open")
            assertEquals(emptySet<RecordLock>(), prepared.opened)

            binder.templates.setSensitive(vehicle, isSensitive = true)
            binder.refreshSnapshot()

            assertThrows<CaptureFilingError.Locked> { port.file(testContext(), prepared) }

            // Asked again, the save opens the lock it goes through, and keeps which.
            val again = port.prepare(review, payload) {
                asked += 1
                true
            }
            assertEquals(1, asked)
            assertEquals(setOf(RecordLock.Section(car.id)), again.opened)
        } finally {
            binder.close()
        }
    }
}
