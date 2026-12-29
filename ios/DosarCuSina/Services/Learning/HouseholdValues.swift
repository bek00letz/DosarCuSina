import Foundation
import SwiftData

/// What the binder keeps that names the household, wherever it is kept: the people's names (the
/// sections that play a holder), as their papers print them too (the holder a personal document is
/// named after, `DocumentNaming.holder`; the person a policy insures, `BlueprintFactRole.policyholder`),
/// and every value of a field that says where the household lives or what it drives (an address,
/// with its locality; a plate; an email), whatever section keeps it. A label capture would learn
/// holding one of their words is the person's, never an issuer's (`CaptureLessonLearner`), and a
/// lesson kept from before that rule holding one is offered to be forgotten
/// (`PersonalLessonLabelsStep`).
///
/// By the field's type or the fact it holds, and the category's part (`CategoryBehavior.Role`),
/// never by a built-in's key, so a category of one's own is read the same way.
enum HouseholdValues {
    /// The kinds of field whose values name the household.
    static let fieldTypes: Set<FieldType> = [.address, .plate, .email]

    /// The folded words of every such value (`CaptureLessonLearner.words`).
    static func words(in context: ModelContext) throws -> Set<String> {
        let templates = try TemplateStore.templatesByKey(in: context)
        var texts: [String] = []
        for asset in try context.fetch(FetchDescriptor<Asset>()) where !asset.isDeleted {
            let template = templates[asset.templateKey]
            switch template?.behavior.role {
            case .holder: texts.append(asset.name)
            case .personalDocument: texts += [DocumentNaming.holder(in: asset.name)].compactMap { $0 }
            default: break
            }
            let definition = template?.definition
            let named = (definition?.allFields ?? []).filter { fieldTypes.contains($0.type) }.map(\.key)
                + (definition?.blueprints ?? []).compactMap { $0.facts?.policyholder }
            let values = asset.values
            texts += Set(named).compactMap { values[$0]?.textValue }
        }
        return CaptureLessonLearner.words(of: texts)
    }
}
