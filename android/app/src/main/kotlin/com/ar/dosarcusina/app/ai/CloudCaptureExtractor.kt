package com.ar.dosarcusina.app.ai

import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.IdentitySignals
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.capture.ModelAnswerMapper
import com.ar.dosarcusina.core.capture.ModelField
import com.ar.dosarcusina.core.capture.ModelFieldFormat
import com.ar.dosarcusina.core.capture.ModelQuestions
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.text.PaymentCardNetwork
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Strict JSON Schema and prompt instructions for cloud AI second-opinion reading,
 * built from [ModelQuestions] with [ModelQuestions.Reader.PAGE].
 */
class CloudSchema(val kind: CaptureDocumentKind) {
    val questions: ModelQuestions

    val fields: List<ModelField> get() = questions.fields

    init {
        val ordered = mutableListOf<ModelField>()
        val seen = HashSet<String>()
        val kinds = listOf(kind) + CaptureDocumentKind.entries.filter { it != kind }
        for (each in kinds) {
            for (field in ModelQuestions.fields(each, ModelQuestions.Reader.PAGE)) {
                if (seen.add(field.name)) ordered.add(field)
            }
        }
        questions = ModelQuestions(kind = kind, fields = ordered, reader = ModelQuestions.Reader.PAGE)
    }

    val json: JsonObject
        get() = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        ModelQuestions.kindName,
                        buildJsonObject {
                            put("type", "string")
                            put(
                                "enum",
                                buildJsonArray {
                                    for (k in CaptureDocumentKind.entries) add(JsonPrimitive(k.raw))
                                },
                            )
                            put("description", ModelQuestions.kindDescription)
                        },
                    )
                    for (field in fields) {
                        put(field.name, schemaFor(field))
                    }
                },
            )
            put(
                "required",
                buildJsonArray {
                    add(JsonPrimitive(ModelQuestions.kindName))
                    for (field in fields) add(JsonPrimitive(field.name))
                },
            )
            put("additionalProperties", false)
        }

    val instructions: String
        get() = buildString {
            append(
                "You read a photo of a Romanian household document. First decide what kind of document it is, " +
                    "from the page itself, and give it as documentKind. Then fill in each field with exactly " +
                    "what is printed on it; fields that don't belong on this kind of document are null. Use " +
                    "null for a field that isn't printed or that you can't read with confidence; never guess " +
                    "or complete a value. Write dates as YYYY-MM-DD. Copy names, numbers and codes character " +
                    "for character.",
            )
            if (fields.any { it.format == ModelFieldFormat.MACHINE_READABLE_ZONE }) {
                append(" Copy the machine-readable zone line by line, exactly, with every < character.")
            }
        }

    companion object {
        private fun nullableEnumSchema(description: String, values: List<String>): JsonObject =
            buildJsonObject {
                put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) })
                put("description", description)
                put(
                    "enum",
                    buildJsonArray {
                        for (v in values) add(JsonPrimitive(v))
                        add(JsonNull)
                    },
                )
            }

        private fun schemaFor(field: ModelField): JsonObject = when (field.format) {
            ModelFieldFormat.MONEY -> moneyFieldSchema(field.description)
            ModelFieldFormat.INTEGER -> buildJsonObject {
                put("type", buildJsonArray { add(JsonPrimitive("integer")); add(JsonPrimitive("null")) })
                put("description", field.description)
            }
            ModelFieldFormat.METER_READING -> nullableEnumSchema(
                field.description,
                ReadingBasis.entries.map { it.raw },
            )
            ModelFieldFormat.SERVICE_KIND -> nullableEnumSchema(
                field.description,
                ServiceKind.services.map { it.key },
            )
            ModelFieldFormat.COVERAGE -> nullableEnumSchema(
                field.description,
                InsuranceCover.all,
            )
            ModelFieldFormat.CARD_NETWORK -> nullableEnumSchema(
                field.description,
                PaymentCardNetwork.all,
            )
            ModelFieldFormat.LINE_ITEMS -> lineItemsFieldSchema(field.description)
            ModelFieldFormat.MACHINE_READABLE_ZONE -> buildJsonObject {
                put("type", "array")
                put("description", field.description)
                put("items", buildJsonObject { put("type", "string") })
            }
            else -> buildJsonObject {
                put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) })
                put("description", field.description)
            }
        }

        private fun moneyFieldSchema(description: String): JsonObject = buildJsonObject {
            put("type", buildJsonArray { add(JsonPrimitive("object")); add(JsonPrimitive("null")) })
            put("description", description)
            put(
                "properties",
                buildJsonObject {
                    put("amount", buildJsonObject { put("type", "number") })
                    put("currency", buildJsonObject { put("type", "string") })
                },
            )
            put("required", buildJsonArray { add(JsonPrimitive("amount")); add(JsonPrimitive("currency")) })
            put("additionalProperties", false)
        }

        private fun lineItemsFieldSchema(description: String): JsonObject = buildJsonObject {
            put("type", "array")
            put("description", description)
            put(
                "items",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put("description", buildJsonObject { put("type", "string") })
                            put(
                                "amount",
                                buildJsonObject {
                                    put(
                                        "type",
                                        buildJsonArray { add(JsonPrimitive("number")); add(JsonPrimitive("null")) },
                                    )
                                },
                            )
                        },
                    )
                    put(
                        "required",
                        buildJsonArray { add(JsonPrimitive("description")); add(JsonPrimitive("amount")) },
                    )
                    put("additionalProperties", false)
                },
            )
        }
    }
}

/**
 * Outcome of attempting a cloud second-opinion reading: enforces [PhoneOnlyReading] and
 * explicit sensitive-document confirmation before any bytes leave the device.
 */
sealed interface CloudExtractionOutcome {
    /** Cloud reading succeeded and was merged via [CaptureInterpreter.withSecondOpinion]. */
    data class Merged(val result: CaptureResult) : CloudExtractionOutcome

    /** Document is phone-only (bank card or contains card digits / decisive words); blocked completely. */
    data object BlockedPhoneOnly : CloudExtractionOutcome

    /** Locked/sensitive/identity document requires explicit per-document confirmation first. */
    data object NeedsSensitiveConfirmation : CloudExtractionOutcome
}

/**
 * Tier 4 BYOK cloud capture extractor:
 * - Enforces [PhoneOnlyReading] (never sends bank cards or phone-only documents)
 * - Requires explicit per-document confirmation for locked/sensitive/identity documents
 * - Masks any payment card digits via [PaymentCardNumbers.redact] before outbound transport
 * - Parses responses via [ModelAnswerMapper] and merges via [CaptureInterpreter.withSecondOpinion]
 */
class CloudCaptureExtractor(
    private val settings: AISettingsStore,
    private val client: AIClient = AIClient(),
    private val resolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    private val todayProvider: () -> CalendarDay = { DosarCalendar.today() },
) {
    /**
     * Reads the first page JPEG with the configured BYOK AI provider and merges it into [current].
     *
     * @param staysOnPhone true when the capture started on a phone-only document (e.g. bank card page)
     * @param isSensitiveOrProtected true when headed for a locked category/section or personal documents
     * @param sensitiveConfirmed true only after the user explicitly confirmed sending this document
     */
    suspend fun readSecondOpinion(
        current: CaptureResult,
        firstPageJpeg: ByteArray?,
        staysOnPhone: Boolean = false,
        isSensitiveOrProtected: Boolean = false,
        sensitiveConfirmed: Boolean = false,
    ): CloudExtractionOutcome {
        if (staysOnPhone || PhoneOnlyReading.isPhoneOnly(current.kind) || PhoneOnlyReading.mayBeOne(current)) {
            return CloudExtractionOutcome.BlockedPhoneOnly
        }
        val requiresConsent = isSensitiveOrProtected || IdentitySignals.mayBeIdentity(current)
        if (requiresConsent && !sensitiveConfirmed) {
            return CloudExtractionOutcome.NeedsSensitiveConfirmation
        }
        val config = settings.current ?: throw AIProviderException(AIProviderError.NOT_CONFIGURED)
        val jpeg = firstPageJpeg?.takeIf { it.isNotEmpty() } ?: return CloudExtractionOutcome.Merged(current)

        val schema = CloudSchema(current.kind)
        val safeInstructions = redactOutboundText(schema.instructions)
        val safeRecognizedText = redactOutboundText(current.recognizedText)
        val request = CloudReadingRequest(
            instructions = safeInstructions,
            schema = schema.json,
            jpeg = jpeg,
        )
        val answer = client.read(request, config)
        val aiFields = ModelAnswerMapper.fields(
            fromAnswer = answer,
            asked = schema.questions,
            recognizedText = safeRecognizedText,
            today = todayProvider(),
            resolver = resolver,
        )
        val aiKind = ModelAnswerMapper.kind(answer)
        val merged = CaptureInterpreter.withSecondOpinion(
            result = current,
            cloudKind = aiKind,
            aiFields = aiFields,
            componentResolver = resolver,
        )
        return CloudExtractionOutcome.Merged(merged)
    }

    companion object {
        /** Long edge matching iOS `CloudCaptureExtractor.sentLongEdge`. */
        const val SENT_LONG_EDGE = 2400

        /** Redacts any card digits via [PaymentCardNumbers.redact] before outbound transport or mapping. */
        fun redactOutboundText(text: String): String = PaymentCardNumbers.redact(text, strict = false)
    }
}
