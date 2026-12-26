import Foundation
import SwiftData

// MARK: - Lessons kept without their category (runs by itself)

/// A lesson keeps the category its paper was filed in (`IssuerLesson.categoryKey`) since database
/// version 17. One learned earlier has none, so Settings › Ce am învățat keeps its issuer without a
/// name while any lock is on (`IssuerLessons.isProtected`). This gives it the category wherever the
/// binder leaves only one answer: every section the issuer's firm is linked to, did work in or has
/// papers in, and every subscription with that provider, is of one category, and the kind of paper
/// it was learned from isn't filed in another.
///
/// Anything less certain stays as it is, behind the locks: no such section, sections of two
/// categories, or a paper or a record of the firm's whose own section can't be found. It waits for
/// the whole binder to be here (`CloudArrival`), since a section still on its way could be of
/// another category. Only what the app keeps for itself changes, so it runs without asking, as the
/// app's own step; every device comes to the same answer.
struct LessonCategoriesStep: DataRepairStep {
    static let id = DataRepairStepID.lessonCategories
    /// Never shown, since the step has no findings: the group of the other step for lessons.
    var title: String { PersonalLessonLabelsStep().title }
    var runsByItself: Bool { true }

    /// How many lessons changed.
    @discardableResult
    func migrate(in context: ModelContext) throws -> Int {
        guard CloudArrival.of(context.container).isWhole else { return 0 }
        let lessons = try context.fetch(FetchDescriptor<IssuerLesson>()).filter { !$0.isDeleted && $0.categoryKey == nil }
        guard !lessons.isEmpty else { return 0 }
        let firms = try context.fetch(FetchDescriptor<Provider>()).filter { !$0.isDeleted }
        let sections = try context.fetch(FetchDescriptor<Asset>()).filter { !$0.isDeleted }
        var changed = 0
        for record in lessons {
            guard let lesson = record.lesson,
                  let category = Self.category(of: lesson, issuerName: record.issuerName, firms: firms, sections: sections) else { continue }
            record.categoryKey = category
            changed += 1
        }
        return changed
    }

    func runByItself(in context: ModelContext) throws {
        try migrate(in: context)
    }

    /// The one category the issuer's papers can have been filed in, or nil when that isn't certain.
    private static func category(of lesson: CaptureLesson, issuerName: String, firms: [Provider], sections: [Asset]) -> String? {
        let names = Set([IssuerKey.byName(issuerName), lesson.issuer.taxID == nil ? lesson.issuer : nil].compactMap { $0 })
        func isNamed(_ name: String?) -> Bool {
            name.flatMap(IssuerKey.byName).map(names.contains) ?? false
        }

        var found: Set<String> = []
        for firm in firms {
            // The same firm by its CUI, else by its name when no CUI says otherwise.
            let sameTaxID = firm.taxID != nil && firm.taxID == lesson.issuer.taxID
            let mayBeByName = firm.taxID == nil || lesson.issuer.taxID == nil
            guard sameTaxID || (mayBeByName && isNamed(firm.name)) else { continue }
            found.formUnion((firm.assets ?? []).map(\.templateKey))
            for entry in firm.historyEntries ?? [] {
                if entry.lock == .unknownSection { return nil }
                if let section = entry.asset ?? entry.obligation?.asset { found.insert(section.templateKey) }
            }
            for paper in firm.attachments ?? [] {
                if paper.lock(among: [:]) == .unknownSection { return nil }
                found.formUnion(paper.sections.map(\.templateKey))
            }
        }
        for section in sections where isNamed(section.values[SubscriptionFields.provider]?.textValue) {
            found.insert(section.templateKey)
        }
        guard found.count == 1, let only = found.first else { return nil }
        if let own = lesson.kind.profile.templateKey, own != only { return nil }
        return only
    }
}
