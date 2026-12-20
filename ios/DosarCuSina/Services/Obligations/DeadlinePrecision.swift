import Foundation
import SwiftData

/// How exactly a deadline's day is known, found once for every screen and surface: what its
/// blueprint declares (`ObligationBlueprint.duePrecision`), from its section's category (a household
/// deadline's from `HouseholdRules`); a day for a deadline of one's own. Never decided from its key.
extension Obligation {
    /// The precision its blueprint declares, read in `template`, its section's category.
    func duePrecision(template: TemplateDefinition?) -> DuePrecision {
        guard let key = blueprintKey else { return .day }
        let blueprints = (template?.blueprints ?? []) + HouseholdRules.blueprints
        return blueprints.first { $0.key == key }?.duePrecision ?? .day
    }

    /// The precision its blueprint declares, its category read from the context it lives in.
    var duePrecision: DuePrecision {
        guard blueprintKey != nil else { return .day }
        guard let templateKey = asset?.templateKey, let context = modelContext else { return duePrecision(template: nil) }
        let descriptor = FetchDescriptor<CategoryTemplate>(predicate: #Predicate { $0.key == templateKey })
        let template = CategoryTemplate.oncePerKey((try? context.fetch(descriptor)) ?? []).first
        return duePrecision(template: template?.definition)
    }

    /// Its due day with how exactly it is known: what every screen writes it from.
    var due: DueDate { DueDate(dueDay, precision: duePrecision) }

    /// Its due day with the precision read in `template`, its section's category.
    func due(template: TemplateDefinition?) -> DueDate { DueDate(dueDay, precision: duePrecision(template: template)) }
}
