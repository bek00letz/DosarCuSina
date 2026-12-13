import CoreGraphics
import Foundation
import Testing
@testable import DosarCuSina

/// What a reading missed, the second look that adds what a closer reading finds, and the
/// numbers' order a value whose number wasn't read is placed by. Placeholder data only: the
/// licence of „POPESCU ION”, CNP `1800101990006`, number `P123456RO`.
@Suite("Second look and numbered order")
struct SecondLookTests {

    static let today = CalendarDay("2026-11-02")
    static let now = today.noonDate(in: .bucharest)

    // MARK: A licence page, as recognition places it

    /// One line of the page: where it stands (left, top, width) on rows 0.08 apart, 0.045 high.
    struct Piece {
        let text: String
        let x: Double
        let y: Double
        let width: Double

        var line: RecognizedLine { RecognizedLine(text, box: TextBox(x: x, y: y, width: width, height: 0.045)) }
    }

    /// The licence's front: the numbers in a column at 0.32, each value beside its number (read
    /// with it as one line), 4c and 8 in a second column, 7 over the signature (no text), no 6
    /// (the photo).
    static let numbers: [String: Piece] = [
        "1": Piece(text: "1.", x: 0.32, y: 0.25, width: 0.035),
        "2": Piece(text: "2.", x: 0.32, y: 0.33, width: 0.035),
        "3": Piece(text: "3.", x: 0.32, y: 0.41, width: 0.035),
        "4a": Piece(text: "4a.", x: 0.32, y: 0.49, width: 0.05),
        "4b": Piece(text: "4b.", x: 0.32, y: 0.57, width: 0.05),
        "4c": Piece(text: "4c.", x: 0.66, y: 0.49, width: 0.05),
        "4d": Piece(text: "4d.", x: 0.32, y: 0.65, width: 0.05),
        "5": Piece(text: "5.", x: 0.32, y: 0.73, width: 0.035),
        "7": Piece(text: "7.", x: 0.32, y: 0.81, width: 0.035),
        "8": Piece(text: "8.", x: 0.66, y: 0.57, width: 0.035),
        "9": Piece(text: "9.", x: 0.32, y: 0.89, width: 0.035),
    ]
    static let values: [String: Piece] = [
        "1": Piece(text: "POPESCU", x: 0.38, y: 0.25, width: 0.15),
        "2": Piece(text: "ION", x: 0.38, y: 0.33, width: 0.06),
        "3": Piece(text: "01.01.1980 BUCUREȘTI", x: 0.38, y: 0.41, width: 0.20),
        "4a": Piece(text: "15.03.2020", x: 0.38, y: 0.49, width: 0.12),
        "4b": Piece(text: "14.03.2030", x: 0.38, y: 0.57, width: 0.12),
        "4c": Piece(text: "SRPCIV BUCUREȘTI", x: 0.72, y: 0.49, width: 0.20),
        "4d": Piece(text: "1800101990006", x: 0.38, y: 0.65, width: 0.18),
        "5": Piece(text: "P123456RO", x: 0.38, y: 0.73, width: 0.12),
        "8": Piece(text: "BUCUREȘTI SECTOR 1", x: 0.72, y: 0.57, width: 0.20),
        "9": Piece(text: "AM/A1/A2/A/B1/B", x: 0.38, y: 0.89, width: 0.20),
    ]
    static let header = [
        Piece(text: "PERMIS DE CONDUCERE", x: 0.26, y: 0.07, width: 0.46),
        Piece(text: "ROMÂNIA", x: 0.26, y: 0.15, width: 0.14),
    ]

    /// The page with some numbers lost, and some values.
    static func licence(losing lostNumbers: Set<String> = [], values lostValues: Set<String> = []) -> [RecognizedLine] {
        let pieces = header
            + numbers.filter { !lostNumbers.contains($0.key) }.map(\.value)
            + values.filter { !lostValues.contains($0.key) }.map(\.value)
        return TextLayout.arrange(pieces.map(\.line))
    }

    static func read(_ lines: [RecognizedLine]) -> [CaptureField] {
        IdentityDocumentReader.read(CaptureText(pages: [lines]), template: IdentityTemplates.drivingLicence, today: today)
    }

    static func field(_ key: CaptureFieldKey, in fields: [CaptureField]) -> CaptureField? {
        fields.first { $0.key == key }
    }

    // MARK: The numbers' order

    @Test("Every number read: each value is read beside its own, trusted")
    func everyNumberRead() throws {
        let fields = Self.read(Self.licence())
        let surname = try #require(Self.field(.surname, in: fields))
        #expect(surname.value == .text("POPESCU"))
        #expect(surname.confidence == IdentityDocumentReader.labelled)
        #expect(!surname.needsCheck)
        #expect(Self.field(.expiryDate, in: fields)?.value == .day(CalendarDay("2030-03-14")))
        #expect(Self.field(.documentNumber, in: fields)?.value == .text("P123456RO"))
    }

    @Test("A number lost in the middle: its value is the line between its neighbours' rows, marked for a check")
    func lostInTheMiddle() throws {
        let fields = Self.read(Self.licence(losing: ["4b"]))
        let expiry = try #require(Self.field(.expiryDate, in: fields))
        #expect(expiry.value == .day(CalendarDay("2030-03-14")))
        #expect(expiry.confidence == IdentityDocumentReader.byOrder)
        #expect(expiry.needsCheck)
        // The value beside 8 in the second column, on the same row, isn't taken.
        #expect(expiry.sourceText == "14.03.2030")
    }

    @Test("The first number lost: its value is the row above the next number read, read as a name")
    func firstLost() throws {
        let fields = Self.read(Self.licence(losing: ["1"]))
        let surname = try #require(Self.field(.surname, in: fields))
        #expect(surname.value == .text("POPESCU"))
        #expect(surname.needsCheck)
        // The heading above it is never the value.
        #expect(Self.field(.holderName, in: fields)?.value == .text("ION POPESCU"))
    }

    @Test("The last number lost: its value is the row under the one before it")
    func lastLost() {
        let fields = Self.read(Self.licence(losing: ["9"]))
        #expect(Self.field(.licenceCategories, in: fields)?.value == .text("AM, A1, A2, A, B1, B"))
    }

    @Test("Two adjacent numbers lost: each takes its row in order when the band holds one row for each")
    func twoAdjacentLost() {
        let fields = Self.read(Self.licence(losing: ["1", "2"]))
        #expect(Self.field(.surname, in: fields)?.value == .text("POPESCU"))
        #expect(Self.field(.givenNames, in: fields)?.value == .text("ION"))
        let middle = Self.read(Self.licence(losing: ["4a", "4b"]))
        #expect(Self.field(.issueDate, in: middle)?.value == .day(CalendarDay("2020-03-15")))
        #expect(Self.field(.expiryDate, in: middle)?.value == .day(CalendarDay("2030-03-14")))
    }

    @Test("Two adjacent numbers lost and a row fewer than numbers: which is which can't be told, so neither is placed")
    func twoLostOneRow() {
        let fields = Self.read(Self.licence(losing: ["1", "2"], values: ["2"]))
        #expect(Self.field(.surname, in: fields) == nil)
        #expect(Self.field(.givenNames, in: fields) == nil)
    }

    @Test("A number that may print nothing (6, the photo) isn't counted: 5 lost still takes the row before 7")
    func uncountedNumber() {
        let fields = Self.read(Self.licence(losing: ["5"]))
        #expect(Self.field(.documentNumber, in: fields)?.value == .text("P123456RO"))
        // 4d is a national field, which may print nothing too: 4d and 5 lost, 5's row is still 5's.
        let both = Self.read(Self.licence(losing: ["4d", "5"], values: ["4d"]))
        #expect(Self.field(.documentNumber, in: both)?.value == .text("P123456RO"))
        #expect(Self.field(.personalNumber, in: both) == nil)
    }

    @Test("A number of a column with no other read (4c beside 4a) is never guessed from the other column")
    func lonelyColumn() {
        let fields = Self.read(Self.licence(losing: ["4c", "8"]))
        #expect(Self.field(.issuer, in: fields) == nil)
        #expect(Self.field(.expiryDate, in: fields)?.confidence == IdentityDocumentReader.labelled)
    }

    @Test("A word over the numbers' column (a misread number) is left out of the value")
    func misreadNumber() throws {
        var lines = Self.licence(losing: ["1"]).filter { $0.text != "POPESCU" }
        lines.append(RecognizedLine("l. POPESCU", box: TextBox(x: 0.32, y: 0.25, width: 0.25, height: 0.045)))
        let fields = Self.read(TextLayout.arrange(lines))
        #expect(Self.field(.surname, in: fields)?.value == .text("POPESCU"))
    }

    @Test("Without positions, the lines are counted: the first number lost is the line before the next")
    func withoutPositions() {
        let text = CaptureText("""
        PERMIS DE CONDUCERE ROMÂNIA
        POPESCU
        2. ION
        3. 01.01.1980
        4a. 15.03.2020 4c. SRPCIV BUCUREȘTI
        4b. 14.03.2030
        4d. 1800101990006
        5. P123456RO
        9. B
        """)
        let fields = IdentityDocumentReader.read(text, template: IdentityTemplates.drivingLicence, today: Self.today)
        #expect(Self.field(.surname, in: fields)?.value == .text("POPESCU"))
        #expect(Self.field(.surname, in: fields)?.needsCheck == true)
    }

    @Test("A table without numbers places nothing by order, and reads as it did")
    func noNumbers() {
        let lines = [
            RecognizedLine("Nume / Surname", box: TextBox(x: 0.3, y: 0.2, width: 0.2, height: 0.04)),
            RecognizedLine("POPESCU", box: TextBox(x: 0.3, y: 0.25, width: 0.15, height: 0.04)),
            RecognizedLine("ION", box: TextBox(x: 0.3, y: 0.35, width: 0.06, height: 0.04)),
        ]
        let text = CaptureText(pages: [lines])
        let layout = LabelledLayout(text: text, labels: IdentityTemplates.electronicIdentityCard.labelTable)
        #expect(layout.numberedOrder.isEmpty)
        #expect(layout.placedByOrder(.field(.givenNames), printed: [.field(.givenNames)]) == nil)
        let fields = IdentityDocumentReader.read(text, template: IdentityTemplates.electronicIdentityCard, today: Self.today)
        #expect(Self.field(.surname, in: fields)?.value == .text("POPESCU"))
        #expect(Self.field(.givenNames, in: fields) == nil)
    }

    @Test("The order is the numbers', then their letters, the labels whose values aren't read included")
    func theOrder() {
        let layout = LabelledLayout(text: CaptureText(""), labels: IdentityTemplates.drivingLicence.labelTable)
        let order = layout.numberedOrder.compactMap { entry -> String? in
            guard case .numbered(let number) = entry.number else { return nil }
            return number
        }
        #expect(order == ["1", "2", "3", "4a", "4b", "4c", "4d", "5", "6", "7", "8", "9"])
    }

    // MARK: What a reading missed

    @Test("What a reading missed: the fields every document of its kind prints, guessed ones counted as missed")
    func missingExpectedFields() {
        let licence = CaptureDocumentKind.drivingLicence
        #expect(licence.profile.alwaysPrintedKeys == [.surname, .givenNames, .birthDate, .issueDate, .expiryDate, .issuer, .documentNumber, .licenceCategories])
        let read = Self.read(Self.licence(losing: ["1"], values: ["4d"]))
        // The surname placed by order needs a check, so it still counts as missed; 4d is national.
        #expect(licence.missingExpectedFields(read) == [.surname])
        #expect(licence.missingExpectedFields(Self.read(Self.licence())).isEmpty)
        // Both identity card layouts print these on the front; the electronic one may keep the CNP,
        // the issue day and the issuer on the back.
        #expect(CaptureDocumentKind.identityCard.profile.alwaysPrintedKeys == [.surname, .givenNames, .sex, .nationality, .documentNumber, .expiryDate])
        #expect(CaptureDocumentKind.bankCard.missingExpectedFields([]).isEmpty)
        #expect(CaptureDocumentKind.utilityInvoice.missingExpectedFields([]).isEmpty)
        #expect(CaptureDocumentKind.healthInsuranceCard.missingExpectedFields([]).count == 7)
    }

    // MARK: Adding a second reading

    @Test("A second reading adds only what stands where the first read nothing")
    func adding() {
        let first = [
            RecognizedLine("POPESCU", box: TextBox(x: 0.391, y: 0.456, width: 0.136, height: 0.015)),
            RecognizedLine("2. ION", box: TextBox(x: 0.336, y: 0.483, width: 0.11, height: 0.017)),
            RecognizedLine("IDROUPOPESCU<<ION<<<<<<<<<<<<<<<<<<<"),
        ]
        let second = [
            RecognizedLine("1.", box: TextBox(x: 0.342, y: 0.458, width: 0.026, height: 0.015)),
            RecognizedLine("POPESCU", box: TextBox(x: 0.393, y: 0.457, width: 0.134, height: 0.015)),
            RecognizedLine("2.", box: TextBox(x: 0.342, y: 0.485, width: 0.023, height: 0.012)),
            RecognizedLine("FĂRĂ LOC"),
        ]
        let merged = TextLayout.adding(second, to: first)
        #expect(merged.map(\.text) == ["1.", "POPESCU", "2. ION", "IDROUPOPESCU<<ION<<<<<<<<<<<<<<<<<<<"])
        #expect(TextLayout.adding([], to: first) == first)
        // A mark that only touches its value stands apart; the same word read again doesn't.
        #expect(!second[0].box!.coversSameText(as: first[0].box!))
        #expect(second[1].box!.coversSameText(as: first[0].box!))
    }

    // MARK: The engine

    /// Reads the licence without its "1.", and finds it on a closer look when it can.
    struct ShortMarkRecognizer: CaptureRecognizing {
        var findsOnACloserLook = true
        func recognize(_ image: CGImage) async throws -> RecognizedPage {
            RecognizedPage(items: SecondLookTests.licence(losing: ["1"]), barcodes: [])
        }
        func lookCloser(at image: CGImage, after first: [RecognizedLine]) async throws -> [RecognizedLine] {
            guard findsOnACloserLook, let mark = SecondLookTests.numbers["1"] else { return first }
            return TextLayout.adding([mark.line], to: first)
        }
    }

    /// Prepares pages as they come and offers no other view of them.
    struct PlainPreparer: CapturePagePreparing {
        func prepare(_ image: CGImage) async -> PreparedPage { PreparedPage(image: image) }
        func retryVariant(of prepared: PreparedPage, original: CGImage) async -> PreparedPage? { nil }
    }

    func capture(_ recognizer: ShortMarkRecognizer) async throws -> CaptureResult {
        let engine = CaptureEngine(analyzer: CaptureAnalyzer(), recognizer: recognizer, normalizer: PlainPreparer(),
                                   onDeviceModel: nil, cloudModel: nil, store: nil)
        let photo = CaptureDocumentStoreTests.page(width: 856, height: 540)
        return try await engine.capture(CaptureRequest(.images([CaptureImage(image: photo)]), options: CaptureOptions(referenceDate: Self.now)))
    }

    @Test("A field missed on the first look is read at its own number after a closer one")
    func closerLook() async throws {
        let result = try await capture(ShortMarkRecognizer())
        #expect(result.kind == .drivingLicence)
        let surname = try #require(result.field(.surname))
        #expect(surname.value == .text("POPESCU"))
        #expect(!surname.needsCheck)
    }

    @Test("When the closer look finds nothing more, the value placed by order stays, marked for a check")
    func closerLookFindsNothing() async throws {
        let result = try await capture(ShortMarkRecognizer(findsOnACloserLook: false))
        let surname = try #require(result.field(.surname))
        #expect(surname.value == .text("POPESCU"))
        #expect(surname.needsCheck)
        #expect(!result.notices.contains(.littleTextRecognized))
    }

    @Test("Of two readings, the one that missed fewer always-printed fields is kept, whatever kind each was read as")
    func readingScore() {
        let analyzer = CaptureAnalyzer()
        let full = analyzer.analyze(pages: [Self.licence()], referenceDate: Self.now)
        let lost = analyzer.analyze(pages: [Self.licence(losing: ["1"])], referenceDate: Self.now)
        let nothing = analyzer.analyze(pages: [[RecognizedLine("ㅁ ㅁ")]], referenceDate: Self.now)
        let fullOverLost = CaptureEngine.readingScores(lost, full)
        #expect(fullOverLost.second > fullOverLost.first)
        #expect(fullOverLost.first.missing == 1)
        let againstNothing = CaptureEngine.readingScores(nothing, lost)
        #expect(againstNothing.second > againstNothing.first)
        #expect(CaptureEngine.looksAgain(lost))
        #expect(!CaptureEngine.looksAgain(full))
    }
}
