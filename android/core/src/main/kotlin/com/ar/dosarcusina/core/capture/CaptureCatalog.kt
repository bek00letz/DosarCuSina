package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Loads `shared/catalog/capture/{kinds,templates,providers}.json` once so Android reads every
 * capture rule, profile, template, provider, and label table from the same iOS export.
 */
@Suppress("LongParameterList")
class CaptureCatalog private constructor(
    val profiles: List<CaptureKindProfile>,
    val commonLabels: List<Pair<String, List<String>>>,
    val billLabels: List<Pair<String, List<String>>>,
    val registrationLabels: List<Pair<String, List<String>>>,
    val policyLabels: List<Pair<String, List<String>>>,
    val contractLabels: List<Pair<String, List<String>>>,
    val classifierSignals: Map<CaptureDocumentKind, List<Pair<String, Double>>>,
    val billMarkers: List<String>,
    val policyWithItsGreenCard: Double,
    val coverDeadlines: Map<String, CoverDeadlineTarget>,
    val subscriptionCodes: List<String>,
    val modelQuestions: ModelQuestionsCatalog,
    val generalRules: List<ConsistencyRule>,
    val contractRules: List<ConsistencyRule>,
    val drivingCategories: Set<String>,
    val cardExpiryCaptions: List<String>,
    val phoneOnlyDecisiveWords: List<String>,
    val phoneOnlyDecisiveWeight: Double,
    val partWords: List<String>,
    val otherCompositeFields: List<LabelWording>,
    val greenCardNumberLabels: List<LabelWording>,
    val compositeShapes: Map<String, CompositeShapeSpec>,
    val identityTemplates: List<IdentityTemplate>,
    val utilityProviders: List<UtilityProviderSpec>,
    val romanianBanks: List<Pair<String, String>>,
    val insurers: List<InsurerSpec>,
    val insuranceCovers: InsuranceCoversCatalog,
    val serviceSignals: List<Pair<String, List<Pair<String, Int>>>>,
    val directDebit: DirectDebitCatalog,
) {
    private val profilesByKind: Map<CaptureDocumentKind, CaptureKindProfile> =
        profiles.associateBy { it.kind }

    fun profile(kind: CaptureDocumentKind): CaptureKindProfile =
        profilesByKind[kind] ?: profilesByKind.getValue(CaptureDocumentKind.OTHER)

    fun commonLabelsFor(key: String): List<String> = labelsFor(key, inTable = commonLabels)

    fun compositeShape(name: String): CompositeValue =
        compositeShapes[name]?.let { CompositeValue(it.series, it.number, it.joiner, it.requiresSeries, it.example) }
            ?: throw CaptureLexiconError("Missing composite shape: $name")

    companion object {
        private const val BASE = "/com/ar/dosarcusina/core/capture"

        val builtIn: CaptureCatalog by lazy { loadFromResources() }

        fun labelsFor(key: String, inTable: List<Pair<String, List<String>>>): List<String> =
            inTable.filter { it.first == key }.flatMap { it.second }

        private fun loadFromResources(): CaptureCatalog {
            val kinds = parseJsonResource("kinds.json")
            val templates = parseJsonResource("templates.json")
            val providers = parseJsonResource("providers.json")
            return buildCatalog(kinds, templates, providers)
        }

        private fun parseJsonResource(name: String): JsonObject {
            val stream = CaptureCatalog::class.java.getResourceAsStream("$BASE/$name")
                ?: throw CaptureLexiconError("$name isn't in build: core copies shared/catalog/capture/")
            val text = stream.use { it.readBytes().decodeToString() }
            return MachineText.parseOrNull(text) as? JsonObject
                ?: throw CaptureLexiconError("$name isn't a JSON object")
        }

        private fun buildCatalog(kinds: JsonObject, templates: JsonObject, providers: JsonObject): CaptureCatalog {
            val composite = CaptureCatalogReader.obj(templates, "composite")
            val dd = CaptureCatalogReader.obj(providers, "directDebit")
            val covers = CaptureCatalogReader.obj(providers, "insuranceCovers")
            return CaptureCatalog(
                profiles = CaptureCatalogReader.profiles(kinds),
                commonLabels = CaptureCatalogReader.labelTable(kinds, "commonLabels"),
                billLabels = CaptureCatalogReader.labelTable(kinds, "billLabels"),
                registrationLabels = CaptureCatalogReader.labelTable(kinds, "registrationLabels"),
                policyLabels = CaptureCatalogReader.labelTable(kinds, "policyLabels"),
                contractLabels = CaptureCatalogReader.labelTable(kinds, "contractLabels"),
                classifierSignals = CaptureCatalogReader.classifierSignals(kinds),
                billMarkers = CaptureCatalogReader.strings(kinds, "billMarkers"),
                policyWithItsGreenCard = CaptureCatalogReader.dbl(kinds, "policyWithItsGreenCard"),
                coverDeadlines = CaptureCatalogReader.coverDeadlines(kinds),
                subscriptionCodes = CaptureCatalogReader.strings(kinds, "subscriptionCodes"),
                modelQuestions = CaptureCatalogReader.modelQuestions(CaptureCatalogReader.obj(kinds, "modelQuestions")),
                generalRules = CaptureCatalogReader.rules(templates, "generalRules"),
                contractRules = CaptureCatalogReader.rules(templates, "contractRules"),
                drivingCategories = CaptureCatalogReader.strings(templates, "drivingCategories").toSet(),
                cardExpiryCaptions = CaptureCatalogReader.strings(templates, "cardExpiryCaptions"),
                phoneOnlyDecisiveWords = CaptureCatalogReader.strings(templates, "phoneOnlyDecisiveWords"),
                phoneOnlyDecisiveWeight = CaptureCatalogReader.dbl(templates, "phoneOnlyDecisiveWeight"),
                partWords = CaptureCatalogReader.strings(composite, "partWords"),
                otherCompositeFields = CaptureCatalogReader.wordings(composite, "otherFields"),
                greenCardNumberLabels = CaptureCatalogReader.wordings(composite, "greenCardNumber"),
                compositeShapes = CaptureCatalogReader.shapes(CaptureCatalogReader.obj(composite, "shapes")),
                identityTemplates = CaptureCatalogReader.templates(templates),
                utilityProviders = CaptureCatalogReader.utilityProviders(providers),
                romanianBanks = CaptureCatalogReader.banks(providers),
                insurers = CaptureCatalogReader.insurers(providers),
                insuranceCovers = CaptureCatalogReader.insuranceCovers(covers),
                serviceSignals = CaptureCatalogReader.serviceSignals(providers),
                directDebit = DirectDebitCatalog(
                    statements = CaptureCatalogReader.strings(dd, "statements"),
                    headings = CaptureCatalogReader.strings(dd, "headings"),
                    denials = CaptureCatalogReader.strings(dd, "denials"),
                    offers = CaptureCatalogReader.strings(dd, "offers"),
                ),
            )
        }
    }
}

@Suppress("TooManyFunctions")
internal object CaptureCatalogReader {
    fun obj(parent: JsonObject, key: String): JsonObject =
        parent[key] as? JsonObject ?: throw CaptureLexiconError("Missing object $key")

    fun arr(parent: JsonObject, key: String): JsonArray =
        parent[key] as? JsonArray ?: throw CaptureLexiconError("Missing array $key")

    fun str(parent: JsonObject, key: String): String =
        (parent[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw CaptureLexiconError("Missing string $key")

    fun optStr(parent: JsonObject, key: String): String? {
        val el = parent[key] ?: return null
        if (el is JsonNull) return null
        return (el as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    fun bool(parent: JsonObject, key: String): Boolean =
        (parent[key] as? JsonPrimitive)?.booleanOrNull ?: false

    fun dbl(parent: JsonObject, key: String): Double =
        (parent[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0

    fun int(parent: JsonObject, key: String): Int =
        (parent[key] as? JsonPrimitive)?.intOrNull ?: 0

    fun strings(parent: JsonObject, key: String): List<String> =
        arr(parent, key).map { (it as JsonPrimitive).content }

    fun labelTable(parent: JsonObject, key: String): List<Pair<String, List<String>>> =
        arr(parent, key).map { el ->
            val o = el as JsonObject
            str(o, "key") to strings(o, "labels")
        }

    fun classifierSignals(kinds: JsonObject): Map<CaptureDocumentKind, List<Pair<String, Double>>> =
        arr(kinds, "classifierSignals").associate { el ->
            val o = el as JsonObject
            val kind = CaptureDocumentKind.ofRaw(str(o, "kind"))
                ?: throw CaptureLexiconError("Unknown kind ${str(o, "kind")}")
            kind to arr(o, "signals").map { sig ->
                val so = sig as JsonObject
                str(so, "word") to dbl(so, "weight")
            }
        }

    fun coverDeadlines(kinds: JsonObject): Map<String, CoverDeadlineTarget> =
        obj(kinds, "coverDeadlines").mapValues { (_, v) ->
            val o = v as JsonObject
            CoverDeadlineTarget(str(o, "templateKey"), str(o, "blueprintKey"))
        }

    fun modelQuestions(mq: JsonObject): ModelQuestionsCatalog = ModelQuestionsCatalog(
        kindName = str(mq, "kindName"),
        zoneName = str(mq, "zoneName"),
        kindDescription = str(mq, "kindDescription"),
        zoneDescription = str(mq, "zoneDescription"),
        currencies = strings(mq, "currencies"),
        fieldFormats = obj(mq, "fieldFormats").mapValues { (_, v) -> (v as JsonPrimitive).content },
        fieldDescriptions = obj(mq, "fieldDescriptions").mapValues { (_, v) -> (v as JsonPrimitive).content },
    )

    fun profiles(kinds: JsonObject): List<CaptureKindProfile> =
        arr(kinds, "kinds").map { decodeProfile(it as JsonObject) }

    private fun decodeProfile(o: JsonObject): CaptureKindProfile {
        val kind = CaptureDocumentKind.ofRaw(str(o, "kind"))
            ?: throw CaptureLexiconError("Unknown profile kind ${str(o, "kind")}")
        val cardCues = (o["cardNumberCues"] as? JsonObject)?.let { c ->
            CardNumberCuesData(
                weight = dbl(c, "weight"),
                bareWeight = dbl(c, "bareWeight"),
                pageWords = strings(c, "pageWords"),
                nearbyWords = strings(c, "nearbyWords"),
                nearLines = int(c, "nearLines"),
                expiryPattern = str(c, "expiryPattern"),
                groupingIsACue = bool(c, "groupingIsACue"),
            )
        }
        val meterCues = (o["meterReadingCues"] as? JsonObject)?.let { m ->
            MeterReadingCuesData(
                estimatedWords = strings(m, "estimatedWords"),
                readWords = strings(m, "readWords"),
                estimatedMarks = strings(m, "estimatedMarks"),
                readMarks = strings(m, "readMarks"),
                regularisationWords = strings(m, "regularisationWords"),
                regularisationHeadings = strings(m, "regularisationHeadings"),
            )
        }
        return CaptureKindProfile(
            kind = kind,
            templateKey = optStr(o, "templateKey"),
            filing = decodeFiling(str(o, "filing")),
            blueprintKey = optStr(o, "blueprintKey"),
            readsCover = bool(o, "readsCover"),
            defaultCover = optStr(o, "defaultCover"),
            deadlineField = optStr(o, "deadlineField"),
            dayMeaning = optStr(o, "dayMeaning")?.let(::decodeDayMeaning),
            documentDateFields = strings(o, "documentDateFields"),
            documentKind = str(o, "documentKind"),
            documentType = optStr(o, "documentType"),
            trade = optStr(o, "trade"),
            expectedKeys = strings(o, "expectedKeys"),
            carriesLineItems = bool(o, "carriesLineItems"),
            opensVisitFlow = bool(o, "opensVisitFlow"),
            logsHistory = bool(o, "logsHistory"),
            identifierKeys = strings(o, "identifierKeys"),
            name = str(o, "name"),
            noun = decodeNoun(obj(o, "noun")),
            titleRule = decodeTitleRule(obj(o, "titleRule")),
            modelDescription = str(o, "modelDescription"),
            isBill = bool(o, "isBill"),
            sectionName = decodeSectionName(obj(o, "sectionName")),
            photoIsOptIn = bool(o, "photoIsOptIn"),
            labels = labelTable(o, "labels"),
            readsPaymentCode = bool(o, "readsPaymentCode"),
            isIdentityDocument = bool(o, "isIdentityDocument"),
            essentialKeys = strings(o, "essentialKeys"),
            hasMachineReadableBack = bool(o, "hasMachineReadableBack"),
            cardNumberCues = cardCues,
            meterReadingCues = meterCues,
        )
    }

    private fun decodeFiling(raw: String): CaptureFiling = when (raw) {
        "newSection" -> CaptureFiling.NEW_SECTION
        "intoSection" -> CaptureFiling.INTO_SECTION
        "subscription" -> CaptureFiling.SUBSCRIPTION
        else -> CaptureFiling.KEEP_ONLY
    }

    private fun decodeDayMeaning(raw: String): CaptureDayMeaning = when (raw) {
        "expires" -> CaptureDayMeaning.EXPIRES
        "inspectionValidUntil" -> CaptureDayMeaning.INSPECTION_VALID_UNTIL
        "payBy" -> CaptureDayMeaning.PAY_BY
        "minimumPeriodEnds" -> CaptureDayMeaning.MINIMUM_PERIOD_ENDS
        "warrantyEnds" -> CaptureDayMeaning.WARRANTY_ENDS
        else -> CaptureDayMeaning.NEXT_DOSE
    }

    private fun decodeNoun(o: JsonObject): CaptureNoun = CaptureNoun(
        surface = if (str(o, "surface") == "on") NounSurface.ON else NounSurface.INSIDE,
        afterPreposition = str(o, "afterPreposition"),
        definite = str(o, "definite"),
        gender = if (str(o, "gender") == "feminine") NounGender.FEMININE else NounGender.MASCULINE,
    )

    private fun decodeTitleRule(o: JsonObject): TitleRule = when (str(o, "type")) {
        "fixed" -> TitleRule.Fixed(str(o, "word"))
        "nameAndYear" -> TitleRule.NameAndYear
        "wordAndProvider" -> TitleRule.WordAndProvider(str(o, "word"))
        "product" -> TitleRule.Product
        else -> TitleRule.Name
    }

    private fun decodeSectionName(o: JsonObject): SectionNameRule = when (str(o, "type")) {
        "holder" -> SectionNameRule.Holder
        "vehicle" -> SectionNameRule.Vehicle
        "subscription" -> SectionNameRule.Subscription
        "pet" -> SectionNameRule.Pet
        "fixed" -> SectionNameRule.Fixed(str(o, "value"))
        else -> SectionNameRule.Title
    }

    fun wordings(parent: JsonObject, key: String): List<LabelWording> =
        arr(parent, key).map { decodeWording(it as JsonObject) }

    private fun decodeWording(o: JsonObject): LabelWording =
        if (str(o, "type") == "numbered") LabelWording.Numbered(str(o, "value"))
        else LabelWording.Words(str(o, "value"))

    fun shapes(o: JsonObject): Map<String, CompositeShapeSpec> =
        o.mapValues { (_, v) ->
            val so = v as JsonObject
            CompositeShapeSpec(
                series = optStr(so, "series"),
                number = str(so, "number"),
                joiner = str(so, "joiner"),
                requiresSeries = bool(so, "requiresSeries"),
                example = str(so, "example"),
            )
        }

    fun rules(parent: JsonObject, key: String): List<ConsistencyRule> =
        arr(parent, key).map { decodeRule(it as JsonObject) }

    private fun decodeRule(o: JsonObject): ConsistencyRule = when (str(o, "type")) {
        "differs" -> ConsistencyRule.Differs(str(o, "field"), str(o, "anchor"))
        "notInFuture" -> ConsistencyRule.NotInFuture(str(o, "field"))
        "atLeastYearsAfter" -> ConsistencyRule.AtLeastYearsAfter(str(o, "field"), str(o, "anchor"), int(o, "years"))
        "after" -> ConsistencyRule.After(str(o, "field"), str(o, "anchor"))
        else -> ConsistencyRule.Within(
            field = str(o, "field"),
            window = DateWindowRule(decodeBound(obj(o, "earliest")), decodeBound(obj(o, "latest"))),
            outside = if (str(o, "outside") == "drop") ConsistencyOutcome.DROP else ConsistencyOutcome.VERIFY,
        )
    }

    private fun decodeBound(o: JsonObject): DateBound = when (str(o, "type")) {
        "yearsFromToday" -> DateBound.YearsFromToday(int(o, "years"))
        "day" -> DateBound.Day(int(o, "year"), int(o, "month"), int(o, "day"))
        else -> DateBound.Today
    }

    fun templates(parent: JsonObject): List<IdentityTemplate> =
        arr(parent, "identityTemplates").map { el ->
            val o = el as JsonObject
            IdentityTemplate(
                id = str(o, "id"),
                kind = CaptureDocumentKind.ofRaw(str(o, "kind"))
                    ?: throw CaptureLexiconError("Unknown template kind ${str(o, "kind")}"),
                signals = arr(o, "signals").map { s ->
                    val so = s as JsonObject
                    str(so, "word") to dbl(so, "weight")
                },
                distinctive = strings(o, "distinctive"),
                machineReadableFormats = strings(o, "machineReadableFormats")
                    .mapNotNullTo(mutableSetOf()) { MRZParser.Format.ofRaw(it) },
                fields = arr(o, "fields").map { f ->
                    val fo = f as JsonObject
                    IdentityTemplateField(
                        key = str(fo, "key"),
                        labels = wordings(fo, "labels"),
                        format = decodeFormat(obj(fo, "format")),
                        region = (fo["region"] as? JsonObject)?.let { r ->
                            TextBox(dbl(r, "x"), dbl(r, "y"), dbl(r, "width"), dbl(r, "height"))
                        },
                        searchesEverywhere = bool(fo, "searchesEverywhere"),
                        alwaysPrinted = bool(fo, "alwaysPrinted"),
                    )
                },
                otherLabels = wordings(o, "otherLabels"),
                agreements = rules(o, "agreements"),
                documentVariant = optStr(o, "documentVariant"),
                machineReadableCodes = strings(o, "machineReadableCodes"),
            )
        }

    private fun decodeFormat(o: JsonObject): IdentityFormat = when (str(o, "type")) {
        "name" -> IdentityFormat.Name
        "personalNumber" -> IdentityFormat.PersonalNumber
        "documentNumber" -> IdentityFormat.DocumentNumber(str(o, "pattern"))
        "composite" -> IdentityFormat.Composite(str(o, "composite"))
        "date" -> IdentityFormat.Date
        "dateRange" -> IdentityFormat.DateRange(str(o, "start"))
        "sex" -> IdentityFormat.Sex
        "country" -> IdentityFormat.Country
        "categories" -> IdentityFormat.Categories
        "cardLastFour" -> IdentityFormat.CardLastFour
        "cardExpiry" -> IdentityFormat.CardExpiry
        "cardNetwork" -> IdentityFormat.CardNetwork
        "bankName" -> IdentityFormat.BankName
        "recordResult" -> IdentityFormat.RecordResult
        "nameBeforeAddress" -> IdentityFormat.NameBeforeAddress
        "licensePlate" -> IdentityFormat.LicensePlate
        else -> IdentityFormat.Text
    }

    fun utilityProviders(providers: JsonObject): List<UtilityProviderSpec> =
        arr(providers, "utilityProviders").map { el ->
            val o = el as JsonObject
            UtilityProviderSpec(
                name = str(o, "name"),
                signatures = arr(o, "signatures").map { s ->
                    val so = s as JsonObject
                    UtilitySignatureSpec(str(so, "words"), strings(so, "alongside"))
                },
            )
        }

    fun banks(providers: JsonObject): List<Pair<String, String>> =
        arr(providers, "romanianBanks").map { el ->
            val o = el as JsonObject
            str(o, "words") to str(o, "name")
        }

    fun insurers(providers: JsonObject): List<InsurerSpec> =
        arr(providers, "insurers").map { el ->
            val o = el as JsonObject
            InsurerSpec(str(o, "id"), str(o, "name"), strings(o, "words"))
        }

    fun insuranceCovers(covers: JsonObject): InsuranceCoversCatalog = InsuranceCoversCatalog(
        options = arr(covers, "options").map { el ->
            val o = el as JsonObject
            CoverOptionSpec(str(o, "key"), str(o, "label"), strings(o, "aliases"))
        },
        words = arr(covers, "words").map { el ->
            val o = el as JsonObject
            str(o, "cover") to strings(o, "names")
        },
        soleInsurers = obj(covers, "soleInsurers").mapValues { (_, v) -> (v as JsonPrimitive).content },
    )

    fun serviceSignals(providers: JsonObject): List<Pair<String, List<Pair<String, Int>>>> =
        arr(providers, "serviceSignals").map { el ->
            val o = el as JsonObject
            str(o, "service") to arr(o, "words").map { w ->
                val wo = w as JsonObject
                str(wo, "word") to int(wo, "weight")
            }
        }
}
