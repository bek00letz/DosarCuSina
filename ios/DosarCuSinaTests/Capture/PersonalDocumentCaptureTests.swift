import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// A cazier, the European health card and a bank card, from a photo's text to the
/// binder. Placeholder data only: the CNPs use county code 99 with a valid control digit,
/// and the card numbers are the networks' published test numbers.
@Suite("Cazier, health card and bank card")
@MainActor
struct PersonalDocumentCaptureTests {
    static let referenceDate = noon("2026-11-03")
    static let today = CalendarDay("2026-11-03")

    static let cazier = """
    ROMÂNIA
    MINISTERUL AFACERILOR INTERNE
    CERTIFICAT DE CAZIER JUDICIAR
    Nr. certificat: 123456/2026
    Numele: EXEMPLU
    Prenumele: ION
    Data nașterii: 01.01.1980
    CNP: 1800101990006
    NU FIGUREAZĂ ÎN CAZIERUL JUDICIAR
    Data eliberării: 15.10.2026
    Eliberat de: IPJ Exemplu
    """

    /// As Ordinul CNAS nr. 559/2006 and Decision No S2 print it: numbered captions, each value under its caption.
    static let europeanHealthCard = """
    CARD EUROPEAN DE ASIGURĂRI DE SĂNĂTATE
    3. Nume
    EXEMPLU
    4. Prenume
    MARIA
    5. Data nașterii
    15/06/1985
    6. Codul personal de identificare
    2850615990011
    7. Numărul de identificare al instituției
    1234567890 - CNAS
    8. Numărul de identificare al cardului
    80642000000000000001
    9. Data expirării
    31/12/2029
    """

    /// The Visa test number every payment provider publishes.
    static let testNumber = "4111 1111 1111 1111"
    static let bankCard = """
    Banca Transilvania
    DEBIT
    \(testNumber)
    VALID THRU 08/28
    ION EXEMPLU
    VISA
    """

    private func read(_ text: String) async throws -> CaptureResult {
        let engine = CaptureEngine(analyzer: CaptureAnalyzer(), recognizer: CaptureEngineTests.FixedRecognizer(text: text),
                                   normalizer: nil, onDeviceModel: nil, cloudModel: nil, store: nil)
        return try await engine.capture(CaptureRequest(.text(text), options: CaptureOptions(useOnDeviceModel: false, storeDocument: false,
                                                                                            referenceDate: Self.referenceDate)))
    }

    private func filer(_ context: ModelContext, store: CaptureDocumentStore = .shared()) -> CaptureFiler {
        CaptureFiler(context: context, store: store, calendar: .bucharest, now: { Self.referenceDate })
    }

    // MARK: Cazier

    @Test("A cazier judiciar: its holder, CNP, number, dates, issuer and what it says, as printed")
    func cazierIsRead() async throws {
        let result = try await read(Self.cazier)
        #expect(result.kind == .criminalRecord)
        #expect(result.field(.documentVariant)?.value.text == DocumentType.Variant.criminalRecordJudicial)
        #expect(result.field(.surname)?.value.text == "EXEMPLU")
        #expect(result.field(.givenNames)?.value.text == "ION")
        #expect(result.field(.personalNumber)?.value.text == "1800101990006")
        #expect(result.field(.documentNumber)?.value.text == "123456/2026")
        #expect(result.field(.issueDate)?.value.day == CalendarDay(printedYear: 2026, month: 10, day: 15))
        #expect(result.field(.issuer)?.value.text == "IPJ Exemplu")
        #expect(result.field(.recordResult)?.value.text == "NU FIGUREAZĂ ÎN CAZIERUL JUDICIAR")
        #expect(result.field(.sex) == nil, "A cazier carries only what its template reads")
        #expect(result.field(.total) == nil)
    }

    @Test("A cazier judiciar is valid six months from its issue: the review says so, saving reminds")
    func cazierValidity() async throws {
        let context = try makeContext()
        let review = CaptureReview(result: try await read(Self.cazier), assets: [], context: context)
        #expect(review.title == "Cazier judiciar – Exemplu Ion")
        #expect(review.reminderDay == CalendarDay("2027-04-15"))
        let plan = try filer(context).plan(for: review)
        #expect(plan.deadline?.day == CalendarDay("2027-04-15"))
        let line = try #require(CaptureReminderPreview.text(for: review, plan: plan, today: Self.today))
        #expect(line.hasPrefix("E valabil până pe 15\u{00A0}aprilie 2027, la 6 luni de la eliberare."), "\(line)")

        let outcome = try await filer(context).save(review)
        let document = try #require(outcome.asset)
        #expect(document.name == "Cazier judiciar – Exemplu Ion")
        #expect(document.parent?.name == "Exemplu Ion", "Filed under its holder")
        #expect(document.value(DocumentFields.expiry) == .date(CalendarDay("2027-04-15")), "The category's own rule wrote the same day")
        #expect(document.value(DocumentFields.recordResult) == .text("NU FIGUREAZĂ ÎN CAZIERUL JUDICIAR"))
        let renewal = try #require(document.activeObligations.first)
        #expect(renewal.dueDay == CalendarDay("2027-04-15"))
        #expect(renewal.reminders.consequence == .comfort, "A cazier is asked for a purpose, never crowds Acum")
    }

    @Test("Only the cazier judiciar has a validity rule; typing its issue date later sets its expiry")
    func validityIsData() throws {
        #expect(DocumentType.validityMonths(type: DocumentType.criminalRecord, variant: DocumentType.Variant.criminalRecordJudicial) == 6)
        #expect(DocumentType.validityMonths(type: DocumentType.criminalRecord, variant: DocumentType.Variant.criminalRecordFiscal) == nil)
        #expect(DocumentType.validityMonths(type: DocumentType.criminalRecord, variant: nil) == nil)
        #expect(DocumentType.validityMonths(type: DocumentType.idCard, variant: nil) == nil)
        // The last day of a shorter month.
        #expect(DocumentType.validUntil(issued: CalendarDay("2026-08-31"), type: DocumentType.criminalRecord,
                                        variant: DocumentType.Variant.criminalRecordJudicial, calendar: .bucharest) == CalendarDay("2027-02-28"))

        let context = try makeContext()
        let documents = try #require(try TemplateStore(context: context).template(forKey: BuiltInTemplates.Key.documents))
        let actions = AssetActions(context: context, calendar: .bucharest, now: { Self.referenceDate })
        var values = FieldValues([DocumentType.typeFieldKey: .text(DocumentType.criminalRecord),
                                  DocumentType.variantFieldKey: .text(DocumentType.Variant.criminalRecordJudicial)])
        let cazier = try actions.create(name: "Cazier judiciar – Exemplu Ion", template: documents, values: values)
        #expect(cazier.activeObligations.isEmpty)
        values[DocumentFields.issueDate] = .date(CalendarDay("2026-10-15"))
        try actions.update(cazier, name: cazier.name, values: values, notes: nil)
        #expect(cazier.value(DocumentFields.expiry) == .date(CalendarDay("2027-04-15")))
        #expect(cazier.activeObligations.first?.dueDay == CalendarDay("2027-04-15"))
    }

    @Test("An expired cazier read from a photo is only history")
    func anExpiredCazierSetsNoDeadline() async throws {
        let context = try makeContext()
        let old = Self.cazier.replacingOccurrences(of: "15.10.2026", with: "15.01.2025")
        let review = CaptureReview(result: try await read(old), assets: [], context: context)
        let plan = try filer(context).plan(for: review)
        #expect(plan.quiet == .dayPassed)
        let outcome = try await filer(context).save(review)
        #expect(outcome.asset?.activeObligations.isEmpty == true)
    }

    // MARK: European health card

    @Test("The European health card, field by field as CNAS prints it")
    func europeanHealthCardIsRead() async throws {
        let result = try await read(Self.europeanHealthCard)
        #expect(result.kind == .healthInsuranceCard)
        #expect(result.field(.surname)?.value.text == "EXEMPLU")
        #expect(result.field(.givenNames)?.value.text == "MARIA")
        #expect(result.field(.birthDate)?.value.day == CalendarDay(printedYear: 1985, month: 6, day: 15))
        #expect(result.field(.personalNumber)?.value.text == "2850615990011")
        #expect(result.field(.issuer)?.value.text == "1234567890 - CNAS")
        #expect(result.field(.documentNumber)?.value.text == "80642000000000000001")
        #expect(result.field(.expiryDate)?.value.day == CalendarDay(printedYear: 2029, month: 12, day: 31))
        #expect(result.recognizedText.contains("80642000000000000001"), "A health card's number isn't a bank card's")
    }

    @Test("Filed as the European health card, so Pleci din țară reads the same expiry")
    func europeanHealthCardServesTheTrip() async throws {
        let context = try makeContext()
        let review = CaptureReview(result: try await read(Self.europeanHealthCard), assets: [], context: context)
        #expect(review.title == "Card european de sănătate – Exemplu Maria")
        let outcome = try await filer(context).save(review)
        let card = try #require(outcome.asset)
        #expect(card.value(DocumentType.typeFieldKey) == .text(DocumentType.euHealthCard))
        #expect(card.value(DocumentFields.expiry) == .date(CalendarDay("2029-12-31")))
        let seen = ReadinessAsset(id: card.id, name: card.name, templateKey: card.templateKey, role: .personalDocument, values: card.values)
        #expect(ReadinessEngine.documents(of: DocumentType.euHealthCard, in: [seen]).count == 1, "The trip check finds it by its type")
        #expect(ReadinessEngine.expiry(seen) == CalendarDay("2029-12-31"), "and reads this very field")
        #expect(card.activeObligations.first?.dueDay == CalendarDay("2029-12-31"))
    }

    // MARK: Bank cards

    @Test("A bank card: its bank, network, kind, last four digits and expiry; never its number")
    func bankCardIsRead() async throws {
        let result = try await read(Self.bankCard)
        #expect(result.kind == .bankCard)
        #expect(result.field(.cardLastFour)?.value.text == "1111")
        #expect(result.field(.cardNetwork)?.value.text == PaymentCardNetwork.visa)
        #expect(result.field(.issuer)?.value.text == "Banca Transilvania")
        #expect(result.field(.documentVariant)?.value.text == DocumentType.Variant.bankCardDebit)
        #expect(result.field(.expiryDate)?.value.day == CalendarDay(printedYear: 2028, month: 8, day: 31), "Valid through the end of the month")
        try expectNoCardNumber(in: result)
        #expect(result.recognizedText.contains("\(PaymentCardNumbers.mask) 1111"))
    }

    @Test("Saved: shown as „Visa •••• 1111, expiră 08/28”, reminded a month before and on the day, no photo unless asked")
    func bankCardIsFiled() async throws {
        let context = try makeContext()
        let store = CaptureDocumentStore()
        let pages = try await store.store(.init(pages: [CaptureDocumentStoreTests.page(width: 856, height: 540, seed: 41)], kind: .bankCard))
        let read = try await read(Self.bankCard)
        let result = CaptureResult(kind: read.kind, kindConfidence: read.kindConfidence, fields: read.fields, suggestions: read.suggestions,
                                   reminder: read.reminder, recognizedText: read.recognizedText, barcodes: [], document: pages.ref,
                                   notices: [], source: read.source)
        let review = CaptureReview(result: result, assets: [], context: context)
        #expect(!review.keepsPhoto, "Off by default")
        #expect(try filer(context, store: store).plan(for: review).keepsPhoto == false)

        let outcome = try await filer(context, store: store).save(review)
        let card = try #require(outcome.asset)
        #expect(outcome.attachment == nil, "The photo shows the whole number: not kept unless asked")
        #expect(try context.fetch(FetchDescriptor<DosarCuSina.Attachment>()).isEmpty)
        #expect(card.value(DocumentFields.cardLastFour) == .text("1111"))
        #expect(card.value(DocumentFields.cardNetwork) == .text(PaymentCardNetwork.visa))
        #expect(card.value(DocumentType.variantFieldKey) == .text(DocumentType.Variant.bankCardDebit))
        #expect(card.value(DocumentFields.issuer) == .text("Banca Transilvania"))
        #expect(DocumentSummary.line(card.values, today: Self.today) == "Visa •••• 1111, expiră 08/28")
        let renewal = try #require(card.activeObligations.first)
        #expect(renewal.dueDay == CalendarDay("2028-08-31"))
        #expect(renewal.reminders.leadDays == [30, 0], "A month before, and on the day")
        #expect(SecretFields.fields(in: BuiltInTemplates.documents).allSatisfy { !$0.applies(to: card.values) }, "No PIN, ever")
    }

    @Test("Kept on request: the photo, with only a masked number in its text")
    func bankCardPhotoOnRequest() async throws {
        let context = try makeContext()
        let store = CaptureDocumentStore()
        let pages = try await store.store(.init(pages: [CaptureDocumentStoreTests.page(width: 856, height: 540, seed: 42)], kind: .bankCard))
        let read = try await read(Self.bankCard)
        let result = CaptureResult(kind: read.kind, kindConfidence: read.kindConfidence, fields: read.fields, suggestions: read.suggestions,
                                   reminder: read.reminder, recognizedText: read.recognizedText, barcodes: [], document: pages.ref,
                                   notices: [], source: read.source)
        var review = CaptureReview(result: result, assets: [], context: context)
        review.keepsPhotoOnRequest = true
        let outcome = try await filer(context, store: store).save(review)
        let photo = try #require(outcome.attachment)
        #expect(!Self.holdsTestNumber(photo.extractedText ?? ""))
        #expect(photo.extractedText?.contains("\(PaymentCardNumbers.mask) 1111") == true)
    }

    @Test("The full number never reaches the database, search, Spotlight or a backup")
    func theNumberNeverLeavesTheReading() async throws {
        let container = try makeInMemoryContainer()
        let context = ModelContext(container)
        try TemplateStore(context: context).installBuiltIns()
        let read = try await read(Self.bankCard)
        var review = CaptureReview(result: read, assets: [], context: context)
        // Even typed into the review by hand, in the last-four field and as a note on the number.
        if let index = review.fields.firstIndex(where: { $0.key == .cardLastFour }) { review.fields[index].confirm(.text(Self.testNumber)) }
        let outcome = try await CaptureFiler(context: context, calendar: .bucharest, now: { Self.referenceDate }).save(review)
        let card = try #require(outcome.asset)
        var values = card.values
        values[DocumentFields.number] = .text(Self.testNumber)
        try AssetActions(context: context, calendar: .bucharest).update(card, name: card.name, values: values, notes: nil)
        _ = try AttachmentActions(context: context, calendar: .bucharest)
            .file(DocumentDraft(title: "Extras de cont", fileName: "extras.pdf", kind: .other, extractedText: "Plată cu cardul \(Self.testNumber)"), asset: card)

        // The database.
        for value in card.values.storage.values {
            #expect(!Self.holdsTestNumber(value.textValue ?? ""))
        }
        #expect(card.value(DocumentFields.cardLastFour) == .text("1111"))
        for attachment in try context.fetch(FetchDescriptor<DosarCuSina.Attachment>()) {
            #expect(!Self.holdsTestNumber(attachment.extractedText ?? ""))
        }
        // Search, by the whole number or by its last four digits.
        let index = try SearchIndexBuilder(context: context).build()
        #expect(index.search("4111 1111 1111 1111").isEmpty)
        #expect(index.search("4111111111111111").isEmpty)
        #expect(index.search("1111").isEmpty)
        #expect(!index.search("Card de debit").isEmpty, "The card itself is still found by its name")
        // The iPhone's search.
        #expect(SearchPrivacy.outsideText("Card \(Self.testNumber)") == "Card")
        #expect(SearchPrivacy.outsideText("Visa •••• 1111") == "Visa")
        let withheld = SearchPrivacy.withheldValues(of: card, definition: BuiltInTemplates.documents)
        #expect(SearchPrivacy.outsideText("Cardul 1111", withholding: withheld) == "Cardul", "Not even the last four digits")
        // A backup.
        let data = try DossierArchiveService(container: container, calendar: .bucharest).exportData(exportedAt: Self.referenceDate)
        for entry in try DosarZipEngine.unpackArchive(data) {
            #expect(!Self.holdsTestNumber(String(decoding: entry.data, as: UTF8.self)), "\(entry.path)")
        }
    }

    @Test("The AI provider's answer keeps only four digits, wherever it puts the number")
    func theAIAnswerIsMasked() throws {
        let schema = CloudSchema(kind: .bankCard)
        #expect(schema.fields.contains { $0.key == .cardLastFour && $0.format == .cardLastFour })
        #expect(!schema.fields.contains { $0.name.lowercased().contains("cardnumber") }, "Never asked for the number")
        let answer = try JSONDecoder().decode(JSONValue.self, from: Data("""
        {"documentKind":"bankCard","cardLastFour":"4111111111111111","holderName":"ION EXEMPLU 4111 1111 1111 1111","expiryDate":"2028-08-31","cardNetwork":"cardNetwork.visa"}
        """.utf8))
        let fields = ModelAnswerMapper.fields(from: answer, asked: schema.questions, recognizedText: "", today: try #require(CalendarDay(printedYear: 2026, month: 11, day: 3)),
                                              resolver: CatalogComponentResolver())
        #expect(fields.first { $0.key == CaptureFieldKey.cardLastFour }?.value.text == "1111")
        let reading = CaptureResult(kind: .bankCard, kindConfidence: 0.9, fields: fields, suggestions: [], reminder: nil,
                                    recognizedText: "", barcodes: [], document: nil, notices: []).withoutCardNumbers()
        try expectNoCardNumber(in: reading)
    }

    @Test("A bank card or a cazier is never sent by itself (a bank card never at all: PhoneOnlyReadingTests)")
    func bankCardAsksFirst() async throws {
        let result = try await read(Self.bankCard)
        #expect(IdentitySignals.mayBeIdentity(result))
        let cazier = try await read(Self.cazier)
        #expect(IdentitySignals.mayBeIdentity(cazier))
    }

    // MARK: The rules

    @Test("Card numbers: masked by shape, never a CNP, an IMEI or a health card's number")
    func cardNumberRules() {
        #expect(PaymentCardNumbers.redact("Card 4111 1111 1111 1111 Visa") == "Card •••• 1111 Visa")
        #expect(PaymentCardNumbers.redact("5555-5555-5555-4444") == "•••• 4444")
        #expect(PaymentCardNumbers.redact("5555555555554444") == "•••• 4444")
        // Grouped in fours like a card, even with a misread check digit.
        #expect(PaymentCardNumbers.redact("4111 1111 1111 1112") == "•••• 1112")
        // Not cards: a CNP, an IMEI, a health card's 20 digits, a bill's payment code, an invoice number.
        // A made-up IMEI (prefix 99, no real maker) given its check digit here, so no
        // number that passes a card's check digit is written in the repository.
        let imei = Self.withCheckDigit("99000086247185")
        for text in ["CNP 1800101990006", "IMEI \(imei)", "80642000000000000001", "1234567890123456789012345678", "Factura 1234567"] {
            #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
        }
        // On a bank card, any long run goes, whatever it starts with.
        #expect(PaymentCardNumbers.redact("1234 5678 9012 3456", strict: true) == "•••• 3456")
        #expect(PaymentCardNumbers.redact("1234 5678", strict: true) == "••••")
        #expect(PaymentCardNumbers.redact("VALID THRU 08/28", strict: true) == "VALID THRU 08/28")
        #expect(PaymentCardNumbers.lastFour(in: "•••• 4444") == "4444")
        #expect(PaymentCardNumbers.lastFour(of: Self.testNumber) == "1111")
        #expect(PaymentCardNumbers.network(ofNumber: "5555555555554444") == PaymentCardNetwork.mastercard)
        #expect(PaymentCardNumbers.network(ofNumber: "4111111111111111") == PaymentCardNetwork.visa)
    }

    @Test("A card number printed next to other digits is found inside the longer run")
    func cardNumberNextToOtherDigits() {
        let found = [
            "Nr. 12 4111 1111 1111 1111": "Nr. 12 •••• 1111",
            "Ref 3-5555555555554444": "Ref 3-•••• 4444",
            "4111-1111-1111-1111-27 lei": "•••• 1111-27 lei",
            "Rând 2 150 4111 1111 1111 1111": "Rând 2 150 •••• 1111",
            "4111 1111 1111 1111 0828": "•••• 1111 0828",
            // American Express prints 4-6-5.
            "Plată 7 3782 822463 10005": "Plată 7 •••• 0005",
            // Two cards side by side, and a CNP or a health card's 20 digits before one: only the cards go.
            "4111 1111 1111 1111-5555555555554444": "•••• 1111-•••• 4444",
            "CNP 1800101990006 4111111111111111": "CNP 1800101990006 •••• 1111",
            "80642000000000000001 4111111111111111": "80642000000000000001 •••• 1111",
        ]
        for (text, masked) in found {
            #expect(PaymentCardNumbers.redact(text) == masked, "\(text)")
            #expect(PaymentCardNumbers.containsCardNumber(text), "\(text)")
            #expect(PaymentCardNumbers.redact(text, strict: true).contains(PaymentCardNumbers.mask), "\(text)")
        }
        #expect(PaymentCardNumbers.lastFour(in: "Nr. 12 4111 1111 1111 1111") == "1111")
        // On a bank card, the card's own last four, not the digits printed after it.
        #expect(PaymentCardNumbers.lastFour(in: "4111 1111 1111 1111 0828", strict: true) == "1111")
        #expect(PaymentCardNumbers.lastFour(in: "Ref 3-5555555555554444", strict: true) == "4444")
    }

    @Test("A card number with its groups apart by dots, slashes or several spaces is masked, and dates and amounts stay")
    func cardNumberApartByOtherSeparators() {
        let found = [
            "4111.1111.1111.1111": "•••• 1111",
            "4111/1111/1111/1111": "•••• 1111",
            "4111  1111  1111  1111": "•••• 1111",
            "4111\u{00A0}1111\u{00A0}1111\u{00A0}1111": "•••• 1111",
            "4111\t1111\t1111\t1111": "•••• 1111",
            "4111 - 1111 - 1111 - 1111": "•••• 1111",
            "Card: 5555.5555.5555.4444 azi": "Card: •••• 4444 azi",
            "3782.822463.10005": "•••• 0005",
            "Ref 12/4111/1111/1111/1111": "Ref 12/•••• 1111",
            "4111.1111.1111.1111; 5555.5555.5555.4444": "•••• 1111; •••• 4444",
            "Plată 4111/1111/1111/1111, 12.03.2026": "Plată •••• 1111, 12.03.2026",
        ]
        for (text, masked) in found {
            #expect(PaymentCardNumbers.redact(text) == masked, "\(text)")
            #expect(PaymentCardNumbers.containsCardNumber(text), "\(text)")
            #expect(!PaymentCardNumbers.containsCardNumber(PaymentCardNumbers.redact(text, strict: true)), "\(text)")
        }
        let kept = [
            // The check digit fails, or the groups are apart in more than one way.
            "4111.1111.1111.1112", "4111  1111  1111  1112", "4111.1111 1111/1111",
            // Dates, amounts, versions, addresses, phones, a plate, a table's columns, a health card's number.
            "Perioada 01.02.2026 - 28.02.2026", "30.05.2026 31.05.2026", "30.05.2026-30.06.2026", "Data 31/12/2026",
            "Suma 1.250.000 lei", "4.111.111.111.111.111", "Versiunea 4.1.1.1", "192.168.100.200", "Tel 0722.123.456",
            "B-123-ABC", "4500   4600   4700   4800", "8064.2000.0000.0000.0001", "scan 2026-03-15 10.45.12.pdf",
            // An IBAN printed with dots, its check passing or not.
            "RO49.AAAA.1B31.0075.9384.0000", "RO00.AAAA.4111.1111.1111.1111",
        ]
        for text in kept {
            #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
        }
        // A date is a number of its own: a card right after it goes, a health card's number stays.
        for date in ["01.02.2026", "01-02-2026", "01/02/2026", "2026-02-01", "01.02.2026 12:30"] {
            #expect(PaymentCardNumbers.redact("\(date) 4111 1111 1111 1111") == "\(date) •••• 1111", "\(date)")
            #expect(PaymentCardNumbers.redact("\(date) 8064 2000 0000 0000 0001") == "\(date) 8064 2000 0000 0000 0001", "\(date)")
        }
        // On a bank card the misread number goes too, and the card's own last four are read.
        #expect(PaymentCardNumbers.redact("4111  1111  1111  1112", strict: true) == "•••• 1112")
        #expect(PaymentCardNumbers.lastFour(in: "4111 1111 1111 1112  08/28", strict: true) == "1112")
        #expect(PaymentCardNumbers.redact("4111 1111 1111 1112  08/28", strict: true) == "•••• 1112  08/28")
    }

    @Test("A card number written in another script's digits is masked like one in ASCII digits")
    func cardNumberInOtherDigits() {
        let fullWidth = "\u{FF14}\u{FF11}\u{FF11}\u{FF11} \u{FF11}\u{FF11}\u{FF11}\u{FF11} \u{FF11}\u{FF11}\u{FF11}\u{FF11} \u{FF11}\u{FF11}\u{FF11}\u{FF11}"
        let arabicIndic = "\u{0664}\u{0661}\u{0661}\u{0661} \u{0661}\u{0661}\u{0661}\u{0661} \u{0661}\u{0661}\u{0661}\u{0661} \u{0661}\u{0661}\u{0661}\u{0661}"
        let devanagari = "\u{096A}\u{0967}\u{0967}\u{0967}-\u{0967}\u{0967}\u{0967}\u{0967}-\u{0967}\u{0967}\u{0967}\u{0967}-\u{0967}\u{0967}\u{0967}\u{0967}"
        let mathematical = "\u{1D7D3}\u{1D7D3}\u{1D7D3}\u{1D7D3} \u{1D7D3}\u{1D7D3}\u{1D7D3}\u{1D7D3} \u{1D7D3}\u{1D7D3}\u{1D7D3}\u{1D7D3} \u{1D7D2}\u{1D7D2}\u{1D7D2}\u{1D7D2}"
        for text in [fullWidth, arabicIndic, devanagari, "4111 \u{0661}\u{0661}\u{0661}\u{0661} 1111 \u{FF11}\u{FF11}\u{FF11}\u{FF11}"] {
            #expect(PaymentCardNumbers.redact("Card \(text)") == "Card •••• 1111", "\(text)")
            #expect(PaymentCardNumbers.lastFour(in: text) == "1111", "\(text)")
        }
        #expect(PaymentCardNumbers.redact(mathematical) == "•••• 4444")
        #expect(PaymentCardNumbers.network(ofNumber: PaymentCardNumbers.cardNumbers(in: arabicIndic).first?.digits ?? "") == PaymentCardNetwork.visa)
        // What stays whole in ASCII digits stays whole in others: a CNP's 13 digits, digits glued to letters.
        let cnp = "CNP \u{FF11}\u{FF18}\u{FF10}\u{FF10}\u{FF11}\u{FF10}\u{FF11}\u{FF19}\u{FF19}\u{FF10}\u{FF10}\u{FF10}\u{FF16}"
        let glued = "AB\u{FF14}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}\u{FF11}"
        #expect(PaymentCardNumbers.redact(cnp) == cnp)
        #expect(PaymentCardNumbers.redact(glued) == glued)
    }

    @Test("A long number stays as written: no part of it is taken unless it is printed apart like a card")
    func longNumbersStayWhole() {
        let kept = [
            // Digits with nothing between them are one number, even when a part of it would pass as a card.
            "Index 41111111111111110000",
            "Contract 124111111111111111",
            // A long number printed in fours: a part grouped like a card, with a check digit that fails.
            "Cod 4111 1111 1111 1112 0000",
            // Small numbers side by side, an IBAN, a phone, a CNP.
            "2 4 6 8 10 12 14 16 18 20",
            "RO49 AAAA 1B31 0075 9384 0000",
            "0700 000 000",
            "1800101990006",
        ]
        for text in kept {
            #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
            #expect(!PaymentCardNumbers.containsCardNumber(text), "\(text)")
        }
    }

    /// The example IBANs the public specifications print.
    static let exampleIBANs = ["GB82WEST12345698765432", "DE89370400440532013000", "FR1420041010050500013M02606", "RO49AAAA1B31007593840000"]

    @Test("An IBAN stays whole: in one piece, in groups, after a label, in any case, even mistyped")
    func ibansStayWhole() {
        for iban in Self.exampleIBANs {
            let grouped = FieldFormatter.groupIBAN(iban)
            let mistyped = String(grouped.dropLast()) + (grouped.last == "1" ? "2" : "1")
            let written = [
                iban, grouped, iban.lowercased(), grouped.lowercased(), grouped.replacingOccurrences(of: " ", with: "-"),
                "IBAN: \(grouped).", "Cont \(iban), deschis la ghișeu", mistyped, "IBAN \(mistyped)",
            ]
            for text in written {
                #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
                #expect(!PaymentCardNumbers.containsCardNumber(text), "\(text)")
            }
            let labelled = "IBAN: \(grouped)."
            #expect(IBAN.ranges(in: labelled).map { labelled[$0] } == [Substring(grouped)], "\(iban)")
            #expect(IBAN.ranges(in: mistyped).isEmpty, "A mistyped IBAN doesn't pass its check")
        }
        // An IBAN whose account is the test card number: it passes its own check, so it is kept.
        let cardShaped = Self.iban(country: "RO", account: "AAAA" + Self.testNumber.filter(\.isNumber))
        for text in [cardShaped, FieldFormatter.groupIBAN(cardShaped)] {
            #expect(IBAN.isValid(text))
            #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
        }
        // A country's own length: a German IBAN with a digit too many is not one.
        #expect(!IBAN.isValid(Self.iban(country: "DE", account: "370400440532013000" + "0")))
    }

    @Test("IBANs and codes made at random stay whole; only a 16-digit code alone can still look like a card")
    func sampledCodesStayWhole() {
        var generator = SeededGenerator(seed: 20_261_110)
        func digits(_ count: Int) -> String { String((0..<count).map { _ in Character(String(Int.random(in: 0...9, using: &generator))) }) }
        for _ in 0..<2_000 {
            let romanian = Self.iban(country: "RO", account: "AAAA" + digits(16))
            let healthCard = "80642" + digits(15)
            let samples = [
                romanian, FieldFormatter.groupIBAN(romanian),
                FieldFormatter.groupIBAN(String(romanian.dropLast()) + (romanian.last == "1" ? "2" : "1")),
                FieldFormatter.groupIBAN(healthCard), healthCard, "AB" + digits(16), digits(16) + "XY",
            ]
            for text in samples {
                #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
            }
        }
        // A 20-digit health card number whose last sixteen digits would pass as a Mastercard.
        let healthCard = "8064 " + FieldFormatter.groupIBAN(Self.withCheckDigit("2221" + String(repeating: "0", count: 11)))
        #expect(PaymentCardNumbers.redact(healthCard) == healthCard)
    }

    @Test("A card number next to an IBAN or a code is still masked; one glued to letters is a code")
    func cardNumbersBesideCodes() {
        let masked = [
            "RO49AAAA1B31007593840000 4111111111111111": "RO49AAAA1B31007593840000 •••• 1111",
            "IBAN RO49 AAAA 1B31 0075 9384 0000, card 4111 1111 1111 1111": "IBAN RO49 AAAA 1B31 0075 9384 0000, card •••• 1111",
            "RO49 AAAA 1B31 0075 9384 0000 4111 1111 1111 1111": "RO49 AAAA 1B31 0075 9384 0000 •••• 1111",
            "4111 1111 1111 1111 GB82WEST12345698765432": "•••• 1111 GB82WEST12345698765432",
            "Card: 4111111111111111": "Card: •••• 1111",
            "nr. 4111 1111 1111 1111": "nr. •••• 1111",
            "Plătit cu 4111 1111 1111 1111 azi": "Plătit cu •••• 1111 azi",
            "VISA 4111 1111 1111 1112": "VISA •••• 1112",
            "Contract X12 4111 1111 1111 1111": "Contract X12 •••• 1111",
            "AB12 4111 1111 1111 1111": "AB12 •••• 1111",
        ]
        for (text, expected) in masked {
            #expect(PaymentCardNumbers.redact(text) == expected, "\(text)")
        }
        // Two cards in one number printed all in fours: each starts where the one before ends.
        let twoCards = Self.testNumber + " " + FieldFormatter.groupIBAN(CardNumbersKeptOutTests.mastercard)
        #expect(PaymentCardNumbers.redact(twoCards) == "•••• 1111 •••• 4444")
        for text in ["AB4111111111111111", "4111111111111111RON"] {
            #expect(PaymentCardNumbers.redact(text) == text, "\(text)")
        }
        // A dash is not a letter: a card after one is still a card.
        #expect(PaymentCardNumbers.redact("Cod XY-4111111111111111") == "Cod XY-•••• 1111")
        // On a bank card every long run still goes, glued or not.
        #expect(PaymentCardNumbers.redact("NR4111111111111111", strict: true) == "NR•••• 1111")
    }

    @Test("A value whose field says what it is stays whole when it passes that field's own check")
    func typedValuesStayWhole() {
        // A Romanian pet's microchip that would pass as a Maestro card.
        let chip = Self.withCheckDigit("642" + String(repeating: "0", count: 8) + "123")
        let iban = FieldDefinition(key: "x.iban", label: "IBAN", type: .iban)
        let microchip = FieldDefinition(key: "x.chip", label: "Microcip", type: .microchip)
        let note = FieldDefinition(key: "x.note", label: "Notă", type: .text)
        let values = FieldValues([iban.key: .text(Self.exampleIBANs[3]), microchip.key: .text(chip), note.key: .text(chip)])
        #expect(PaymentCardNumbers.containsCardNumber(chip), "Alone, the digits look like a card")
        let kept = PaymentCardNumbers.sanitizing(values, fields: { [iban, microchip, note] })
        #expect(kept[microchip.key]?.textValue == chip)
        #expect(kept[iban.key]?.textValue == Self.exampleIBANs[3])
        #expect(kept[note.key]?.textValue == chip, "A plain text field that repeats the section's microchip keeps it")
        // Without a microchip field holding those digits, nothing says what they are.
        let alone = PaymentCardNumbers.sanitizing(FieldValues([note.key: .text(chip)]), fields: { [microchip, note] })
        #expect(alone[note.key]?.textValue == "\(PaymentCardNumbers.mask) \(chip.suffix(4))", "A plain text field is masked")
        // A card number typed into a microchip field fails its check (sixteen digits) and goes.
        let wrong = PaymentCardNumbers.sanitizing(FieldValues([microchip.key: .text(Self.testNumber)]), fields: { [microchip] })
        #expect(wrong[microchip.key]?.textValue == "\(PaymentCardNumbers.mask) 1111")
        // Read from a vet's record: the microchip stays, other values are masked.
        #expect(CaptureValue.text(chip).withoutCardNumbers(key: .microchip, strict: false) == .text(chip))
        #expect(CaptureValue.text(chip).withoutCardNumbers(key: .provider, strict: false) != .text(chip))
    }

    @Test("Every kind of personal document is filed under its holder and asked for its own fields")
    func personalKinds() {
        for kind in [CaptureDocumentKind.criminalRecord, .healthInsuranceCard, .bankCard] {
            #expect(kind.isPersonalDocument)
            #expect(!kind.isIdentityDocument, "No machine-readable zone, no back to add")
            #expect(kind.profile.documentKind == .identity, "Its read text is never searched")
        }
        #expect(!CaptureDocumentKind.bankCard.allows(.personalNumber))
        #expect(CaptureDocumentKind.criminalRecord.allows(.personalNumber))
        #expect(!CaptureDocumentKind.utilityInvoice.allows(.cardLastFour))
        #expect(CaptureDocumentKind.bankCard.profile.photoIsOptIn)
        #expect(!CaptureDocumentKind.criminalRecord.profile.photoIsOptIn)
    }

    // MARK: Helpers

    /// The test number, written with or without separators.
    static func holdsTestNumber(_ text: String) -> Bool {
        text.range(of: #"4111[ -]?1111[ -]?1111[ -]?1111"#, options: .regularExpression) != nil
    }

    /// Nothing anywhere in a capture result holds a whole card number.
    private func expectNoCardNumber(in result: CaptureResult) throws {
        let encoded = String(decoding: try JSONEncoder().encode(result), as: UTF8.self)
        #expect(!Self.holdsTestNumber(encoded))
        #expect(!PaymentCardNumbers.containsCardNumber(encoded))
    }

    /// `digits` followed by the Luhn check digit that makes the whole number pass.
    static func withCheckDigit(_ digits: String) -> String {
        let values = digits.compactMap(\.wholeNumberValue)
        let sum = values.reversed().enumerated().reduce(0) { total, item in
            let (index, digit) = item
            let doubled = index.isMultiple(of: 2) ? digit * 2 : digit
            return total + (doubled > 9 ? doubled - 9 : doubled)
        }
        return digits + String((10 - sum % 10) % 10)
    }

    /// The same numbers on every run (SplitMix64), so a sampled test never flakes.
    struct SeededGenerator: RandomNumberGenerator {
        var state: UInt64
        init(seed: UInt64) { state = seed }
        mutating func next() -> UInt64 {
            state &+= 0x9E37_79B9_7F4A_7C15
            var value = state
            value = (value ^ (value >> 30)) &* 0xBF58_476D_1CE4_E5B9
            value = (value ^ (value >> 27)) &* 0x94D0_49BB_1331_11EB
            return value ^ (value >> 31)
        }
    }

    /// An IBAN for `country` with `account` after the check digits that make it pass (ISO 13616).
    static func iban(country: String, account: String) -> String {
        var remainder = 0
        for character in account + country + "00" {
            let value = character.wholeNumberValue.map(String.init) ?? String(Int(character.asciiValue ?? 0) - 55)
            for digit in value { remainder = (remainder * 10 + (digit.wholeNumberValue ?? 0)) % 97 }
        }
        let check = 98 - remainder
        return country + (check < 10 ? "0" : "") + String(check) + account
    }
}
