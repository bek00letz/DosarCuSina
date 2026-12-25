import Foundation
import SwiftData

/// Where a code typed into ordinary text can stand: a note of a section, a deadline, a record in
/// Istoric or a firm, or an ordinary row under Date importante. What it holds is read by one rule
/// (`CodesInText`, a row's name by `CustomFact.looksLikeCode`), and kept as a „Cod secret” row of
/// its section by `AssetActions.keepCodes(from:shown:)`.
@MainActor
public enum CodePlace {
    case sectionNote(Asset)
    case deadlineNote(Obligation)
    case recordNote(HistoryEntry)
    case firmNote(Provider)
    /// A row under Date importante of the section, by its id.
    case row(Asset, rowID: UUID)

    /// What the place holds now that could be kept as a code.
    public enum Offer: Equatable, Sendable {
        /// Codes inside its text, each with the row it would make.
        case inText([CodesInText.Found])
        /// A row named as a code's („Parolă Wi-Fi”) that isn't kept as one: the whole row becomes one.
        case wholeRow(label: String)
    }

    /// Whether it is on an example, where nothing of the person's is kept.
    var isExample: Bool {
        switch self {
        case .sectionNote(let asset), .row(let asset, _): asset.isExample
        case .deadlineNote(let obligation): obligation.isExample
        case .recordNote(let entry): entry.isExample
        case .firmNote(let provider): provider.isExample
        }
    }

    /// The section a code found here is kept in, a record's by its deadline when it has none of its
    /// own (as its lock is read, `HistoryEntry.lock`); nil where there is none (a deadline of the
    /// whole household or its record, a firm), where nothing can be kept and the screen only says so.
    public var section: Asset? {
        switch self {
        case .sectionNote(let asset), .row(let asset, _): asset
        case .deadlineNote(let obligation): obligation.asset
        case .recordNote(let entry): entry.asset ?? (entry.assetID == nil ? entry.obligation?.asset : nil)
        case .firmNote: nil
        }
    }

    /// Whether it is on a deadline or a record whose section can't be found (another device deleted
    /// it, its id still naming it): by the same answer as its lock (`Obligation.lock`,
    /// `HistoryEntry.lock`). It isn't the household's, so nothing is offered until it has a section.
    var isLost: Bool {
        switch self {
        case .deadlineNote(let obligation): obligation.lock == .unknownSection
        case .recordNote(let entry): entry.lock == .unknownSection
        case .sectionNote, .row, .firmNote: false
        }
    }

    /// What it holds now, nil when nothing: the one answer the notice, the repair list and the
    /// action read. A secret row, one named as a code's that holds a day, an amount or a phone
    /// number, text with no code in it, or one that lost its section (`isLost`) offers nothing.
    public var offer: Offer? {
        guard !isLost else { return nil }
        if case .row(let asset, let id) = self {
            guard let row = asset.customFacts.first(where: { $0.id == id }), !row.isSecret,
                  !row.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            if CustomFact.looksLikeCode(row.label), CodesInText.canBeACode(row.value) { return .wholeRow(label: row.label) }
        }
        let found = text.map(CodesInText.find(in:)) ?? []
        return found.isEmpty ? nil : .inText(found)
    }

    /// What the place reads now, as an offer was worked out from: its text, and a row's name and
    /// whether it is secret. A step taken from an offer changes nothing once the place reads
    /// otherwise (`AssetActions.keepCodes(from:shown:)`), changed on this phone or another.
    public struct Reading: Hashable, Sendable {
        let text: String?
        let rowName: String?
        let rowIsSecret: Bool?
    }

    /// What it reads now.
    public var reading: Reading {
        guard case .row(let asset, let id) = self else { return Reading(text: text, rowName: nil, rowIsSecret: nil) }
        let row = asset.customFacts.first { $0.id == id }
        return Reading(text: row?.value, rowName: row?.label, rowIsSecret: row?.isSecret)
    }

    /// The text read for codes.
    var text: String? {
        switch self {
        case .sectionNote(let asset): asset.notes
        case .deadlineNote(let obligation): obligation.notes
        case .recordNote(let entry): entry.note
        case .firmNote(let provider): provider.notes
        case .row(let asset, let id): asset.customFacts.first { $0.id == id }?.value
        }
    }
}

extension CodePlace {
    /// Every place of the binder that holds a code now, examples left out: each section's note and
    /// ordinary rows, each deadline's and record's note, each firm's.
    static func holdingCodes(in context: ModelContext) throws -> [CodePlace] {
        let assets = try context.fetch(FetchDescriptor<Asset>()).filter { !$0.isExample && !$0.isDeleted }
        var places: [CodePlace] = []
        for asset in assets {
            places.append(.sectionNote(asset))
            places += asset.customFacts.map { CodePlace.row(asset, rowID: $0.id) }
        }
        places += try context.fetch(FetchDescriptor<Obligation>()).filter { !$0.isExample && !$0.isDeleted }.map { CodePlace.deadlineNote($0) }
        places += try context.fetch(FetchDescriptor<HistoryEntry>()).filter { !$0.isExample && !$0.isDeleted }.map { CodePlace.recordNote($0) }
        places += try context.fetch(FetchDescriptor<Provider>()).filter { !$0.isExample && !$0.isDeleted }.map { CodePlace.firmNote($0) }
        return places.filter { $0.offer != nil }
    }

    /// How many codes it holds now.
    var codeCount: Int {
        switch offer {
        case .inText(let found): found.count
        case .wholeRow: 1
        case nil: 0
        }
    }

    /// The id of the record it is on, for a finding's id: never anything of the code.
    var recordID: UUID {
        switch self {
        case .sectionNote(let asset), .row(let asset, _): asset.id
        case .deadlineNote(let obligation): obligation.id
        case .recordNote(let entry): entry.id
        case .firmNote(let provider): provider.id
        }
    }
}

/// Why a code wasn't kept.
public enum CodeKeepingError: Error, Equatable {
    /// The place has no section to keep a code in (a deadline of the whole household, a firm).
    case nowhere
    /// It holds no code now, or its section can't be found.
    case nothingToKeep
    /// It reads otherwise than when it was shown (changed meanwhile, on this phone or another):
    /// nothing changes, and what it holds is worked out again.
    case changedSinceShown
}

extension AssetActions {
    /// Keeps what `place` holds as „Cod secret” rows under its section's Date importante, sealed,
    /// in one undoable step: each code found in the text becomes a row named in the text's words,
    /// and leaves the text, a short mark (`CodeKeepingWording.leftInText`) where it stood; a row
    /// named as a code's becomes a secret row itself. What the place holds is read again as the step
    /// opens: when it no longer reads as it did when its offer was shown (`shown`, the place's
    /// `reading` then), nothing changes (`changedSinceShown`). A record of Istoric that is a note
    /// takes its title from its text again, which may have held the code.
    @discardableResult
    public func keepCodes(from place: CodePlace, shown: CodePlace.Reading) throws -> UndoReceipt {
        guard place.reading == shown else { throw CodeKeepingError.changedSinceShown }
        guard let offer = place.offer else { throw CodeKeepingError.nothingToKeep }
        guard let section = place.section else { throw CodeKeepingError.nowhere }
        // Every question first, before anything is written (`StepQuestion`).
        _ = try ExampleOwnership.requireReal(section)
        return try UnitOfWork.performUndoable(in: context, now: now()) {
            try Self.keep(place, in: section, offer: offer, sealer: sealer)
            try UnitOfWork.save(context, now: now())
        }.receipt
    }

    /// The change itself, without saving: for `keepCodes(from:shown:)` and the suggestion of notes saved
    /// earlier (`CodesInNotesStep`), which saves in its own unit.
    static func keep(_ place: CodePlace, in section: Asset, offer: CodePlace.Offer, sealer: SecretSealer) throws {
        var rows = section.customFacts
        switch offer {
        case .wholeRow:
            guard case .row(_, let id) = place, let index = rows.firstIndex(where: { $0.id == id }) else {
                throw CodeKeepingError.nothingToKeep
            }
            rows[index].isSecret = true
            rows[index].isSensitive = true
        case .inText:
            // Found again in the very text it changes, whose ranges they are.
            let source = place.text ?? ""
            let found = CodesInText.find(in: source)
            guard !found.isEmpty else { throw CodeKeepingError.nothingToKeep }
            let kept = found.map { CustomFact(label: $0.label, value: $0.value, isSecret: true) }
            let left = Self.text(source, without: found)
            switch place {
            case .row(_, let id):
                guard let index = rows.firstIndex(where: { $0.id == id }) else { throw CodeKeepingError.nothingToKeep }
                rows[index].value = left
                rows.insert(contentsOf: kept, at: index + 1)
            case .sectionNote(let asset):
                asset.notes = left
                rows += kept
            case .deadlineNote(let obligation):
                obligation.notes = left
                rows += kept
            case .recordNote(let entry):
                entry.note = left
                if entry.kind == .note, let title = HistoryActions.noteTitle(left) { entry.title = title }
                rows += kept
            case .firmNote:
                throw CodeKeepingError.nowhere
            }
        }
        section.customFacts = try SecretFields.sealingFacts(rows, sealer: sealer)
    }

    /// `text` with each code's value put in its mark, from the last to the first so the earlier
    /// ranges still hold.
    static func text(_ text: String, without found: [CodesInText.Found]) -> String {
        var text = text
        for code in found.sorted(by: { $0.valueRange.lowerBound > $1.valueRange.lowerBound }) {
            text.replaceSubrange(code.valueRange, with: CodeKeepingWording.leftInText)
        }
        return text
    }
}
