package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.capture.StoreCaptureFilingPort
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureRouter
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.capture.CaptureDestination
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import com.ar.dosarcusina.ui.capture.StandaloneCaptureProcessingPort
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * What the person changed in a review comes back over a fresh reading of the page; the rest is as read. As
 * the review's changes in the iOS app's `UnsavedCaptureTests`.
 */
class CaptureReviewKeptTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-12-20T10:00:00Z")

    private fun withBinder(test: (OpenBinder, StoreCaptureFilingPort) -> Unit) {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val state = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) { now }.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        val binder = (state as BinderState.Ready).binder
        try {
            test(binder, StoreCaptureFilingPort(binder = binder, stagingDocuments = CaptureDocumentStore()))
        } finally {
            runBlocking { binder.close() }
        }
    }

    private fun read(key: String, value: CaptureValue) =
        CaptureField(key, value, confidence = 1.0, sourceText = null, tier = CaptureTier.DETERMINISTIC)

    private val policy = CaptureResult(
        id = UUID.randomUUID(),
        kind = CaptureDocumentKind.RCA_POLICY,
        kindConfidence = 1.0,
        fields = listOf(
            read(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(CalendarDay(2027, 5, 14))),
            read(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
        ),
        suggestions = CaptureRouter.route(CaptureDocumentKind.RCA_POLICY, 1.0, emptyList()).suggestions,
        reminder = null,
        recognizedText = "",
        barcodes = emptyList(),
        document = null,
        notices = emptyList(),
    )

    private fun StoreCaptureFilingPort.review(binder: OpenBinder) =
        CaptureReviewState.fromResult(policy, this, binder.snapshot.value)

    private fun CaptureReviewKept.over(review: CaptureReviewState, port: StoreCaptureFilingPort, binder: OpenBinder) =
        puttingBack(review, StandaloneCaptureProcessingPort(), port, binder.snapshot.value)

    /** The draft written as its text and read again. */
    private fun CaptureReviewKept.throughText(): CaptureReviewKept {
        val text = MachineText.json(CaptureReviewKept.codec.encode(this))
        return checkNotNull(CaptureReviewKept.codec.decode(MachineText.parse(text)))
    }

    @Test
    fun `what the person changed is laid over a fresh reading, and the rest is as read`() = withBinder { binder, port ->
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
        binder.refreshSnapshot()
        val opened = port.review(binder)
        assertFalse(opened.hasPersonsChanges)
        val changedDay = CaptureValue.Day(CalendarDay(2027, 6, 1))
        val edited = opened.updatingField(CaptureFieldKeys.EXPIRY_DATE) { it.confirmed(changedDay) }
        val changed = edited
            .copy(fields = edited.fields.filter { it.key != CaptureFieldKeys.LICENSE_PLATE }, title = "RCA Golf")
            .choosingPlace(CaptureDestination.ExistingAsset(car.id))

        val draft = CaptureReviewKept.of(changed).kept(changed.kind).value.throughText()
        val back = draft.over(port.review(binder), port, binder)
        assertEquals(changedDay, back.value(CaptureFieldKeys.EXPIRY_DATE))
        assertNull(back.value(CaptureFieldKeys.LICENSE_PLATE))
        assertEquals("RCA Golf", back.title)
        assertEquals(CaptureDestination.ExistingAsset(car.id), back.destination)
        assertTrue(back.placeConfirmed && back.hasPersonsChanges)
        assertEquals(draft, CaptureReviewKept.of(back), "kept again, it is the same draft")
    }

    @Test
    fun `the kind the person chose comes back, and a section or category gone since doesn't`() =
        withBinder { binder, port ->
            val chosen = port.review(binder).choosingKind(
                CaptureDocumentKind.WARRANTY_CERTIFICATE,
                processingPort = StandaloneCaptureProcessingPort(),
                filingPort = port,
                snap = binder.snapshot.value,
            )
            val gone = listOf(CaptureDestination.ExistingAsset(UUID.randomUUID()), CaptureDestination.NewAsset("gone"))
            for (place in gone) {
                val draft = CaptureReviewKept.of(chosen.choosingPlace(place)).throughText()
                val back = draft.over(port.review(binder), port, binder)
                assertEquals(CaptureDocumentKind.WARRANTY_CERTIFICATE, back.kind)
                assertTrue(back.kindEdited)
                assertFalse(back.placeConfirmed)
            }
        }

    @Test
    fun `every kind of value comes back as it was, and one cleared stays cleared`() {
        val items = listOf(
            CaptureLineItem("Ulei motor", BigDecimal("4"), Money(BigDecimal("250.55")), "oil", isLabour = false),
            CaptureLineItem("Manoperă", isLabour = true),
        )
        val values = listOf(
            CaptureValue.Text("B-123-ABC"),
            CaptureValue.Day(CalendarDay(2027, 6, 1)),
            CaptureValue.MoneyValue(Money(BigDecimal("350"), "EUR")),
            CaptureValue.NumberValue(BigDecimal("12")),
            CaptureValue.Metric(BigDecimal("90000"), MeasurementUnit.KILOMETRES),
            CaptureValue.LineItems(items),
            null,
        )
        val draft = empty.copy(edits = values.mapIndexed { index, value -> CaptureReviewKept.Edit("k$index", value) })
        assertEquals(draft, draft.throughText())
    }

    private val empty = CaptureReviewKept(
        kind = null,
        edits = emptyList(),
        removed = emptyList(),
        title = null,
        place = null,
        newSectionName = null,
        remindsToPay = null,
        keepsPhotoOnRequest = false,
        turnsOnDirectDebit = false,
        isAnotherBill = false,
    )

    @Test
    fun `a card number is masked in the changes, whatever the paper is`() {
        val number = "4111 1111 1111 1111"
        val draft = empty.copy(
            edits = listOf(CaptureReviewKept.Edit(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text("Ana $number"))),
            title = "Card $number",
            newSectionName = number,
        )
        for (kind in listOf(CaptureDocumentKind.RCA_POLICY, CaptureDocumentKind.BANK_CARD)) {
            val kept = draft.kept(kind)
            assertFalse(kept.leftOutCode)
            assertFalse("1111 1111" in MachineText.json(CaptureReviewKept.codec.encode(kept.value)))
        }
    }

    @Test
    fun `a review's changes open as their first version kept them`() {
        val section = UUID.randomUUID()
        val text = """
            {"kind":"rcaPolicy","title":"RCA Golf","removed":["vin"],"isAnotherBill":true,
             "place":{"section":"$section"},
             "edits":[{"key":"expiryDate","value":{"type":"day","value":"2027-06-01"}},{"key":"licensePlate"},
                      {"key":"later","value":{"type":"later type","value":"x"}}]}
        """
        val expected = empty.copy(
            kind = CaptureDocumentKind.RCA_POLICY,
            title = "RCA Golf",
            removed = listOf("vin"),
            isAnotherBill = true,
            place = CaptureDestination.ExistingAsset(section),
            edits = listOf(
                CaptureReviewKept.Edit("expiryDate", CaptureValue.Day(CalendarDay(2027, 6, 1))),
                CaptureReviewKept.Edit("licensePlate", null),
            ),
        )
        assertEquals(expected, CaptureReviewKept.codec.decode(MachineText.parse(text)))
    }
}
