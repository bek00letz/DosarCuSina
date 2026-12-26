import Foundation

/// The words of keeping a code typed into ordinary text as a „Cod secret” row
/// (`AssetActions.keepCodes(from:shown:)`), in one place.
public enum CodeKeepingWording {
    /// What stands in a note, or a row's value, where a code was before it was kept.
    public static var leftInText: String {
        String(localized: "(cod secret)", comment: "Left in a note where a code typed in it stood, once it is kept as a secret row under Date importante.")
    }

    /// What a „Cod secret” row is: said under the switch that makes a row one and as the second
    /// line of the notice that offers to keep a code as one, one sentence for both.
    public static var whatASecretRowIs: String {
        String(localized: "Ascuns ca un PIN. Nu intră în căutare, iar într-o copie de siguranță intră doar dacă are parolă.", comment: "What a secret row is: under the „Cod secret” switch of a row under Date importante, and under the notice that offers to keep a code typed in a note as one.")
    }

    /// The words of the notice under a saved note or row that holds a code (`CodeNotice`).
    public struct Notice: Sendable {
        /// What it found: „Nota pare să aibă un cod: „Parola Wi-Fi”.”, „Rândul pare un cod.”
        public let title: String
        /// The button that keeps it as a „Cod secret” row.
        public let keep: String
        /// Said in place of the button where no section can keep it.
        public let nowhere: String
        /// The button that puts the notice away.
        public let notACode: String
        /// The toast once it is kept, with „Anulează”.
        public let kept: LocalizedStringResource
    }

    /// The notice's words for what a place offers: `inRow` when the text is a row's value rather
    /// than a note. Every count is a plural of the String Catalog; a code is named by its row's name,
    /// never by anything of its value.
    public static func notice(for offer: CodePlace.Offer, inRow: Bool) -> Notice {
        switch offer {
        case .wholeRow(let label):
            return Notice(
                title: String(localized: "Rândul pare un cod.", comment: "Notice under an ordinary row under Date importante whose name is a code's („Parolă Wi-Fi”)."),
                keep: String(localized: "Fă-l cod secret", comment: "Notice under a row whose name is a code's: makes the row a secret row."),
                nowhere: nowhere(.one),
                notACode: notACode(.one),
                kept: kept(names: [label])
            )
        case .inText(let found):
            let names = found.map(\.label)
            let codes = String(localized: "\(found.count) coduri", locale: .dosarDefault, comment: "Notice under a note or a row: how many codes it seems to hold, with Romanian plural forms (un cod, 2 coduri, 20 de coduri).")
            let listed = list(names)
            let title = inRow
                ? String(localized: "Rândul pare să aibă \(codes): \(listed).", comment: "Notice under an ordinary row under Date importante whose value holds codes. The first argument says how many („un cod”, „2 coduri”), the second names them („„Parola Wi-Fi” și „PIN””), never their values.")
                : String(localized: "Nota pare să aibă \(codes): \(listed).", comment: "Notice under a saved note that holds codes. The first argument says how many („un cod”, „2 coduri”), the second names them („„Parola Wi-Fi” și „PIN””), never their values.")
            return Notice(
                title: title,
                keep: keep(GrammaticalNumber(found.count)),
                nowhere: nowhere(GrammaticalNumber(found.count)),
                notACode: notACode(GrammaticalNumber(found.count)),
                kept: kept(names: names)
            )
        }
    }

    /// One code or several: the grammatical number of the wordings that say no number
    /// („Păstrează-l” or „Păstrează-le”, „Nu e” or „Nu sunt”). The String Catalog's plural forms
    /// must each say their number, so these are two sentences each, chosen by this.
    enum GrammaticalNumber {
        case one, several

        init(_ count: Int) { self = count > 1 ? .several : .one }
    }

    /// The button that keeps them as „Cod secret” rows.
    static func keep(_ number: GrammaticalNumber) -> String {
        switch number {
        case .one: String(localized: "Păstrează-l ca cod secret", comment: "Notice under a note or a row that holds one code: keeps it as a secret row under Date importante.")
        case .several: String(localized: "Păstrează-le ca coduri secrete", comment: "Notice under a note or a row that holds several codes: keeps them as secret rows under Date importante.")
        }
    }

    /// Said where nothing can keep the codes (a household deadline's note, a firm's).
    static func nowhere(_ number: GrammaticalNumber) -> String {
        switch number {
        case .one: String(localized: "Aici nu-l pot păstra ca secret: codurile secrete stau în Date importante, într-o secțiune.", comment: "Notice under a note no section holds (a household deadline's, a firm's) that holds one code.")
        case .several: String(localized: "Aici nu le pot păstra ca secrete: codurile secrete stau în Date importante, într-o secțiune.", comment: "Notice under a note no section holds (a household deadline's, a firm's) that holds several codes.")
        }
    }

    /// The button that puts the notice away on this phone until the note changes.
    static func notACode(_ number: GrammaticalNumber) -> String {
        switch number {
        case .one: String(localized: "Nu e un cod", comment: "Notice under a note or a row that holds one code: puts the notice away until it changes.")
        case .several: String(localized: "Nu sunt coduri", comment: "Notice under a note or a row that holds several codes: puts the notice away until it changes.")
        }
    }

    /// The toast once the codes are kept: „Am păstrat „Parola Wi-Fi” ca cod secret, în Date importante.”
    static func kept(names: [String]) -> LocalizedStringResource {
        let what = switch GrammaticalNumber(names.count) {
        case .one: String(localized: "cod secret", comment: "Toast once one code is kept as a secret row: what it is kept as („Am păstrat „Parola Wi-Fi” ca cod secret, …”).")
        case .several: String(localized: "coduri secrete", comment: "Toast once several codes are kept as secret rows: what they are kept as („Am păstrat „PUK” și „PIN” ca coduri secrete, …”).")
        }
        let listed = list(names)
        return LocalizedStringResource("Am păstrat \(listed) ca \(what), în Date importante.", comment: "Toast once codes typed in a note are kept as secret rows, with „Anulează”. The first argument names them („„Parola Wi-Fi””), the second says „cod secret” or „coduri secrete”.")
    }

    /// Names in Romanian quotes, listed as Romanian lists them („„A”, „B” și „C””).
    private static func list(_ names: [String]) -> String {
        names.map { "„\($0)”" }.formatted(.list(type: .and).locale(.dosarDefault))
    }

    /// The suggestion's group, in Urmează's suggestions.
    static var suggestionTitle: String {
        String(localized: "Coduri în note", comment: "Suggestions: codes typed into notes or ordinary rows, offered to keep as secret rows.")
    }

    /// The suggestion's button.
    static var suggestionApply: String {
        String(localized: "Păstrează ca secrete", comment: "Applies the suggestion: keeps the codes typed into a section's notes as secret rows under Date importante.")
    }

    /// A section whose notes or rows hold codes, by its name (or as locked), never the code.
    static func suggestion(section: String, count: Int) -> String {
        String(localized: "„\(section)”: \(toKeep(count))", comment: "Suggestion about codes typed in notes: a name, then what is said of it (a section's codes to keep, „2 coduri de păstrat ca secrete”, or a note's codes that can't be kept). The first argument is the section's or the record's name.")
    }

    /// The same for a section that is locked, or whose name can't be said: never its name.
    static func lockedSuggestion(count: Int) -> String {
        LockedWording.section(saying: toKeep(count))
    }

    /// How many codes a section holds to keep, said by the codes alone: they may stand in one note
    /// or several, and in rows too.
    private static func toKeep(_ count: Int) -> String {
        String(localized: "\(count) coduri de păstrat ca secrete", locale: .dosarDefault, comment: "Suggestion: how many codes a section's notes or rows hold, with Romanian plural forms (un cod de păstrat ca secret, 2 coduri de păstrat ca secrete, 20 de coduri de păstrat ca secrete).")
    }

    /// Under the suggestions of codes in notes: what they leave as it was.
    static var suggestionFootnote: String {
        String(localized: "Copiile de siguranță făcute înainte păstrează notele cum erau.", comment: "Footnote under the suggestions to keep codes typed in notes as secret rows: backups made before still hold the notes as they were.")
    }

    /// A note with codes on something no section holds (one note, so its codes are counted in
    /// it), by its name when it can be said.
    static func nowhereSuggestion(of name: String?, count: Int) -> String {
        let said = String(localized: "\(count) coduri într-o notă. Scoate-le din notă: aici nu pot fi păstrate ca secrete.", locale: .dosarDefault, comment: "Suggestion that can't be applied: a household deadline's or a firm's note holds codes, which only a section can keep, with Romanian plural forms (one: un cod într-o notă. Scoate-l din notă: aici nu poate fi păstrat ca secret.; other: 20 de coduri într-o notă…). Written after the record's name, or on its own with a capital first letter.")
        guard let name else { return said.prefix(1).uppercased(with: .dosarDefault) + said.dropFirst() }
        return String(localized: "„\(name)”: \(said)", comment: "Suggestion about codes typed in notes: a name, then what is said of it (a section's codes to keep, „2 coduri de păstrat ca secrete”, or a note's codes that can't be kept). The first argument is the section's or the record's name.")
    }
}
