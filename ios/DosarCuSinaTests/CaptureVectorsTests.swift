import Foundation
import Testing
@testable import DosarCuSina

/// Shared test cases for capture's pure engines (`MRZParser`, `TextLayout`, `LabelledLayout`,
/// `RomanianFieldExtractor`, `DocumentClassifier`, `IdentityDocumentReader`, `BillReader`,
/// `ContractReader`, `PolicyholderReader`, `InsuranceCover`, `CaptureLessonLearner`,
/// `ReadingArbiter`, `ModelQuestions`, `ModelAnswerMapper`, `CaptureAnalyzer`), written to
/// `shared/test-vectors/capture/` so the Android suite (`:core:test`) verifies identical answers
/// (docs/ANDROID_PLAN.md, "How parity is kept", item 2).
///
/// Placeholder data only: plates like `B-123-ABC`, firms like `ENGIE Romania S.A.` and
/// `Service Auto Nord S.R.L.`, county-99 CNPs (`1800101990006`, `2851231990018`, `2850615990011`),
/// published test card `4111 1111 1111 1111` (and `{luhn:64200000000123}` via `Built`), and
/// example IBAN `RO49 AAAA 1B31 0075 9384 0000`.
@Suite("Capture vectors")
struct CaptureVectorsTests {
    static var folder: URL {
        URL(filePath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appending(path: "shared/test-vectors/capture")
    }

    static let regenerate = """
    is out of date with capture. Bring shared/test-vectors/capture up to date: \
    TEST_RUNNER_CAPTURE_VECTORS_WRITE=1 ./tests/run_tests.sh (or run CaptureVectorsTests in Xcode \
    with CAPTURE_VECTORS_WRITE=1 in the scheme's environment), review the diff, run \
    scripts/privacy-check.sh on it and commit it, then run the Android tests (./gradlew :core:test \
    in android/), which read the same files.
    """

    typealias Vectors = ValueVectorsTests.Vectors
    typealias Built = TextVectorsTests.Built

    static let chipToken = "{luhn:64200000000123}"
    static let tokens = [chipToken]
    static let calendar = Calendar.bucharest
    static let todayDate = CalendarDay("2026-11-02").noonDate(in: calendar)

    @Test("shared/test-vectors/capture is up to date with capture")
    func vectorsAreUpToDate() throws {
        let files = try Self.all()
        let environment = ProcessInfo.processInfo.environment
        let writes = environment["CAPTURE_VECTORS_WRITE"] == "1"
        let out = environment["VECTORS_OUT"].map { URL(filePath: $0).appending(path: "capture") }
        let manager = FileManager.default
        if writes { try manager.createDirectory(at: Self.folder, withIntermediateDirectories: true) }
        for file in files {
            let url = Self.folder.appending(path: "\(file.name).json")
            let fresh = try Self.render(file)
            if writes {
                try fresh.write(to: url, atomically: true, encoding: .utf8)
                continue
            }
            let committed = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
            #expect(committed == fresh, Comment(rawValue: "\(file.name).json " + Self.regenerate))
            if committed != fresh, let out {
                try manager.createDirectory(at: out, withIntermediateDirectories: true)
                try fresh.write(to: out.appending(path: "\(file.name).json"), atomically: true, encoding: .utf8)
            }
        }
        let names = Set(files.map { "\($0.name).json" })
        let present = (try? manager.contentsOfDirectory(atPath: Self.folder.path(percentEncoded: false))) ?? []
        for stale in present where stale.hasSuffix(".json") && !names.contains(stale) {
            if writes {
                try manager.removeItem(at: Self.folder.appending(path: stale))
            } else {
                Issue.record(Comment(rawValue: "\(stale) is written by no rule any more " + Self.regenerate))
            }
        }
    }

    static func all() throws -> [Vectors] {
        [
            mrzVectors(),
            fieldsVectors(),
            layoutVectors(),
            classifierVectors(),
            identityVectors(),
            billsContractsPoliciesVectors(),
            lessonsAndArbiterVectors(),
            analyzerVectors(),
        ]
    }

    static func render(_ file: Vectors) throws -> String {
        let rendered = try ValueVectorsTests.render(file)
            .replacingOccurrences(of: "ios/DosarCuSinaTests/ValueVectorsTests.swift", with: "ios/DosarCuSinaTests/CaptureVectorsTests.swift")
        return Built.written(rendered, for: tokens)
    }

    // MARK: - MRZ

    private static func mrzVectors() -> Vectors {
        let samples: [(id: String, text: String)] = [
            ("td3-passport", """
            P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<
            L898902C36UTO7408122F3104150ZE184226B<<<<<16
            """),
            ("td3-ro-cnp", """
            P<ROUEXEMPLU<<ION<ANDREI<<<<<<<<<<<<<<<<<<<<
            0123456789ROU8001012M31123161800101990006<52
            """),
            ("td1-cei", """
            I<ROUXY123456<7<<<<<<<<<<<<<<<
            8001012M3203156ROU<<<<<<<<<<<4
            EXEMPLU<<ION<ANDREI<<<<<<<<<<<
            """),
            ("td2-ci-repaired", """
            I<ROUEXEMPLU<<MARIA<<<<<<<<<<<<<<<<<
            XT12345O<6ROU8512312F2812310<<<<<<<4
            """),
            ("bad-check", """
            P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<
            L898902C39UTO7408122F3104150ZE184226B<<<<<16
            """),
            // Recognition reads the zone's O as 0 and its I as 1: where only letters stand, they are letters.
            ("td2-letters-read-as-digits", """
            IDR0UP0PESCU<<I0N<<<<<<<<<<<<<<<<<<<
            XT123456<9R0U8001014M300101919900069
            """),
        ]
        let cases = samples.map { id, text -> JSONValue in
            let parsed = MRZParser.parse(text: text, referenceDate: todayDate)
            return .object([
                "id": .string(id),
                "text": .string(text),
                "result": parsed.map(encodeMRZ) ?? .null,
            ])
        }
        return Vectors(
            name: "mrz",
            rule: "ICAO Doc 9303 TD1/TD2/TD3 MRZ parsing and check-digit-guided OCR-B repair",
            source: "MRZParser.swift",
            shape: "{ id, text, result }",
            cases: cases
        )
    }

    private static func encodeMRZ(_ r: MRZParser.Result) -> JSONValue {
        .object([
            "allChecksValid": .bool(r.allChecksValid),
            "birthDate": optionalString(r.birthDate?.isoString),
            "birthDateValid": .bool(r.birthDateValid),
            "compositeValid": .bool(r.compositeValid),
            "documentCode": .string(r.documentCode),
            "documentNumber": .string(r.documentNumber),
            "documentNumberValid": .bool(r.documentNumberValid),
            "expiryDate": optionalString(r.expiryDate?.isoString),
            "expiryDateValid": .bool(r.expiryDateValid),
            "format": .string(r.format.rawValue),
            "givenNames": .string(r.givenNames),
            "issuingCountry": .string(r.issuingCountry),
            "nationality": .string(r.nationality),
            "optionalData": .string(r.optionalData),
            "sex": optionalString(r.sex),
            "surname": .string(r.surname),
        ])
    }

    // MARK: - Fields

    private static func fieldsVectors() -> Vectors {
        let chipExpanded = Built.expand(chipToken)
        let dateLines = [
            "Data emiterii: 14.03.2025",
            "03 07 1983",
            "12 IUN/JUN 31",
            "15 martie 2026",
            "Valabilitate 12.03.18-31.12.28",
            "2026-11-02",
        ]
        let cuiInputs = ["12345674", "98765438", "12345670", "11111110"]
        let cnpInputs = ["1800101990006", "1800101990007", "2851231990018", "5050505990000"]
        let vinInputs = ["WVWZZZAUZJW000000", "1M8GDM9AXKP042788", "INVALIDVIN0000000"]
        let plateInputs = ["B 123 ABC", "Nr. B-12-XYZ", "CJ 45 ABC", "Invalid IX 12 III"]
        let cardTexts = [
            ("grouped-visa", "Card Visa\n4111 1111 1111 1111\nVALID THRU 08/28"),
            ("bare-chip", "Microcip: \(chipExpanded)"),
            ("chip-with-cue", "Microcip \(chipExpanded)\nVALID THRU 08/28"),
        ]
        let dateWindow = DateWindow.around(CalendarDay(todayDate))
        return Vectors(
            name: "fields",
            rule: "Romanian field extractors: dates, CUI, CNP, VIN, plates, CardNumberCues",
            source: "RomanianFieldExtractor.swift, CardNumberCues.swift",
            shape: "{ dates, cuis, cnps, vins, plates, cardCues }",
            cases: [
                .object([
                    "cardCues": .array(cardTexts.map { id, text in
                        let ev = CaptureKindProfile.bankCardCues.evidence(in: CaptureText(text))
                        let label = switch ev {
                        case .noNumber: "noNumber"
                        case .bare: "bare"
                        case .withCues: "withCues"
                        }
                        return .object(["id": .string(id), "text": .string(text), "evidence": .string(label)])
                    }),
                    "cnps": .array(cnpInputs.map { cnp in
                        .object([
                            "birthDate": optionalString(RomanianFieldExtractor.birthDate(fromCNP: cnp)?.isoString),
                            "cnp": .string(cnp),
                            "sex": optionalString(RomanianFieldExtractor.sex(fromCNP: cnp)),
                            "valid": .bool(RomanianFieldExtractor.isValidCNP(cnp)),
                        ])
                    }),
                    "cuis": .array(cuiInputs.map { cui in
                        .object(["cui": .string(cui), "valid": .bool(RomanianFieldExtractor.isValidCUI(cui))])
                    }),
                    "dates": .array(dateLines.map { line in
                        let folded = RomanianText.fold(line)
                        let found = RomanianFieldExtractor.dates(inLine: folded, index: 0, window: dateWindow)
                        return .object([
                            "days": .array(found.map { .string($0.day.isoString) }),
                            "line": .string(line),
                        ])
                    }),
                    "plates": .array(plateInputs.map { line in
                        .object(["line": .string(line), "plate": optionalString(RomanianFieldExtractor.licensePlate(in: CaptureText(line))?.value)])
                    }),
                    "vins": .array(vinInputs.map { vin in
                        let found = RomanianFieldExtractor.vin(in: CaptureText("Serie sasiu: " + vin))
                        return .object([
                            "checksumValid": .bool(found?.checksumValid ?? false),
                            "input": .string(vin),
                            "value": optionalString(found?.value),
                        ])
                    }),
                ]),
            ]
        )
    }

    // MARK: - Layout

    private static func layoutVectors() -> Vectors {
        let fragments = [
            RecognizedLine("12", box: TextBox(x: 0.1, y: 0.1, width: 0.04, height: 0.03)),
            RecognizedLine("03", box: TextBox(x: 0.16, y: 0.1, width: 0.04, height: 0.03)),
            RecognizedLine("2025", box: TextBox(x: 0.22, y: 0.1, width: 0.07, height: 0.03)),
            RecognizedLine("Prenume", box: TextBox(x: 0.1, y: 0.2, width: 0.15, height: 0.03)),
            RecognizedLine("Given names", box: TextBox(x: 0.1, y: 0.235, width: 0.18, height: 0.025)),
            RecognizedLine("CORINA", box: TextBox(x: 0.1, y: 0.28, width: 0.14, height: 0.03)),
            RecognizedLine("IOANA", box: TextBox(x: 0.1, y: 0.32, width: 0.12, height: 0.03)),
            RecognizedLine("Total", box: TextBox(x: 0.55, y: 0.2, width: 0.1, height: 0.03)),
            RecognizedLine("125,00 lei", box: TextBox(x: 0.72, y: 0.2, width: 0.18, height: 0.03)),
        ]
        let arranged = TextLayout.arrange(fragments)
        let rows = CaptureText(pages: [arranged]).joiningRows().original
        let composites: [(id: String, shape: String, input: String)] = [
            ("policy-full", "policy", "Seria: RO/25/X25/AB Nr: 012345678"),
            ("policy-pad", "policy", "SERIA: RA-000 NR: 0000000012"),
            ("id-card", "identityCard", "SERIA XT NR 123456"),
            ("invoice-two", "invoice", "seria AUT nr. 004512"),
            ("contract-single", "contract", "EX-2026-000123"),
        ]
        func compositeShape(_ name: String) -> CompositeValue {
            switch name {
            case "identityCard": .identityCard
            case "invoice": .invoice
            case "contract": .contract
            default: .policy
            }
        }
        return Vectors(
            name: "layout",
            rule: "TextLayout merging/reading order and CompositeValue parts/normalization",
            source: "TextLayout.swift, CompositeValue.swift",
            shape: "{ arrangedLines, rowJoinedLines, composites }",
            cases: [
                .object([
                    "arrangedLines": .array(arranged.map { .string($0.text) }),
                    "composites": .array(composites.map { id, shape, input in
                        let model = compositeShape(shape)
                        let parts = model.parts(in: input)
                        return .object([
                            "id": .string(id),
                            "input": .string(input),
                            "normalized": .string(model.normalized(input)),
                            "number": optionalString(parts?.number),
                            "series": optionalString(parts?.series),
                            "shape": .string(shape),
                        ])
                    }),
                    "rowJoinedLines": .array(rows.map(JSONValue.string)),
                ]),
            ]
        )
    }

    // MARK: - Classifier

    private static func classifierVectors() -> Vectors {
        let samples: [(id: String, text: String)] = [
            ("passport-mrz", "PAȘAPORT\nP<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<\nL898902C36UTO7408122F3104150ZE184226B<<<<<16"),
            ("cei-front", "ROMANIA\nCARTE DE IDENTITATE IDENTITY CARD\nNume / Surname\nEXEMPLU\nCNP 1800101990006"),
            ("rca-with-green-card", "POLIȚĂ DE ASIGURARE OBLIGATORIE DE RĂSPUNDERE CIVILĂ AUTO RCA\nCartea Verde este inclusă"),
            ("green-card-alone", "CARTE VERDE / GREEN CARD\nINTERNATIONAL MOTOR INSURANCE CARD"),
            ("gas-contract-not-bill", "ENGIE Romania S.A.\nCONTRACT DE FURNIZARE A GAZELOR NATURALE\nCod loc de consum (CLC): DEG0000000000001\nPerioada minimă: 24 de luni"),
            ("gas-bill-quoting-contract", "ENGIE Romania S.A.\nFACTURĂ GAZE NATURALE\nContract nr. EX-2026-000123\nCod loc de consum (CLC): DEG0000000000001\nTotal de plată: 245,30 lei"),
            ("fiscal-receipt", "EXEMPLU ELECTRO SRL\nBON FISCAL\nTOTAL 899,99 LEI"),
            ("itp", "INSPECȚIA TEHNICĂ PERIODICĂ (ITP)\nStație ITP Exemplu\nValabilă până la: 12.05.2028"),
            ("vet", "CABINET VETERINAR EXEMPLU\nMicrocip: 642090000000001\nVaccin antirabic"),
            ("unknown", "Ciorna fara cuvinte cheie\nDoar text simplu"),
        ]
        return Vectors(
            name: "classifier",
            rule: "DocumentClassifier keyword and MRZ scoring",
            source: "DocumentClassifier.swift",
            shape: "{ id, text, kind, confidence }",
            cases: samples.map { id, text in
                let mrz = MRZParser.parse(text: text, referenceDate: todayDate)
                let res = DocumentClassifier.classify(text: CaptureText(text), mrz: mrz)
                return .object([
                    "confidence": .number(res.confidence),
                    "id": .string(id),
                    "kind": .string(res.kind.rawValue),
                    "text": .string(text),
                ])
            }
        )
    }

    // MARK: - Identity & PhoneOnlyReading

    private static func identityVectors() -> Vectors {
        let docs: [(id: String, text: String)] = [
            ("cei", """
            ROMANIA
            CARTE DE IDENTITATE IDENTITY CARD
            Nume / Surname
            EXEMPLU
            Prenume / Given names
            ION-ANDREI
            Sex / Sex
            M
            Cetățenie / Nationality
            ROMÂNĂ / ROU
            Data nașterii / Date of birth
            01.01.1980
            CNP / PIN 1800101990006
            Nr. document / Document no.
            XY123456
            Data emiterii / Date of issue
            15.03.2022
            Data expirării / Date of expiry
            15.03.2032
            """),
            ("older-ci", """
            ROMANIA ROUMANIE ROMANIA
            CARTE DE IDENTITATE
            SERIA XT NR 123456
            CNP 2851231990018
            Nume/Nom/Last name
            EXEMPLU
            Prenume/Prenom/First name
            MARIA
            Emisa de/Delivree par/Issued by
            SPCLEP Exemplu
            Valabilitate/Validite/Validity
            12.03.18-31.12.2028
            """),
            ("driving-licence", """
            PERMIS DE CONDUCERE ROMÂNIA
            1. EXEMPLU
            2. ION
            3. 01.01.1980
            4a. 10.05.2020 4c. SRPCIV EXEMPLU
            4b. 10.05.2030
            4d. 1800101990006
            5. P123456RO
            9. B BE AM
            """),
            ("bank-card", """
            Banca Transilvania
            VISA DEBIT
            4111 1111 1111 1111
            VALID THRU 08/28
            EXEMPLU ION
            """),
            ("e-signature", """
            CERTIFICAT CALIFICAT PENTRU SEMNĂTURĂ ELECTRONICĂ CALIFICATĂ
            Furnizor de servicii de încredere calificat: EXEMPLU TRUST SRL
            Titular: EXEMPLU MARIA
            CNP: 2850615990011
            Număr serial: 4E 2A 00 00 00 12 34 56
            Valabil de la 01.02.2026 până la 31.01.2029
            """),
        ]
        return Vectors(
            name: "identity",
            rule: "IdentityDocumentReader, CaptureConsistency and PhoneOnlyReading",
            source: "IdentityCardExtractor.swift, PhoneOnlyReading.swift, CaptureConsistency.swift",
            shape: "{ id, text, kind, isPhoneOnly, fields }",
            cases: docs.map { id, text in
                let analysis = CaptureAnalyzer().analyze(text: text, referenceDate: todayDate)
                let isPhoneOnly = PhoneOnlyReading.mayBeOne(
                    kinds: [analysis.kind],
                    text: text,
                    mask: CaptureCardMask(kind: analysis.kind, read: analysis.fields.map { ($0.key, $0.value) })
                )
                return .object([
                    "fields": .array(analysis.fields.sorted { $0.key.rawValue < $1.key.rawValue }.map(encodeField)),
                    "id": .string(id),
                    "isPhoneOnly": .bool(isPhoneOnly),
                    "kind": .string(analysis.kind.rawValue),
                    "text": .string(text),
                ])
            }
        )
    }

    // MARK: - Bills, Contracts, Policies

    private static func billsContractsPoliciesVectors() -> Vectors {
        let samples: [(id: String, asKind: CaptureDocumentKind?, text: String)] = [
            ("engie-estimated-bill", nil, """
            ENGIE Romania S.A.
            CUI: RO12345674
            FACTURĂ GAZE NATURALE
            Seria EXM nr. 0000001
            Data emiterii: 01.11.2026
            Data scadenței: 15.12.2026
            Cod client: 1000000000
            Cod loc de consum (CLC): DEG0000000000001
            Adresa locului de consum: Str. Exemplului nr. 1, Sector 3, București
            Index nou estimat: 12.345,678
            Index vechi: 12.200
            Factura se achită prin debit direct.
            Total de plată: 123,45 lei
            """),
            ("hidroelectrica-bill", nil, """
            S.P.E.E.H. HIDROELECTRICA S.A.
            FACTURĂ FISCALĂ
            Factura seria HID nr. 84920192
            Data emiterii: 15.10.2026
            Data scadenta: 30.10.2026
            Cod client: 849201
            1.8.0: 12480
            Tip citire: citire reală
            RO10294819283746
            Total de achitat: 215,80 LEI
            """),
            ("gas-contract", nil, """
            ENGIE Romania S.A.
            CONTRACT DE FURNIZARE A GAZELOR NATURALE
            Contract nr. EX-2026-000123
            Cod client: 1000000000
            Cod loc de consum (CLC): DEG0000000000001
            Încheiat la data de 15.03.2026
            Perioada minimă: 24 de luni
            Preț lunar abonament: 12,50 lei
            Condiții generale de furnizare
            """),
            ("pad-policy", .insurancePolicy, """
            ASIGURAREA OBLIGATORIE A LOCUINȚEI - POLIȚĂ PAD
            prin: VÂNZĂTOR EXEMPLU ASIGURĂRI S.A., CUI 11111110
            Seria: RA-000 Nr: 0000000012 reînnoiește PAD Seria: RA-000 Nr: 0000000013
            ASIGURAT: EXEMPLU ION
            CNP/CUI: 1800101990006
            PERIOADĂ DE VALABILITATE: De la: 01.12.2026 Până la: 30.11.2027
            SUMĂ ASIGURATĂ: 50.000 LEI
            PRIMA DE ASIGURARE: 100 LEI
            Adresa locuinței asigurate: Str. Exemplu nr. 1, ap. 2, Exemplu
            """),
        ]
        return Vectors(
            name: "bills-contracts-policies",
            rule: "BillReader, ContractReader, PolicyholderReader, InsuranceCover and UtilityInvoiceParser",
            source: "BillReader.swift, ContractReader.swift, PolicyholderReader.swift",
            shape: "{ id, kind, fields }",
            cases: samples.map { id, kind, text in
                let analysis = CaptureAnalyzer.standard().analyze(text: text, referenceDate: todayDate, as: kind)
                return .object([
                    "fields": .array(analysis.fields.sorted { $0.key.rawValue < $1.key.rawValue }.map(encodeField)),
                    "id": .string(id),
                    "kind": .string(analysis.kind.rawValue),
                    "text": .string(text),
                ])
            }
        )
    }

    // MARK: - Lessons & ReadingArbiter

    private static func lessonsAndArbiterVectors() -> Vectors {
        let bill = """
        ENGIE Romania S.A.
        CUI: RO12345674
        FACTURĂ GAZE NATURALE
        Data emiterii: 01.11.2026
        Ultima zi de plată: 15.12.2026
        Următoarea citire: 20.12.2026
        Cod client: 1000000000
        Total de plată: 123,45 lei
        """
        let due = CaptureValue.day(CalendarDay("2026-12-15"))
        let source = CaptureReadingSource(text: bill, pages: [], barcodes: [], referenceDate: todayDate,
                                          modelFields: [], aiFields: nil, isSinglePhoto: false, lessons: .empty)
        let saved = CaptureLessonLearner.Saved(kind: .utilityInvoice, values: [.dueDate: due], household: ["exemplu"])
        let outcome = CaptureLessonLearner.lessons(from: source, saved: saved, analyzer: .standard())
        let lesson = CaptureLesson(issuer: IssuerKey(rawValue: "cui:12345674"), kind: .utilityInvoice, field: .dueDate, label: "Ultima zi de plată")

        let phoneFields = [
            CaptureField(key: .provider, value: .text("ENGIE Romania"), confidence: 0.95, sourceText: nil, tier: .deterministic),
            CaptureField(key: .dueDate, value: .day(CalendarDay("2026-12-20")), confidence: 0.45, sourceText: "Următoarea citire: 20.12.2026", tier: .heuristic),
            CaptureField(key: .providerTaxID, value: .text("RO12345674"), confidence: 0.97, sourceText: "CUI: RO12345674", tier: .deterministic),
        ]
        let aiFields = [
            CaptureField(key: .dueDate, value: due, confidence: 0.8, sourceText: nil, tier: .cloudModel),
            CaptureField(key: .providerTaxID, value: .text("99999999"), confidence: 0.8, sourceText: nil, tier: .cloudModel),
        ]
        let secondOpinion = ReadingArbiter.secondOpinion(phone: phoneFields, ai: aiFields)
        let admitted = ReadingArbiter.admitsLearned(
            CaptureField(key: .total, value: .money(Money(100, currency: "RON")), confidence: 0.85, sourceText: "Suma x: 100 lei", tier: .heuristic),
            over: CaptureField(key: .total, value: .money(Money(123.45, currency: "RON")), confidence: 0.8, sourceText: "Total de plată: 123,45 lei", tier: .heuristic),
            ownLabels: CaptureDocumentKind.utilityInvoice.profile.wordings(of: .total)
        )
        return Vectors(
            name: "lessons-and-arbiter",
            rule: "CaptureLesson deterministic UUID, IssuerKey, CaptureLessonLearner and ReadingArbiter",
            source: "CaptureLessons.swift, CaptureLessonLearner.swift, ReadingArbiter.swift",
            shape: "{ lessonId, learned, issuer, secondOpinionFields, secondOpinionAlternatives, admitsLearnedOverOwnLabel, "
                + "standing: [{ id, kept: [{ id, field, label, learnedOn }], standing }], "
                + "papers: [{ id, text, known, saved: { field: day }, learned, forgotten }], "
                + "issuers: [{ id, kind, text, issuer }], checked: [{ field, text, value }], "
                + "readings: [{ field, label, text, value }], labels: [{ label, isLabel }], customers: [{ id, text, names }] }",
            cases: [
                .object([
                    "admitsLearnedOverOwnLabel": .bool(admitted),
                    "checked": checkedAnswers(),
                    "customers": customerAnswers(),
                    "issuer": optionalString(outcome?.issuer.rawValue),
                    "issuers": issuerAnswers(),
                    "labels": labelAnswers(),
                    "learned": .array((outcome?.learned ?? []).map { l in
                        .object([
                            "field": .string(l.field.rawValue),
                            "id": .string(l.id.uuidString.lowercased()),
                            "issuer": .string(l.issuer.rawValue),
                            "kind": .string(l.kind.rawValue),
                            "label": .string(l.label),
                        ])
                    }),
                    "lessonId": .string(lesson.id.uuidString.lowercased()),
                    "papers": paperAnswers(bill: bill),
                    "readings": readingAnswers(),
                    "secondOpinionAlternatives": .array(secondOpinion.alternatives.map { alt in
                        .object(["key": .string(alt.key.rawValue), "value": encodeValue(alt.alternative.value)])
                    }),
                    "secondOpinionFields": .array(secondOpinion.fields.sorted { $0.key.rawValue < $1.key.rawValue }.map(encodeField)),
                    "standing": standingAnswers(),
                ]),
            ]
        )
    }

    // MARK: What lessons answer

    /// The bills' issuer in the lessons' answers.
    private static let issuer = IssuerKey(rawValue: "cui:12345674")

    private static func lesson(_ field: CaptureFieldKey, _ label: String) -> CaptureLesson {
        CaptureLesson(issuer: issuer, kind: .utilityInvoice, field: field, label: label)
    }

    private static func named(_ lessons: [CaptureLesson]) -> JSONValue {
        .array(lessons.map { JSONValue.object(["field": .string($0.field.rawValue), "label": .string($0.label)]) })
    }

    /// Lessons kept, in no order, each with the day it was learned: those that stand, the oldest first
    /// (`LessonBook.inOrder`, `standing`). Of two learned the same day, the one whose id comes later stands.
    private static func standingAnswers() -> JSONValue {
        typealias Kept = (field: CaptureFieldKey, label: String, learnedOn: String)
        let samples: [(id: String, kept: [Kept])] = [
            ("the-later-paper", [(.dueDate, "Emisă pe", "2026-12-02"), (.total, "Suma datorată", "2026-11-10"), (.issueDate, "Emisă pe", "2026-11-02")]),
            ("the-first-learned-again", [(.dueDate, "Emisă pe", "2026-12-02"), (.issueDate, "Emisă pe", "2027-01-02")]),
            ("the-same-day", [(.dueDate, "Emisă pe", "2026-12-02"), (.issueDate, "Emisă pe", "2026-12-02")]),
            ("the-same-day-the-other-way-round", [(.issueDate, "Emisă pe", "2026-12-02"), (.dueDate, "Emisă pe", "2026-12-02")]),
            ("written-another-way", [(.issueDate, "EMISĂ PE", "2026-12-02"), (.dueDate, "Emisa pe", "2026-11-02")]),
        ]
        return .array(samples.map { sample -> JSONValue in
            let ordered = LessonBook.inOrder(sample.kept, learnedAt: { CalendarDay($0.learnedOn).noonDate(in: calendar) },
                                             id: { lesson($0.field, $0.label).id })
            let book = LessonBook(ordered.map { lesson($0.field, $0.label) })
            return .object([
                "id": .string(sample.id),
                "kept": .array(sample.kept.map { row -> JSONValue in
                    .object([
                        "field": .string(row.field.rawValue),
                        "id": .string(lesson(row.field, row.label).id.uuidString.lowercased()),
                        "label": .string(row.label),
                        "learnedOn": .string(row.learnedOn),
                    ])
                }),
                "standing": named(book.standing(for: issuer, kind: .utilityInvoice)),
            ])
        })
    }

    /// What a bill teaches from the days saved, with the lesson known before it.
    private static func paperAnswers(bill: String) -> JSONValue {
        func printing(_ label: String, in page: String) -> String { page.replacingOccurrences(of: "Ultima zi de plată:", with: label + ":") }
        let bill = bill.replacingOccurrences(of: "\nData emiterii", with: "\nSeria EXM nr. 0000001\nData emiterii")
        let one = printing("Reper", in: bill)
        let two = one.replacingOccurrences(of: "Data emiterii:", with: "Reper:")
        let name = printing("Termen Exempluescu", in: bill)
        let customer = name.replacingOccurrences(of: "NATURALE", with: "NATURALE\nclient: ion exempluescu\nnume@adresaexemplu.ro")
        let due: [CaptureFieldKey: String] = [.dueDate: "2026-12-15"]
        let both: [CaptureFieldKey: String] = [.dueDate: "2026-12-15", .issueDate: "2026-11-01"]
        let samples: [(id: String, text: String, known: [CaptureLesson], saved: [CaptureFieldKey: String])] = [
            ("a-label-over-one-value", one, [], both),
            ("a-label-over-two-values", two, [], both),
            ("a-label-an-earlier-paper-taught-for-another-value", bill, [lesson(.issueDate, "Ultima zi de plată")], both),
            ("a-lesson-that-reads-nothing-here", bill, [lesson(.dueDate, "Termen achitare")], due),
            ("a-lesson-that-reads-another-value-here", bill, [lesson(.dueDate, "Următoarea citire")], due),
            ("a-label-with-a-raised-digit", printing("Reper m²", in: bill), [], due),
            ("a-label-with-a-name", name, [], due),
            ("a-label-with-the-customers-name", customer, [], due),
        ]
        return .array(samples.map { sample -> JSONValue in
            let source = CaptureReadingSource(text: sample.text, pages: [], barcodes: [], referenceDate: todayDate, modelFields: [],
                                              aiFields: nil, isSinglePhoto: false, lessons: LessonBook(sample.known))
            let saved = CaptureLessonLearner.Saved(kind: .utilityInvoice, values: sample.saved.mapValues { CaptureValue.day(CalendarDay($0)) })
            let outcome = CaptureLessonLearner.lessons(from: source, saved: saved, analyzer: .standard())
            return .object([
                "forgotten": named(outcome?.forgotten ?? []),
                "id": .string(sample.id),
                "known": named(sample.known),
                "learned": named(outcome?.learned ?? []),
                "saved": .object(Dictionary(sample.saved.map { ($0.key.rawValue, JSONValue.string($0.value)) }, uniquingKeysWith: { first, _ in first })),
                "text": .string(sample.text),
            ])
        })
    }

    /// Who issued a paper: a provider's name among a receipt's products names no one, on a bill it does.
    private static func issuerAnswers() -> JSONValue {
        func receipt(_ shop: String) -> String { "\(shop)\nBON FISCAL\nFANTA ORANGE 7,50\nTOTAL 7,50 lei" }
        let samples: [(id: String, kind: CaptureDocumentKind, text: String)] = [
            ("a-provider-among-the-products", .fiscalReceipt, receipt("Magazin Exemplu S.R.L.")),
            ("the-providers-own-shop", .fiscalReceipt, receipt("Orange Romania S.A.")),
            ("a-providers-bill", .utilityInvoice, "Factura ta Orange\nTotal de plată: 40,00 lei"),
        ]
        return .array(samples.map { id, kind, text -> JSONValue in
            .object([
                "id": .string(id), "issuer": optionalString(IssuerKey.read(in: CaptureText(text), kind: kind)?.rawValue),
                "kind": .string(kind.rawValue), "text": .string(text),
            ])
        })
    }

    /// A text as its field keeps it, or none when it isn't one (`CaptureFieldKey.checked`).
    private static func checkedAnswers() -> JSONValue {
        let samples: [(field: CaptureFieldKey, text: String)] = [
            (.phoneNumber, "0700000000"), (.phoneNumber, "vezi contractul"),
            (.supplyAddress, "Strada Exemplu nr. 1, Exempluville"), (.supplyAddress, "conform contractului"),
            (.directDebit, "se achită prin debit direct"), (.directDebit, "prin card online"),
        ]
        return .array(samples.map { field, text -> JSONValue in
            .object(["field": .string(field.rawValue), "text": .string(text), "value": optionalString(field.checked(text))])
        })
    }

    /// What is read at a learned label, held to the same check.
    private static func readingAnswers() -> JSONValue {
        let samples: [(field: CaptureFieldKey, label: String, printed: String)] = [
            (.phoneNumber, "Contact abonat", "0700000000"), (.phoneNumber, "Contact abonat", "vezi contractul"),
            (.supplyAddress, "Unde livrăm", "conform contractului"),
        ]
        return .array(samples.map { field, label, printed -> JSONValue in
            let text = "ENGIE Romania S.A.\nCUI: RO12345674\nFACTURĂ GAZE NATURALE\nData emiterii: 01.11.2026\n\(label): \(printed)"
            let read = CaptureAnalyzer.standard().learning(LessonBook([lesson(field, label)]))
                .analyze(text: text, referenceDate: todayDate, as: .utilityInvoice)
            return .object([
                "field": .string(field.rawValue), "label": .string(label), "text": .string(text),
                "value": optionalString(read.learnedValues[field]?.text),
            ])
        })
    }

    /// Whether a text is shaped like a label a lesson may keep (`CaptureLessonLearner.isLabelShaped`).
    private static func labelAnswers() -> JSONValue {
        let samples = [
            "Ultima zi de plată", "Suprafață mp", "Suprafață m²", "Nivel Ⅳ", "Termen 30 zile", "Index 1.8.0",
            "nume@exemplu", "nume@exemplu.ro", "Trimis la nume@exemplu", "Data la care trebuie plătită factura", "S", "",
        ]
        return .array(samples.map { label -> JSONValue in
            .object(["isLabel": .bool(CaptureLessonLearner.isLabelShaped(label)), "label": .string(label)])
        })
    }

    /// The customer's names as a bill prints them, up to the first number after „client:”.
    private static func customerAnswers() -> JSONValue {
        let samples: [(id: String, text: String)] = [
            ("written-small-with-an-email-address", "client: ion exempluescu m² suprafata\nnume@adresaexemplu.ro"),
            ("a-label-after-the-customers-code", "Cod client: 1000000000 termen achitare: 15.12.2026"),
        ]
        return .array(samples.map { id, text -> JSONValue in
            let names = CaptureLessonLearner.buyerBlockNames(in: CaptureText(text), kind: .utilityInvoice)
            return .object(["id": .string(id), "names": .array(names.sorted().map(JSONValue.string)), "text": .string(text)])
        })
    }

    // MARK: - Analyzer & ModelAnswerMapper

    private static func analyzerVectors() -> Vectors {
        let serviceText = """
        Service Auto Nord S.R.L.
        CUI RO12345674
        FACTURĂ FISCALĂ seria AUT nr. 004512
        Data facturii: 14.03.2025
        Client: Ion Exemplu
        Auto: VW Golf, Nr. înmatriculare B 123 ABC
        Km bord: 86.420
        Plăcuțe frână față Bosch 2 buc 320,00
        Manoperă 1,5 ore 150,00
        Total de plată: 470,00 lei
        """
        let analysis = CaptureAnalyzer.standard().analyze(text: serviceText, referenceDate: todayDate)
        let questions = ModelQuestions(kind: .serviceInvoice, reader: .page)
        let modelAnswer: JSONValue = .object([
            "documentKind": .string("serviceInvoice"),
            "invoiceNumber": .string("AUT 004512"),
            "total": .object(["amount": .number(470), "currency": .string("RON")]),
            "odometer": .int(86420),
            "vin": .string("WVWZZZAUZJW000000"),
            "lineItems": .array([
                .object(["description": .string("Plăcuțe frână față Bosch"), "amount": .number(320)]),
                .object(["description": .string("Manoperă"), "amount": .number(150)]),
            ]),
        ])
        let mapped = ModelAnswerMapper.fields(
            from: modelAnswer,
            asked: questions,
            recognizedText: serviceText,
            today: CalendarDay(todayDate),
            resolver: CatalogComponentResolver()
        )
        return Vectors(
            name: "analyzer",
            rule: "CaptureAnalyzer.standard(), CaptureRouter and ModelAnswerMapper",
            source: "CaptureAnalyzer.swift, CaptureRouter.swift, ModelAnswerMapper.swift",
            shape: "{ serviceKind, serviceFields, routingReminder, modelMappedFields }",
            cases: [
                .object([
                    "modelAnswer": modelAnswer,
                    "modelMappedFields": .array(mapped.sorted { $0.key.rawValue < $1.key.rawValue }.map(encodeField)),
                    "routingReminder": CaptureRouter.route(
                        kind: analysis.kind,
                        kindConfidence: analysis.kindConfidence,
                        fields: analysis.fields
                    ).reminder.map { rem in
                        .object([
                            "blueprintKey": .string(rem.blueprintKey),
                            "day": .string(rem.day.isoString),
                            "templateKey": .string(rem.templateKey),
                        ])
                    } ?? .null,
                    "serviceFields": .array(analysis.fields.sorted { $0.key.rawValue < $1.key.rawValue }.map(encodeField)),
                    "serviceKind": .string(analysis.kind.rawValue),
                    "serviceText": .string(serviceText),
                ]),
            ]
        )
    }

    // MARK: - Helpers

    private static func optionalString(_ value: String?) -> JSONValue {
        value.map(JSONValue.string) ?? .null
    }

    private static func encodeField(_ field: CaptureField) -> JSONValue {
        .object([
            "confidence": .number(field.confidence),
            "key": .string(field.key.rawValue),
            "needsCheck": .bool(field.needsCheck),
            "tier": .string(field.tier.rawValue),
            "value": encodeValue(field.value),
        ])
    }

    private static func encodeValue(_ value: CaptureValue) -> JSONValue {
        switch value {
        case .text(let s):
            return .object(["type": .string("text"), "value": .string(s)])
        case .day(let day):
            return .object(["type": .string("day"), "value": .string(day.isoString)])
        case .money(let m):
            return .object(["type": .string("money"), "amount": .string(m.amount.description), "currency": .string(m.currency)])
        case .number(let d):
            return .object(["type": .string("number"), "value": .string(d.description)])
        case .metric(let d, let unit):
            return .object(["type": .string("metric"), "value": .string(d.description), "unit": .string(unit.key)])
        case .lineItems(let items):
            return .object([
                "type": .string("lineItems"),
                "items": .array(items.map { item in
                    .object([
                        "amount": item.amount.map { encodeValue(.money($0)) } ?? .null,
                        "componentKey": optionalString(item.componentKey),
                        "description": .string(item.description),
                        "isLabour": .bool(item.isLabour),
                        "quantity": item.quantity.map { .string($0.description) } ?? .null,
                    ])
                }),
            ])
        }
    }
}
