package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.store.ChangeOrigin
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.IssuerLesson
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * A lesson kept before lessons had a category gets it by itself, only where the binder leaves one answer
 * (the iOS app's `CaptureLearnsTests`). Every value is a placeholder.
 */
class LessonCategoriesStepTest {
    private val long = noon("2025-06-01")
    private val binder = TestBinderStore().also { it.launch.installBuiltIns(noon("2026-11-26")) }

    private fun Step.firm(name: String, vararg sections: Asset, taxID: String? = null): Provider {
        val firm = insert(Provider(name = name, taxID = taxID))
        setLinked(Tables.providerAssets, firm.pk, sections.map { it.pk })
        return firm
    }

    private fun Step.lesson(issuer: String, name: String, kind: String, label: String): IssuerLesson = insert(
        IssuerLesson(
            issuerKey = issuer, issuerName = name, kindRaw = kind, fieldKey = "total", label = label, updatedAt = long,
        ),
    )

    /** The category each lesson has now, by its label. */
    private fun categories(): Map<String, String?> =
        binder.snapshot().all(Tables.lessons).associate { it.label to it.categoryKey }

    private fun runAgain(): Int = binder.unit.perform(ChangeOrigin.APP) { step ->
        LessonCategoriesStep.runByItself(step, DataRepairContext(bucharest, binder.now, Catalog.builtIn, binder.locks))
    }

    @Test
    fun olderLessonsGetTheirCategoryOnlyWhereTheBinderLeavesOneAnswer() {
        binder.unit.performPrivate { step ->
            val car = step.insert(Asset(name = "VW Golf 2018", templateKey = "vehicle"))
            val health = step.insert(Asset(name = "Ana Exemplu", templateKey = "health"))
            step.insert(
                Asset(name = "Energie", templateKey = "subscription")
                    .with(SubscriptionFields.PROVIDER to FieldValue.Text("Energie Exemplu")),
            )
            step.firm("Service Exemplu SRL", car, taxID = "12345674")
            step.firm("Firma Exemplu SRL", car, health)
            step.firm("Clinica Exemplu SRL", car)
            step.lesson("name:ENERGIEEXEMPLU", "Energie Exemplu", "utilityInvoice", "Suma de achitat")
            step.lesson("cui:12345674", "Service Exemplu", "serviceInvoice", "Suma datorată")
            step.lesson("name:FIRMAEXEMPLUSRL", "Firma Exemplu SRL", "serviceInvoice", "Suma finală")
            step.lesson("name:CLINICAEXEMPLUSRL", "Clinica Exemplu SRL", "medicalResult", "Suma achitată")
            step.lesson("name:ALTAFIRMA", "Altă Firmă", "serviceInvoice", "Suma facturii")
        }
        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.LESSON_CATEGORIES }, "Nothing to ask")
        val found = categories()
        assertEquals("subscription", found["Suma de achitat"])
        assertEquals("vehicle", found["Suma datorată"], "The same firm by its CUI")
        assertNull(found["Suma finală"], "In two categories: not certain")
        assertNull(found["Suma achitată"], "Its kind of paper is filed in another category")
        assertNull(found["Suma facturii"], "Nothing of the firm's in the binder")
        assertTrue(
            binder.snapshot().all(Tables.lessons).all { it.updatedAt == long },
            "The app's own step gives no change time",
        )
        val before = binder.database()
        assertEquals(0, runAgain(), "Twice is once")
        assertEquals(before, binder.database())
    }

    @Test
    fun aFirmsRecordsAndPapersSayItsCategoryToo() {
        binder.unit.performPrivate { step ->
            val car = step.insert(Asset(name = "VW Golf 2018", templateKey = "vehicle"))
            val deadline = step.insert(Obligation(title = "ITP", dueDayISO = "2027-03-01", asset = car.pk))
            val worked = step.firm("Service Exemplu SRL")
            // A completion with no section of its own is its deadline's.
            val visit = step.insert(HistoryEntry(kindRaw = "visit", title = "ITP", obligation = deadline.pk))
            step.setLinked(Tables.entryProviders, visit.pk, listOf(worked.pk))
            val sent = step.firm("Firma Exemplu SRL")
            step.insert(Attachment(title = "Factura", asset = car.pk, provider = sent.pk))
            step.lesson("name:SERVICEEXEMPLUSRL", "Service Exemplu SRL", "serviceInvoice", "Suma datorată")
            step.lesson("name:FIRMAEXEMPLUSRL", "Firma Exemplu SRL", "serviceInvoice", "Suma finală")
        }
        repairs(binder).detect()
        assertEquals(mapOf("Suma datorată" to "vehicle", "Suma finală" to "vehicle"), categories())
    }

    @Test
    fun aFirmWithARecordWhoseSectionCantBeFoundKeepsItsLessonsBehindTheLocks() {
        binder.unit.performPrivate { step ->
            val car = step.insert(Asset(name = "VW Golf 2018", templateKey = "vehicle"))
            val firm = step.firm("Firma Exemplu SRL", car)
            // Its section was deleted on another device: only its id still names it.
            val visit = step.insert(HistoryEntry(kindRaw = "visit", title = "Revizie", assetID = UUID.randomUUID()))
            step.setLinked(Tables.entryProviders, visit.pk, listOf(firm.pk))
            step.lesson("name:FIRMAEXEMPLUSRL", "Firma Exemplu SRL", "serviceInvoice", "Suma finală")
        }
        assertEquals(0, runAgain())
        assertNull(categories()["Suma finală"])
    }

    @Test
    fun aPaperThatLostItsOwnSectionLeavesTheCategoryUnknownThoughItsDeadlinesIsLocked() {
        val paper = binder.unit.performPrivate { step ->
            val health = step.insert(Asset(name = "Ana Exemplu", templateKey = "health"))
            val check = step.insert(Obligation(title = "Control", dueDayISO = "2027-03-01", asset = health.pk))
            val firm = step.firm("Clinica Exemplu SRL")
            step.lesson("name:CLINICAEXEMPLUSRL", "Clinica Exemplu SRL", "medicalResult", "Suma achitată")
            step.insert(
                Attachment(
                    title = "Analize", assetID = UUID.randomUUID(), obligation = check.pk, provider = firm.pk,
                ),
            )
        }
        assertEquals(0, runAgain())
        assertNull(categories()["Suma achitată"])

        binder.unit.performPrivate { step -> step.delete(binder.stored(paper)) }
        assertEquals(0, runAgain(), "Nothing of the firm's is left to say it")
    }
}
