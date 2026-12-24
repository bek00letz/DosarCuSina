package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** What kind of paper or file the capture looks like, matching iOS `CaptureDocumentKind`. */
enum class CaptureDocumentKind(val raw: String) {
    PASSPORT("passport"),
    IDENTITY_CARD("identityCard"),
    RESIDENCE_PERMIT("residencePermit"),
    DRIVING_LICENCE("drivingLicence"),
    CRIMINAL_RECORD("criminalRecord"),
    HEALTH_INSURANCE_CARD("healthInsuranceCard"),
    BANK_CARD("bankCard"),
    GREEN_CARD("greenCard"),
    ELECTRONIC_SIGNATURE("electronicSignature"),
    VEHICLE_REGISTRATION("vehicleRegistration"),
    RCA_POLICY("rcaPolicy"),
    INSURANCE_POLICY("insurancePolicy"),
    UTILITY_INVOICE("utilityInvoice"),
    CONTRACT("contract"),
    SERVICE_INVOICE("serviceInvoice"),
    FISCAL_RECEIPT("fiscalReceipt"),
    WARRANTY_CERTIFICATE("warrantyCertificate"),
    ITP_REPORT("itpReport"),
    VETERINARY_RECORD("veterinaryRecord"),
    MEDICAL_RESULT("medicalResult"),
    OTHER("other"),
    ;

    val profile: CaptureKindProfile get() = CaptureCatalog.builtIn.profile(this)
    val isIdentityDocument: Boolean get() = profile.isIdentityDocument
    val isPersonalDocument: Boolean get() = profile.documentType != null

    companion object {
        fun ofRaw(raw: String): CaptureDocumentKind? = entries.firstOrNull { it.raw == raw }
    }
}

/** One line of an invoice or receipt: a part, a service, or labour. */
data class CaptureLineItem(
    val description: String,
    val quantity: BigDecimal? = null,
    val amount: Money? = null,
    val componentKey: String? = null,
    val isLabour: Boolean = LabourLine.matches(description),
)

/** A typed field value produced by capture. */
sealed interface CaptureValue {
    data class Text(val value: String) : CaptureValue
    data class Day(val value: CalendarDay) : CaptureValue
    data class MoneyValue(val value: Money) : CaptureValue
    data class NumberValue(val value: BigDecimal) : CaptureValue
    data class Metric(val value: BigDecimal, val unit: MeasurementUnit) : CaptureValue
    data class LineItems(val items: List<CaptureLineItem>) : CaptureValue

    val text: String? get() = (this as? Text)?.value
    val day: CalendarDay? get() = (this as? Day)?.value
    val money: Money? get() = (this as? MoneyValue)?.value
    val lineItems: List<CaptureLineItem>? get() = (this as? LineItems)?.items
}

/** Where a field came from, from most to least certain. */
enum class CaptureTier(val raw: String) {
    DETERMINISTIC("deterministic"),
    CLOUD_MODEL("cloudModel"),
    HEURISTIC("heuristic"),
    ON_DEVICE_MODEL("onDeviceModel"),
    ;

    val rank: Int get() = ordinal

    companion object {
        fun ofRaw(raw: String): CaptureTier? = entries.firstOrNull { it.raw == raw }
    }
}

/** Stable field identifier keys matching iOS `CaptureFieldKey`. */
object CaptureFieldKeys {
    const val DOCUMENT_NUMBER = "documentNumber"
    const val DOCUMENT_CODE = "documentCode"
    const val ISSUING_COUNTRY = "issuingCountry"
    const val NATIONALITY = "nationality"
    const val SURNAME = "surname"
    const val GIVEN_NAMES = "givenNames"
    const val HOLDER_NAME = "holderName"
    const val BIRTH_DATE = "birthDate"
    const val SEX = "sex"
    const val PERSONAL_NUMBER = "personalNumber"
    const val LICENCE_CATEGORIES = "licenceCategories"
    const val DOCUMENT_VARIANT = "documentVariant"
    const val RECORD_RESULT = "recordResult"

    const val CARD_LAST_FOUR = "cardLastFour"
    const val CARD_NETWORK = "cardNetwork"

    const val ISSUE_DATE = "issueDate"
    const val START_DATE = "startDate"
    const val EXPIRY_DATE = "expiryDate"
    const val DUE_DATE = "dueDate"
    const val ISSUER = "issuer"

    const val PROVIDER = "provider"
    const val PROVIDER_TAX_ID = "providerTaxID"
    const val PROVIDER_PHONE = "providerPhone"
    const val TOTAL = "total"
    const val LINE_ITEMS = "lineItems"
    const val INVOICE_NUMBER = "invoiceNumber"
    const val PAYMENT_CODE = "paymentCode"

    const val POLICY_NUMBER = "policyNumber"
    const val CLAIMS_PHONE = "claimsPhone"
    const val COVERAGE_TYPE = "coverageType"
    const val BONUS_MALUS_CLASS = "bonusMalusClass"
    const val POLICYHOLDER = "policyholder"
    const val POLICYHOLDER_PERSONAL_NUMBER = "policyholderPersonalNumber"
    const val INSURED_SUM = "insuredSum"
    const val INSURED_ADDRESS = "insuredAddress"

    const val LICENSE_PLATE = "licensePlate"
    const val VIN = "vin"
    const val MAKE = "make"
    const val MODEL = "model"
    const val FIRST_REGISTRATION_DATE = "firstRegistrationDate"
    const val ODOMETER = "odometer"
    const val CIV_NUMBER = "civNumber"

    const val CLIENT_CODE = "clientCode"
    const val POD_CODE = "podCode"
    const val CLC_CODE = "clcCode"
    const val PLACE_CODE = "placeCode"
    const val ACCOUNT = "account"
    const val METER_INDEX = "meterIndex"
    const val METER_READING = "meterReading"
    const val PREVIOUS_METER_INDEX = "previousMeterIndex"

    const val SERVICE_KIND = "serviceKind"
    const val CONTRACT_NUMBER = "contractNumber"
    const val PHONE_NUMBER = "phoneNumber"
    const val MINIMUM_MONTHS = "minimumMonths"
    const val MINIMUM_PERIOD_END = "minimumPeriodEnd"
    const val MONTHLY_PRICE = "monthlyPrice"
    const val SUPPLY_ADDRESS = "supplyAddress"
    const val DIRECT_DEBIT = "directDebit"

    const val PRODUCT_NAME = "productName"
    const val SERIAL_NUMBER = "serialNumber"
    const val RETAILER = "retailer"
    const val PURCHASE_DATE = "purchaseDate"
    const val PURCHASE_PRICE = "purchasePrice"
    const val WARRANTY_MONTHS = "warrantyMonths"
    const val WARRANTY_UNTIL = "warrantyUntil"

    const val PET_NAME = "petName"
    const val MICROCHIP = "microchip"
    const val VACCINE_NAME = "vaccineName"
    const val NEXT_DOSE_DATE = "nextDoseDate"

    const val VALIDITY_PERIOD = "validityPeriod"
    const val RENEWED_POLICY = "renewedPolicy"
}

/** One extracted fact, with how sure we are and where it came from. */
data class CaptureField(
    val key: String,
    val value: CaptureValue,
    val confidence: Double,
    val sourceText: String? = null,
    val tier: CaptureTier,
) {
    val clampedConfidence: Double get() = confidence.coerceIn(0.0, 1.0)

    val needsCheck: Boolean
        get() = clampedConfidence < CHECK_THRESHOLD || tier == CaptureTier.ON_DEVICE_MODEL

    companion object {
        const val MACHINE_READABLE_SOURCE = "MRZ"
        const val CHECK_THRESHOLD = 0.6
    }
}

/** A value that can identify an existing section/asset, e.g. a plate or a POD code. */
data class CaptureAssetHint(val key: String, val value: String)

/** Where captured information could go; never saved automatically without confirmation. */
data class CaptureSuggestion(
    val destination: Destination,
    val assetHints: List<CaptureAssetHint> = emptyList(),
    val confidence: Double,
) {
    sealed interface Destination {
        data class NewAsset(val templateKey: String) : Destination
        data class Obligation(val blueprintKey: String, val templateKey: String?) : Destination
        data class HistoryEntry(val templateKey: String?) : Destination
        data class Provider(val name: String, val trade: String?) : Destination
        data object AttachOnly : Destination

        /** The category this suggests, where it names one. */
        val suggestedCategory: String?
            get() = when (this) {
                is NewAsset -> templateKey
                is Obligation -> templateKey
                is HistoryEntry -> templateKey
                is Provider, AttachOnly -> null
            }
    }

    companion object {
        /** The categories [suggestions] name, in their order: where a reading places a paper no one placed yet. */
        fun templateKeys(suggestions: List<CaptureSuggestion>): List<String> =
            suggestions.mapNotNull { it.destination.suggestedCategory }
    }
}

/** Deadline date identified from a document. Lead times come strictly from the blueprint. */
data class CaptureReminderHint(
    val day: CalendarDay,
    val blueprintKey: String,
    val templateKey: String,
)

/** Advisory notice for the review screen. */
sealed interface CaptureNotice {
    data object MachineReadableZoneUnverified : CaptureNotice
    data object LittleTextRecognized : CaptureNotice
    data class OnDeviceModelUnavailable(val reason: String) : CaptureNotice
    data object OnDeviceModelFailed : CaptureNotice
    data class CloudModelFailed(val reason: String) : CaptureNotice
    data object ReadOnPhoneOnly : CaptureNotice
    data class PagesTruncated(val readPages: Int, val totalPages: Int) : CaptureNotice
    data object IdentityBackMissing : CaptureNotice
    data object ValueFailedCheck : CaptureNotice
}

/** A barcode or QR code found on a page. */
data class CaptureBarcode(val symbology: String, val payload: String) {
    val isPaymentCode: Boolean
        get() = payload.length in MIN_PAYMENT_DIGITS..MAX_PAYMENT_DIGITS && payload.all { it in '0'..'9' }

    companion object {
        const val MIN_PAYMENT_DIGITS = 25
        const val MAX_PAYMENT_DIGITS = 50
    }
}

/** What the document kind rests on. */
enum class CaptureKindEvidence(val isDeterministic: Boolean) {
    MACHINE_READABLE_ZONE(true),
    PROVIDER_FORMAT(true),
    PAYMENT_BARCODE(true),
    CLASSIFIER(false),
    PROVIDER_FORMAT_ALONE(false),
    ON_DEVICE_MODEL(false),
    SECOND_OPINION(false),
}

/** Source of an alternative kind or field reading. */
sealed interface CaptureAlternativeSource {
    data object Phone : CaptureAlternativeSource
    data object CloudModel : CaptureAlternativeSource
    data class Checked(val machineReadable: Boolean) : CaptureAlternativeSource
}

data class CaptureAlternative<out V>(val value: V, val source: CaptureAlternativeSource)

data class CaptureFieldAlternative(val key: String, val alternative: CaptureAlternative<CaptureValue>)

/** Reference to stored document files belonging to a capture (PDF or image pages). */
data class CapturedDocumentRef(
    val storageKey: String,
    val fileName: String,
    val contentKind: String,
    val pageCount: Int,
)

/** Raw inputs preserved so re-interpreting as another kind needs no new pictures. */
data class CaptureReadingSource(
    val text: String,
    val pages: List<List<RecognizedLine>>,
    val barcodes: List<CaptureBarcode>,
    val referenceAt: Instant,
    val modelFields: List<CaptureField>,
    val aiFields: List<CaptureField>?,
    val isSinglePhoto: Boolean,
    val lessons: LessonBook = LessonBook.EMPTY,
)

/** Draft result produced by a capture run. */
data class CaptureResult(
    val id: UUID = UUID.randomUUID(),
    val kind: CaptureDocumentKind,
    val kindConfidence: Double,
    val fields: List<CaptureField>,
    val suggestions: List<CaptureSuggestion>,
    val reminder: CaptureReminderHint?,
    val recognizedText: String,
    val barcodes: List<CaptureBarcode>,
    val document: CapturedDocumentRef?,
    val notices: List<CaptureNotice>,
    val kindEvidence: CaptureKindEvidence = CaptureKindEvidence.CLASSIFIER,
    val kindAlternatives: List<CaptureAlternative<CaptureDocumentKind>> = emptyList(),
    val fieldAlternatives: List<CaptureFieldAlternative> = emptyList(),
    val readWithCloudModel: Boolean = false,
    val source: CaptureReadingSource? = null,
    val showedCardNumber: Boolean = false,
) {
    fun field(key: String): CaptureField? = fields.firstOrNull { it.key == key }

    fun alternatives(forKey: String): List<CaptureAlternative<CaptureValue>> =
        fieldAlternatives.filter { it.key == forKey }.map { it.alternative }

    val kindSource: CaptureAlternativeSource
        get() = when (kindEvidence) {
            CaptureKindEvidence.SECOND_OPINION -> CaptureAlternativeSource.CloudModel
            CaptureKindEvidence.MACHINE_READABLE_ZONE -> CaptureAlternativeSource.Checked(machineReadable = true)
            else -> CaptureAlternativeSource.Phone
        }

    val tiersUsed: Set<CaptureTier> get() = fields.mapTo(mutableSetOf()) { it.tier }
}

/** Resolves a line-item description to a built-in component key. */
fun interface CaptureComponentResolving {
    fun componentKey(description: String): String?

    companion object {
        val NONE: CaptureComponentResolving = CaptureComponentResolving { null }
    }
}
