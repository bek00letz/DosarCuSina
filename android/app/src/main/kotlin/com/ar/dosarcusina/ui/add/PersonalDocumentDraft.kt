package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.FieldRules
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.dueRemindersFor
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.NewParent
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.template
import java.util.UUID

/** Existing document on the same holder whose open renewal deadline can be closed on replacement. */
data class ReplaceableDocument(
    val document: Asset,
    val renewalObligation: Obligation,
)

/** Who holds a new personal document in [com.ar.dosarcusina.ui.dosar.AddPersonalDocumentFlow]. */
sealed interface DocumentHolderChoice {
    data class Existing(val holder: Asset) : DocumentHolderChoice
    data object NewHolder : DocumentHolderChoice
    data object None : DocumentHolderChoice
}

/** Pure state, validation, and replacement detection for filing a personal document. */
data class PersonalDocumentDraft(
    val holderId: UUID? = null,
    val creatingNewHolder: Boolean = false,
    val newHolderName: String = "",
    val values: FieldValues = FieldValues(),
    val notes: String = "",
    val closeExistingRenewal: Boolean = true,
) {
    val selectedTypeKey: String?
        get() = DocumentTypeCatalog.builtIn.key(values[DocumentTypeCatalog.builtIn.typeField]?.textValue)

    val selectedVariantKey: String?
        get() = values[DocumentTypeCatalog.builtIn.variantField]?.textValue

    fun hasTypeSelected(): Boolean =
        values[DocumentTypeCatalog.builtIn.typeField]?.textValue?.isNotBlank() == true

    fun canSave(template: CategoryTemplate): Boolean {
        val fields = template.keptSections.items.flatMap { it.fields }
        val holderOk = !creatingNewHolder || newHolderName.trim().isNotEmpty()
        return hasTypeSelected() && holderOk && FieldValuesCheck.canSave(values, fields)
    }

    /** Whether leaving loses something: what was typed or chosen, or a paper picked ([hasPaper]). */
    fun hasUnsavedWork(initialHolderId: UUID?, hasPaper: Boolean): Boolean =
        values != FieldValues() ||
            notes.isNotBlank() ||
            newHolderName.isNotBlank() ||
            hasPaper ||
            holderId != initialHolderId ||
            creatingNewHolder

    fun updatingValues(next: FieldValues, template: CategoryTemplate): PersonalDocumentDraft {
        val nextType = DocumentTypeCatalog.builtIn.key(next[DocumentTypeCatalog.builtIn.typeField]?.textValue)
        val cleaned = if (nextType != selectedTypeKey) {
            next.with(DocumentTypeCatalog.builtIn.variantField, null)
        } else {
            next
        }
        val derived = FieldRules.applying(
            cleaned,
            template.keptSections.items.flatMap { it.fields },
            previous = values,
            documentTypes = DocumentTypeCatalog.builtIn,
        )
        return copy(values = derived)
    }

    companion object {
        fun initial(holderId: UUID?, snap: BinderSnapshot): PersonalDocumentDraft {
            val holders = holders(snap)
            val resolvedId = holderId?.takeIf { id -> holders.any { it.id == id } }
            val startNew = holderId == null && holders.isEmpty()
            return PersonalDocumentDraft(holderId = resolvedId, creatingNewHolder = startNew)
        }

        fun documentTemplate(snap: BinderSnapshot): CategoryTemplate? =
            snap.all(Tables.templates)
                .sortedWith(compareBy({ it.homeOrder }, { it.createdAt }))
                .template(withRole = Role.PERSONAL_DOCUMENT)

        fun holderTemplate(snap: BinderSnapshot): CategoryTemplate? =
            snap.all(Tables.templates)
                .sortedWith(compareBy({ it.homeOrder }, { it.createdAt }))
                .template(withRole = Role.HOLDER)

        fun holders(snap: BinderSnapshot): List<Asset> {
            val holderKeys = snap.all(Tables.templates)
                .filter { it.behavior.role == Role.HOLDER }
                .map { it.key }
                .toSet()
            return snap.all(Tables.assets)
                .filter { it.templateKey in holderKeys && !it.isExample }
                .sortedWith(compareBy({ RomanianText.fold(it.name) }, { it.name }))
        }

        fun expiryDay(values: FieldValues, template: CategoryTemplate): CalendarDay? {
            val expiryField = template.keptSections.items
                .flatMap { it.fields }
                .firstOrNull { it.role == ROLE_EXPIRY || it.type == TYPE_EXPIRY }
                ?: return null
            return (values[expiryField.key] as? FieldValue.Day)?.value
        }

        fun expirySummary(
            values: FieldValues,
            template: CategoryTemplate,
            today: CalendarDay,
        ): String? {
            val expiry = expiryDay(values, template) ?: return null
            val bp = template.keptBlueprints.items.firstOrNull() ?: return null
            val profile = bp.dueRemindersFor(values)
            val types = DocumentTypeCatalog.builtIn
            val months = types.validityMonths(
                values[types.typeField]?.textValue,
                values[types.variantField]?.textValue,
            )
            return ReminderWording.expiryLine(expiry, profile, today, months)
        }

        fun replaceableFor(
            snap: BinderSnapshot,
            holder: Asset?,
            typeKey: String?,
        ): ReplaceableDocument? {
            if (holder == null || typeKey == null) return null
            val types = DocumentTypeCatalog.builtIn
            val docs = snap.pointingAt(Tables.assets, PARENT_COL, holder.pk)
                .mapNotNull { snap.row(Tables.assets, it) }
                .filter { !it.isExample && types.key(it.keptValues.value[types.typeField]?.textValue) == typeKey }
            for (doc in docs) {
                val obligations = snap.pointingAt(Tables.obligations, ASSET_COL, doc.pk)
                    .mapNotNull { snap.row(Tables.obligations, it) }
                val openRenewal = obligations.firstOrNull { ob ->
                    val status = ObligationStatus.stored(ob.statusRaw)
                    val activeOrPaused = status == ObligationStatus.ACTIVE || status == ObligationStatus.PAUSED
                    activeOrPaused && DeadlineCategory.completionKind(snap, ob).shape.replacesDocument
                }
                if (openRenewal != null) return ReplaceableDocument(doc, openRenewal)
            }
            return null
        }

        fun buildNewParent(draft: PersonalDocumentDraft, snap: BinderSnapshot): NewParent? {
            if (!draft.creatingNewHolder) return null
            val holderTpl = holderTemplate(snap) ?: return null
            val clean = draft.newHolderName.trim()
            if (clean.isEmpty()) return null
            return NewParent(name = clean, template = holderTpl)
        }

        fun visibleFields(
            template: CategoryTemplate,
            values: FieldValues,
            skipTypeAndVariant: Boolean = true,
        ): List<FieldDefinition> {
            val types = DocumentTypeCatalog.builtIn
            val skipped = if (skipTypeAndVariant) setOf(types.typeField, types.variantField) else emptySet()
            return template.keptSections.items
                .flatMap { it.fields }
                .filter { it.key !in skipped && it.applies(values) }
        }

        fun selectedPlannedObligations(
            planned: List<PlannedObligation>,
        ): List<PlannedObligation> = planned

        private const val ROLE_EXPIRY = "expiryDate"
        private const val TYPE_EXPIRY = "expiryDate"
        private const val PARENT_COL = "parent"
        private const val ASSET_COL = "asset"
    }
}
