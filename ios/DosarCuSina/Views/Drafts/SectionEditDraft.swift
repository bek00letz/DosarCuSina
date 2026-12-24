import Foundation

/// What a section's or a document's „Editează” keeps in a draft: the name, the values and the
/// note as typed, and what the form started from, so a draft put back days later still lays
/// only the person's changes over what is stored then (`ThreeWay`).
struct SectionEditDraft: FormDraftValue {
    var name: String
    var values: FieldValues
    var notes: String
    var start: AssetActions.SectionEditStart

    /// The draft as kept: no code (a secret field's value, typed or sealed, in the form or in its
    /// start), card numbers masked as a save masks them.
    func kept(definition: TemplateDefinition) -> DraftKept<SectionEditDraft> {
        let fields = { definition.allFields }
        let typed = SecretFields.stripping(values, definition: definition)
        let started = SecretFields.stripping(start.values, definition: definition)
        let draft = SectionEditDraft(
            name: PaymentCardNumbers.redact(name),
            values: PaymentCardNumbers.sanitizing(typed, fields: fields),
            notes: PaymentCardNumbers.redact(notes),
            start: AssetActions.SectionEditStart(name: start.name, values: started, notes: start.notes)
        )
        // A code was typed when what was left out differs from what the form started with.
        let leftOut = Self.leftOut(of: values, keeping: typed) != Self.leftOut(of: start.values, keeping: started)
        return DraftKept(value: draft, leftOutCode: leftOut)
    }

    private static func leftOut(of all: FieldValues, keeping kept: FieldValues) -> [String: FieldValue] {
        all.storage.filter { kept[$0.key] == nil }
    }

    /// The draft put back over the form as it opened: the codes the form holds (sealed, or a
    /// secret field's) stay, since a draft never keeps them.
    func puttingBack(over opened: SectionEditDraft, definition: TemplateDefinition) -> SectionEditDraft {
        var result = self
        result.values = Self.keepingCodes(of: opened.values, in: values, definition: definition)
        result.start = AssetActions.SectionEditStart(
            name: start.name,
            values: Self.keepingCodes(of: opened.start.values, in: start.values, definition: definition),
            notes: start.notes
        )
        return result
    }

    private static func keepingCodes(of opened: FieldValues, in values: FieldValues, definition: TemplateDefinition) -> FieldValues {
        let codes = leftOut(of: opened, keeping: SecretFields.stripping(opened, definition: definition))
        var result = values
        for (key, value) in codes where result[key] == nil { result[key] = value }
        return result
    }
}
