package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureReadingSource
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.Citizenship
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior

/**
 * Re-reads a document or reads a newly photographed back side into an existing section's values,
 * producing only the fields that actually changed or were missing. Matching iOS `DocumentReading`.
 */
object DocumentReading {
    sealed interface Change {
        data class SetField(val key: String, val value: FieldValue) : Change
        data class UpdateDocumentDay(val day: CalendarDay) : Change
        data class UpdateValidUntil(val day: CalendarDay) : Change
    }

    data class Outcome(
        val result: CaptureResult,
        val changes: List<Change>,
        val keptValues: FieldValues,
        val documentDay: CalendarDay?,
        val validUntil: CalendarDay?,
    )

    sealed class Failure(message: String) : Exception(message) {
        class NothingToRead : Failure("Nothing new could be read from the pages")
    }

    /** Matches a document type key from [DocumentTypeCatalog] to its [CaptureDocumentKind]. */
    fun kind(forDocumentType: String?, keepingType: CaptureDocumentKind? = null): CaptureDocumentKind {
        if (keepingType != null) return keepingType
        val typeKey = forDocumentType ?: return CaptureDocumentKind.OTHER
        return CaptureDocumentKind.entries.firstOrNull { it.profile.documentType == typeKey }
            ?: CaptureDocumentKind.OTHER
    }

    /**
     * Interprets [source] for [kind], maps extracted fields onto [previousValues] (respecting
     * [template] field definitions), and returns the resulting [Outcome]. Throws [Failure.NothingToRead]
     * if neither recognized text nor any field could be read.
     */
    @Suppress("LongParameterList")
    fun read(
        source: CaptureReadingSource,
        kind: CaptureDocumentKind,
        previousValues: FieldValues,
        template: CategoryTemplate? = null,
        citizenship: Citizenship = TravelData.builtIn.citizenship,
        currentDocumentDay: CalendarDay? = null,
        currentValidUntil: CalendarDay? = null,
    ): Outcome {
        val result = CaptureInterpreter.interpret(source = source, forcedKind = kind)
        val hasMeaningfulFields = result.fields.any { it.key != CaptureFieldKeys.DOCUMENT_VARIANT }
        if (result.recognizedText.isBlank() && !hasMeaningfulFields) {
            throw Failure.NothingToRead()
        }
        val role = template?.behavior?.role
        val definitions = CaptureMapping.fieldDefinitions(template)
        val changes = mutableListOf<Change>()
        var updated = applyExtractedFields(
            result.fields, previousValues, template, role, kind, definitions, citizenship, changes,
        )
        updated = applyDocumentTypeMetadata(kind, result, updated, changes)

        val fieldMap = result.fields.associate { it.key to it.value }
        val docDay = kind.profile.documentDateFields.firstNotNullOfOrNull { fieldMap[it]?.day }
            ?: (updated[DocumentFields.ISSUE_DATE] as? FieldValue.Day)?.value
        if (docDay != null && docDay != currentDocumentDay) {
            changes += Change.UpdateDocumentDay(docDay)
        }
        val expiry = fieldMap[CaptureFieldKeys.EXPIRY_DATE]?.day
            ?: (updated[DocumentFields.EXPIRY] as? FieldValue.Day)?.value
        if (expiry != null && expiry != currentValidUntil) {
            changes += Change.UpdateValidUntil(expiry)
        }

        return Outcome(
            result = result,
            changes = changes,
            keptValues = updated,
            documentDay = docDay ?: currentDocumentDay,
            validUntil = expiry ?: currentValidUntil,
        )
    }

    @Suppress("LongParameterList")
    private fun applyExtractedFields(
        extracted: List<CaptureField>,
        previousValues: FieldValues,
        template: CategoryTemplate?,
        role: Role?,
        kind: CaptureDocumentKind,
        definitions: Map<String, FieldDefinition>,
        citizenship: Citizenship,
        changes: MutableList<Change>,
    ): FieldValues {
        var updated = previousValues
        val isPersonal = kind.isPersonalDocument || role == Role.PERSONAL_DOCUMENT
        for (field in extracted) {
            val mapped = mappedEntry(field, template?.key, role, isPersonal, definitions, citizenship) ?: continue
            val (targetKey, converted) = mapped
            if (updated[targetKey] != converted) {
                updated = updated.with(targetKey, converted)
                changes += Change.SetField(targetKey, converted)
            }
        }
        return updated
    }

    @Suppress("LongParameterList")
    private fun mappedEntry(
        field: CaptureField,
        templateKey: String?,
        role: Role?,
        isPersonal: Boolean,
        definitions: Map<String, FieldDefinition>,
        citizenship: Citizenship,
    ): Pair<String, FieldValue>? {
        val targetKey = CaptureMapping.fieldKey(
            captureKey = field.key,
            templateKey = templateKey,
            role = role,
            isPersonalDocument = isPersonal,
        ) ?: return null
        val converted = CaptureMapping.fieldValue(
            captureKey = field.key,
            value = field.value,
            definition = definitions[targetKey],
            citizenship = citizenship,
        ) ?: return null
        return targetKey to converted
    }

    private fun applyDocumentTypeMetadata(
        kind: CaptureDocumentKind,
        result: CaptureResult,
        previousValues: FieldValues,
        changes: MutableList<Change>,
    ): FieldValues {
        var updated = previousValues
        val docType = kind.profile.documentType
        if (docType != null && updated[DocumentTypeCatalog.builtIn.typeField] == null) {
            val typeVal = FieldValue.Text(docType)
            updated = updated.with(DocumentTypeCatalog.builtIn.typeField, typeVal)
            changes += Change.SetField(DocumentTypeCatalog.builtIn.typeField, typeVal)
        }
        val variant = result.fields.firstOrNull { it.key == CaptureFieldKeys.DOCUMENT_VARIANT }?.value?.text
        if (variant != null && updated[DocumentTypeCatalog.builtIn.variantField] != FieldValue.Text(variant)) {
            val varVal = FieldValue.Text(variant)
            updated = updated.with(DocumentTypeCatalog.builtIn.variantField, varVal)
            changes += Change.SetField(DocumentTypeCatalog.builtIn.variantField, varVal)
        }
        return updated
    }
}
