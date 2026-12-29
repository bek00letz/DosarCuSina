import Foundation

/// How a personal document is named: "<document> – <Surname Given names>", the
/// way the household says it ("Carte de identitate – Manole Corina"). Capture,
/// "Scriu eu" and moving a document to another person all name it here.
public enum DocumentNaming {
    /// The en dash with a space on each side, between the document and its holder.
    public static let separator = " – "

    /// "Carte de identitate – Manole Corina", or just the document when there is no holder.
    public static func name(document: String, holder: String?) -> String {
        let document = document.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let holder = holder?.trimmingCharacters(in: .whitespacesAndNewlines), !holder.isEmpty else { return document }
        return document + separator + holder
    }

    /// The holder a document's name ends with ("Manole Corina"), or nil when it names none.
    public static func holder(in name: String) -> String? {
        guard let range = name.range(of: separator, options: .backwards) else { return nil }
        let holder = name[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
        return holder.isEmpty ? nil : holder
    }

    /// The name with the holder swapped, when the name ends with the old holder's
    /// name (ignoring case and diacritics). Nil when the name isn't the holder's,
    /// so a name the person chose ("Buletinul vechi") is never rewritten.
    public static func renamed(_ name: String, from oldHolder: String?, to newHolder: String) -> String? {
        let newHolder = newHolder.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let oldHolder = oldHolder?.trimmingCharacters(in: .whitespacesAndNewlines), !oldHolder.isEmpty, !newHolder.isEmpty,
              let range = name.range(of: separator, options: .backwards) else { return nil }
        let document = String(name[..<range.lowerBound])
        let holder = String(name[range.upperBound...])
        guard !document.trimmingCharacters(in: .whitespaces).isEmpty,
              ChoiceOption.fold(holder) == ChoiceOption.fold(oldHolder),
              ChoiceOption.fold(holder) != ChoiceOption.fold(newHolder) else { return nil }
        return self.name(document: document, holder: newHolder)
    }

    /// The name with the document swapped, when the person corrects its type ("Alt document –
    /// Manole Corina" becomes "Pașaport – Manole Corina"): only when the name starts with
    /// the old type's own name (ignoring case and diacritics), alone or before the holder,
    /// whose name stays as it is. Nil otherwise, so a name the person chose ("Buletinul
    /// vechi") is never rewritten.
    public static func retyped(_ name: String, from oldDocument: String?, to newDocument: String) -> String? {
        let newDocument = newDocument.trimmingCharacters(in: .whitespacesAndNewlines)
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let oldDocument = oldDocument?.trimmingCharacters(in: .whitespacesAndNewlines), !oldDocument.isEmpty, !newDocument.isEmpty,
              ChoiceOption.fold(oldDocument) != ChoiceOption.fold(newDocument) else { return nil }
        if ChoiceOption.fold(name) == ChoiceOption.fold(oldDocument) { return newDocument }
        guard let range = name.range(of: separator),
              ChoiceOption.fold(String(name[..<range.lowerBound])) == ChoiceOption.fold(oldDocument) else { return nil }
        let holder = String(name[range.upperBound...])
        return self.name(document: newDocument, holder: holder)
    }
}
