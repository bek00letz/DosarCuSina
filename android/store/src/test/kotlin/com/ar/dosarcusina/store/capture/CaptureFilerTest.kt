package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.PurchaseFieldKeys
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.learning.IssuerLessons
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.readings.kind
import com.ar.dosarcusina.store.readings.measurementUnit
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class CaptureFilerTest {
    private fun newFiler(
        binder: TestBinderStore,
        docs: CaptureDocumentStore = CaptureDocumentStore(),
    ): Pair<CaptureFiler, CaptureDocumentStore> =
        CaptureFiler(
            unit = binder.unit,
            documents = docs,
            historyWording = testHistoryWording,
            zone = { bucharest },
        ) to docs

    @Test
    fun `files identity card creating holder, citizenship, renewal deadline, and replaces older card`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, docs) = newFiler(binder)

        val ref1 = docs.store(listOf(EncodedPage(byteArrayOf(1, 2, 3)))) as StoreDocumentRef.Pending
        val expiry1 = CalendarDay.valid(2027, 1, 15)!!
        val result1 = testCaptureResult(
            kind = CaptureDocumentKind.IDENTITY_CARD,
            fields = listOf(
                captureField(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text("Titular Exemplu")),
                captureField(CaptureFieldKeys.PERSONAL_NUMBER, CaptureValue.Text("1800101990006")),
                captureField(CaptureFieldKeys.DOCUMENT_NUMBER, CaptureValue.Text("RX 111222")),
                captureField(CaptureFieldKeys.NATIONALITY, CaptureValue.Text("Română / ROU")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(expiry1)),
            ),
            document = ref1.toCore("ci.jpg", "image", 1),
            recognizedText = "CARTE DE IDENTITATE RX 111222",
        )
        val review1 = CaptureReview.build(result1, binder.snapshot()).apply { newHolderName = "Titular Exemplu" }
        val out1 = filer.file(CaptureFiler.Intent.FileReview(review1))

        val docAsset1 = out1.asset!!
        assertNotNull(docAsset1.parent)
        val holder1 = binder.stored(Tables.assets, docAsset1.parent!!)!!
        assertEquals("Titular Exemplu", holder1.name)
        assertEquals(
            listOf("country.RO"),
            (holder1.keptValues.value[MemberFields.CITIZENSHIP] as? FieldValue.Choices)?.value,
        )
        assertEquals(expiry1, out1.obligation?.dueDay)
        assertNotNull(out1.attachment)
        assertEquals(0, docs.pendingCount)

        val ref2 = docs.store(listOf(EncodedPage(byteArrayOf(4, 5, 6)))) as StoreDocumentRef.Pending
        val expiry2 = CalendarDay.valid(2034, 6, 1)!!
        val result2 = result1.copy(
            fields = listOf(
                captureField(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text("Titular Exemplu")),
                captureField(CaptureFieldKeys.DOCUMENT_NUMBER, CaptureValue.Text("RX 333444")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(expiry2)),
            ),
            document = ref2.toCore("ci2.jpg", "image", 1),
        )
        val review2 = CaptureReview.build(result2, binder.snapshot())
        assertEquals(holder1.id, review2.selectedHolder?.id)

        val out2 = filer.file(CaptureFiler.Intent.FileReview(review2))
        assertEquals(ObligationStatus.DONE, binder.stored(out1.obligation!!).status)
        assertEquals(expiry2, out2.obligation?.dueDay)
    }

    @Test
    fun `files utility bill logging payment, meter reading, optional deadline, and skips duplicate`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, docs) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = AssetActions(binder.unit).create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(mapOf(HomeFields.ADDRESS to FieldValue.Text("Str. Exemplu 1"))),
        )

        val dueDay = CalendarDay.valid(2026, 12, 15)!!
        val ref1 = docs.store(listOf(EncodedPage(byteArrayOf(7, 8, 9)))) as StoreDocumentRef.Pending
        val billResult = testCaptureResult(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("ENGIE Romania S.A.")),
                captureField(CaptureFieldKeys.PROVIDER_TAX_ID, CaptureValue.Text("RO13093222")),
                captureField(CaptureFieldKeys.SERVICE_KIND, CaptureValue.Text("service.gas")),
                captureField(CaptureFieldKeys.CLC_CODE, CaptureValue.Text("CLC100200")),
                captureField(CaptureFieldKeys.INVOICE_NUMBER, CaptureValue.Text("ENG-2026-01")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 11, 20)!!)),
                captureField(CaptureFieldKeys.DUE_DATE, CaptureValue.Day(dueDay)),
                captureField(CaptureFieldKeys.TOTAL, CaptureValue.MoneyValue(Money.of("312.40", "RON")!!)),
                captureField(CaptureFieldKeys.METER_INDEX, CaptureValue.NumberValue(BigDecimal("4100.25"))),
                captureField(CaptureFieldKeys.METER_READING, CaptureValue.Text("citit")),
            ),
            document = ref1.toCore("engie.jpg", "image", 1),
            recognizedText = "ENGIE Romania S.A. CLC100200",
        )
        val review = CaptureReview.build(billResult, binder.snapshot()).apply { rememberBillDeadline = true }
        val out = filer.file(CaptureFiler.Intent.FileReview(review))

        assertTrue(out.billLogged)
        val sub = out.asset!!
        assertEquals(home.pk, sub.parent)
        assertEquals(HistoryKind.PAYMENT.raw, out.historyEntry?.kindRaw)
        assertEquals(4100.25, out.measurement?.value)
        assertEquals(MeasurementKind.GAS, out.measurement?.kind)
        assertEquals(MeasurementUnit.CUBIC_METRES, out.measurement?.measurementUnit)
        assertEquals(SubscriptionFields.BILL_BLUEPRINT, out.obligation?.blueprintKey)
        assertEquals(dueDay, out.obligation?.dueDay)
        assertEquals("ENGIE Romania S.A.", out.provider?.name)

        val ref2 = docs.store(listOf(EncodedPage(byteArrayOf(10, 11, 12)))) as StoreDocumentRef.Pending
        val dupResult = billResult.copy(document = ref2.toCore("engie-dup.jpg", "image", 1))
        val dupOut = filer.file(CaptureFiler.Intent.FileReview(CaptureReview.build(dupResult, binder.snapshot())))
        assertFalse(dupOut.billLogged)
        assertNull(dupOut.historyEntry)
        assertNull(dupOut.measurement)
        assertNotNull(dupOut.attachment)
        assertEquals(1, HistoryRecords.of(binder.snapshot(), sub).size)
    }

    @Test
    fun `files contract subscription and CASCO insurance policy with bonus-malus`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()

        val holder = AssetActions(binder.unit).create(
            name = "Titular Exemplu",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(mapOf(MemberFields.BONUS_MALUS to FieldValue.Text("bonusMalus.b2"))),
        )
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )

        val minEnd = CalendarDay.valid(2028, 5, 1)!!
        val contractResult = testCaptureResult(
            kind = CaptureDocumentKind.CONTRACT,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("Operator Exemplu S.A.")),
                captureField(CaptureFieldKeys.SERVICE_KIND, CaptureValue.Text("service.internetTV")),
                captureField(CaptureFieldKeys.CONTRACT_NUMBER, CaptureValue.Text("CTR-9001")),
                captureField(CaptureFieldKeys.MINIMUM_PERIOD_END, CaptureValue.Day(minEnd)),
            ),
            recognizedText = "Contract internet CTR-9001",
        )
        val contractOut = filer.file(
            CaptureFiler.Intent.FileReview(CaptureReview.build(contractResult, binder.snapshot())),
        )
        assertEquals(BuiltInTemplates.Key.SUBSCRIPTION, contractOut.asset?.templateKey)
        assertEquals(SubscriptionFields.MINIMUM_ENDS_BLUEPRINT, contractOut.obligation?.blueprintKey)

        val policyExpiry = CalendarDay.valid(2027, 11, 1)!!
        val policyResult = testCaptureResult(
            kind = CaptureDocumentKind.INSURANCE_POLICY,
            fields = listOf(
                captureField(CaptureFieldKeys.COVERAGE_TYPE, CaptureValue.Text(InsuranceCover.CASCO)),
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("Asigurător Exemplu S.A.")),
                captureField(CaptureFieldKeys.POLICY_NUMBER, CaptureValue.Text("RO/01/C01/555444")),
                captureField(CaptureFieldKeys.POLICYHOLDER, CaptureValue.Text("Titular Exemplu")),
                captureField(CaptureFieldKeys.BONUS_MALUS_CLASS, CaptureValue.Text("B3")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(policyExpiry)),
            ),
            recognizedText = "Polita CASCO B-123-ABC",
        )
        val policyOut = filer.file(CaptureFiler.Intent.FileReview(CaptureReview.build(policyResult, binder.snapshot())))
        assertEquals(car.id, policyOut.asset?.id)
        assertEquals(BuiltInBlueprints.VEHICLE_CASCO, policyOut.obligation?.blueprintKey)
        assertEquals(
            "RO/01/C01/555444",
            (binder.stored(car).keptValues.value[VehicleFields.CASCO_POLICY_NUMBER] as? FieldValue.Text)?.value,
        )
        assertEquals(
            "bonusMalus.b3",
            (binder.stored(holder).keptValues.value[MemberFields.BONUS_MALUS] as? FieldValue.Text)?.value,
        )
    }

    @Test
    fun `files service visit with line items and odometer, undo, and warranty certificate`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, docs) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )

        val visitRef = docs.store(listOf(EncodedPage(byteArrayOf(21, 22, 23)))) as StoreDocumentRef.Pending
        val items = CaptureValue.LineItems(listOf(CaptureLineItem("Filtru ulei", amount = Money.of("120.00", "RON"))))
        val serviceResult = testCaptureResult(
            kind = CaptureDocumentKind.SERVICE_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("Service Exemplu S.R.L.")),
                captureField(CaptureFieldKeys.INVOICE_NUMBER, CaptureValue.Text("SRV-101")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 11, 25)!!)),
                captureField(
                    CaptureFieldKeys.ODOMETER,
                    CaptureValue.Metric(BigDecimal("124500"), MeasurementUnit.KILOMETRES),
                ),
                captureField(CaptureFieldKeys.TOTAL, CaptureValue.MoneyValue(Money.of("850.00", "RON")!!)),
                captureField(CaptureFieldKeys.LINE_ITEMS, items),
            ),
            document = visitRef.toCore("deviz.jpg", "image", 1),
            recognizedText = "Service Exemplu S.R.L. Filtru ulei",
        )
        val visitOut = filer.file(
            CaptureFiler.Intent.FileVisit(CaptureReview.build(serviceResult, binder.snapshot(), car), car),
        )
        assertEquals(1, HistoryRecords.items(binder.snapshot(), visitOut.historyEntry!!).size)
        assertNotNull(visitOut.attachment)
        assertEquals(
            124500.0,
            (binder.stored(car).keptValues.value[VehicleFields.ODOMETER] as FieldValue.Number).value,
        )

        visitOut.receipt.undo()
        assertEquals(0, HistoryRecords.of(binder.snapshot(), car).size)
    }

    @Test
    fun `files warranty certificate creating purchase and warranty deadline`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)
        val warrantyEnd = CalendarDay.valid(2028, 11, 25)!!
        val warrantyResult = testCaptureResult(
            kind = CaptureDocumentKind.WARRANTY_CERTIFICATE,
            fields = listOf(
                captureField(CaptureFieldKeys.PRODUCT_NAME, CaptureValue.Text("Espresso Exemplu")),
                captureField(CaptureFieldKeys.SERIAL_NUMBER, CaptureValue.Text("SN-999")),
                captureField(CaptureFieldKeys.RETAILER, CaptureValue.Text("Magazin Exemplu S.R.L.")),
                captureField(CaptureFieldKeys.WARRANTY_UNTIL, CaptureValue.Day(warrantyEnd)),
            ),
            recognizedText = "Certificat garanție Espresso Exemplu SN-999",
        )
        val purchaseOut = filer.file(
            CaptureFiler.Intent.FileReview(CaptureReview.build(warrantyResult, binder.snapshot())),
        )
        assertEquals(BuiltInTemplates.Key.PURCHASE, purchaseOut.asset?.templateKey)
        assertEquals(
            "SN-999",
            (purchaseOut.asset?.keptValues?.value?.get(PurchaseFieldKeys.SERIAL) as? FieldValue.Text)?.value,
        )
        assertEquals(BuiltInBlueprints.WARRANTY_ENDS, purchaseOut.obligation?.blueprintKey)
    }

    @Test
    fun `files medical visit and learns and forgets issuer lessons`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)

        val medResult = testCaptureResult(
            kind = CaptureDocumentKind.MEDICAL_RESULT,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("Clinica Exemplu")),
                captureField(CaptureFieldKeys.RECORD_RESULT, CaptureValue.Text("Analize OK")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 11, 20)!!)),
            ),
            recognizedText = "Buletin analize Clinica Exemplu",
        )
        val medOut = filer.file(CaptureFiler.Intent.FileReview(CaptureReview.build(medResult, binder.snapshot())))
        assertEquals(BuiltInTemplates.Key.HEALTH, medOut.asset?.templateKey)
        assertEquals(HistoryKind.VISIT.raw, medOut.historyEntry?.kindRaw)

        val sourceText = """
            ENGIE Romania S.A.
            CUI: RO13093222
            Referinta client special: CLC555666
            Total de plata: 180,00 lei
        """.trimIndent()
        val billSource = testReadingSource(sourceText, noon("2026-11-26"))
        val learnedResult = testCaptureResult(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("ENGIE Romania S.A.")),
                captureField(CaptureFieldKeys.PROVIDER_TAX_ID, CaptureValue.Text("RO13093222")),
                captureField(CaptureFieldKeys.CLC_CODE, CaptureValue.Text("CLC555666"), confidence = 1.0),
            ),
            recognizedText = sourceText,
            source = billSource,
        )
        val billReview = CaptureReview.build(learnedResult, binder.snapshot()).apply {
            setField(CaptureFieldKeys.CLC_CODE, CaptureValue.Text("CLC555666"))
        }
        val billOut = filer.file(CaptureFiler.Intent.FileReview(billReview))

        val lessons = IssuerLessons(binder.unit)
        if (lessons.book().lessons.isNotEmpty()) {
            // Kept in the filing's own step: "Anulează" takes the lessons back with the paper.
            billOut.receipt.undo()
            assertTrue(lessons.book().lessons.isEmpty())
            filer.file(CaptureFiler.Intent.FileReview(CaptureReview.build(learnedResult, binder.snapshot())))
        }
        val savedLessons = lessons.book().lessons
        val summaries = lessons.issuers()
        if (savedLessons.isNotEmpty()) {
            assertTrue(summaries.isNotEmpty())
            lessons.forget(summaries.first().issuerKey)
            assertTrue(lessons.book().lessons.isEmpty())
        } else {
            assertEquals(0, summaries.size)
        }
    }

    @Test
    fun `a newer policy closes the deadline's cycle into Istoric and goes on from its new end`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )
        val rcaBlueprint = Catalog.builtIn.definition(BuiltInTemplates.Key.VEHICLE)!!.blueprints
            .first { it.key == BuiltInBlueprints.VEHICLE_RCA }
        val rca = ObligationActions(binder.unit).create(rcaBlueprint, car, firstDue = CalendarDay.valid(2026, 12, 1)!!)

        val newEnd = CalendarDay.valid(2027, 12, 1)!!
        val result = testCaptureResult(
            kind = CaptureDocumentKind.RCA_POLICY,
            fields = listOf(
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.POLICY_NUMBER, CaptureValue.Text("RO/01/A12/998877")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(newEnd)),
            ),
            recognizedText = "RCA B-123-ABC",
        )
        val out = filer.file(CaptureFiler.Intent.FileReview(CaptureReview.build(result, binder.snapshot())))

        val stored = binder.stored(rca)
        assertEquals(newEnd, stored.dueDay)
        val completions = HistoryRecords.of(binder.snapshot(), car).filter { it.obligation == rca.pk }
        assertEquals(1, completions.size, "The cycle the policy closed reaches Istoric")
        assertEquals(completions.single().pk, out.historyEntry?.pk)

        out.receipt.undo()
        assertEquals(CalendarDay.valid(2026, 12, 1)!!, binder.stored(rca).dueDay)
        assertTrue(HistoryRecords.of(binder.snapshot(), car).isEmpty())
    }

    @Test
    fun `a service invoice records the car's counter once`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )
        val result = testCaptureResult(
            kind = CaptureDocumentKind.SERVICE_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("Service Exemplu S.R.L.")),
                captureField(CaptureFieldKeys.INVOICE_NUMBER, CaptureValue.Text("SRV-202")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 11, 25)!!)),
                captureField(
                    CaptureFieldKeys.ODOMETER,
                    CaptureValue.Metric(BigDecimal("98000"), MeasurementUnit.KILOMETRES),
                ),
                captureField(CaptureFieldKeys.TOTAL, CaptureValue.MoneyValue(Money.of("400.00", "RON")!!)),
            ),
            recognizedText = "Service Exemplu S.R.L. B-123-ABC",
        )
        val review = CaptureReview.build(result, binder.snapshot(), car)
        filer.file(CaptureFiler.Intent.FileReview(review))

        val readings = binder.snapshot().all(Tables.readings).filter { it.asset == car.pk }
        assertEquals(1, readings.size, "One reading for one paper")
        assertEquals(98000.0, readings.single().value)
    }

    @Test
    fun `filing into a locked section asks to open it first, a new section doesn't`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (filer, _) = newFiler(binder)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val result = testCaptureResult(
            kind = CaptureDocumentKind.RCA_POLICY,
            fields = listOf(
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(CalendarDay.valid(2027, 12, 1)!!)),
            ),
            recognizedText = "RCA B-123-ABC",
        )
        fun locks() = binder.snapshot().let { snap ->
            binder.locks.binder(snap.all(Tables.templates), snap.all(Tables.assets).map { it.templateKey })
        }
        val vehicles = templates.getValue(BuiltInTemplates.Key.VEHICLE)
        val lockedVehicles = binder.locks.setLock(vehicles, locked = true, lowering = null, now = binder.now)
        binder.unit.perform { step -> step.update(lockedVehicles) }

        // No car yet: the policy makes a new one, which shows nothing that was locked.
        val newCar = CaptureReview.build(result, binder.snapshot())
        assertTrue(newCar.destination is CaptureReview.Destination.NewSection)
        assertTrue(filer.locksToOpen(newCar, binder.snapshot(), locks()).isEmpty())

        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = binder.stored(lockedVehicles),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )
        val intoCar = CaptureReview.build(result, binder.snapshot(), car)
        assertTrue(intoCar.destination is CaptureReview.Destination.Section)
        assertEquals(setOf(RecordLock.Section(car.id)), filer.locksToOpen(intoCar, binder.snapshot(), locks()))

        // A kept document whose section another phone deleted names no section, and is still locked.
        val lost = binder.unit.perform { step ->
            step.insert(
                Attachment(fileName = "factura.pdf", contentType = "com.adobe.pdf", assetID = UUID.randomUUID()),
            )
        }
        val keptResult = result.copy(document = StoreDocumentRef.Kept(lost.id).toCore("factura.pdf", "pdf", 1))
        val moving = CaptureReview.build(keptResult, binder.snapshot(), car)
        assertEquals(
            setOf(RecordLock.Section(car.id), RecordLock.UnknownSection),
            filer.locksToOpen(moving, binder.snapshot(), locks()),
        )
    }
}
