package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.CategoryBehavior
import com.ar.dosarcusina.archive.v3.ComponentDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.history.VisitFiling
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.withDefinition
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class VisitFormFlowTest {
    private val visitDate = CalendarDay(2026, 6, 1).noon(DosarCalendar.zone())

    private fun template(visitRaw: String, components: List<ComponentDefinition> = emptyList()): CategoryTemplate =
        CategoryTemplate(key = "test", name = "Test").withDefinition(
            sections = KeptList.made(emptyList(), FieldSection.codec, FieldSection::key),
            blueprints = KeptList.made(emptyList(), ObligationBlueprint.codec, ObligationBlueprint::key),
            components = KeptList.made(components, ComponentDefinition.codec, ComponentDefinition::key),
            behavior = KeptObject.made(CategoryBehavior(visit = JsonPrimitive(visitRaw)), CategoryBehavior.codec),
        )

    @Test
    fun `service visit requires work, cost, or paper while doctor saves with date alone`() {
        val serviceForm = requireNotNull(
            VisitForm.of(template("service", listOf(ComponentDefinition(key = "oil", name = "Ulei")))),
        )
        val emptyService = VisitDraft(date = visitDate)
        assertFalse(emptyService.satisfies(serviceForm))
        assertTrue(emptyService.toggling("oil").satisfies(serviceForm))
        assertTrue(emptyService.copy(total = BigDecimal("250")).satisfies(serviceForm))
        assertTrue(emptyService.copy(hasPaper = true).satisfies(serviceForm))

        val doctorForm = requireNotNull(VisitForm.of(template("doctor")))
        assertTrue(VisitDraft(date = visitDate).satisfies(doctorForm))
    }

    @Test
    fun `resolveProviderWho maps none, existing, and named provider cleanly`() {
        val provider = Provider(name = "Service Exemplu SRL")
        assertEquals(
            VisitFiling.Who.None,
            VisitFormData.resolveProviderWho(VisitProviderChoice.None, "", "", ProviderTrade.MECHANIC),
        )
        assertEquals(
            VisitFiling.Who.Existing(provider),
            VisitFormData.resolveProviderWho(VisitProviderChoice.Existing(provider), "", "", ProviderTrade.MECHANIC),
        )
        val named = VisitFormData.resolveProviderWho(
            VisitProviderChoice.NewNamed,
            "  Atelier Exemplu SRL ",
            "RO12345678",
            ProviderTrade.MECHANIC,
        )
        assertTrue(named is VisitFiling.Who.Named)
        assertEquals("Atelier Exemplu SRL", (named as VisitFiling.Who.Named).name)
    }

    @Test
    fun `warranty and sum footnotes match visit date and sum state`() {
        val serviceForm = requireNotNull(
            VisitForm.of(template("service", listOf(ComponentDefinition(key = "oil", name = "Ulei")))),
        )
        val sumHint = VisitFormWording.sumFootnote(serviceForm, BigDecimal("300"), Money.DEFAULT_CURRENCY)
        assertNotNull(sumHint)

        val underWarranty = VisitFormWording.warrantyFootnote(CalendarDay(2026, 7, 1), CalendarDay(2026, 6, 1))
        val expiredWarranty = VisitFormWording.warrantyFootnote(CalendarDay(2026, 5, 1), CalendarDay(2026, 6, 1))
        assertNotNull(underWarranty)
        assertNotNull(expiredWarranty)
        assertNull(VisitFormWording.warrantyFootnote(null, CalendarDay(2026, 6, 1)))
        assertEquals(VisitKind.SERVICE, serviceForm.kind)
    }
}
