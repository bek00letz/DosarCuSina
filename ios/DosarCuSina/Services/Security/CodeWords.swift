import Foundation

/// The words that name a code rather than a fact (a password, a PIN, an alarm's code), each with
/// the Romanian forms it is written in, as data: the one place that says whether a name is a
/// code's. A row under Date importante named with one starts as a secret
/// (`CustomFact.looksLikeCode`). Written with the answers it gives to
/// `shared/test-vectors/secret-rows/`, which the Android app reads.
///
/// A name is a code's when one of the forms is in it as whole words (`RomanianText.containsWord`
/// with `.word`): folded, never the start or the middle of a longer word („pinguin”,
/// „accesorii”), while digits or punctuation next to it still part it from the rest („PIN2”,
/// „PIN-ul”, „Wi-Fi”). Not „cod” alone: a client or POD code is an ordinary identifier.
public enum CodeWords {
    public struct Word: Sendable, Hashable {
        /// The word as it is named, in its plain form.
        public let name: String
        /// Every form that counts, the plain one first; a form of several words („wi fi”) is
        /// found with anything but letters and digits between them.
        public let forms: [String]
    }

    /// A new word is a new entry; a word people write in another way, a new form.
    public static let words: [Word] = [
        Word(name: "parolă", forms: ["parolă", "parola", "parole", "parolei", "parolele", "parolelor"]),
        Word(name: "password", forms: ["password", "passwords"]),
        Word(name: "passcode", forms: ["passcode", "passcodes"]),
        Word(name: "pin", forms: ["pin", "pinul", "pinului", "pinuri", "pinurile", "pinurilor"]),
        Word(name: "puk", forms: ["puk", "pukul", "pukului", "pukuri", "pukurile"]),
        Word(name: "wi-fi", forms: ["wi fi", "wifi", "wifiul", "wifiului"]),
        Word(name: "alarmă", forms: ["alarmă", "alarma", "alarme", "alarmei", "alarmele", "alarmelor"]),
        Word(name: "interfon", forms: ["interfon", "interfonul", "interfonului", "interfoane", "interfoanele", "interfoanelor"]),
        Word(name: "poartă", forms: ["poartă", "poarta", "porțile", "porților"]),
        Word(name: "seif", forms: ["seif", "seiful", "seifului", "seifuri", "seifurile", "seifurilor"]),
        Word(name: "acces", forms: ["acces", "accesul", "accesului"]),
    ]

    /// Every form, compiled once and looked for in many words.
    private static let keywords = words.flatMap(\.forms).map { RomanianText.Keyword($0, as: .word) }

    /// Whether `text` names a code.
    public static func namesACode(_ text: String) -> Bool {
        let folded = RomanianText.fold(text)
        return keywords.contains { $0.isFound(inFolded: folded) }
    }
}
