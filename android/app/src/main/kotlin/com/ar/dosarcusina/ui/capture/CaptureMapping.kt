@file:Suppress("TooManyFunctions") // Field-label and display-text mapping across all capture keys.

package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.archive.v3.ChoiceOption
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.DosarLocale
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import java.util.UUID

/**
 * Maps capture kinds, fields, and values to binder labels and display text,
 * mirroring iOS `CaptureMapping`.
 */
object CaptureMapping {
    val homeAddressKeys: List<String> = listOf(
        CaptureFieldKeys.SUPPLY_ADDRESS,
        CaptureFieldKeys.INSURED_ADDRESS,
    )

    val reviewOrder: List<String> = listOf(
        CaptureFieldKeys.SURNAME,
        CaptureFieldKeys.GIVEN_NAMES,
        CaptureFieldKeys.PERSONAL_NUMBER,
        CaptureFieldKeys.BIRTH_DATE,
        CaptureFieldKeys.SEX,
        CaptureFieldKeys.NATIONALITY,
        CaptureFieldKeys.DOCUMENT_NUMBER,
        CaptureFieldKeys.LICENCE_CATEGORIES,
        CaptureFieldKeys.RECORD_RESULT,
        CaptureFieldKeys.CARD_NETWORK,
        CaptureFieldKeys.CARD_LAST_FOUR,
        CaptureFieldKeys.ISSUER,
        CaptureFieldKeys.COVERAGE_TYPE,
        CaptureFieldKeys.ISSUE_DATE,
        CaptureFieldKeys.START_DATE,
        CaptureFieldKeys.EXPIRY_DATE,
    )

    private val hiddenInReview = setOf(
        CaptureFieldKeys.LINE_ITEMS,
        CaptureFieldKeys.DOCUMENT_CODE,
        CaptureFieldKeys.ISSUING_COUNTRY,
        CaptureFieldKeys.DOCUMENT_VARIANT,
        CaptureFieldKeys.DIRECT_DEBIT,
        CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER,
        CaptureFieldKeys.METER_READING,
    )

    fun isShownInReview(key: String, among: Set<String>): Boolean = when (key) {
        in hiddenInReview -> false
        CaptureFieldKeys.HOLDER_NAME ->
            CaptureFieldKeys.SURNAME !in among && CaptureFieldKeys.GIVEN_NAMES !in among
        else -> true
    }

    fun kindTitle(kind: CaptureDocumentKind): String = kind.profile.title

    fun defaultTitle(kind: CaptureDocumentKind, fields: Map<String, CaptureValue>): String {
        val docType = kind.profile.documentType
        if (docType != null) {
            val documentName = DocumentTypeCatalog.builtIn.documentName(
                docType,
                fields[CaptureFieldKeys.DOCUMENT_VARIANT]?.text,
            )
            val holder = holderName(fields)
            return if (holder != null) "$documentName – $holder" else documentName
        }
        return kind.profile.defaultTitle(fields)
    }

    fun choices(forKey: String, kind: CaptureDocumentKind): List<ChoiceOption>? = when (forKey) {
        CaptureFieldKeys.SERVICE_KIND ->
            ServiceKind.services.map { ChoiceOption(it.key, it.label) }
        CaptureFieldKeys.COVERAGE_TYPE ->
            InsuranceCover.options
                .filter { it.key in kind.profile.covers }
                .map { ChoiceOption(it.key, it.label) }
        CaptureFieldKeys.CARD_NETWORK -> cardNetworkOptions
        else -> null
    }

    private val cardNetworkOptions: List<ChoiceOption> by lazy {
        Catalog.builtIn.all
            .flatMap { it.sections }
            .flatMap { it.fields }
            .firstOrNull { it.key == "document.cardNetwork" }
            ?.options
            .orEmpty()
    }

    fun label(forKey: String): String =
        personalLabel(forKey)
            ?: billingAndUtilityLabel(forKey)
            ?: vehicleAndOtherLabel(forKey)
            ?: SubscriptionCode.ofCaptureKey(forKey)?.let { codeLabel(it.fieldKey) }
            ?: forKey

    private fun personalLabel(forKey: String): String? = when (forKey) {
        CaptureFieldKeys.DOCUMENT_NUMBER -> Word.app("Serie și număr").written()
        CaptureFieldKeys.DOCUMENT_CODE -> Word.app("Tip document").written()
        CaptureFieldKeys.ISSUING_COUNTRY -> Word.app("Țara").written()
        CaptureFieldKeys.NATIONALITY -> Word.app("Cetățenie").written()
        CaptureFieldKeys.SURNAME -> Word.app("Nume de familie").written()
        CaptureFieldKeys.GIVEN_NAMES -> Word.app("Prenume").written()
        CaptureFieldKeys.HOLDER_NAME -> Word.app("Titular").written()
        CaptureFieldKeys.BIRTH_DATE -> Word.app("Data nașterii").written()
        CaptureFieldKeys.SEX -> Word.app("Sex").written()
        CaptureFieldKeys.PERSONAL_NUMBER -> Word.app("CNP").written()
        CaptureFieldKeys.LICENCE_CATEGORIES -> Word.app("Categorii").written()
        CaptureFieldKeys.ISSUE_DATE -> Word.app("Data emiterii").written()
        CaptureFieldKeys.START_DATE -> Word.app("Valabil de la").written()
        CaptureFieldKeys.EXPIRY_DATE -> Word.app("Valabil până la").written()
        CaptureFieldKeys.DUE_DATE -> Word.app("De plătit până la").written()
        CaptureFieldKeys.ISSUER -> Word.app("Emis de").written()
        CaptureFieldKeys.RECORD_RESULT -> Word.app("Ce scrie în cazier").written()
        CaptureFieldKeys.CARD_NETWORK -> Word.app("Tip card").written()
        CaptureFieldKeys.CARD_LAST_FOUR -> Word.app("Ultimele 4 cifre").written()
        else -> null
    }

    private fun billingAndUtilityLabel(forKey: String): String? = when (forKey) {
        CaptureFieldKeys.PROVIDER -> Word.app("Furnizor").written()
        CaptureFieldKeys.PROVIDER_TAX_ID -> Word.app("CUI furnizor").written()
        CaptureFieldKeys.PROVIDER_PHONE -> Word.app("Telefon furnizor").written()
        CaptureFieldKeys.TOTAL -> Word.app("Total").written()
        CaptureFieldKeys.LINE_ITEMS -> Word.app("Ce s-a făcut").written()
        CaptureFieldKeys.INVOICE_NUMBER -> Word.app("Număr factură").written()
        CaptureFieldKeys.PAYMENT_CODE -> Word.app("Cod de plată").written()
        CaptureFieldKeys.POLICY_NUMBER -> Word.app("Număr poliță").written()
        CaptureFieldKeys.CLAIMS_PHONE -> Word.app("Telefon pentru daune").written()
        CaptureFieldKeys.COVERAGE_TYPE -> Word.app("Ce acoperă").written()
        CaptureFieldKeys.BONUS_MALUS_CLASS -> Word.app("Clasă bonus-malus").written()
        CaptureFieldKeys.POLICYHOLDER -> Word.app("Asigurat").written()
        CaptureFieldKeys.INSURED_SUM -> Word.app("Sumă asigurată").written()
        CaptureFieldKeys.INSURED_ADDRESS -> Word.app("Adresa locuinței asigurate").written()
        CaptureFieldKeys.METER_INDEX -> Word.app("Index contor").written()
        CaptureFieldKeys.METER_READING -> Word.app("Cum s-a citit indexul").written()
        CaptureFieldKeys.SERVICE_KIND -> Word.app("Serviciu").written()
        CaptureFieldKeys.MINIMUM_MONTHS -> Word.app("Perioadă minimă (luni)").written()
        CaptureFieldKeys.MINIMUM_PERIOD_END -> Word.app("Perioada minimă se termină").written()
        CaptureFieldKeys.MONTHLY_PRICE -> Word.app("Preț pe lună").written()
        CaptureFieldKeys.SUPPLY_ADDRESS -> Word.app("Adresa locului de consum").written()
        CaptureFieldKeys.DIRECT_DEBIT -> Word.app("Plata prin debit direct").written()
        else -> null
    }

    private fun vehicleAndOtherLabel(forKey: String): String? = when (forKey) {
        CaptureFieldKeys.LICENSE_PLATE -> Word.app("Număr de înmatriculare").written()
        CaptureFieldKeys.VIN -> Word.app("Serie de șasiu (VIN)").written()
        CaptureFieldKeys.CIV_NUMBER -> Word.app("Serie CIV").written()
        CaptureFieldKeys.MAKE -> Word.app("Marcă").written()
        CaptureFieldKeys.MODEL -> Word.app("Model").written()
        CaptureFieldKeys.FIRST_REGISTRATION_DATE -> Word.app("Prima înmatriculare").written()
        CaptureFieldKeys.ODOMETER -> Word.app("Kilometraj").written()
        CaptureFieldKeys.PRODUCT_NAME -> Word.app("Produs").written()
        CaptureFieldKeys.SERIAL_NUMBER -> Word.app("Serie").written()
        CaptureFieldKeys.RETAILER -> Word.app("Magazin").written()
        CaptureFieldKeys.PURCHASE_DATE -> Word.app("Data cumpărării").written()
        CaptureFieldKeys.PURCHASE_PRICE -> Word.app("Preț").written()
        CaptureFieldKeys.WARRANTY_MONTHS -> Word.app("Garanție (luni)").written()
        CaptureFieldKeys.WARRANTY_UNTIL -> Word.app("Garanție până la").written()
        CaptureFieldKeys.PET_NAME -> Word.app("Nume animal").written()
        CaptureFieldKeys.MICROCHIP -> Word.app("Microcip").written()
        CaptureFieldKeys.VACCINE_NAME -> Word.app("Vaccin").written()
        CaptureFieldKeys.NEXT_DOSE_DATE -> Word.app("Următoarea doză").written()
        else -> null
    }

    private fun codeLabel(fieldKey: String): String? =
        Catalog.builtIn.all
            .flatMap { it.sections }
            .flatMap { it.fields }
            .firstOrNull { it.key == fieldKey }
            ?.label

    fun displayText(value: CaptureValue): String = when (value) {
        is CaptureValue.Text -> {
            val text = value.value
            ServiceKind.service(text)?.takeIf { it.key == text }?.label
                ?: InsuranceCover.label(text)?.takeIf { text in InsuranceCover.all }
                ?: cardNetworkOptions.firstOrNull { it.key == text }?.label
                ?: text
        }
        is CaptureValue.Day -> DosarFormat.longDay(value.value)
        is CaptureValue.MoneyValue -> value.value.formattedCompact()
        is CaptureValue.NumberValue -> value.value.stripTrailingZeros().toPlainString()
        is CaptureValue.Metric -> UnitWording.written(
            value.value.toDouble(),
            value.unit,
            fewestFractionDigits = 0,
            mostFractionDigits = MAX_METRIC_DECIMALS,
        )
        is CaptureValue.LineItems -> value.items.joinToString(", ") { it.description }
    }

    fun editableText(value: CaptureValue?): String = when (value) {
        is CaptureValue.Text -> value.value
        is CaptureValue.NumberValue -> value.value.stripTrailingZeros().toPlainString()
        is CaptureValue.Metric -> "${value.value.stripTrailingZeros().toPlainString()} ${UnitWording.label(value.unit)}"
        else -> ""
    }

    fun holderName(fields: Map<String, CaptureValue>): String? {
        val parts = listOfNotNull(
            fields[CaptureFieldKeys.SURNAME]?.text,
            fields[CaptureFieldKeys.GIVEN_NAMES]?.text,
        )
        val raw = if (parts.isEmpty()) fields[CaptureFieldKeys.HOLDER_NAME]?.text else parts.joinToString(" ")
        val name = raw?.let(::titleCased) ?: return null
        return name.ifEmpty { null }
    }

    fun titleCased(text: String): String {
        val locale = DosarLocale.locale
        val sb = StringBuilder()
        var startsWord = true
        for (ch in text.trim()) {
            if (ch.isWhitespace()) {
                if (!sb.endsWith(' ')) sb.append(' ')
                startsWord = true
                continue
            }
            val piece = ch.toString()
            sb.append(if (startsWord) piece.uppercase(locale) else piece.lowercase(locale))
            startsWord = ch == '-' || ch == '\'' || ch == '’'
        }
        return sb.toString()
    }

    fun nameWords(name: String): List<String> =
        RomanianText.fold(name)
            .split(UnicodePattern.regex("[^a-z]+"))
            .filter { it.isNotEmpty() }

    fun matchingMember(
        holderSurname: String?,
        holderName: String,
        among: List<Pair<UUID, String>>,
    ): UUID? {
        val holder = nameWords(holderName)
        if (holder.isEmpty()) return null
        val holderSorted = holder.sorted()
        val exact = among.firstOrNull { nameWords(it.second).sorted() == holderSorted }
        if (exact != null) return exact.first

        val holderSet = holder.toSet()
        val surnameWords = holderSurname?.let(::nameWords)?.toSet().orEmpty()
        val partial = among.filter { (_, memberName) ->
            val words = nameWords(memberName).toSet()
            words.size >= 2 &&
                holderSet.containsAll(words) &&
                (surnameWords.isEmpty() || words.any { it in surnameWords })
        }
        return if (partial.size == 1) partial.first().first else null
    }

    fun unitLabel(unit: MeasurementUnit?): String = unit?.let(UnitWording::label).orEmpty()

    fun formattedNumber(value: Double): String =
        RomanianNumber.format(java.math.BigDecimal.valueOf(value), 0, MAX_METRIC_DECIMALS, true)

    private const val MAX_METRIC_DECIMALS = 3
}
