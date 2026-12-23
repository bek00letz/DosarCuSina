import Foundation
import Testing
@testable import DosarCuSina

/// Which names are a code's (`CodeWords`, read by `CustomFact.looksLikeCode` for a new row under
/// Date importante), written to `shared/test-vectors/secret-rows/looks-like-code.json`: the words
/// with every form that counts, then labels with the answer this app gives. The Android app reads
/// the words into its own rule and runs the same labels through it (android/core), so a row named
/// „Parolă Wi-Fi” starts hidden on both phones. Placeholder data only.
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
    is out of date with CodeWords. Bring it up to date: a failed run on GitHub keeps \
    it made afresh in its test-results artifact, test-vectors/secret-rows/ (copy it over), or \
    TEST_RUNNER_SECRET_ROW_VECTORS_WRITE=1 ./tests/run_tests.sh (or run SecretRowVectorsTests in \
    Xcode with SECRET_ROW_VECTORS_WRITE=1 in the scheme's environment); review the diff and commit \
    it, then run the Android tests (./gradlew :core:test in android/), which read the same file.
    """

    /// Labels that name a code, each a way people write one: accents or none, any case, a word
    /// alone or beside others, in another of its forms, inside punctuation, digits next to it.
    static let hidden = [
        "Parolă Wi-Fi", "Parola Wifi", "PAROLĂ", "parola", "Parola:", "Parolele", "Parolă123", "Parolă–rețea",
        "Password router", "Passcode",
        "Wi-Fi", "WiFi", "Wi Fi", "Wi-Fi-ul", "Wifiul",
        "PIN", "Cod PIN", "PIN card", "PIN 2", "Pin1", "PIN2", "(PIN)", "PIN/PUK", "PIN-ul", "Pinul", "PUK",
        "Cod alarmă", "Alarmă casă", "Codul alarmei", "Alarmei",
        "Cod poartă", "Poarta garaj",
        "Cod interfon", "Interfonul",
        "Seif", "Seiful",
        "Cod acces", "Acces parcare", "Codul de acces",
    ]

    /// Labels that name an ordinary value: a code that identifies something („cod” alone isn't a
    /// code's word), and longer words that only start or hold one („pinguin”, „accesorii”).
    static let ordinary = [
        "Cod client", "Cod POD", "Cod CLC", "Cod abonat", "Cod fiscal", "Cod poștal", "Cod de bare",
        "Număr contract", "Serie șasiu", "Preț abonament",
        "Pinguin", "Spinner", "Accesorii", "Parolist", "Alarmant",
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
        for label in Self.hidden { #expect(CodeWords.namesACode(label), "\(label) names a code") }
        for label in Self.ordinary { #expect(!CodeWords.namesACode(label), "\(label) is an ordinary value") }
    }

    @Test("A new row follows its label through CodeWords")
    func aRowFollowsCodeWords() {
        for label in Self.hidden + Self.ordinary { #expect(CustomFact.looksLikeCode(label) == CodeWords.namesACode(label)) }
    }

    static func render() throws -> String {
        let document: JSONValue = .object([
            "rule": """
            A name is a code's, so a new row with it starts hidden, when one of the words' forms is in \
            it as whole words: RomanianText.containsWord(form, in: name, as: .word) \
            (shared/test-vectors/text/romanian-text-contains-word.json), folded, never the start or \
            the middle of a longer word, while digits or anything else that isn't a letter part it \
            from the rest. A form of several words matches them with anything but letters and digits \
            between.
            """,
            "source": "ios/DosarCuSina/Services/Security/CodeWords.swift (CodeWords.namesACode)",
            "writtenBy": "ios/DosarCuSinaTests/SecretRowVectorsTests.swift",
            "words": .array(CodeWords.words.map { word in
                .object(["name": .string(word.name), "forms": .array(word.forms.map(JSONValue.string))])
            }),
            "cases": .array((Self.hidden + Self.ordinary).map { label in
                .object(["label": .string(label), "hidden": .bool(CodeWords.namesACode(label))])
            }),
        ])
        return String(decoding: try MachineText.jsonEncoder(.readable).encode(document), as: UTF8.self) + "\n"
    }
}
