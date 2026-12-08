package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.DecimalText
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.NumberOrigin
import com.ar.dosarcusina.core.values.RomanianNumber
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/** How a field's value is written in a model's answer, and how it is checked. */
enum class ModelFieldFormat(val raw: String) {
    TEXT("text"),
    NAME("name"),
    DATE("date"),
    PERSONAL_NUMBER("personalNumber"),
    DOCUMENT_NUMBER("documentNumber"),
    SEX("sex"),
    COUNTRY("country"),
    CATEGORIES("categories"),
    MONEY("money"),
    INTEGER("integer"),
    METER_INDEX("meterIndex"),
    METER_READING("meterReading"),
    LINE_ITEMS("lineItems"),
    VIN("vin"),
    PLATE("plate"),
    PHONE("phone"),
    SERVICE_KIND("serviceKind"),
    COVERAGE("coverage"),
    MACHINE_READABLE_ZONE("machineReadableZone"),
    CARD_LAST_FOUR("cardLastFour"),
    CARD_NETWORK("cardNetwork"),
    ;

    companion object {
        fun ofRaw(raw: String): ModelFieldFormat = entries.firstOrNull { it.raw == raw } ?: TEXT
    }
}

/** One field a language model is asked for. */
data class ModelField(
    val name: String,
    val key: String?,
    val format: ModelFieldFormat,
    val description: String,
)

/**
 * Questions asked to language models (either the page via cloud AI or recognized text via an on-device model),
 * backed by `CaptureCatalog.builtIn.modelQuestions`.
 */
data class ModelQuestions(
    val kind: CaptureDocumentKind,
    val fields: List<ModelField>,
    val reader: Reader,
) {
    constructor(kind: CaptureDocumentKind, reader: Reader) : this(
        kind = kind,
        fields = fields(of = kind, reader = reader),
        reader = reader,
    )

    enum class Reader(val tier: CaptureTier) {
        PAGE(CaptureTier.CLOUD_MODEL),
        TEXT(CaptureTier.ON_DEVICE_MODEL),
    }

    companion object {
        private val catalog: ModelQuestionsCatalog get() = CaptureCatalog.builtIn.modelQuestions

        val kindName: String get() = catalog.kindName
        val zoneName: String get() = catalog.zoneName
        val currencies: List<String> get() = catalog.currencies
        val kindDescription: String
            get() = "What the document is: " +
                CaptureDocumentKind.entries.joinToString(", ") { "${it.raw} (${it.profile.modelDescription})" } + "."

        fun format(ofKey: String): ModelFieldFormat =
            catalog.fieldFormats[ofKey]?.let(ModelFieldFormat::ofRaw) ?: ModelFieldFormat.TEXT

        fun description(ofKey: String): String =
            catalog.fieldDescriptions[ofKey] ?: "As printed."

        fun fields(of: CaptureDocumentKind, reader: Reader): List<ModelField> {
            val result = of.profile.expectedKeys.map { key ->
                val fmt = format(key)
                var desc = description(key)
                if (of.isPersonalDocument) {
                    val printed = IdentityTemplates.labelsOf(key, of).take(2).joinToString(" or ") { wording ->
                        when (wording) {
                            is LabelWording.Words -> "\"${wording.words}\""
                            is LabelWording.Numbered -> "field ${wording.number}."
                        }
                    }
                    if (printed.isNotEmpty()) desc = "$desc Printed at $printed."
                }
                ModelField(name = key, key = key, format = fmt, description = desc)
            }.toMutableList()

            val hasMrz = IdentityTemplates.all.any { it.kind == of && it.machineReadableFormats.isNotEmpty() }
            if (reader == Reader.PAGE && hasMrz) {
                result.add(
                    ModelField(
                        name = zoneName,
                        key = null,
                        format = ModelFieldFormat.MACHINE_READABLE_ZONE,
                        description = catalog.zoneDescription,
                    ),
                )
            }
            return result
        }

        fun number(raw: JsonElement?, kind: NumberKind): RomanianNumber.Reading? {
            val primitive = raw as? JsonPrimitive ?: return null
            val reading: RomanianNumber.Reading? = if (primitive.isString) {
                (RomanianNumber.read(primitive.content, kind, NumberOrigin.DOCUMENT) as? RomanianNumber.Outcome.Read)
                    ?.reading
            } else {
                RomanianNumber.canonical(primitive.content)?.let { value ->
                    RomanianNumber.Reading(value, isAmbiguous = false, needsCheck = false)
                }
            }
            if (reading == null) return null
            if (kind.isWhole && DecimalText.normalized(reading.value).scale() > 0) {
                return null
            }
            return reading
        }

        fun wholeNumber(raw: JsonElement?, kind: NumberKind): Int? {
            val value = number(raw, kind)?.value ?: return null
            return try {
                value.intValueExact()
            } catch (_: ArithmeticException) {
                null
            }
        }
    }
}
