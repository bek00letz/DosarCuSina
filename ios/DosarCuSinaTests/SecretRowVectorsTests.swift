import Foundation
import Testing
@testable import DosarCuSina

/// Which rows under Date importante start as a code (`CustomFact.looksLikeCode`), written to
/// `shared/test-vectors/secret-rows/looks-like-code.json`: the rule's own lists (its code words and
/// from how many letters a word may only start with one), then labels with the answer this app
/// gives. The Android app reads the lists into its own rule and runs the same labels through it
/// (android/core), so a row named „Parolă Wi-Fi” starts hidden on both phones. Placeholder data only.
@Suite("Secret row vectors")
struct SecretRowVectorsTests {
    static var file: URL {
        URL(filePath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appending(path: "shared/test-vectors/secret-rows/looks-like-code.json")
    }

    /// How to bring the file up to date, said when it isn't.
    static let regenerate = """
    is out of date with CustomFact.looksLikeCode. Bring it up to date: a failed run on GitHub keeps \
    it made afresh in its test-results artifact, test-vectors/secret-rows/ (copy it over), or \
    TEST_RUNNER_SECRET_ROW_VECTORS_WRITE=1 ./tests/run_tests.sh (or run SecretRowVectorsTests in \
    Xcode with SECRET_ROW_VECTORS_WRITE=1 in the scheme's environment); review the diff and commit \
    it, then run the Android tests (./gradlew :core:test in android/), which read the same file.
    """

    /// Labels that name a code, each a way people write one: accents or none, any case, a code
    /// word alone, beside others, inside punctuation, or starting a longer word.
    static let hidden = [
        "Parolă Wi-Fi", "Parola Wifi", "PAROLĂ", "parola", "Parola:", "Parolă–rețea",
        "Wi-Fi", "WiFi", "Wi-Fi-ul",
        "PIN", "Cod PIN", "PIN card", "PIN 2", "(PIN)", "PIN/PUK", "PUK",
        "Cod alarmă", "Alarmă casă",
        "Cod poartă", "Poarta garaj",
        "Cod interfon", "Interfonul",
        "Seif", "Seiful",
        "Cod acces", "Acces parcare",
    ]

    /// Labels that name an ordinary value: a code that identifies something („cod” alone isn't a
    /// code word), and words that only contain a short code word („pin” inside „pinguin”).
    static let ordinary = [
        "Cod client", "Cod POD", "Cod CLC", "Cod abonat", "Cod fiscal", "Cod poștal", "Cod de bare",
        "Număr contract", "Serie șasiu", "Preț abonament",
        "Pinguin", "Spinner",
    ]

    @Test("shared/test-vectors/secret-rows is up to date with CustomFact.looksLikeCode")
    func vectorsAreUpToDate() throws {
        let fresh = try Self.render()
        let environment = ProcessInfo.processInfo.environment
        if environment["SECRET_ROW_VECTORS_WRITE"] == "1" {
            try FileManager.default.createDirectory(at: Self.file.deletingLastPathComponent(), withIntermediateDirectories: true)
            try fresh.write(to: Self.file, atomically: true, encoding: .utf8)
            return
        }
        let committed = (try? String(contentsOf: Self.file, encoding: .utf8)) ?? ""
        guard committed != fresh else { return }
        // A run that finds it out of date leaves it as it should be, for a failed run on GitHub to keep.
        if let out = environment["VECTORS_OUT"], !out.isEmpty {
            let folder = URL(filePath: out, directoryHint: .isDirectory).appending(path: "secret-rows")
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try fresh.write(to: folder.appending(path: Self.file.lastPathComponent), atomically: true, encoding: .utf8)
        }
        Issue.record(Comment(rawValue: "\(Self.file.lastPathComponent) " + Self.regenerate))
    }

    @Test("Each label gives the answer it is listed under")
    func labelsAreWhereTheyBelong() {
        for label in Self.hidden { #expect(CustomFact.looksLikeCode(label), "\(label) names a code") }
        for label in Self.ordinary { #expect(!CustomFact.looksLikeCode(label), "\(label) is an ordinary value") }
    }

    static func render() throws -> String {
        let document: JSONValue = .object([
            "rule": """
            A row's label names a code, so the row starts hidden, when one of its words is a code word \
            or starts with one of at least codeWordStemFrom letters. The label is folded first \
            (case and diacritics left out, in Romanian), then cut into words at every character that \
            is neither a letter, a digit nor a hyphen (so „Wi-Fi” stays one word).
            """,
            "source": "ios/DosarCuSina/Models/Templates/SectionPocket.swift (CustomFact.looksLikeCode)",
            "writtenBy": "ios/DosarCuSinaTests/SecretRowVectorsTests.swift",
            "codeWords": .array(CustomFact.codeWords.map(JSONValue.string)),
            "codeWordStemFrom": .int(CustomFact.codeWordStemFrom),
            "cases": .array((Self.hidden + Self.ordinary).map { label in
                .object(["label": .string(label), "hidden": .bool(CustomFact.looksLikeCode(label))])
            }),
        ])
        return String(decoding: try MachineText.jsonEncoder(.readable).encode(document), as: UTF8.self) + "\n"
    }
}
