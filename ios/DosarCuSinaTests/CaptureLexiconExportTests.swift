import Foundation
import Testing
@testable import DosarCuSina

/// Capture's shared words, kind profiles, label tables, identity templates, consistency rules and
/// providers (`CaptureLexicon`, `CaptureKindProfile`, `DocumentClassifier`, `IdentityTemplates`,
/// `CompositeLabels`, `CompositeValue`, `UtilityProviders`, `RomanianBanks`, `InsuranceCover`,
/// `ContractReader`, `ModelQuestions`), written to `shared/catalog/capture/` as data so Android
/// reads the same rules and tables and never keeps copies of its own (docs/ANDROID_PLAN.md,
/// "How parity is kept", item 1).
///
/// Four files: `lexicon.json`, `kinds.json`, `templates.json` and `providers.json`, kept fresh
/// or failing by `CATALOG_WRITE=1` (and left made afresh in `TEST_RUNNER_CATALOG_OUT`'s
/// `capture/` folder on CI).
@Suite("Capture lexicon export")
struct CaptureLexiconExportTests {
    static var folder: URL { CatalogExportTests.folder.appending(path: "capture") }

    static let writtenBy = "ios/DosarCuSinaTests/CaptureLexiconExportTests.swift"

    static let regenerate = """
    is out of date with capture's tables (CaptureLexicon / CaptureKindProfile / IdentityTemplates / \
    UtilityProviders). Bring shared/catalog/capture up to date: a failed run on GitHub keeps the \
    files made afresh in its test-results artifact, catalog/capture/ (copy them over), or \
    TEST_RUNNER_CATALOG_WRITE=1 ./tests/run_tests.sh (or run CaptureLexiconExportTests in Xcode with \
    CATALOG_WRITE=1 in the scheme's environment); review the diff and commit it, then run the Android \
    tests (./gradlew :core:test in android/), which read the same files.
    """

    @Test("shared/catalog/capture is up to date with capture's tables")
    func lexiconIsUpToDate() throws {
        let files = try Self.files()
        let manager = FileManager.default
        if CatalogExportTests.writes { try manager.createDirectory(at: Self.folder, withIntermediateDirectories: true) }
        var outOfDate: [String] = []
        for (name, fresh) in files.sorted(by: { $0.key < $1.key }) {
            let url = Self.folder.appending(path: name)
            if CatalogExportTests.writes {
                try fresh.write(to: url, atomically: true, encoding: .utf8)
                continue
            }
            let committed = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
            if committed != fresh { outOfDate.append(name) }
        }
        let present = (try? manager.contentsOfDirectory(atPath: Self.folder.path(percentEncoded: false))) ?? []
        for stale in present where stale.hasSuffix(".json") && files[stale] == nil {
            if CatalogExportTests.writes {
                try manager.removeItem(at: Self.folder.appending(path: stale))
            } else {
                Issue.record(Comment(rawValue: "\(stale) is written by nothing any more and " + Self.regenerate))
            }
        }
        if !outOfDate.isEmpty, let out = CatalogExportTests.outOfDateGoesTo?.appending(path: "capture") {
            try manager.createDirectory(at: out, withIntermediateDirectories: true)
            for (name, fresh) in files { try fresh.write(to: out.appending(path: name), atomically: true, encoding: .utf8) }
        }
        for name in outOfDate {
            Issue.record(Comment(rawValue: "shared/catalog/capture/\(name) " + Self.regenerate))
        }
    }

    @Test("The labour words are folded, so they match as LabourLine reads a line")
    func theWordsAreFolded() {
        for word in CaptureLexicon.labourWords {
            #expect(SearchText.normalize(word) == word, "\(word)")
        }
    }

    // MARK: The files

    static func files() throws -> [String: String] {
        [
            "lexicon.json": try CatalogExportTests.render(lexicon()),
            "kinds.json": try CatalogExportTests.render(kinds()),
            "templates.json": try CatalogExportTests.render(templates()),
            "providers.json": try CatalogExportTests.render(providers()),
        ]
    }

    // MARK: - Lexicon

    private static func lexicon() -> JSONValue {
        .object([
            "buyerLabels": strings(CaptureLexicon.buyerLabels),
            "companyForms": strings(CaptureLexicon.companyForms),
            "holderAddressLabels": strings(CaptureLexicon.holderAddressLabels),
            "identityWords": strings(CaptureLexicon.identityWords),
            "issuerPrefixes": strings(CaptureLexicon.issuerPrefixes),
            "labourWords": strings(CaptureLexicon.labourWords),
            "nonItemWords": strings(CaptureLexicon.nonItemWords),
            "policyholderNeighbourLabels": strings(CaptureLexicon.policyholderNeighbourLabels),
            "supplyAddressLabels": .array(CaptureLexicon.supplyAddressLabels.map { role, labels in
                .object(["role": .string(role == .place ? "place" : "other"), "labels": strings(labels)])
            }),
            "wholeSignalWords": strings(CaptureLexicon.wholeSignalWords.sorted()),
            "writtenBy": .string(writtenBy),
        ])
    }

    // MARK: - Kinds & Labels

    private static func kinds() -> JSONValue {
        let classifierSignals = CaptureDocumentKind.allCases.compactMap { kind -> JSONValue? in
            guard let signals = DocumentClassifier.signals[kind] else { return nil }
            return .object([
                "kind": .string(kind.rawValue),
                "signals": .array(signals.map { word, weight in
                    .object(["word": .string(word), "weight": .number(weight)])
                }),
            ])
        }
        let questionKeys = Set(CaptureKindProfile.all.flatMap(\.expectedKeys) + [
            .provider, .retailer, .policyNumber, .invoiceNumber, .documentNumber, .civNumber,
            .issueDate, .startDate, .expiryDate, .dueDate, .purchaseDate, .warrantyUntil,
            .nextDoseDate, .firstRegistrationDate, .birthDate, .total, .purchasePrice, .claimsPhone,
            .licensePlate, .vin, .make, .model, .odometer, .clientCode, .contractNumber,
            .serviceKind, .coverageType, .providerTaxID, .phoneNumber, .minimumMonths,
            .minimumPeriodEnd, .monthlyPrice, .supplyAddress, .directDebit, .podCode, .clcCode,
            .placeCode, .account, .meterIndex, .meterReading, .productName, .serialNumber,
            .warrantyMonths, .petName, .microchip, .vaccineName, .bonusMalusClass, .policyholder,
            .insuredSum, .insuredAddress, .lineItems, .surname, .givenNames, .personalNumber,
            .sex, .nationality, .issuer, .licenceCategories, .holderName, .recordResult,
            .cardLastFour, .cardNetwork,
        ]).sorted { $0.rawValue < $1.rawValue }
        var fieldQuestionDescriptions: [String: JSONValue] = [:]
        var fieldQuestionFormats: [String: JSONValue] = [:]
        for key in questionKeys {
            let format = ModelQuestions.format(of: key)
            fieldQuestionFormats[key.rawValue] = .string(modelFormatName(format))
            fieldQuestionDescriptions[key.rawValue] = .string(ModelQuestions.description(of: key, format: format))
        }
        return .object([
            "billLabels": labelTable(CaptureKindProfile.billLabels),
            "billMarkers": strings(DocumentClassifier.billMarkers),
            "classifierSignals": .array(classifierSignals),
            "commonLabels": labelTable(CaptureKindProfile.commonLabels),
            "contractLabels": labelTable(CaptureKindProfile.contractLabels),
            "coverDeadlines": .object(CaptureKindProfile.coverDeadlines.mapValues { target in
                .object(["templateKey": .string(target.templateKey), "blueprintKey": .string(target.blueprintKey)])
            }),
            "inspectionLabels": labelTable(CaptureKindProfile.inspectionLabels),
            "kinds": .array(CaptureKindProfile.all.map(encodeProfile)),
            "modelQuestions": .object([
                "currencies": strings(ModelQuestions.currencies),
                "fieldDescriptions": .object(fieldQuestionDescriptions),
                "fieldFormats": .object(fieldQuestionFormats),
                "kindDescription": .string(ModelQuestions.kindDescription),
                "kindName": .string(ModelQuestions.kindName),
                "zoneDescription": .string("Each line of the machine-readable zone at the bottom, exactly as printed, every < included. Empty when there is none."),
                "zoneName": .string(ModelQuestions.zoneName),
            ]),
            "policyLabels": labelTable(CaptureKindProfile.policyLabels),
            "policyWithItsGreenCard": .number(DocumentClassifier.policyWithItsGreenCard),
            "purchaseLabels": labelTable(CaptureKindProfile.purchaseLabels),
            "registrationLabels": labelTable(CaptureKindProfile.registrationLabels),
            "subscriptionCodes": strings(CaptureKindProfile.subscriptionCodes.map(\.rawValue)),
            "veterinaryLabels": labelTable(CaptureKindProfile.veterinaryLabels),
            "writtenBy": .string(writtenBy),
        ])
    }

    private static func encodeProfile(_ profile: CaptureKindProfile) -> JSONValue {
        .object([
            "blueprintKey": optionalString(profile.blueprintKey),
            "cardNumberCues": profile.cardNumberCues.map(encodeCardCues) ?? .null,
            "carriesLineItems": .bool(profile.carriesLineItems),
            "dayMeaning": optionalString(profile.dayMeaning.map(dayMeaningName)),
            "deadlineField": optionalString(profile.deadlineField?.rawValue),
            "defaultCover": optionalString(profile.defaultCover),
            "documentDateFields": strings(profile.documentDateFields.map(\.rawValue)),
            "documentKind": .string(profile.documentKind.rawValue),
            "documentType": optionalString(profile.documentType),
            "essentialKeys": strings(profile.essentialKeys.map(\.rawValue)),
            "expectedKeys": strings(profile.expectedKeys.map(\.rawValue)),
            "filing": .string(filingName(profile.filing)),
            "hasMachineReadableBack": .bool(profile.hasMachineReadableBack),
            "identifierKeys": strings(profile.identifierKeys.map(\.rawValue)),
            "isBill": .bool(profile.isBill),
            "isIdentityDocument": .bool(profile.isIdentityDocument),
            "kind": .string(profile.kind.rawValue),
            "labels": labelTable(profile.labels),
            "logsHistory": .bool(profile.logsHistory),
            "meterReadingCues": profile.meterReadingCues.map(encodeMeterCues) ?? .null,
            "modelDescription": .string(profile.modelDescription),
            "name": .string(String(localized: profile.name)),
            "noun": .object([
                "afterPreposition": .string(String(localized: profile.noun.afterPreposition)),
                "definite": .string(String(localized: profile.noun.definite)),
                "gender": .string(profile.noun.gender.rawValue),
                "surface": .string(profile.noun.surface == .on ? "on" : "inside"),
            ]),
            "opensVisitFlow": .bool(profile.opensVisitFlow),
            "photoIsOptIn": .bool(profile.photoIsOptIn),
            "readsCover": .bool(profile.readsCover),
            "readsPaymentCode": .bool(profile.readsPaymentCode),
            "sectionName": encodeSectionName(profile.sectionName),
            "templateKey": optionalString(profile.templateKey),
            "titleRule": encodeTitleRule(profile.titleRule),
            "trade": optionalString(profile.trade?.rawValue),
        ])
    }

    private static func encodeCardCues(_ cues: CardNumberCues) -> JSONValue {
        .object([
            "bareWeight": .number(cues.bareWeight),
            "expiryPattern": .string(cues.expiryPattern),
            "groupingIsACue": .bool(cues.groupingIsACue),
            "nearLines": .int(cues.nearLines),
            "nearbyWords": strings(cues.nearbyWords),
            "pageWords": strings(cues.pageWords),
            "weight": .number(cues.weight),
        ])
    }

    private static func encodeMeterCues(_ cues: MeterReadingCues) -> JSONValue {
        .object([
            "estimatedMarks": strings(cues.estimatedMarks),
            "estimatedWords": strings(cues.estimatedWords),
            "readMarks": strings(cues.readMarks),
            "readWords": strings(cues.readWords),
            "regularisationHeadings": strings(cues.regularisationHeadings),
            "regularisationWords": strings(cues.regularisationWords),
        ])
    }

    private static func encodeTitleRule(_ rule: CaptureKindProfile.TitleRule) -> JSONValue {
        switch rule {
        case .name: return .object(["type": .string("name")])
        case .fixed(let value): return .object(["type": .string("fixed"), "word": .string(String(localized: value))])
        case .nameAndYear: return .object(["type": .string("nameAndYear")])
        case .wordAndProvider(let value): return .object(["type": .string("wordAndProvider"), "word": .string(String(localized: value))])
        case .product: return .object(["type": .string("product")])
        }
    }

    private static func encodeSectionName(_ rule: CaptureKindProfile.SectionNameRule) -> JSONValue {
        switch rule {
        case .title: return .object(["type": .string("title")])
        case .holder: return .object(["type": .string("holder")])
        case .vehicle: return .object(["type": .string("vehicle")])
        case .subscription: return .object(["type": .string("subscription")])
        case .pet: return .object(["type": .string("pet")])
        case .fixed(let value): return .object(["type": .string("fixed"), "value": .string(String(localized: value))])
        }
    }

    // MARK: - Templates & Rules

    private static func templates() -> JSONValue {
        let compositeShapes: [(String, CompositeValue)] = [
            ("policy", .policy),
            ("identityCard", .identityCard),
            ("invoice", .invoice),
            ("contract", .contract),
            ("vehicleCard", .vehicleCard),
        ]
        return .object([
            "cardExpiryCaptions": strings(IdentityTemplates.cardExpiryCaptions),
            "composite": .object([
                "greenCardNumber": .array(CompositeLabels.greenCardNumber.map(encodeWording)),
                "otherFields": .array(CompositeLabels.otherFields.map(encodeWording)),
                "partWords": strings(CompositeLabels.partWords),
                "shapes": .object(Dictionary(uniqueKeysWithValues: compositeShapes.map { name, shape in
                    (name, encodeComposite(shape))
                })),
            ]),
            "contractRules": .array(CaptureConsistency.kindRules(.contract).map(encodeRule)),
            "drivingCategories": strings(IdentityDocumentReader.drivingCategories.sorted()),
            "generalRules": .array(CaptureConsistency.general.map(encodeRule)),
            "identityTemplates": .array(IdentityTemplates.all.map(encodeTemplate)),
            "phoneOnlyDecisiveWeight": .number(PhoneOnlyReading.decisiveWeight),
            "phoneOnlyDecisiveWords": strings(PhoneOnlyReading.decisiveWords),
            "writtenBy": .string(writtenBy),
        ])
    }

    private static func encodeTemplate(_ template: IdentityTemplate) -> JSONValue {
        .object([
            "agreements": .array(template.agreements.map(encodeRule)),
            "distinctive": strings(template.distinctive),
            "documentVariant": optionalString(template.documentVariant),
            "fields": .array(template.fields.map { field in
                .object([
                    "alwaysPrinted": .bool(field.alwaysPrinted),
                    "format": encodeFormat(field.format),
                    "key": .string(field.key.rawValue),
                    "labels": .array(field.labels.map(encodeWording)),
                    "region": field.region.map { box in
                        .object(["x": .number(box.x), "y": .number(box.y), "width": .number(box.width), "height": .number(box.height)])
                    } ?? .null,
                    "searchesEverywhere": .bool(field.searchesEverywhere),
                ])
            }),
            "id": .string(template.id),
            "kind": .string(template.kind.rawValue),
            "machineReadableCodes": strings(template.machineReadableCodes),
            "machineReadableFormats": strings(template.machineReadableFormats.map(\.rawValue).sorted()),
            "otherLabels": .array(template.otherLabels.map(encodeWording)),
            "signals": .array(template.signals.map { word, weight in
                .object(["word": .string(word), "weight": .number(weight)])
            }),
        ])
    }

    private static func encodeWording(_ wording: LabelWording) -> JSONValue {
        switch wording {
        case .words(let words): return .object(["type": .string("words"), "value": .string(words)])
        case .numbered(let number): return .object(["type": .string("numbered"), "value": .string(number)])
        }
    }

    private static func encodeFormat(_ format: IdentityFormat) -> JSONValue {
        switch format {
        case .name: return .object(["type": .string("name")])
        case .personalNumber: return .object(["type": .string("personalNumber")])
        case .documentNumber(let pattern): return .object(["type": .string("documentNumber"), "pattern": .string(pattern)])
        case .composite(let shape): return .object(["type": .string("composite"), "composite": .string(compositeName(shape))])
        case .date: return .object(["type": .string("date")])
        case .dateRange(let start): return .object(["type": .string("dateRange"), "start": .string(start.rawValue)])
        case .sex: return .object(["type": .string("sex")])
        case .country: return .object(["type": .string("country")])
        case .text: return .object(["type": .string("text")])
        case .categories: return .object(["type": .string("categories")])
        case .cardLastFour: return .object(["type": .string("cardLastFour")])
        case .cardExpiry: return .object(["type": .string("cardExpiry")])
        case .cardNetwork: return .object(["type": .string("cardNetwork")])
        case .bankName: return .object(["type": .string("bankName")])
        case .recordResult: return .object(["type": .string("recordResult")])
        case .nameBeforeAddress: return .object(["type": .string("nameBeforeAddress")])
        case .licensePlate: return .object(["type": .string("licensePlate")])
        }
    }

    private static func encodeComposite(_ shape: CompositeValue) -> JSONValue {
        .object([
            "example": .string(shape.example),
            "joiner": .string(shape.joiner),
            "number": .string(shape.number),
            "requiresSeries": .bool(shape.requiresSeries),
            "series": optionalString(shape.series),
        ])
    }

    private static func compositeName(_ shape: CompositeValue) -> String {
        if shape == .identityCard { return "identityCard" }
        if shape == .policy { return "policy" }
        if shape == .invoice { return "invoice" }
        if shape == .contract { return "contract" }
        if shape == .vehicleCard { return "vehicleCard" }
        return "policy"
    }

    private static func encodeRule(_ rule: CaptureConsistency.Rule) -> JSONValue {
        switch rule {
        case .differs(let field, let anchor):
            return .object(["type": .string("differs"), "field": .string(field.rawValue), "anchor": .string(anchor.rawValue)])
        case .notInFuture(let field):
            return .object(["type": .string("notInFuture"), "field": .string(field.rawValue)])
        case .atLeastYearsAfter(let field, let anchor, let years):
            return .object(["type": .string("atLeastYearsAfter"), "field": .string(field.rawValue), "anchor": .string(anchor.rawValue), "years": .int(years)])
        case .after(let field, let anchor):
            return .object(["type": .string("after"), "field": .string(field.rawValue), "anchor": .string(anchor.rawValue)])
        case .within(let field, let window, let outside):
            return .object([
                "type": .string("within"),
                "field": .string(field.rawValue),
                "earliest": encodeBound(window.earliest),
                "latest": encodeBound(window.latest),
                "outside": .string(outside == .drop ? "drop" : "verify"),
            ])
        }
    }

    private static func encodeBound(_ bound: DateWindow.Bound) -> JSONValue {
        switch bound {
        case .today: return .object(["type": .string("today")])
        case .yearsFromToday(let years): return .object(["type": .string("yearsFromToday"), "years": .int(years)])
        case .day(let year, let month, let day): return .object(["type": .string("day"), "year": .int(year), "month": .int(month), "day": .int(day)])
        }
    }

    // MARK: - Providers & Covers

    private static func providers() -> JSONValue {
        .object([
            "directDebit": .object([
                "denials": strings(ContractReader.directDebitDenials),
                "headings": strings(ContractReader.directDebitHeadings),
                "offers": strings(ContractReader.directDebitOffers),
                "statements": strings(ContractReader.directDebitStatements),
            ]),
            "insuranceCovers": .object([
                "options": .array(InsuranceCover.options.map { option in
                    .object(["key": .string(option.key), "label": .string(option.label), "aliases": strings(option.aliases)])
                }),
                "soleInsurers": .object(InsuranceCover.soleInsurers.mapValues(JSONValue.string)),
                "words": .array(InsuranceCover.words.map { cover, names in
                    .object(["cover": .string(cover), "names": strings(names)])
                }),
            ]),
            "insurers": .array(CaptureAnalyzer.catalogInsurers.map { insurer in
                .object(["id": .string(insurer.id), "name": .string(insurer.name), "words": strings(insurer.words)])
            }),
            "romanianBanks": .array(RomanianBanks.names.map { words, name in
                .object(["words": .string(words), "name": .string(name)])
            }),
            "serviceSignals": .array(ContractReader.serviceSignals.map { service, words in
                .object([
                    "service": .string(service),
                    "words": .array(words.map { word, weight in
                        .object(["word": .string(word), "weight": .int(weight)])
                    }),
                ])
            }),
            "utilityProviders": .array(UtilityProviders.all.map { provider in
                .object([
                    "name": .string(provider.name),
                    "signatures": .array(provider.signatures.map { sig in
                        .object(["words": .string(sig.words), "alongside": strings(sig.alongside)])
                    }),
                ])
            }),
            "writtenBy": .string(writtenBy),
        ])
    }

    // MARK: - Helpers

    private static func strings(_ values: some Sequence<String>) -> JSONValue {
        .array(values.map(JSONValue.string))
    }

    private static func optionalString(_ value: String?) -> JSONValue {
        value.map(JSONValue.string) ?? .null
    }

    private static func labelTable(_ rows: [(CaptureFieldKey, [String])]) -> JSONValue {
        .array(rows.map { key, labels in
            .object(["key": .string(key.rawValue), "labels": strings(labels)])
        })
    }

    private static func filingName(_ filing: CaptureKindProfile.Filing) -> String {
        switch filing {
        case .newSection: "newSection"
        case .intoSection: "intoSection"
        case .subscription: "subscription"
        case .keepOnly: "keepOnly"
        }
    }

    private static func dayMeaningName(_ meaning: CaptureKindProfile.DayMeaning) -> String {
        switch meaning {
        case .expires: "expires"
        case .inspectionValidUntil: "inspectionValidUntil"
        case .payBy: "payBy"
        case .minimumPeriodEnds: "minimumPeriodEnds"
        case .warrantyEnds: "warrantyEnds"
        case .nextDose: "nextDose"
        }
    }

    private static func modelFormatName(_ format: ModelFieldFormat) -> String {
        switch format {
        case .text: "text"
        case .name: "name"
        case .date: "date"
        case .personalNumber: "personalNumber"
        case .documentNumber: "documentNumber"
        case .sex: "sex"
        case .country: "country"
        case .categories: "categories"
        case .money: "money"
        case .integer: "integer"
        case .meterIndex: "meterIndex"
        case .meterReading: "meterReading"
        case .lineItems: "lineItems"
        case .vin: "vin"
        case .plate: "plate"
        case .phone: "phone"
        case .serviceKind: "serviceKind"
        case .coverage: "coverage"
        case .machineReadableZone: "machineReadableZone"
        case .cardLastFour: "cardLastFour"
        case .cardNetwork: "cardNetwork"
        }
    }
}
