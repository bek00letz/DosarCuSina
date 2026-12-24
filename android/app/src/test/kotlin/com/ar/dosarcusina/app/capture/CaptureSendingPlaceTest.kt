package com.ar.dosarcusina.app.capture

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
import com.ar.dosarcusina.core.capture.CaptureRouter
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.capture.CaptureDestination
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import com.ar.dosarcusina.ui.capture.sectionLocks
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Whether a page may go to the AI provider by itself is asked of the place the review proposes, read
 * through the filing port as the save would file it: the place the person is shown is the place that
 * decides. As the iOS app's `CaptureSendingTests`.
 */
class CaptureSendingPlaceTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")

    private fun withBinder(test: (OpenBinder, StoreCaptureFilingPort) -> Unit) {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        val binder = (state as BinderState.Ready).binder
        try {
            test(binder, StoreCaptureFilingPort(binder = binder, stagingDocuments = CaptureDocumentStore()))
        } finally {
            runBlocking { binder.close() }
        }
    }

    private fun reading(kind: CaptureDocumentKind): CaptureResult = CaptureResult(
        id = UUID.randomUUID(),
        kind = kind,
        kindConfidence = 0.9,
        fields = emptyList(),
        suggestions = CaptureRouter.route(kind, 0.9, emptyList()).suggestions,
        reminder = null,
        recognizedText = "",
        barcodes = emptyList(),
        document = null,
        notices = emptyList(),
    )

    private fun OpenBinder.lock(key: String) {
        templates.setSensitive(snapshot.value.all(Tables.templates).byKey().getValue(key), isSensitive = true)
        refreshSnapshot()
    }

    /** Opens a category that starts locked (a person's documents), as Setări does after the phone's unlock. */
    private fun OpenBinder.open(key: String) {
        val lowering = runBlocking { UnlockSession(LockPrompt.Direct).confirmLowering("Confirmă că ești tu.") }
        templates.setSensitive(snapshot.value.all(Tables.templates).byKey().getValue(key), false, lowering)
        refreshSnapshot()
    }

    private fun OpenBinder.section(name: String, key: String) =
        assets.create(name, snapshot.value.all(Tables.templates).byKey().getValue(key), FieldValues()).also {
            refreshSnapshot()
        }

    private fun StoreCaptureFilingPort.heads(
        binder: OpenBinder,
        kind: CaptureDocumentKind,
        place: CaptureDestination,
    ) = headsForProtectedPlace(
            CaptureReviewState.fromResult(reading(kind), this, binder.snapshot.value).choosingPlace(place),
            binder.snapshot.value,
        )

    /** What the place rule read, for a failed check: the locked categories and the place the save files to. */
    private fun StoreCaptureFilingPort.whyProtected(
        binder: OpenBinder,
        kind: CaptureDocumentKind,
        place: CaptureDestination,
    ): String {
        val snap = binder.snapshot.value
        val review = toStoreReview(CaptureReviewState.fromResult(reading(kind), this, snap).choosingPlace(place), snap)
        return "locked ${binder.binderLocks(snap).lockedKeys}, filed to ${review.destination}, " +
            "holder ${review.selectedHolder?.templateKey}, new holder ${review.newHolderName}"
    }

    @Test
    fun `no place chosen is protected when a category the reading suggests is locked, and open otherwise`() =
        withBinder { binder, port ->
            assertFalse(port.heads(binder, CaptureDocumentKind.RCA_POLICY, CaptureDestination.None))
            binder.lock(BuiltInTemplates.Key.VEHICLE)
            assertTrue(port.heads(binder, CaptureDocumentKind.RCA_POLICY, CaptureDestination.None))
        }

    @Test
    fun `a personal document under an open person is protected when the documents' category is locked`() =
        withBinder { binder, port ->
            // A person's documents start locked: opened here, so the lock below is the one that decides.
            binder.open(BuiltInTemplates.Key.DOCUMENTS)
            val person = binder.section("Ana", BuiltInTemplates.Key.MEMBER)
            val underPerson = CaptureDestination.ExistingAsset(person.id)
            assertFalse(port.heads(binder, CaptureDocumentKind.IDENTITY_CARD, underPerson)) {
                port.whyProtected(binder, CaptureDocumentKind.IDENTITY_CARD, underPerson)
            }
            binder.lock(BuiltInTemplates.Key.DOCUMENTS)
            assertTrue(port.heads(binder, CaptureDocumentKind.IDENTITY_CARD, underPerson))
            val newPerson = CaptureDestination.NewAsset(BuiltInTemplates.Key.MEMBER)
            assertTrue(port.heads(binder, CaptureDocumentKind.IDENTITY_CARD, newPerson), "and for a new person too")
        }

    @Test
    fun `a bill under an open home is protected when the subscriptions' category is locked`() =
        withBinder { binder, port ->
            val home = binder.section("Acasă", BuiltInTemplates.Key.HOME)
            val underHome = CaptureDestination.ExistingAsset(home.id)
            assertFalse(port.heads(binder, CaptureDocumentKind.UTILITY_INVOICE, underHome))
            binder.lock(BuiltInTemplates.Key.SUBSCRIPTION)
            assertTrue(port.heads(binder, CaptureDocumentKind.UTILITY_INVOICE, underHome))
        }

    @Test
    fun `a section that can't be found counts as locked`() = withBinder { binder, port ->
        val gone = CaptureDestination.ExistingAsset(UUID.randomUUID())
        assertTrue(port.heads(binder, CaptureDocumentKind.RCA_POLICY, gone))
        assertEquals(
            setOf(RecordLock.UnknownSection),
            sectionLocks(gone, binder.snapshot.value, binder.binderLocks()),
        )
    }
}
