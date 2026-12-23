package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.readings.LowerReadingAsked
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.add.DraftPaper
import com.ar.dosarcusina.ui.add.PickedDocument
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant

/**
 * A visit's invoice stays with the form when its save asks something: the lower counter is answered
 * and the visit is saved with its invoice, whose temporary copy goes only then.
 */
class VisitPaperTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")

    private fun openBinder(): OpenBinder {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
        ) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return (state as BinderState.Ready).binder
    }

    private fun invoice(): PickedDocument {
        val bytes = "%PDF-1.4 factura ENGIE Romania S.A.".toByteArray()
        val file = File(tempDir, "picked-factura.part").apply { writeBytes(bytes) }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return PickedDocument("factura.pdf", "com.adobe.pdf", bytes.size.toLong(), file, digest)
    }

    @Test
    fun `a lower counter asks, and the answered visit is saved with its invoice`() {
        val binder = openBinder()
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            binder.assets.recordReading(car, 120_000.0, ReadingSource.PERSON, at = now.minusSeconds(DAY * 30))
            val form = requireNotNull(VisitForm.of(vehicle))
            val draft = VisitDraft(
                date = now,
                odometer = 100_000.0,
                total = BigDecimal("350"),
                note = "Revizie",
                hasProvider = false,
                hasPaper = true,
            )
            val paper = DraftPaper()
            val picked = invoice()
            paper.put(picked)

            val asked = paper.hold()
            assertThrows<LowerReadingAsked> {
                persistVisit(binder, car, form, draft, asked.paper, true, VisitProviderTyped(), null)
            }
            asked.ended(saved = false)
            assertTrue(picked.tempFile.isFile, "the question leaves the invoice with the form")
            assertSame(picked, paper.picked)

            val answered = paper.hold()
            val answer = LowerReadingAnswer.CORRECT_OLD
            persistVisit(binder, car, form, draft, answered.paper, true, VisitProviderTyped(), answer)
            answered.ended(saved = true)
            assertFalse(picked.tempFile.exists(), "saved, its temporary copy goes")
            binder.refreshSnapshot()
            val snap = binder.snapshot.value
            val entry = snap.all(Tables.history).single { it.asset == car.pk }
            val kept = snap.all(Tables.attachments).single { it.historyEntry == entry.pk }
            assertEquals(picked.sha256, kept.sha256)
        } finally {
            runBlocking { binder.close() }
        }
    }

    private companion object {
        const val DAY = 86_400L
    }
}
