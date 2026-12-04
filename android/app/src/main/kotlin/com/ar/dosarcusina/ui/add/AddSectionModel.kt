@file:Suppress("MatchingDeclarationName")

package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.FieldRules
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionOffers
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.sections.NewParent
import com.ar.dosarcusina.store.sections.SectionPlaces
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.groupsSections
import java.util.UUID

/** Pure draft state, parent resolution, and validation for [com.ar.dosarcusina.ui.dosar.AddSectionFlow]. */
data class AddSectionDraft(
    val templateKey: String? = null,
    val name: String = "",
    val values: FieldValues = FieldValues(),
    val notes: String = "",
    val selectedParentId: UUID? = null,
    val creatingNewHolder: Boolean = false,
    val newHolderName: String = "",
    val showAllCategories: Boolean = false,
    val obligationOverrides: Map<String, Boolean> = emptyMap(),
    val obligationFirstDates: Map<String, CalendarDay> = emptyMap(),
) {
    fun effectiveName(template: CategoryTemplate, computedDocumentName: String?): String {
        val typed = name.trim()
        if (typed.isNotEmpty()) return typed
        return if (template.behavior.role == Role.PERSONAL_DOCUMENT) computedDocumentName?.trim().orEmpty() else ""
    }

    fun resolvedObligations(planned: List<PlannedObligation>): List<PlannedObligation> =
        planned.map { plan ->
            val key = plan.blueprint.key
            val pickedDue = obligationFirstDates[key] ?: plan.firstDue
            val isSelected = obligationOverrides[key] ?: plan.isSelected
            plan.copy(firstDue = pickedDue, isSelected = isSelected)
        }

    fun canSave(
        template: CategoryTemplate,
        resolvedObligations: List<PlannedObligation>,
        computedDocumentName: String?,
        requiresNewHolderName: Boolean,
    ): Boolean {
        val validName = effectiveName(template, computedDocumentName).isNotEmpty()
        val fields = template.keptSections.items.flatMap { it.fields }
        val validFields = FieldValuesCheck.canSave(values, fields)
        val validDates = resolvedObligations.none { it.isSelected && it.firstDue == null }
        val validHolder = !requiresNewHolderName || newHolderName.trim().isNotEmpty()
        return validName && validFields && validDates && validHolder
    }

    fun hasUnsavedWork(): Boolean =
        name.isNotBlank() ||
            notes.isNotBlank() ||
            newHolderName.isNotBlank() ||
            values != FieldValues() ||
            obligationOverrides.isNotEmpty() ||
            obligationFirstDates.isNotEmpty()

    fun selectingTemplate(
        template: CategoryTemplate,
        snap: BinderSnapshot,
        requestedParentId: UUID?,
        today: CalendarDay,
    ): AddSectionDraft {
        val defaultValues = initialValues(template, today)
        val autoParent = if (requestedParentId != null) {
            requestedParentId
        } else {
            SectionPlaces.automaticParent(snap, template.behavior, isExample = false)?.id
        }
        return AddSectionDraft(
            templateKey = template.key,
            values = defaultValues,
            selectedParentId = autoParent,
            showAllCategories = showAllCategories,
        )
    }

    fun updatingValues(nextValues: FieldValues, template: CategoryTemplate): AddSectionDraft {
        val fields = template.keptSections.items.flatMap { it.fields }
        val updated = FieldRules.applying(
            nextValues,
            fields,
            previous = values,
            documentTypes = DocumentTypeCatalog.builtIn,
        )
        return copy(values = updated)
    }

    companion object {
        fun initialValues(template: CategoryTemplate, today: CalendarDay): FieldValues {
            var current = FieldValues()
            val fields = template.keptSections.items.flatMap { it.fields }
            for (field in fields) {
                val value = defaultValueFor(field, today) ?: continue
                current = current.with(field.key, value)
            }
            return FieldRules.applying(current, fields, previous = null, documentTypes = DocumentTypeCatalog.builtIn)
        }

        private fun defaultValueFor(field: FieldDefinition, today: CalendarDay): FieldValue? {
            val raw = field.defaultValue ?: return null
            val text = (raw as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return null
            return if (text == TODAY_TOKEN && (field.type == DATE_TYPE || field.type == EXPIRY_DATE_TYPE)) {
                FieldValue.Day(today)
            } else {
                FieldValue.Text(text)
            }
        }

        fun offers(templates: List<CategoryTemplate>): SectionOffers {
            val infos = templates.map { t ->
                BinderLayout.CategoryInfo(
                    key = t.key,
                    name = t.name,
                    homeOrder = t.homeOrder,
                    isOnHome = t.isOnHome,
                    behavior = t.behavior,
                    groupsSections = t.groupsSections,
                    createdAt = t.createdAt,
                )
            }
            return SectionOffers.of(infos)
        }

        fun possibleParents(snap: BinderSnapshot, template: CategoryTemplate): List<Asset> =
            SectionPlaces.possibleParents(snap, template.behavior, isExample = false)

        fun holderTemplate(snap: BinderSnapshot): CategoryTemplate? =
            snap.all(Tables.templates)
                .sortedWith(compareBy({ it.homeOrder }, { it.createdAt }))
                .firstOrNull { it.behavior.role == Role.HOLDER }

        fun buildNewParent(
            draft: AddSectionDraft,
            template: CategoryTemplate,
            snap: BinderSnapshot,
        ): NewParent? {
            if (!draft.creatingNewHolder || template.behavior.mayBelongTo != Role.HOLDER) return null
            val holderTpl = holderTemplate(snap) ?: return null
            val clean = draft.newHolderName.trim()
            if (clean.isEmpty()) return null
            return NewParent(name = clean, template = holderTpl)
        }

        fun visibleFields(sectionFields: List<FieldDefinition>, values: FieldValues): List<FieldDefinition> =
            sectionFields.filter { it.applies(values) }

        fun offerTitle(template: CategoryTemplate): String =
            template.behavior.offerTitle?.takeIf { it.isNotBlank() } ?: template.name

        fun sortedTemplates(snap: BinderSnapshot): List<CategoryTemplate> =
            snap.all(Tables.templates)
                .sortedWith(compareBy({ it.homeOrder }, { it.createdAt }, { RomanianText.fold(it.name) }))

        private const val TODAY_TOKEN = "today"
        private const val DATE_TYPE = "date"
        private const val EXPIRY_DATE_TYPE = "expiryDate"
    }
}
