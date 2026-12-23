import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// A code typed into ordinary text, kept as a „Cod secret” row of its section
/// (`AssetActions.keepCodes(from:)`): out of the text, sealed, in one undoable step; nowhere to go
/// on what no section holds; and the suggestion for notes saved before (`CodesInNotesStep`), which
/// names the section and never the code. Placeholder data only: every code here is made up.
@MainActor
@Suite("Codes kept as secrets")
struct CodesKeptAsSecretsTests {
    private func home(_ actions: AssetActions, in context: ModelContext, name: String = "Casa din exemplu") throws -> Asset {
        try actions.create(name: name, template: try #require(try TemplateStore(context: context).template(forKey: BuiltInTemplates.Key.other)), values: FieldValues())
    }

    @Test func aSectionsNoteGivesItsCodeToASealedRow() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        house.notes = "Parola Wi-Fi: Soare2024\nCheia e la vecini."
        try context.save()

        #expect(CodePlace.sectionNote(house).offer == .inText(CodesInText.find(in: house.notes ?? "")))
        let receipt = try actions.keepCodes(from: .sectionNote(house))

        #expect(house.notes == "Parola Wi-Fi: \(CodeKeepingWording.leftInText)\nCheia e la vecini.", "Only the code leaves the note")
        let row = try #require(house.customFacts.first)
        #expect(row.label == "Parola Wi-Fi" && row.isSecret && row.isSensitive)
        #expect(SecretSealer.isSealed(row.value), "The row holds only sealed text")
        #expect(try sealer.open(row.value) == "Soare2024")
        #expect(CodePlace.sectionNote(house).offer == nil, "Nothing more to offer")

        try receipt.undo()
        #expect(house.notes == "Parola Wi-Fi: Soare2024\nCheia e la vecini.", "Undo puts the note back")
        #expect(house.customFacts.isEmpty, "and takes the row away")
    }

    @Test func aRowNamedAsACodesBecomesSecretAndARowsValueGivesItsCode() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        let named = CustomFact(label: "Cod alarmă", value: "4321")
        let inside = CustomFact(label: "Router", value: "Sus, parola admin: Exemplu#1")
        try actions.setCustomFacts(house, [named, inside])

        #expect(CodePlace.row(house, rowID: named.id).offer == .wholeRow(label: "Cod alarmă"))
        try actions.keepCodes(from: .row(house, rowID: named.id))
        let kept = try #require(house.customFacts.first { $0.id == named.id })
        #expect(kept.isSecret && kept.label == "Cod alarmă")
        #expect(try sealer.open(kept.value) == "4321")

        try actions.keepCodes(from: .row(house, rowID: inside.id))
        #expect(house.customFacts.map(\.label) == ["Cod alarmă", "Router", "Parola admin"], "The new row stands under the one it came from")
        #expect(house.customFacts[1].value == "Sus, parola admin: \(CodeKeepingWording.leftInText)")
        #expect(try sealer.open(house.customFacts[2].value) == "Exemplu#1")
    }

    @Test func aDeadlinesAndARecordsNoteKeepTheirCodeInTheirSection() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        let deadline = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
            .create(title: "Revizie centrală", kind: .maintenance, dueDay: CalendarDay("2027-03-01"), for: house, notes: "PIN centrală 0000")
        let note = try HistoryActions(context: context, now: { noon("2026-12-23") }).addNote(on: house, "Interfon: 5555\nSună de două ori.").value

        try actions.keepCodes(from: .deadlineNote(deadline))
        try actions.keepCodes(from: .recordNote(note))

        #expect(deadline.notes == "PIN centrală \(CodeKeepingWording.leftInText)")
        #expect(note.note == "Interfon: \(CodeKeepingWording.leftInText)\nSună de două ori.")
        #expect(note.title == "Interfon: \(CodeKeepingWording.leftInText)", "A note's title, its first line, loses the code too")
        #expect(house.customFacts.map(\.label) == ["PIN centrală", "Interfon"])
        #expect(try house.customFacts.map { try sealer.open($0.value) } == ["0000", "5555"])
    }

    @Test func whatNoSectionHoldsHasNowhereToKeepACodeAndChangesNothing() throws {
        let context = try makeContext()
        let household = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
            .create(title: "Impozit locuință", kind: .tax, dueDay: CalendarDay("2027-03-31"), for: nil, notes: "Parola ghișeul online: Exemplu2024")
        let firm = try ProviderActions(context: context).create(name: "Service exemplu", trades: [.mechanic], notes: "PIN portal 0000")
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())

        for place in [CodePlace.deadlineNote(household), .firmNote(firm)] {
            #expect(place.offer != nil, "It is still found, for the notice to say so")
            #expect(place.section == nil)
            #expect(throws: CodeKeepingError.nowhere) { try actions.keepCodes(from: place) }
        }
        #expect(household.notes == "Parola ghișeul online: Exemplu2024")
        #expect(firm.notes == "PIN portal 0000")
    }

    @Test func notesSavedBeforeAreASuggestionThatNamesTheSectionNeverTheCode() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        house.notes = "PUK: 12345678\nPIN: 0000"
        _ = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
            .create(title: "Impozit locuință", kind: .tax, dueDay: CalendarDay("2027-03-31"), for: nil, notes: "Parola: Exemplu2024")
        try context.save()

        let step = CodesInNotesStep(sealer: sealer)
        #expect(step.isSuggestion)
        var scan = DataRepairScan(context: context, calendar: .bucharest)
        let findings = try step.findings(&scan)
        #expect(findings.count == 2)
        for finding in findings {
            for code in ["12345678", "0000", "Exemplu2024"] {
                #expect(!finding.message.contains(code) && !finding.id.contains(code), "A finding never says the code")
            }
        }
        let fixable = try #require(findings.first { $0.isFixable })
        #expect(fixable.message.contains("Casa din exemplu"))
        #expect(findings.contains { !$0.isFixable && $0.message.contains("Impozit locuință") })

        try step.apply([fixable], in: context, calendar: .bucharest)
        #expect(house.customFacts.map(\.label) == ["PUK", "PIN"])
        #expect(try house.customFacts.map { try sealer.open($0.value) } == ["12345678", "0000"])
        var again = DataRepairScan(context: context, calendar: .bucharest)
        #expect(try step.findings(&again).allSatisfy { !$0.isFixable }, "Only what has nowhere to go is left")
    }

    @Test func examplesAreLeftOut() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        house.notes = "PIN: 0000"
        house.isExample = true
        try context.save()
        #expect(try CodePlace.holdingCodes(in: context).isEmpty)
    }
}
