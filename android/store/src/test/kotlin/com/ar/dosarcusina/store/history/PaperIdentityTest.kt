package com.ar.dosarcusina.store.history

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PaperIdentityTest {
    @Test
    fun `matches bills by invoice number or same day and total`() {
        val day1 = CalendarDay.valid(2026, 11, 10)!!
        val day2 = CalendarDay.valid(2026, 11, 12)!!
        val amount = Money.of("180.00", "RON")!!

        val billA = PaperIdentity.bill("eng 0042", day1, amount)
        val sameNumberDifferentDay = PaperIdentity.bill("ENG-0042", day2, Money.of("199.00", "RON"))
        assertEquals(PaperIdentity.Match.NUMBER, billA.match(sameNumberDifferentDay))

        val differentNumber = PaperIdentity.bill("ENG-0043", day1, amount)
        assertNull(billA.match(differentNumber))

        val noNumberSameDayAndTotal = PaperIdentity.bill(null, day1, amount)
        assertEquals(PaperIdentity.Match.DAY_AND_TOTAL, billA.match(noNumberSameDayAndTotal))

        val noNumberDifferentDay = PaperIdentity.bill(null, day2, amount)
        assertNull(billA.match(noNumberDifferentDay))
    }

    @Test
    fun `reads only non-completion payment entries as bills of a subscription`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(com.ar.dosarcusina.store.Tables.templates).byKey()
        val sub = AssetActions(binder.unit).create(
            name = "ENGIE Romania S.A.",
            template = templates.getValue(BuiltInTemplates.Key.SUBSCRIPTION),
            values = FieldValues(),
        )
        val billEntry = binder.unit.perform { step ->
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw,
                    title = "Factură gaze",
                    occurredAt = noon("2026-11-10"),
                    totalCostAmount = Money.of("150.00", "RON")!!.amount,
                    totalCostCurrency = "RON",
                    reference = "ENG-777",
                    asset = sub.pk,
                ),
            )
        }
        binder.unit.perform { step ->
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw,
                    title = "Plată",
                    occurredAt = noon("2026-11-11"),
                    cycleDueDayISO = "2026-11-15",
                    asset = sub.pk,
                ),
            )
        }

        val bills = PaperIdentity.bills(binder.snapshot(), sub)
        assertEquals(1, bills.size)
        assertEquals(billEntry.id, bills.single().id)

        val candidate = PaperIdentity.bill("ENG-777", CalendarDay.valid(2026, 11, 10)!!, null)
        val matched = candidate.filed(bills) { PaperIdentity.of(binder.snapshot(), it, bucharest) }
        assertNotNull(matched)
        assertEquals(billEntry.id, matched!!.first.id)
        assertEquals(PaperIdentity.Match.NUMBER, matched.second)
    }
}
