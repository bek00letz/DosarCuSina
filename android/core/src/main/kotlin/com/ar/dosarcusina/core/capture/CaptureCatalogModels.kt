package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.NamedChoice

/** Data models decoded from `shared/catalog/capture/{kinds,templates,providers}.json`. */
enum class CaptureFiling { NEW_SECTION, INTO_SECTION, SUBSCRIPTION, KEEP_ONLY }

enum class CaptureDayMeaning {
    EXPIRES,
    INSPECTION_VALID_UNTIL,
    PAY_BY,
    MINIMUM_PERIOD_ENDS,
    WARRANTY_ENDS,
    NEXT_DOSE,
}

enum class NounSurface { ON, INSIDE }
enum class NounGender { MASCULINE, FEMININE }

data class CaptureNoun(
    val surface: NounSurface,
    val afterPreposition: String,
    val definite: String,
    val gender: NounGender,
)

sealed interface TitleRule {
    data object Name : TitleRule
    data class Fixed(val word: String) : TitleRule
    data object NameAndYear : TitleRule
    data class WordAndProvider(val word: String) : TitleRule
    data object Product : TitleRule
}

sealed interface SectionNameRule {
    data object Title : SectionNameRule
    data object Holder : SectionNameRule
    data object Vehicle : SectionNameRule
    data object Subscription : SectionNameRule
    data object Pet : SectionNameRule
    data class Fixed(val value: String) : SectionNameRule
}

data class CardNumberCuesData(
    val weight: Double,
    val bareWeight: Double,
    val pageWords: List<String>,
    val nearbyWords: List<String>,
    val nearLines: Int,
    val expiryPattern: String,
    val groupingIsACue: Boolean,
)

data class MeterReadingCuesData(
    val estimatedWords: List<String>,
    val readWords: List<String>,
    val estimatedMarks: List<String>,
    val readMarks: List<String>,
    val regularisationWords: List<String>,
    val regularisationHeadings: List<String>,
)

data class CoverDeadlineTarget(val templateKey: String, val blueprintKey: String)

data class CaptureKindProfile(
    val kind: CaptureDocumentKind,
    val templateKey: String?,
    val filing: CaptureFiling,
    val blueprintKey: String?,
    val readsCover: Boolean,
    val defaultCover: String?,
    val deadlineField: String?,
    val dayMeaning: CaptureDayMeaning?,
    val documentDateFields: List<String>,
    val documentKind: String,
    val documentType: String?,
    val trade: String?,
    val expectedKeys: List<String>,
    val carriesLineItems: Boolean,
    val opensVisitFlow: Boolean,
    val logsHistory: Boolean,
    val identifierKeys: List<String>,
    val name: String,
    val noun: CaptureNoun,
    val titleRule: TitleRule,
    val modelDescription: String,
    val isBill: Boolean,
    val sectionName: SectionNameRule,
    val photoIsOptIn: Boolean,
    val labels: List<Pair<String, List<String>>>,
    val learnedLabels: List<Pair<String, List<String>>> = emptyList(),
    val readsPaymentCode: Boolean,
    val isIdentityDocument: Boolean,
    val essentialKeys: List<String>,
    val hasMachineReadableBack: Boolean,
    val cardNumberCues: CardNumberCuesData?,
    val meterReadingCues: MeterReadingCuesData?,
) {
    val numberKey: String?
        get() = listOf(
            CaptureFieldKeys.DOCUMENT_NUMBER,
            CaptureFieldKeys.POLICY_NUMBER,
            CaptureFieldKeys.INVOICE_NUMBER,
            CaptureFieldKeys.CONTRACT_NUMBER,
        ).firstOrNull { it in expectedKeys }

    val learnsIssuerLabels: Boolean get() = documentKind != "identity"

    val title: String
        get() = documentType?.let { DocumentTypeCatalog.builtIn.label(it) } ?: name

    val covers: List<String>
        get() {
            if (!readsCover) return emptyList()
            val single = defaultCover?.let { listOf(it) }
            return single ?: CaptureCatalog.builtIn.insuranceCovers.options
                .map { it.key }
                .filter { it != InsuranceCover.RCA }
        }

    fun labelsFor(key: String): List<String> {
        val own = CaptureCatalog.labelsFor(key, inTable = labels)
        return own.ifEmpty { CaptureCatalog.builtIn.commonLabelsFor(key) }
    }

    fun wordingsOtherThan(key: String): Set<String> =
        (labels + CaptureCatalog.builtIn.commonLabels)
            .filter { it.first != key }
            .flatMapTo(mutableSetOf()) { it.second }

    fun wordingsOf(key: String): Set<String> =
        (labels + CaptureCatalog.builtIn.commonLabels)
            .filter { it.first == key }
            .flatMapTo(mutableSetOf()) { it.second }

    val insuredAddressLabels: List<Pair<AddressLabelRole, List<String>>>
        get() = listOf(
            AddressLabelRole.PLACE to labelsFor(CaptureFieldKeys.INSURED_ADDRESS),
            AddressLabelRole.OTHER to CaptureLexicon.builtIn.holderAddressLabels,
        )

    fun cover(read: String?, hasVehicle: Boolean): String? {
        if (!readsCover) return null
        val matched = InsuranceCover.key(read)
        if (matched != null && matched in covers) return matched
        if (defaultCover != null) return defaultCover
        return if (hasVehicle) InsuranceCover.CASCO else InsuranceCover.HOME
    }

    fun deadline(cover: String?): CoverDeadlineTarget? {
        if (readsCover) return cover?.let { CaptureCatalog.builtIn.coverDeadlines[it] }
        val tk = templateKey ?: return null
        val bk = blueprintKey ?: return null
        return CoverDeadlineTarget(tk, bk)
    }

    fun filedTemplateKey(cover: String?): String? = deadline(cover)?.templateKey ?: templateKey

    fun defaultTitle(fields: Map<String, CaptureValue>): String = when (titleRule) {
        TitleRule.Name -> title
        is TitleRule.Fixed -> titleRule.word
        TitleRule.NameAndYear -> {
            val year = fields[CaptureFieldKeys.START_DATE]?.day?.year
                ?: fields[CaptureFieldKeys.ISSUE_DATE]?.day?.year
            if (year != null) "$title $year" else title
        }
        is TitleRule.WordAndProvider -> {
            val provider = fields[CaptureFieldKeys.PROVIDER]?.text
            if (provider != null) "${titleRule.word} $provider" else titleRule.word
        }
        TitleRule.Product -> fields[CaptureFieldKeys.PRODUCT_NAME]?.text ?: title
    }

    fun allows(key: String): Boolean {
        val allowsOwn = key in expectedKeys
        val result: Boolean
        if (allowsOwn) {
            result = true
        } else if (documentType != null) {
            result = key in CaptureFieldRules.personalDocumentFields(kind)
        } else {
            result = when (key) {
                CaptureFieldKeys.LINE_ITEMS -> carriesLineItems
                CaptureFieldKeys.DOCUMENT_NUMBER -> numberKey == CaptureFieldKeys.DOCUMENT_NUMBER
                in CaptureFieldRules.policyKeys -> readsCover
                in CaptureFieldRules.subscriptionKeys -> filing == CaptureFiling.SUBSCRIPTION
                else -> key !in CaptureFieldRules.personalKeys && key !in CaptureFieldRules.personalDocumentFieldsStatic
            }
        }
        return result
    }
}

sealed interface LabelWording {
    data class Words(val words: String) : LabelWording
    data class Numbered(val number: String) : LabelWording

    val length: Int
        get() = when (this) {
            is Words -> words.length
            is Numbered -> number.length
        }

    val pattern: String
        get() = when (this) {
            is Words -> "(?<![a-z])${translations(words)}(?![a-z])"
            is Numbered -> {
                val digits = number.takeWhile { it.isDigit() }
                val letter = number.drop(digits.length)
                // „1.” needs its dot, or a word after it („9 AM B1”, the dot unread), so a date at the
                // start of a line („12.04.1987”) is never a label; „4a” may drop its dot, and its value
                // may follow it with no space („4d.1800101990006”). Lettered fields share rows
                // („4a. 20.04.2018  4c. SRPCIV”): mid-line, after a space and with their dot.
                if (letter.isEmpty()) {
                    "^\\s*$digits(?:\\.(?!\\d)|\\s+(?=[a-z]))"
                } else {
                    val suffix = "\\s?${Regex.escape(letter)}"
                    "(?:^\\s*$digits$suffix\\.?|(?<=\\s)$digits$suffix\\.)(?![a-z])"
                }
            }
        }
}

/**
 * A caption printed in several languages, apart by slashes („Valabilitate/Validité/Validity”), reads as
 * one whatever became of its slashes: a photo's reader often drops them, or the spaces around them, and
 * the translations then run together („ValabilitateValiditeValidity”). Every slash in a wording is such a
 * separator, printed or not, so no caption of any template reads as its field's value.
 */
private fun translations(words: String): String =
    words.split('/').joinToString(TRANSLATION_SEPARATOR) { Regex.escape(it.trim()) }

private const val TRANSLATION_SEPARATOR = "\\s*/?\\s*"

sealed interface IdentityFormat {
    data object Name : IdentityFormat
    data object PersonalNumber : IdentityFormat
    data class DocumentNumber(val pattern: String) : IdentityFormat
    data class Composite(val shapeName: String) : IdentityFormat
    data object Date : IdentityFormat
    data class DateRange(val startKey: String) : IdentityFormat
    data object Sex : IdentityFormat
    data object Country : IdentityFormat
    data object Text : IdentityFormat
    data object Categories : IdentityFormat
    data object CardLastFour : IdentityFormat
    data object CardExpiry : IdentityFormat
    data object CardNetwork : IdentityFormat
    data object BankName : IdentityFormat
    data object RecordResult : IdentityFormat
    data object NameBeforeAddress : IdentityFormat
    data object LicensePlate : IdentityFormat
}

sealed interface DateBound {
    data object Today : DateBound
    data class YearsFromToday(val years: Int) : DateBound
    data class Day(val year: Int, val month: Int, val day: Int) : DateBound

    fun day(today: CalendarDay): CalendarDay? = when (this) {
        Today -> today
        is YearsFromToday -> today.printedAddingMonths(years * MONTHS_PER_YEAR)
        is Day -> CalendarDay.valid(year, month, day)?.takeIf {
            it.year in CalendarDay.PRINTED_YEAR_MIN..CalendarDay.PRINTED_YEAR_MAX
        }
    }

    private companion object {
        const val MONTHS_PER_YEAR = 12
    }
}

data class DateWindowRule(val earliest: DateBound, val latest: DateBound) {
    fun resolved(today: CalendarDay): DateWindow? {
        val from = earliest.day(today) ?: return null
        val to = latest.day(today) ?: return null
        return if (from <= to) DateWindow(from, to) else null
    }
}

enum class ConsistencyOutcome { DROP, VERIFY }

sealed interface ConsistencyRule {
    data class Differs(val field: String, val anchor: String) : ConsistencyRule
    data class NotInFuture(val field: String) : ConsistencyRule
    data class AtLeastYearsAfter(val field: String, val anchor: String, val years: Int) : ConsistencyRule
    data class After(val field: String, val anchor: String) : ConsistencyRule
    data class Within(val field: String, val window: DateWindowRule, val outside: ConsistencyOutcome) : ConsistencyRule
}

data class IdentityTemplateField(
    val key: String,
    val labels: List<LabelWording>,
    val format: IdentityFormat,
    val region: TextBox?,
    val searchesEverywhere: Boolean,
    /** Every document of its kind prints it (a licence's 4d may not): what a lost number is counted by. */
    val alwaysPrinted: Boolean = true,
)

data class IdentityTemplate(
    val id: String,
    val kind: CaptureDocumentKind,
    val signals: List<Pair<String, Double>>,
    val distinctive: List<String>,
    val machineReadableFormats: Set<MRZParser.Format>,
    val fields: List<IdentityTemplateField>,
    val otherLabels: List<LabelWording>,
    val agreements: List<ConsistencyRule>,
    val documentVariant: String?,
    val machineReadableCodes: List<String>,
) {
    val labelTable: List<Pair<Any?, List<LabelWording>>>
        get() = fields.map { (it.key as Any?) to it.labels } + listOf(null to otherLabels)
}

data class CompositeShapeSpec(
    val series: String?,
    val number: String,
    val joiner: String,
    val requiresSeries: Boolean,
    val example: String,
)

data class UtilitySignatureSpec(val words: String, val alongside: List<String>)
data class UtilityProviderSpec(val name: String, val signatures: List<UtilitySignatureSpec>)
data class InsurerSpec(val id: String, val name: String, val words: List<String>)
data class CoverOptionSpec(
    override val key: String,
    override val label: String,
    override val aliases: List<String>,
) : NamedChoice

data class InsuranceCoversCatalog(
    val options: List<CoverOptionSpec>,
    val words: List<Pair<String, List<String>>>,
    val soleInsurers: Map<String, String>,
)

data class DirectDebitCatalog(
    val statements: List<String>,
    val headings: List<String>,
    val denials: List<String>,
    val offers: List<String>,
)

data class ModelQuestionsCatalog(
    val kindName: String,
    val zoneName: String,
    val kindDescription: String,
    val zoneDescription: String,
    val currencies: List<String>,
    val fieldFormats: Map<String, String>,
    val fieldDescriptions: Map<String, String>,
)
