package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.readings.basis
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemainingRepairStepsTest {
    @Test
    fun `cascoInRcaFields moves CASCO policy saved in RCA slots`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(
                mapOf(
                    VehicleFields.POLICY_NUMBER to FieldValue.Text("CSC-9988"),
                    VehicleFields.INSURER to FieldValue.Text("Asigurător Exemplu"),
                    VehicleFields.CLAIMS_PHONE to FieldValue.Text("021 000 0000"),
                ),
            ),
        )
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "Poliță CASCO",
                fileName = "casco.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(1, 2),
                extractedText = "Poliță asigurare facultativă CASCO nr. CSC-9988",
            ),
            asset = car,
        )

        applyTwice(binder, DataRepairStepId.CASCO_IN_RCA_FIELDS) {
            val saved = binder.stored(car).keptValues.value
            assertEquals("CSC-9988", (saved[VehicleFields.CASCO_POLICY_NUMBER] as? FieldValue.Text)?.value)
            assertEquals("Asigurător Exemplu", (saved[VehicleFields.CASCO_INSURER] as? FieldValue.Text)?.value)
            assertNull(saved[VehicleFields.POLICY_NUMBER])
        }
    }

    @Test
    fun `homePolicyWithoutDeadline creates missing deadline and links policy paper`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = AssetActions(binder.unit).create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(),
        )
        val expiry = CalendarDay.valid(2027, 8, 15)!!
        val paper = AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "Poliță PAD",
                fileName = "pad.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(3, 4),
                extractedText = "Asigurare obligatorie a locuinței PAD PAID",
                validUntil = expiry,
            ),
            asset = home,
        )

        applyTwice(binder, DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE) {
            val linkedPaper = binder.stored(paper)
            assertTrue(linkedPaper.obligation != null)
            val ob = binder.stored(Tables.obligations, linkedPaper.obligation!!)!!
            assertEquals(BuiltInBlueprints.HOME_PAD, ob.blueprintKey)
            assertEquals(expiry, ob.dueDay)
        }
    }

    @Test
    fun `homePolicySets swaps PAD and facultative home policy stored in opposite fields`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = AssetActions(binder.unit).create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(
                mapOf(
                    HomeFields.OPTIONAL_POLICY_NUMBER to FieldValue.Text("PAD-12345"),
                    HomeFields.OPTIONAL_INSURER to FieldValue.Text("PAID"),
                ),
            ),
        )

        applyTwice(binder, DataRepairStepId.HOME_POLICY_SETS) {
            val saved = binder.stored(home).keptValues.value
            assertEquals("PAD-12345", (saved[HomeFields.POLICY_NUMBER] as? FieldValue.Text)?.value)
            assertEquals("PAID", (saved[HomeFields.INSURER] as? FieldValue.Text)?.value)
            assertNull(saved[HomeFields.OPTIONAL_POLICY_NUMBER])
        }
    }

    @Test
    fun `policyNumberParts restores full series and number from policy text`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.POLICY_NUMBER to FieldValue.Text("554433"))),
        )
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "RCA",
                fileName = "rca.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(5, 6),
                extractedText = "Poliță RCA Seria RO/01/A12 Nr. 554433",
            ),
            asset = car,
        )

        applyTwice(binder, DataRepairStepId.POLICY_NUMBER_PARTS) {
            val storedNum = (binder.stored(car).keptValues.value[VehicleFields.POLICY_NUMBER] as? FieldValue.Text)
                ?.value
            assertTrue(storedNum != null && storedNum.contains("RO/01/A12") && storedNum.endsWith("554433"))
        }
    }

    @Test
    fun `billNumbers backfills invoice number silently during detect`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val sub = AssetActions(binder.unit).create(
            name = "ENGIE Romania S.A.",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(),
        )
        val bill = binder.unit.perform { step ->
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw,
                    title = "Factură gaze",
                    occurredAt = noon("2026-11-10"),
                    asset = sub.pk,
                ),
            )
        }
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "Factură",
                fileName = "engie.pdf",
                kind = DocumentKind.INVOICE,
                fileData = byteArrayOf(7, 8),
                extractedText = "ENGIE Romania S.A.\nFactura seria ENG nr. 987654",
            ),
            asset = sub,
            historyEntry = bill,
        )

        val findings = repairs(binder).detect()
        assertTrue(findings.none { it.step == DataRepairStepId.BILL_NUMBERS })
        assertEquals("ENG 987654", binder.stored(bill).reference)
    }

    @Test
    fun `sameBillTwice joins one bill's papers and lets only their own extra reminder go`() {
        val binder = TestBinderStore()
        val fixture = setupDuplicateBills(binder)
        val sub = fixture.sub

        applyTwice(binder, DataRepairStepId.SAME_BILL_TWICE) {
            val snap = binder.snapshot()
            assertEquals(1, snap.pointingAt(Tables.history, "asset", sub.pk).size)
            val readings = snap.pointingAt(Tables.readings, "asset", sub.pk)
            assertEquals(1, readings.size)
            // Only the papers' own extra reminder goes: the first made stays, another bill's stays too.
            val bills = snap.pointingAt(Tables.obligations, "asset", sub.pk)
            assertEquals(setOf(fixture.firstDeadline.pk, fixture.otherBillsDeadline.pk), bills.toSet())
            val papers = snap.pointingAt(Tables.attachments, "asset", sub.pk)
                .mapNotNull { snap.row(Tables.attachments, it) }
            assertEquals(2, papers.size)
            assertEquals(1, papers.count { !it.isArchived })
            assertTrue(papers.all { it.obligation == fixture.firstDeadline.pk })
            assertTrue(papers.all { it.measurement == readings.single() })
        }
    }

    @Test
    fun `sameBillTwice keeps a paid reminder`() {
        val binder = TestBinderStore()
        val fixture = setupDuplicateBills(binder)
        ObligationActions(binder.unit).complete(binder.stored(fixture.secondDeadline))

        applyTwice(binder, DataRepairStepId.SAME_BILL_TWICE) {
            val snap = binder.snapshot()
            val bills = snap.pointingAt(Tables.obligations, "asset", fixture.sub.pk)
            // The paid one stays, the running extra one goes.
            assertTrue(fixture.secondDeadline.pk in bills)
            assertTrue(fixture.firstDeadline.pk !in bills)
            assertTrue(fixture.otherBillsDeadline.pk in bills)
        }
    }

    private class DuplicateBills(
        val sub: com.ar.dosarcusina.store.schema.Asset,
        val firstDeadline: com.ar.dosarcusina.store.schema.Obligation,
        val secondDeadline: com.ar.dosarcusina.store.schema.Obligation,
        val otherBillsDeadline: com.ar.dosarcusina.store.schema.Obligation,
    )

    /**
     * One bill logged twice: each entry with its own paper, and each paper with the reading and the
     * „Factura de plătit” it made; beside them another bill's reminder on the same day.
     */
    private fun setupDuplicateBills(binder: TestBinderStore): DuplicateBills {
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val subTemplate = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION)
        val sub = AssetActions(binder.unit).create(
            name = "ENGIE Romania S.A.",
            template = subTemplate,
            values = FieldValues(),
        )
        val billBp = com.ar.dosarcusina.catalog.Catalog.builtIn.definition(BuiltInTemplates.Key.SUBSCRIPTION)!!
            .blueprints.first { it.key == SubscriptionFields.BILL_BLUEPRINT }
        val due = CalendarDay.valid(2026, 12, 1)!!
        val amount = Money.of("220.00", "RON")!!
        val deadlines = listOf(1, 2).map { idx ->
            binder.now = noon("2026-11-0$idx")
            val deadline = ObligationActions(binder.unit).create(billBp, sub, firstDue = due)
            val entry = binder.unit.perform { step ->
                step.insert(
                    HistoryEntry(
                        kindRaw = HistoryKind.PAYMENT.raw,
                        title = "Factură",
                        occurredAt = noon("2026-11-05"),
                        totalCostAmount = amount.amount,
                        totalCostCurrency = "RON",
                        reference = "ENG-111",
                        asset = sub.pk,
                    ),
                )
            }
            val reading = binder.unit.perform { step ->
                step.insert(
                    MeasurementLog(
                        kindRaw = MeasurementKind.GAS.raw,
                        value = 500.0,
                        unit = MeasurementUnit.CUBIC_METRES.key,
                        recordedAt = noon("2026-11-05"),
                        asset = sub.pk,
                    ),
                )
            }
            AttachmentActions(binder.unit).file(
                DocumentDraft(
                    title = "F$idx",
                    fileName = "f$idx.jpg",
                    kind = DocumentKind.INVOICE,
                    pages = listOf(byteArrayOf(idx.toByte())),
                ),
                asset = sub,
                obligation = deadline,
                historyEntry = entry,
                measurement = reading,
            )
            deadline
        }
        binder.now = noon("2026-11-03")
        val other = ObligationActions(binder.unit).create(billBp, sub, firstDue = due)
        binder.now = noon("2026-11-26")
        return DuplicateBills(sub, deadlines[0], deadlines[1], other)
    }

    @Test
    fun `estimatedBillReadings marks reading from an estimated bill as estimated`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val sub = AssetActions(binder.unit).create(
            name = "ENGIE Romania S.A.",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(mapOf(SubscriptionFields.SERVICE to FieldValue.Text("gas"))),
        )
        val reading = binder.unit.perform { step ->
            step.insert(
                MeasurementLog(
                    kindRaw = MeasurementKind.GAS.raw,
                    value = 2345.0,
                    unit = MeasurementUnit.CUBIC_METRES.key,
                    recordedAt = noon("2026-11-12"),
                    basisRaw = null,
                    asset = sub.pk,
                ),
            )
        }
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "Factură estimată",
                fileName = "est.pdf",
                kind = DocumentKind.INVOICE,
                fileData = byteArrayOf(9, 10),
                extractedText = "ENGIE Romania S.A.\nTip citire: estimat\nIndex nou: 2345",
            ),
            asset = sub,
            measurement = reading,
        )

        applyTwice(binder, DataRepairStepId.ESTIMATED_BILL_READINGS) {
            assertEquals(ReadingBasis.ESTIMATED, binder.stored(reading).basis)
        }
    }

    @Test
    fun `subscriptionCodes moves misplaced consumption-point code to the service code field`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        // Electricity service expects POD, not CLC
        val sub = AssetActions(binder.unit).create(
            name = "Furnizor Energie",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(
                mapOf(SubscriptionFields.SERVICE to FieldValue.Text("service.electricity")),
            ),
        )
        binder.unit.perform { step ->
            step.update(sub.with(SubscriptionFields.CLC to FieldValue.Text("RO001E000123456")))
        }

        applyTwice(binder, DataRepairStepId.SUBSCRIPTION_CODES) {
            val saved = binder.stored(sub).keptValues.value
            assertEquals("RO001E000123456", (saved[SubscriptionFields.POD] as? FieldValue.Text)?.value)
            assertNull(saved[SubscriptionFields.CLC])
        }
    }

    @Test
    fun `citizenships reads missing nationalities from a person's documents onto the member`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val actions = AssetActions(binder.unit)

        val person = actions.create(
            name = "Titular Exemplu",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(),
        )
        actions.create(
            name = "Carte de identitate",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(mapOf(DocumentFields.NATIONALITY to FieldValue.Text("country.RO"))),
            parent = person,
        )

        applyTwice(binder, DataRepairStepId.CITIZENSHIPS) {
            val savedValues = binder.stored(person).keptValues.value
            val choices = (savedValues[MemberFields.CITIZENSHIP] as? FieldValue.Choices)?.value
            assertEquals(listOf("country.RO"), choices)
        }

        val freshBinder = TestBinderStore()
        freshBinder.launch.installBuiltIns(freshBinder.now)
        val freshTemplates = freshBinder.snapshot().all(Tables.templates).byKey()
        val freshActions = AssetActions(freshBinder.unit)
        val holder = freshActions.create(
            "Titular Exemplu",
            freshTemplates.getValue(BuiltInTemplates.Key.MEMBER),
            FieldValues(),
        )
        freshActions.create(
            "Pașaport",
            freshTemplates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            FieldValues(mapOf(DocumentFields.NATIONALITY to FieldValue.Text("country.RO"))),
            parent = holder,
        )
        val list = repairs(freshBinder)
        val found = list.detect().filter { it.step == DataRepairStepId.CITIZENSHIPS }
        assertEquals(1, found.size)
        list.dismiss(found)
        assertTrue(list.detect().none { it.step == DataRepairStepId.CITIZENSHIPS })
    }
}
