import Foundation
import Synchronization
import Testing
@testable import DosarCuSina

/// Which codes ordinary text holds (`CodesInText`, the rule behind the offer to keep a code typed
/// in a note as a „Cod secret” row), written to `shared/test-vectors/secret-rows/codes-in-text.json`:
/// the rule's own lists, then texts with what this app finds in each. The Android app reads the
/// lists into its own rule and runs the same texts through it (android/core), so both phones
/// offer the same rows. Placeholder data only: every code here is made up.
// One after the other: one test fills the kept patterns, another counts those made again.
@Suite("Codes in text vectors", .serialized)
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
    /// two in one note; a plain word only where it stands alone after its separator; a number with no
    /// currency, or beside a phone number that is one; what comes after a code kept before; three
    /// groups of digits that are no day; a word with an „@” or a dot that is no address, and a value
    /// beside an address or a card number the app masked.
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
        ("Parola: casa, cheia e la vecini", [("Parola", "casa")]),
        ("Parola: „casa”. Cheia e la vecini", [("Parola", "casa")]),
        ("Parola: casa\nCheia e la vecini", [("Parola", "casa")]),
        ("Interfon: 12", [("Interfon", "12")]),
        ("Interfon: 1200", [("Interfon", "1200")]),
        ("Poarta: *1234", [("Poarta", "*1234")]),
        ("Parola: Soare2024 pentru oaspeți", [("Parola", "Soare2024")]),
        ("Parola: vezi mai jos, PIN 1234", [("PIN", "1234")]),
        ("Alarma 4321, firma 0700000000", [("Alarma", "4321")]),
        ("Parola Wi-Fi: (cod secret), PIN 0000", [("PIN", "0000")]),
        ("Parole:\nWi-Fi: Soare2024", [("Wi-Fi", "Soare2024")]),
        ("Parole:\nInterfon 5555\nCod alarmă: 4321", [("Interfon", "5555"), ("Cod alarmă", "4321")]),
        ("Parola: Zm9vMTIz=", [("Parola", "Zm9vMTIz=")]),
        ("PIN card (0000)", [("PIN card", "0000")]),
        ("Parola: (casa), cheia e la vecini", [("Parola", "casa")]),
        ("Parola: (abc1", [("Parola", "(abc1")]),
        ("PIN: 2027", [("PIN", "2027")]),
        ("PIN 120527", [("PIN", "120527")]),
        ("PUK: 12345678", [("PUK", "12345678")]),
        ("Cod alarmă 01012027", [("Cod alarmă", "01012027")]),
        ("Seif: 12-34-56", [("Seif", "12-34-56")]),
        ("Seif 12-34-56", [("Seif", "12-34-56")]),
        ("Cod alarmă 12.34.56", [("Cod alarmă", "12.34.56")]),
        ("Seif: 31-02-2027", [("Seif", "31-02-2027")]),
        ("Parola: soare@mare", [("Parola", "soare@mare")]),
        ("Parola: soare.mare", [("Parola", "soare.mare")]),
        ("Parola: p@rola.2024", [("Parola", "p@rola.2024")]),
        ("Parola nume@exemplu.ro: Soare2024", [("Parola nume@exemplu.ro", "Soare2024")]),
        ("Parola pe https://exemplu.ro e Soare2024", [("Parola pe https://exemplu.ro", "Soare2024")]),
        ("Cont nume@exemplu.ro, parola Soare2024", [("Parola", "Soare2024")]),
        ("Parola Wi-Fi: Soare2024, www.exemplu.ro", [("Parola Wi-Fi", "Soare2024")]),
        ("PIN card •••• 1111: 0000", [("PIN card", "0000")]),
        ("PIN card •••• 1111 0000", [("PIN card", "0000")]),
        ("PIN de la card •••• 1111: 0000", [("PIN de la card", "0000")]),
        ("Card •••• 1111, PIN 0000", [("PIN", "0000")]),
        ("PIN card 0000", [("PIN card", "0000")]),
    ]

    /// Texts that hold no code: a code's word alone or with words that aren't one, a day, a time,
    /// a year after „în”, a short number, a sentence that ends first, a name that would hold the
    /// value, a value an identifier's name stands before, identifiers („Cod client”, „Cod POD”);
    /// after a separator, a word that goes on into a sentence; an amount, a day or a phone number,
    /// with a separator or without; a name whose code was kept already; a day written with dashes or
    /// the year first, a card number as the app keeps it, a web or email address.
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
        "Alarmă: instalată de firmă",
        "Acces: din curte",
        "Parola - vezi agenda",
        "Parola: casa mea mare",
        "Parola: -",
        "Poarta: 1200 lei",
        "Poarta: 1.200,50 lei.",
        "Poarta: 350€",
        "Interfon 1500 lei",
        "Interfon 1500 de lei",
        "Interfonul costă 1500 euro",
        "Alarmă revizie: 12.05.2027",
        "Alarmă revizie din 12 mai 2027",
        "Acces: 10:30",
        "Alarma: 0700000000",
        "Alarma: 0700 000 000",
        "Alarmă firmă +40700000000",
        "Parola Wi-Fi: (cod secret)",
        "Parola Wi-Fi: „(cod secret)”.",
        "PIN (cod secret) card 5555",
        "PIN:(cod secret)",
        "PIN card ((cod secret))",
        "Parole:\nUtilizator: ana",
        "Parola: Wi-Fi",
        "Alarmă revizie mai 2027",
        "Alarmă schimbată mai 2027",
        "Alarmă revizie: 12-05-2027",
        "Alarmă revizie: 12.05.27",
        "Alarmă revizie: 2027/05/12",
        "Alarma: 021-000-0000",
        "PIN card: •••• 1111",
        "Parola: nume@exemplu.ro",
        "Acces: <nume@exemplu.ro>",
        "Parola Wi-Fi: www.exemplu.ro",
        "Acces: https://exemplu.ro/Cont1",
        "Acces https://exemplu.ro/cont1",
        "Acces:https://exemplu.ro",
        "PIN card •••• 1111",
        "PIN card - •••• 1111",
        "PIN card:\n•••• 1111",
        "PIN card ••••-1111",
        "PIN: ••••1111",
        "PIN card •••• •••• •••• 1111",
    ]

    /// What a row named as a code's may hold and still be offered as one, and what it may not.
    static let wholeValues: [(value: String, canBeACode: Bool)] = [
        ("0000", true), ("4321", true), ("2027", true), ("120527", true), ("01012027", true), ("12345678", true),
        ("*1234", true), ("Soare2024", true), ("casa", true), ("casa mea mare", true), ("vezi 12.05.2027", true),
        ("12.05.2027", false), ("12 mai 2027", false), ("10:30", false),
        ("1200 lei", false), ("1500 de lei", false), ("350€", false),
        ("0700000000", false), (" 0700 000 000 ", false), ("+40700000000", false),
        ("(cod secret)", false),
        ("12-34-56", true), ("31-02-2027", true), ("soare@mare", true),
        ("12.05.27", false), ("2027/05/12", false),
        ("nume@exemplu.ro", false), ("www.exemplu.ro", false), ("https://exemplu.ro/cont", false),
        ("•••• 1111", false), ("•••• •••• •••• 1111", false),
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

    @Test("A row named as a code's holds one unless its whole value says something else")
    func wholeValuesThatCanBeCodes() {
        for (value, canBeACode) in Self.wholeValues { #expect(CodesInText.canBeACode(value) == canBeACode, "\(value)") }
    }

    @Test("Patterns made of words that change don't pile up, and one can be used from several threads")
    func patternsKeptAreCapped() async {
        await withTaskGroup(of: Void.self) { group in
            for part in 0..<4 {
                group.addTask {
                    for index in 0..<(TextPattern.mostKept / 2) {
                        #expect(TextPattern.first("^cuvânt\(part)x\(index)$", in: "cuvânt\(part)x\(index)") != nil)
                    }
                }
            }
        }
        #expect(TextPattern.keptCount <= TextPattern.mostKept)
    }

    @Test("What is left of a text once its codes are kept holds no code, so nothing is offered twice")
    @MainActor func nothingIsLeftToKeep() {
        for (text, _) in Self.holding {
            let left = AssetActions.text(text, without: CodesInText.find(in: text))
            #expect(CodesInText.find(in: left).isEmpty, "\(left)")
        }
    }

    @Test("Reading many texts makes each pattern once, however many texts and words there are")
    func patternsAreMadeOnce() {
        let texts = Self.holding.map(\.text) + Self.without
        // The first reading makes them; every one after it runs what was made.
        for text in texts { _ = CodesInText.find(in: text) }
        let made = Mutex(0)
        TextPattern.$whenMade.withValue({ _ in made.withLock { $0 += 1 } }) {
            for text in texts { _ = CodesInText.find(in: text) }
        }
        #expect(made.withLock { $0 } == 0)
    }

    @Test("A code's word is one of CodeWords, the words a row's name is read by, and its name holds no digit")
    func oneWordList() {
        for (text, _) in Self.holding {
            for code in CodesInText.find(in: text) {
                #expect(CodeWords.namesACode(code.label), "\(code.label)")
                let hasDigit = code.label.contains(where: \.isNumber)
                #expect(!hasDigit, "\(code.label) holds no digit, which may be part of a code")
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
            line; mark, wherever it stands, is part of one word with what stands against it; a word with \
            ":" or "=" inside is cut after the first one that has something after it, \
            unless digits stand on both sides or the word is an address (all of it, without the quotes \
            and punctuation around it, matches addressPattern, in any case). The name starts at that word, with the word before it \
            when that is one of leads (compared folded, letters and digits only); further words that \
            name a code go on with it, and so do up to mostWordsBetween other words, joiners at its end \
            left out. A word looks like a code when, without the quotes before it and the punctuation \
            after it (the characters ”“"'»,;. and a ")" with no "(" before it), and then without a "(" \
            and a ")" around all of it when there is no other in it, it has at least \
            shortestBareValue characters and has a digit, a letter with one of valueSymbols, or a \
            capital after its first character with a small letter too. After a separator (a word of two \
            characters or more ending in ":" or "=", or one of separators alone) the next word, even on \
            a later line, is the value when it looks like a code or stands alone: it has a letter or a \
            digit and is the last on its line, or has , ; or . after it. When it is neither, or when it \
            is a word of two characters or more ending in ":", or names a code and has no digit, that \
            name has no value. Without a separator the first word that looks like a code is the value. Never \
            a value, with a separator or without: any part of a masked card number (a match of \
            maskedCardNumberPattern in the text, over the spaces between words), an address, a day (d.m.y or y.m.d with . / or -, only \
            one the calendar has, in a year from 1900 to 2200, so 12-34-56 is a code; or any part of a \
            day written in the line, in words too), a time (h:mm), a year 19xx or 20xx after one of \
            beforeAYear or monthNames (the word before it, compared folded), a number followed by one of moneyWords, against it or as the next word, "de" \
            between them left out, any part of a phone number written in the line, one that starts with \
            + or 0. Four to eight digits with nothing between them are never a day or a phone number on \
            their own. A word that holds mark is never a value or part of a name, and a name that comes to \
            it has no value (its code was kept). Nothing is found when one of \
            identifierNames stands, as whole words, in the text from the name's first word to the \
            value (the value is that identifier's), when a word of the \
            name ends in , . ; ! or ? without a separator, when the value isn't on the name's line \
            without one, or when more than mostWordsBetween other words come first. The label is the \
            text from the name's first word to its last, the punctuation at its end left out, its \
            first letter a capital; the value the text where it stands. Reading goes on after the \
            value, or after the code's word when none was found. A word that is part of a masked card number isn't \
            counted among the other words. The label ends before its first \
            digit or masked card number (a code's word with digits glued to it keeps the letters before them), and a find \
            whose label, compared letters and digits only, holds its value is left out. wholeValues: \
            a row named as a code's is one whatever its value looks like, unless all of the value, \
            trimmed, is mark, a masked card number, an address, a day, a time, an amount with its currency or a phone number, read the \
            same way.
            """,
            "source": "ios/DosarCuSina/Services/Security/CodesInText.swift (CodesInText.find)",
            "writtenBy": "ios/DosarCuSinaTests/CodesInTextVectorsTests.swift",
            "addressPattern": .string(CodesInText.addressPattern),
            "maskedCardNumberPattern": .string(PaymentCardNumbers.maskedPattern),
            "leads": .array(CodesInText.leads.map(JSONValue.string)),
            "identifierNames": .array(CodesInText.identifierNames.map(JSONValue.string)),
            "joiners": .array(CodesInText.joiners.map(JSONValue.string)),
            "mark": .string(CodesInText.mark),
            "moneyWords": .array(RomanianNumber.moneyWords.map(JSONValue.string)),
            "monthNames": .array(RomanianFieldExtractor.monthNames.map { .string($0.0) }),
            "beforeAYear": .array(CodesInText.beforeAYear.map(JSONValue.string)),
            "separators": .array(CodesInText.separators.map(JSONValue.string)),
            "valueSymbols": .string(CodesInText.valueSymbols),
            "mostWordsBetween": .int(CodesInText.mostWordsBetween),
            "shortestBareValue": .int(CodesInText.shortestBareValue),
            "wholeValues": .array(Self.wholeValues.map { .object(["value": .string($0.value), "canBeACode": .bool($0.canBeACode)]) }),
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
