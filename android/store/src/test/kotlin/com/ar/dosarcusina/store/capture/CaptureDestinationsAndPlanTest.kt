package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.history.HistoryRecord
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class CaptureDestinationsAndPlanTest {
    @Test
    fun `destinations offer existing, choose or create appropriately`() {
        val car = Asset(
            id = UUID.randomUUID(),
            name = "VW Golf 2018",
            templateKey = BuiltInTemplates.Key.VEHICLE,
        )
        val place = CaptureDestinations.Place.Section(car, null)

        val suggested = CaptureDestinations.offer(
            kind = CaptureDocumentKind.RCA_POLICY,
            cover = InsuranceCover.RCA,
            suggested = listOf(place),
            places = listOf(place),
        )
        assertTrue(suggested is CaptureDestinations.Offer.Suggested)

        val create = CaptureDestinations.offer(
            kind = CaptureDocumentKind.RCA_POLICY,
            cover = InsuranceCover.RCA,
            places = emptyList(),
        )
        assertTrue(create is CaptureDestinations.Offer.Create)
        assertEquals(BuiltInTemplates.Key.VEHICLE, (create as CaptureDestinations.Offer.Create).templateKey)

        val keepOnly = CaptureDestinations.offer(
            kind = CaptureDocumentKind.OTHER,
            holdsPersonalDocuments = false,
            places = listOf(place),
        )
        assertEquals(CaptureDestinations.Offer.None, keepOnly)
    }

    @Test
    fun `filing plan detects duplicate bill, meter reading, and optional bill deadline`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (gasSub, result) = setupDuplicateBillCase(binder)

        val review = CaptureReview.build(result, binder.snapshot())
        assertTrue(review.destination is CaptureReview.Destination.Section)
        assertEquals(gasSub.id, (review.destination as CaptureReview.Destination.Section).asset.id)

        val planWithoutReminder = CaptureFilingPlan.make(review, binder.snapshot(), Catalog.builtIn, zone = bucharest)
        assertFalse(planWithoutReminder.touchesReminders)
        assertTrue(planWithoutReminder.quiet.any { it is CaptureFilingPlan.Quiet.DuplicateBill })
        assertEquals(1250.5, planWithoutReminder.meter?.reading?.value)

        // Another photo of a bill already logged never asks to be paid a second time.
        review.rememberBillDeadline = true
        val planWithReminder = CaptureFilingPlan.make(review, binder.snapshot(), Catalog.builtIn, zone = bucharest)
        assertNull(planWithReminder.deadline)
        assertTrue(planWithReminder.quiet.any { it is CaptureFilingPlan.Quiet.BillFiledBefore })
    }

    @Test
    fun `a bill whose due day has passed makes no reminder`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (gasSub, result) = setupBill(binder)
        val review = CaptureReview.build(result, binder.snapshot()).apply { rememberBillDeadline = true }
        assertEquals(gasSub.id, (review.destination as CaptureReview.Destination.Section).asset.id)

        val before = CaptureFilingPlan.make(
            review, binder.snapshot(), Catalog.builtIn, zone = bucharest, today = CalendarDay.valid(2026, 12, 1)!!,
        )
        assertTrue(before.deadline is CaptureFilingPlan.Deadline.Create)

        val after = CaptureFilingPlan.make(
            review, binder.snapshot(), Catalog.builtIn, zone = bucharest, today = CalendarDay.valid(2026, 12, 20)!!,
        )
        assertNull(after.deadline)
        assertTrue(after.quiet.any { it is CaptureFilingPlan.Quiet.DayPassed })
    }

    @Test
    fun `a bill takes up the reminder paused while the bank paid`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val (gasSub, result) = setupBill(binder)
        val obligations = ObligationActions(binder.unit)
        val billBlueprint = Catalog.builtIn.definition(BuiltInTemplates.Key.SUBSCRIPTION)!!.blueprints
            .first { it.key == SubscriptionFields.BILL_BLUEPRINT }
        val paused = obligations.create(billBlueprint, gasSub, firstDue = CalendarDay.valid(2026, 11, 10)!!)
        obligations.pause(paused)

        val review = CaptureReview.build(result, binder.snapshot()).apply { rememberBillDeadline = true }
        val plan = CaptureFilingPlan.make(
            review, binder.snapshot(), Catalog.builtIn, zone = bucharest, today = CalendarDay.valid(2026, 12, 1)!!,
        )
        val renew = plan.deadline as CaptureFilingPlan.Deadline.Renew
        assertEquals(paused.id, renew.obligation.id)
        assertEquals(CalendarDay.valid(2026, 12, 10)!!, renew.newDue)
    }

    private fun setupBill(binder: TestBinderStore): Pair<Asset, com.ar.dosarcusina.core.capture.CaptureResult> {
        val assets = AssetActions(binder.unit)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = assets.create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(mapOf(HomeFields.ADDRESS to FieldValue.Text("Str. Exemplu 1"))),
        )
        val gasSub = assets.create(
            name = "ENGIE Romania S.A. — Gaze",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(
                mapOf(
                    SubscriptionFields.PROVIDER to FieldValue.Text("ENGIE Romania S.A."),
                    SubscriptionFields.SERVICE to FieldValue.Text("service.gas"),
                    SubscriptionFields.CLC to FieldValue.Text("CLC998877"),
                ),
            ),
            parent = home,
        )
        val result = testCaptureResult(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("ENGIE Romania S.A.")),
                captureField(CaptureFieldKeys.SERVICE_KIND, CaptureValue.Text("service.gas")),
                captureField(CaptureFieldKeys.CLC_CODE, CaptureValue.Text("CLC998877")),
                captureField(CaptureFieldKeys.INVOICE_NUMBER, CaptureValue.Text("ENG-002")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 11, 15)!!)),
                captureField(CaptureFieldKeys.DUE_DATE, CaptureValue.Day(CalendarDay.valid(2026, 12, 10)!!)),
                captureField(CaptureFieldKeys.TOTAL, CaptureValue.MoneyValue(Money.of("245.50", "RON")!!)),
            ),
            recognizedText = "ENGIE Romania S.A. Factura ENG-002",
        )
        return gasSub to result
    }

    private fun setupDuplicateBillCase(
        binder: TestBinderStore,
    ): Pair<Asset, com.ar.dosarcusina.core.capture.CaptureResult> {
        val assets = AssetActions(binder.unit)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = assets.create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(mapOf(HomeFields.ADDRESS to FieldValue.Text("Str. Exemplu 1"))),
        )
        val gasSub = assets.create(
            name = "ENGIE Romania S.A. — Gaze",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(
                mapOf(
                    SubscriptionFields.PROVIDER to FieldValue.Text("ENGIE Romania S.A."),
                    SubscriptionFields.SERVICE to FieldValue.Text("service.gas"),
                    SubscriptionFields.CLC to FieldValue.Text("CLC998877"),
                ),
            ),
            parent = home,
        )
        val billDay = CalendarDay.valid(2026, 11, 15)!!
        val dueDay = CalendarDay.valid(2026, 12, 10)!!
        val amount = Money.of("245.50", "RON")!!
        HistoryActions(binder.unit, testHistoryWording).record(
            gasSub,
            HistoryRecord(
                kind = HistoryKind.PAYMENT,
                title = "Factură ENGIE",
                occurredAt = billDay.noon(bucharest),
                totalCost = amount,
                reference = "ENG-001",
            ),
        )
        val result = testCaptureResult(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            fields = listOf(
                captureField(CaptureFieldKeys.PROVIDER, CaptureValue.Text("ENGIE Romania S.A.")),
                captureField(CaptureFieldKeys.SERVICE_KIND, CaptureValue.Text("service.gas")),
                captureField(CaptureFieldKeys.CLC_CODE, CaptureValue.Text("CLC998877")),
                captureField(CaptureFieldKeys.INVOICE_NUMBER, CaptureValue.Text("ENG-001")),
                captureField(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(billDay)),
                captureField(CaptureFieldKeys.DUE_DATE, CaptureValue.Day(dueDay)),
                captureField(CaptureFieldKeys.TOTAL, CaptureValue.MoneyValue(amount)),
                captureField(CaptureFieldKeys.METER_INDEX, CaptureValue.NumberValue(BigDecimal("1250.5"))),
            ),
            recognizedText = "ENGIE Romania S.A. Factura ENG-001",
        )
        return gasSub to result
    }

    @Test
    fun `filing plan plans RCA renewal continuation and bonus-malus update on holder`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val assets = AssetActions(binder.unit)
        val obligations = ObligationActions(binder.unit)
        val templates = binder.snapshot().all(Tables.templates).byKey()

        val holder = assets.create(
            name = "Titular Exemplu",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(mapOf(MemberFields.BONUS_MALUS to FieldValue.Text("bonusMalus.b4"))),
        )
        val car = assets.create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.PLATE to FieldValue.Text("B-123-ABC"))),
        )
        val rcaBp = templates.getValue(BuiltInTemplates.Key.VEHICLE).blueprints(Catalog.builtIn)
            .first { it.key == BuiltInBlueprints.VEHICLE_RCA }
        obligations.create(rcaBp, car, firstDue = CalendarDay.valid(2026, 12, 1)!!)

        val newExpiry = CalendarDay.valid(2027, 12, 1)!!
        val result = testCaptureResult(
            kind = CaptureDocumentKind.RCA_POLICY,
            fields = listOf(
                captureField(CaptureFieldKeys.LICENSE_PLATE, CaptureValue.Text("B-123-ABC")),
                captureField(CaptureFieldKeys.POLICY_NUMBER, CaptureValue.Text("RO/01/A12/998877")),
                captureField(CaptureFieldKeys.POLICYHOLDER, CaptureValue.Text("Titular Exemplu")),
                captureField(CaptureFieldKeys.BONUS_MALUS_CLASS, CaptureValue.Text("B5")),
                captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(newExpiry)),
            ),
            recognizedText = "RCA B-123-ABC",
        )
        val review = CaptureReview.build(result, binder.snapshot())
        val today = CalendarDay.valid(2026, 11, 26)!!
        val plan = CaptureFilingPlan.make(review, binder.snapshot(), Catalog.builtIn, zone = bucharest, today = today)

        val renew = plan.deadline as CaptureFilingPlan.Deadline.Renew
        assertEquals(CalendarDay.valid(2026, 12, 1)!!, renew.currentDue)
        assertEquals(newExpiry, renew.newDue)
        assertEquals(holder.id, plan.bonusMalus?.person?.id)
        assertEquals("bonusMalus.b5", plan.bonusMalus?.toKey)

        // An older policy never moves the deadline back.
        val older = CaptureReview.build(
            result.copy(
                fields = result.fields.map {
                    if (it.key == CaptureFieldKeys.EXPIRY_DATE) {
                        captureField(CaptureFieldKeys.EXPIRY_DATE, CaptureValue.Day(CalendarDay.valid(2025, 12, 1)!!))
                    } else {
                        it
                    }
                },
            ),
            binder.snapshot(),
        )
        val olderPlan = CaptureFilingPlan.make(
            older, binder.snapshot(), Catalog.builtIn, zone = bucharest, today = today,
        )
        assertNull(olderPlan.deadline)
        assertTrue(olderPlan.quiet.contains(CaptureFilingPlan.Quiet.AlreadyLater(CalendarDay.valid(2026, 12, 1)!!)))
    }
}

private fun CategoryTemplate.blueprints(catalog: Catalog) =
    catalog.definition(key)?.blueprints.orEmpty()
