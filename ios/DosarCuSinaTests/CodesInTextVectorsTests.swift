import Foundation
import Testing
@testable import DosarCuSina

/// Which codes ordinary text holds (`CodesInText`, the rule behind the offer to keep a code typed
/// in a note as a „Cod secret” row), written to `shared/test-vectors/secret-rows/codes-in-text.json`:
/// the rule's own lists, then texts with what this app finds in each. The Android app reads the
/// lists into its own rule and runs the same texts through it (android/core), so both phones
/// offer the same rows. Placeholder data only: every code here is made up.
@Suite("Codes in text vectors")
struct CodesInTextVectorsTests {
    static var file: URL {
        URL(filePath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appending(path: "shared/test-vectors/secret-rows/codes-in-text.json")
    }

    /// How to bring the file up to date, said when it isn't.
    static let regenerate = """
    is out of date with CodesInText. Bring it up to date: a failed run on GitHub keeps \
    it made afresh in its test-results artifact, test-vectors/secret-rows/ (copy it over), or \
    TEST_RUNNER_SECRET_ROW_VECTORS_WRITE=1 ./tests/run_tests.sh (or run CodesInTextVectorsTests in \
    Xcode with SECRET_ROW_VECTORS_WRITE=1 in the scheme's environment); review the diff and commit \
    it, then run the Android tests (./gradlew :core:test in android/), which read the same file.
    """

    /// Texts that hold a code, with the row each one offers: a separator or none, the name's
    /// other words, a joining word, a value on the next line, quotes and punctuation around it,
    /// two in one note.
    static let holding: [(text: String, rows: [(label: String, value: String)])] = [
        ("Parola Wi-Fi: Soare2024", [("Parola Wi-Fi", "Soare2024")]),
        ("parola wifi e Soare2024", [("Parola wifi", "Soare2024")]),
        ("PIN card 1234", [("PIN card", "1234")]),
        ("PIN:0000", [("PIN", "0000")]),
        ("PIN 2: 0000", [("PIN", "0000")]),
        ("PIN2: 0000", [("PIN", "0000")]),
        ("Parola 1234 Wi-Fi: 5678", [("Parola", "1234"), ("Wi-Fi", "5678")]),
        ("parola=casa123", [("Parola", "casa123")]),
        ("Parola: casa", [("Parola", "casa")]),
        ("Parolă - casa", [("Parolă", "casa")]),
        ("Cod alarmă 4321, apasă apoi OK.", [("Cod alarmă", "4321")]),
        ("Codul interfonului este 0000", [("Codul interfonului", "0000")]),
        ("Parola de la router: Exemplu#1", [("Parola de la router", "Exemplu#1")]),
        ("Parola router SoareMare", [("Parola router", "SoareMare")]),
        ("Wi Fi: retea-exemplu", [("Wi Fi", "retea-exemplu")]),
        ("Parolă wifi:\nSoare2024", [("Parolă wifi", "Soare2024")]),
        ("Parola e „Soare2024”.", [("Parola", "Soare2024")]),
        ("Seiful: 0000", [("Seiful", "0000")]),
        ("Am schimbat parola: Exemplu2024", [("Parola", "Exemplu2024")]),
        ("PUK: 12345678\nPIN: 0000", [("PUK", "12345678"), ("PIN", "0000")]),
        ("Poarta garaj 4444, interfon 5555", [("Poarta garaj", "4444"), ("Interfon", "5555")]),
        ("PIN: 2024", [("PIN", "2024")]),
    ]

    /// Texts that hold no code: a code's word alone or with words that aren't one, a day, a time,
    /// a year after „în”, a short number, a sentence that ends first, a name that would hold the
    /// value, a value an identifier's name stands before, identifiers („Cod client”, „Cod POD”).
    static let without = [
        "Schimbă parola",
        "parola expiră lunar",
        "Am schimbat parola în 2024",
        "Parola s-a schimbat acum 10 zile",
        "PIN schimbat la 10:30",
        "Parola expirată de 3 luni",
        "Parola nouă din 12.05.2024",
        "Am schimbat parola, 1234 e altceva",
        "Am schimbat parola. Factura 1234 e plătită",
        "Parola e importantă",
        "Cod client 12345678",
        "Accesoriile costă 1200 de lei",
        "Pinguinul are 1234 de pene",
        "parola\n1234",
        "Parola o știe Ana, sun-o la nevoie",
        "Parola cea veche și cea nouă diferă mult 1234",
        "PIN-ul se schimbă la 90 de zile",
        "PIN și cod client: 12345678",
        "Parola: parola",
        "Cod poștal 010101",
        "Cod fiscal RO12345678",
        "Cod abonat 12345678",
        "Cod POD RO005E000000000",
        "Cod CLC DEGCLC000000",
        "Cod de bare 5940000000000",
        "Cod reducere VARA2026",
    ]

    @Test("shared/test-vectors/secret-rows/codes-in-text.json is up to date with CodesInText")
    func vectorsAreUpToDate() throws {
        let fresh = try Self.render()
        let environment = ProcessInfo.processInfo.environment
        if environment["SECRET_ROW_VECTORS_WRITE"] == "1" {
            try fresh.write(to: Self.file, atomically: true, encoding: .utf8)
            return
        }
        let committed = (try? String(contentsOf: Self.file, encoding: .utf8)) ?? ""
        guard committed != fresh else { return }
        if let out = environment["VECTORS_OUT"], !out.isEmpty {
            let folder = URL(filePath: out, directoryHint: .isDirectory).appending(path: "secret-rows")
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try fresh.write(to: folder.appending(path: Self.file.lastPathComponent), atomically: true, encoding: .utf8)
        }
        Issue.record(Comment(rawValue: "\(Self.file.lastPathComponent) " + Self.regenerate))
    }

    @Test("Each text gives the rows it is listed with")
    func textsGiveTheirRows() {
        for (text, rows) in Self.holding {
            let found = CodesInText.find(in: text)
            #expect(found.map(\.label) == rows.map(\.label), "\(text)")
            #expect(found.map(\.value) == rows.map(\.value), "\(text)")
            for code in found { #expect(String(text[code.valueRange]) == code.value, "\(text)") }
        }
        for text in Self.without { #expect(CodesInText.find(in: text).isEmpty, "\(text) holds no code") }
    }

    @Test("A code's word is one of CodeWords, the words a row's name is read by, and its name holds no digit")
    func oneWordList() {
        for (text, _) in Self.holding {
            for code in CodesInText.find(in: text) {
                #expect(CodeWords.namesACode(code.label), "\(code.label)")
                #expect(!code.label.contains(where: \.isNumber), "\(code.label) holds no digit, which may be part of a code")
            }
        }
    }

    static func render() throws -> String {
        let texts = Self.holding.map(\.text) + Self.without
        let document: JSONValue = .object([
            "rule": """
            A text holds a code where a word that names one (CodeWords, looks-like-code.json's words, \
            read with CodeWords.namesACode word by word, or two words together for a form of two) has a \
            value after it on its line. The text is read in words apart by whitespace, each with its \
            line; a word with ":" or "=" inside is cut after the first one that has something after it, \
            unless digits stand on both sides. The name starts at that word, with the word before it \
            when that is one of leads (compared folded, letters and digits only); further words that \
            name a code go on with it, and so do up to mostWordsBetween other words, joiners at its end \
            left out. After a separator (a word of two characters or more ending in ":" or "=", or one \
            of separators alone) the next word is the value, even on a later line; without one a word \
            is the value when, without the quotes before it and the punctuation after it (the \
            characters ”“"'»,;. and a ")" with no "(" before it), it has at least shortestBareValue \
            characters, is no day (d.m.y with . / or -), no time (h:mm) and no year 19xx or 20xx \
            after one of beforeAYear, and has a digit, a letter with one of valueSymbols, or a capital \
            after its first character with a small letter too. Nothing is found when one of \
            identifierNames stands, as whole words, in the text from the name's first word to the \
            value (the value is that identifier's), when a word of the \
            name ends in , . ; ! or ? without a separator, when the value isn't on the name's line \
            without one, or when more than mostWordsBetween other words come first. The label is the \
            text from the name's first word to its last, the punctuation at its end left out, its \
            first letter a capital; the value the text where it stands. Reading goes on after the \
            value, or after the code's word when none was found. The label ends before its first \
            digit (a code's word with digits glued to it keeps the letters before them), and a find \
            whose label, compared letters and digits only, holds its value is left out.
            """,
            "source": "ios/DosarCuSina/Services/Security/CodesInText.swift (CodesInText.find)",
            "writtenBy": "ios/DosarCuSinaTests/CodesInTextVectorsTests.swift",
            "leads": .array(CodesInText.leads.map(JSONValue.string)),
            "identifierNames": .array(CodesInText.identifierNames.map(JSONValue.string)),
            "joiners": .array(CodesInText.joiners.map(JSONValue.string)),
            "beforeAYear": .array(CodesInText.beforeAYear.map(JSONValue.string)),
            "separators": .array(CodesInText.separators.map(JSONValue.string)),
            "valueSymbols": .string(CodesInText.valueSymbols),
            "mostWordsBetween": .int(CodesInText.mostWordsBetween),
            "shortestBareValue": .int(CodesInText.shortestBareValue),
            "cases": .array(texts.map { text in
                .object([
                    "text": .string(text),
                    "found": .array(CodesInText.find(in: text).map { code in
                        .object(["label": .string(code.label), "value": .string(code.value)])
                    }),
                ])
            }),
        ])
        return String(decoding: try MachineText.jsonEncoder(.readable).encode(document), as: UTF8.self) + "\n"
    }
}
