import Foundation
import SwiftData

// MARK: - Codes typed into notes before the app offered to keep them

/// A note or an ordinary row under Date importante saved before the app offered to keep a code
/// typed into it as a „Cod secret” row: wherever one holds a code now (`CodePlace.holdingCodes`,
/// the rule the notice under a note reads), its section is offered to keep them, each as a sealed
/// row, the same change as the notice's (`AssetActions.keep`). Nothing was saved wrongly, so its
/// findings are suggestions (`isSuggestion`): one calm note in Urmează's "Din timp". A finding names
/// the section (a locked one only as locked, `LockedWording`), never the code, and its id holds only
/// the record's id and how many codes it holds. A note on something no section holds (a deadline
/// of the whole household or its record in Istoric, a firm) can't be kept anywhere: its finding only
/// says so. One that lost its section is left out until it has one again (`CodePlace.isLost`).
struct CodesInNotesStep: DataRepairStep {
    static let id = DataRepairStepID.codesInNotes
    var title: String { CodeKeepingWording.suggestionTitle }
    var isSuggestion: Bool { true }
    var applyTitle: String { CodeKeepingWording.suggestionApply }
    var footnote: String? { CodeKeepingWording.suggestionFootnote }
    /// Seals what it keeps: the phone's own key, as every secret row's.
    var sealer: SecretSealer = .device
    /// The notices the person put away on this phone, left out here too.
    var dismissals: CodeNoticeDismissals = .standard

    func findings(_ scan: inout DataRepairScan) throws -> [DataRepairFinding] {
        let places = try CodePlace.holdingCodes(in: scan.context).filter { !dismissals.isDismissed($0) }
        let templates = try TemplateStore.templatesByKey(in: scan.context)
        let bySection = Dictionary(grouping: places.filter { $0.section != nil }) { $0.section!.id }
        let sections = bySection.values.compactMap { $0.first?.section }.sorted { ($0.name, $0.id.uuidString) < ($1.name, $1.id.uuidString) }
        let kept = sections.map { section -> DataRepairFinding in
            let count = bySection[section.id, default: []].reduce(0) { $0 + $1.codeCount }
            let unnamed = section.isSensitive(among: templates) || !CodesInText.find(in: section.name).isEmpty
            return DataRepairFinding(
                id: "\(Self.id.rawValue):\(section.id.uuidString):\(count)",
                step: Self.id,
                message: unnamed ? CodeKeepingWording.lockedSuggestion(count: count) : CodeKeepingWording.suggestion(section: section.name, count: count),
                subject: .codesInNotes(sectionID: section.id, read: Self.read(bySection[section.id, default: []]))
            )
        }
        let nowhere = places.filter { $0.section == nil }.map { place -> DataRepairFinding in
            DataRepairFinding(
                id: "\(Self.id.rawValue):\(place.recordID.uuidString):\(place.codeCount):nowhere",
                step: Self.id,
                message: CodeKeepingWording.nowhereSuggestion(of: place.nameOutside, count: place.codeCount),
                subject: .codeWithoutSection(recordID: place.recordID),
                isFixable: false
            )
        }
        return kept + nowhere
    }

    func apply(_ findings: [DataRepairFinding], in context: ModelContext, calendar: Calendar) throws {
        let approved = Dictionary(findings.compactMap { finding -> (UUID, Int)? in
            guard case .codesInNotes(let id, let read) = finding.subject else { return nil }
            return (id, read)
        }, uniquingKeysWith: { first, _ in first })
        // Read again: a section whose places read otherwise than when it was offered changes
        // nothing, and is worked out again by the next scan.
        let places = try CodePlace.holdingCodes(in: context).filter { !dismissals.isDismissed($0) }
        let bySection = Dictionary(grouping: places.filter { $0.section != nil }) { $0.section!.id }
        for (id, read) in approved {
            guard let held = bySection[id], Self.read(held) == read else { continue }
            for place in held {
                guard let section = place.section, let offer = place.offer else { continue }
                try AssetActions.keep(place, in: section, offer: offer, sealer: sealer)
            }
        }
    }
}

extension CodesInNotesStep {
    /// What a section's places read when they were offered, as a number kept only in memory with
    /// the finding (never the text, never stored).
    static func read(_ places: [CodePlace]) -> Int {
        var hasher = Hasher()
        for place in places {
            hasher.combine(place.recordID)
            hasher.combine(place.reading)
        }
        return hasher.finalize()
    }
}

extension CodePlace {
    /// What a place no section holds is called in a finding: a deadline's title, a firm's name; a
    /// record's by its deadline, when that is the household's, never by its own title (a note's is
    /// its first line, which may be the code); nothing when the name holds a code itself.
    var nameOutside: String? {
        let name: String? = switch self {
        case .deadlineNote(let obligation): obligation.title
        case .firmNote(let provider): provider.name
        case .recordNote(let entry): entry.obligation.flatMap { $0.isTheHouseholds ? $0.title : nil }
        case .sectionNote, .row: nil
        }
        guard let name, CodesInText.find(in: name).isEmpty else { return nil }
        return name
    }
}
