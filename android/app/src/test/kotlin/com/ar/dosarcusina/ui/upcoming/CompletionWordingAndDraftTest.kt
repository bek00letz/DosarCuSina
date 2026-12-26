package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.formattedCompact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class CompletionWordingAndDraftTest {
    private val today = CalendarDay(2026, 5, 10)

    @Test
    fun oneTapUsesGataAndDetailsUseAmRezolvat() {
        assertEquals("Gata", CompletionWording.actionTitle(CompletionShape.ONE_TAP))
        assertEquals("Am rezolvat", CompletionWording.actionTitle(CompletionKind.ITP.shape))
        assertEquals("Am rezolvat…", CompletionWording.menuTitle(CompletionKind.ITP.shape))
    }

    @Test
    fun costAndNewEndAndPaperWordingMatchKinds() {
        assertEquals("Cât a costat", CompletionWording.costTitle(CompletionShape.Cost.COST))
        assertEquals("Cât ai plătit", CompletionWording.costTitle(CompletionShape.Cost.PAID))
        assertEquals("Expiră pe", CompletionWording.newEndTitle(CompletionShape.NewEnd.EXPIRES))
        assertEquals("Se termină pe", CompletionWording.newEndTitle(CompletionShape.NewEnd.ENDS))
        assertEquals("Raportul ITP", CompletionWording.paperTitle(CompletionKind.ITP))
        assertEquals("Polița nouă", CompletionWording.paperTitle(CompletionKind.POLICY))
        assertEquals("Factura", CompletionWording.paperTitle(CompletionKind.BILL))
        assertEquals("Chitanța", CompletionWording.paperTitle(CompletionKind.BUILDING_TAX))
    }

    @Test
    fun draftValidationEnforcesNewEndAfterToday() {
        val draft = CompletionDraft(
            shape = CompletionKind.NEW_DOCUMENT.shape,
            dueDay = today,
            recurrence = RecurrenceRule.None,
            doneDay = today,
        )
        assertTrue(draft.lacksNewDay)
        assertFalse(draft.canSave(today))
        assertFalse(draft.hasChanges)

        val sameDay = draft.copy(newEndDay = today)
        assertFalse(sameDay.lacksNewDay)
        assertNotNull(sameDay.newDayProblem(today))
        assertFalse(sameDay.canSave(today))

        val tomorrow = draft.copy(newEndDay = today.addingDays(1))
        assertNull(tomorrow.newDayProblem(today))
        assertTrue(tomorrow.canSave(today))
        assertTrue(tomorrow.hasChanges)

        // Picked as a month: this month is fine until it is over, and a refusal speaks of months.
        val month = draft.copy(precision = DuePrecision.MONTH)
        assertNull(month.copy(newEndDay = today.lastDayOfMonth).newDayProblem(today))
        val over = month.copy(newEndDay = today.firstDayOfMonth.addingDays(-1)).newDayProblem(today)
        assertEquals(SaveFailureWording.newDayHasPassed(DuePrecision.MONTH), over)
        assertTrue(over.orEmpty().contains("Luna"))
    }

    @Test
    fun previewNextDueRespectsReplacementAndNewEndAndInterval() {
        val replacementNext = CompletionDraft(
            shape = CompletionKind.DOCUMENT_REPLACED.shape,
            dueDay = today,
            recurrence = RecurrenceRule.Interval(1, "year", "dueDate"),
            doneDay = today,
            newEndDay = CalendarDay(2030, 1, 1),
        ).previewNextDue()
        assertNull(replacementNext)

        val newContractDay = CalendarDay(2028, 5, 10)
        assertEquals(
            newContractDay,
            CompletionDraft(
                shape = CompletionKind.NEW_CONTRACT.shape,
                dueDay = today,
                recurrence = RecurrenceRule.None,
                doneDay = today,
                newEndDay = newContractDay,
            ).previewNextDue(),
        )

        val intervalNext = CompletionDraft(
            shape = CompletionKind.ITP.shape,
            dueDay = CalendarDay(2026, 5, 15),
            recurrence = RecurrenceRule.Interval(1, "year", "dueDate"),
            doneDay = today,
        ).previewNextDue()
        assertEquals(CalendarDay(2027, 5, 15), intervalNext)
    }

    @Test
    fun replacementNotesDifferentiateSectionAndHoldersDocument() {
        val ownDoc = CompletionWording.replacementSheetNote(CompletionShape.Replaces.ThisSection)
        val healthCard = CompletionWording.replacementSheetNote(
            CompletionShape.Replaces.HoldersDocument("documentType.euHealthCard"),
        )
        assertTrue(ownDoc.contains("expirat"))
        assertTrue(healthCard.contains("Cardul nou"))
        assertEquals("ITP: gata.", CompletionWording.doneToast("ITP", null))
        val money = Money(BigDecimal("450"), "RON")
        val costNote = CompletionWording.lastCostNote(money)
        assertEquals("Ultima dată: ${money.formattedCompact()}", costNote)
        assertTrue(costNote != null && costNote.startsWith("Ultima dată: 450"))
    }
}
