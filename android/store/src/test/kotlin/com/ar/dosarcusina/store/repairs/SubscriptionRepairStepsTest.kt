package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.readings.basis
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A subscription's codes and indexes an earlier version kept wrongly, as the iOS app's tests of
 * `SubscriptionCodesStep` and `EstimatedBillReadingsStep`: moved or marked only where the subscription's own papers
 * say so. Placeholder data only.
 */
class SubscriptionRepairStepsTest {
    private val binder = TestBinderStore()

    private fun subscription(name: String, service: String, codes: Map<String, String> = emptyMap()): Asset {
        binder.launch.installBuiltIns(binder.now)
        val template = binder.snapshot().all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.SUBSCRIPTION)
        val made = AssetActions(binder.unit).create(
            name = name,
            template = template,
            values = FieldValues(mapOf(SubscriptionFields.SERVICE to FieldValue.Text(service))),
        )
        // As an earlier version kept them, whichever the service has.
        val kept = codes.map { (field, value) -> field to FieldValue.Text(value) }.toTypedArray()
        binder.unit.perform { step -> step.update(binder.stored(made).with(*kept)) }
        return binder.stored(made)
    }

    private fun paper(on: Asset?, text: String?, entry: HistoryEntry? = null, reading: MeasurementLog? = null) =
        binder.unit.perform { step ->
            step.insert(
                Attachment(
                    fileName = "factura.pdf",
                    contentType = "com.adobe.pdf",
                    kindRaw = DocumentKind.INVOICE.raw,
                    extractedText = text,
                    asset = on?.pk,
                    historyEntry = entry?.pk,
                    measurement = reading?.pk,
                ),
            )
        }

    private fun code(asset: Asset, field: String): String? =
        (binder.stored(asset).keptValues.value[field] as? FieldValue.Text)?.value

    // Subscription codes

    @Test
    fun `a code moves only where the subscription's papers say what it is`() {
        // The billing account, kept as the client code by the reader before subscriptions had one.
        val internet = subscription("Internet Exemplu", INTERNET, mapOf(SubscriptionFields.CLIENT_CODE to "3000000000"))
        paper(internet, TELECOM_CONTRACT)
        // A client code that is one.
        val rightly = subscription("Internet acasă", INTERNET, mapOf(SubscriptionFields.CLIENT_CODE to "2000000000"))
        paper(rightly, TELECOM_CONTRACT)
        // A water bill's place code, kept as a gas code.
        val water = subscription("Apă", "service.water", mapOf(SubscriptionFields.CLC to "400000001"))
        paper(water, WATER_BILL)
        // Nothing to tell by: typed by hand, no paper.
        val typed = subscription("Telefon", "service.mobile", mapOf(SubscriptionFields.CLIENT_CODE to "3000000000"))
        // Its account already holds another value: not certain.
        val taken = subscription(
            "Internet birou",
            INTERNET,
            mapOf(SubscriptionFields.CLIENT_CODE to "3000000000", SubscriptionFields.ACCOUNT to "3000000009"),
        )
        paper(taken, TELECOM_CONTRACT)

        val found = applyTwice(binder, DataRepairStepId.SUBSCRIPTION_CODES) {
            assertEquals("3000000000", code(internet, SubscriptionFields.ACCOUNT))
            assertNull(code(internet, SubscriptionFields.CLIENT_CODE))
            assertEquals("400000001", code(water, SubscriptionFields.PLACE_CODE))
            assertNull(code(water, SubscriptionFields.CLC))
            assertEquals("2000000000", code(rightly, SubscriptionFields.CLIENT_CODE), "A client code called one stays")
            assertEquals("3000000000", code(typed, SubscriptionFields.CLIENT_CODE), "Nothing guessed without a paper")
            assertEquals("3000000000", code(taken, SubscriptionFields.CLIENT_CODE))
            assertEquals("3000000009", code(taken, SubscriptionFields.ACCOUNT))
        }
        assertEquals(2, found.size)
        assertTrue(found.all { it.isFixable })
        assertEquals(
            setOf(
                "subscription-codes:${RepairReading.key(internet.id)}:clientCode:account:3000000000",
                "subscription-codes:${RepairReading.key(water.id)}:clc:placeCode:400000001",
            ),
            found.map { it.id }.toSet(),
        )
    }

    @Test
    fun `a record's paper in Istoric says it too, and an account holding the same value takes it`() {
        val internet = subscription(
            "Internet Exemplu",
            INTERNET,
            mapOf(SubscriptionFields.CLIENT_CODE to "3000000000", SubscriptionFields.ACCOUNT to "3000000000"),
        )
        val bill = binder.unit.perform { step ->
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw,
                    title = "Factură",
                    occurredAt = noon("2026-10-05"),
                    asset = internet.pk,
                ),
            )
        }
        paper(null, TELECOM_CONTRACT, entry = bill)

        applyTwice(binder, DataRepairStepId.SUBSCRIPTION_CODES) {
            assertEquals("3000000000", code(internet, SubscriptionFields.ACCOUNT))
            assertNull(code(internet, SubscriptionFields.CLIENT_CODE))
        }
    }

    @Test
    fun `two codes said to be the same one, or a code its service lacks, stay`() {
        // Both kept values are read as the billing account: neither is certain.
        val twice = subscription(
            "Internet Exemplu",
            INTERNET,
            mapOf(SubscriptionFields.CLIENT_CODE to "3000000000", SubscriptionFields.CONTRACT_NUMBER to "3000000000"),
        )
        paper(twice, TELECOM_CONTRACT)
        // A service that isn't known says nothing of which codes it has.
        val unknown = subscription("Abonament", "", mapOf(SubscriptionFields.CLIENT_CODE to "3000000000"))
        paper(unknown, TELECOM_CONTRACT)

        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.SUBSCRIPTION_CODES })
    }

    // Estimated indexes

    private fun gasReading(gas: Asset, value: Double, day: String, kind: MeasurementKind = MeasurementKind.GAS) =
        binder.unit.perform { step ->
            step.insert(
                MeasurementLog(
                    kindRaw = kind.raw,
                    value = value,
                    unit = (kind.defaultUnit ?: MeasurementUnit.CUBIC_METRES).key,
                    recordedAt = noon(day),
                    asset = gas.pk,
                ),
            )
        }

    @Test
    fun `a bill whose kept text says estimated is offered and marked once approved`() {
        val gas = subscription("Gaze – ENGIE Romania S.A.", "service.gas")
        val june = gasReading(gas, 10_000.0, "2026-06-05")
        val september = gasReading(gas, 10_300.0, "2026-09-05")
        paper(gas, ESTIMATED_BILL, reading = september)
        paper(gas, "Index nou: 10.000", reading = june)

        val found = applyTwice(binder, DataRepairStepId.ESTIMATED_BILL_READINGS) {
            assertNull(binder.stored(june).basis)
            assertEquals(ReadingBasis.ESTIMATED, binder.stored(september).basis)
        }
        assertEquals(1, found.size, "Only the bill that says its index was estimated")
        assertEquals("estimated-bill-readings:${RepairReading.key(september.id)}:10300.0", found.single().id)
    }

    @Test
    fun `only the reading's own bill, printing that index, on a counter that may be estimated`() {
        val gas = subscription("Gaze – ENGIE Romania S.A.", "service.gas")
        // An estimated bill beside the reading, on the same day, but not the reading's own.
        gasReading(gas, 10_300.0, "2026-09-05")
        binder.now = noon("2026-09-05")
        paper(gas, ESTIMATED_BILL)
        // The reading's own bill prints another index.
        val other = gasReading(gas, 10_400.0, "2026-10-05")
        paper(gas, ESTIMATED_BILL, reading = other)
        // A car's kilometres are always read.
        val vehicle = binder.snapshot().all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = AssetActions(binder.unit).create(name = "VW Golf 2018", template = vehicle, values = FieldValues())
        val km = gasReading(car, 10_300.0, "2026-09-05", MeasurementKind.ODOMETER)
        paper(car, ESTIMATED_BILL, reading = km)

        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.ESTIMATED_BILL_READINGS })
    }

    private companion object {
        const val INTERNET = "service.internetTV"

        val TELECOM_CONTRACT = """
            Furnizor Exemplu S.A.
            CONTRACT DE ABONAMENT pentru servicii de comunicații electronice
            Contract nr. VDF-000123 din data 15.03.2026
            Cod client: 2000000000
            Cont de facturare: 3000000000
            Adresa de instalare: Str. Exemplului nr. 5, bl. A1, ap. 12, București
            Servicii: internet fix prin fibră optică, televiziune, telefonie fixă
            Abonament lunar: 45,00 lei
            Perioada minimă: 24 de luni
        """.trimIndent()

        val WATER_BILL = """
            Apa Exemplu S.A.
            FACTURĂ FISCALĂ seria EX nr. 000000001
            Apă potabilă și canalizare
            Cod client: 1000000000
            Cod loc de consum: 400000001
            Data scadenței: 25.10.2026
            Total de plată: 85,30 lei
        """.trimIndent()

        val ESTIMATED_BILL = """
            ENGIE Romania S.A.
            Data emiterii: 05.09.2026
            Index nou estimat: 10.300
            Total de plata: 245,30 lei
        """.trimIndent()
    }
}
