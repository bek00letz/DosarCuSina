import Foundation

/// The words of keeping a code typed into ordinary text as a „Cod secret” row
/// (`AssetActions.keepCodes(from:shown:)`), in one place.
public enum CodeKeepingWording {
    /// What stands in a note, or a row's value, where a code was before it was kept.
    public static var leftInText: String {
        String(localized: "(cod secret)", comment: "Left in a note where a code typed in it stood, once it is kept as a secret row under Date importante.")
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
        let codes = String(localized: "\(count) coduri în note", locale: .dosarDefault, comment: "Suggestion: how many codes a section's notes hold, with Romanian plural forms (un cod într-o notă, 2 coduri în note, 20 de coduri în note).")
        return String(localized: "„\(section)”: \(codes)", comment: "Suggestion: a section's notes hold codes. The first argument is the section's name, or „Secțiune protejată”; the second how many codes („2 coduri în note”).")
    }

    /// A note with a code on something no section holds, by its name when it can be said.
    static func nowhereSuggestion(of name: String?) -> String {
        if let name {
            return String(localized: "„\(name)”: un cod într-o notă. Scoate-l din notă: aici nu poate fi păstrat ca secret.", comment: "Suggestion that can't be applied: a household deadline's or a firm's note holds a code, which only a section can keep. The argument is its name.")
        }
        return String(localized: "Un cod într-o notă. Scoate-l din notă: aici nu poate fi păstrat ca secret.", comment: "Suggestion that can't be applied: a note no section holds has a code, which only a section can keep.")
    }
}
