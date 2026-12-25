import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// A code typed into ordinary text, kept as a „Cod secret” row of its section
/// (`AssetActions.keepCodes(from:shown:)`): out of the text, sealed, in one undoable step; nowhere to go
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
        let receipt = try actions.keepCodes(from: .sectionNote(house), shown: CodePlace.sectionNote(house).reading)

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
        try actions.keepCodes(from: .row(house, rowID: named.id), shown: CodePlace.row(house, rowID: named.id).reading)
        let kept = try #require(house.customFacts.first { $0.id == named.id })
        #expect(kept.isSecret && kept.label == "Cod alarmă")
        #expect(try sealer.open(kept.value) == "4321")

        try actions.keepCodes(from: .row(house, rowID: inside.id), shown: CodePlace.row(house, rowID: inside.id).reading)
        #expect(house.customFacts.map(\.label) == ["Cod alarmă", "Router", "Parola admin"], "The new row stands under the one it came from")
        #expect(house.customFacts[1].value == "Sus, parola admin: \(CodeKeepingWording.leftInText)")
        #expect(CodePlace.row(house, rowID: inside.id).offer == nil, "Nothing more to offer")
        #expect(try sealer.open(house.customFacts[2].value) == "Exemplu#1")
    }

    @Test func aRowNamedAsACodesThatHoldsADayAnAmountOrAPhoneNumberIsntOffered() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        for value in ["12.05.2027", "1500 de lei", "0700 000 000"] {
            let named = CustomFact(label: "Alarmă", value: value)
            try actions.setCustomFacts(house, [named])
            #expect(CodePlace.row(house, rowID: named.id).offer == nil, "\(value)")
        }
        #expect(CustomFact.looksLikeCode("Alarmă"), "Whether a new row starts as a secret goes by its name alone")
    }

    @Test func aDeadlinesAndARecordsNoteKeepTheirCodeInTheirSection() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        let deadline = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
            .create(title: "Revizie centrală", kind: .maintenance, dueDay: CalendarDay("2027-03-01"), for: house, notes: "PIN centrală 0000")
        let note = try HistoryActions(context: context, now: { noon("2026-12-23") }).addNote(on: house, "Interfon: 5555\nSună de două ori.").value

        try actions.keepCodes(from: .deadlineNote(deadline), shown: CodePlace.deadlineNote(deadline).reading)
        try actions.keepCodes(from: .recordNote(note), shown: CodePlace.recordNote(note).reading)

        #expect(deadline.notes == "PIN centrală \(CodeKeepingWording.leftInText)")
        #expect(note.note == "Interfon: \(CodeKeepingWording.leftInText)\nSună de două ori.")
        #expect(note.title == "Interfon: \(CodeKeepingWording.leftInText)", "A note's title, its first line, loses the code too")
        #expect(house.customFacts.map(\.label) == ["PIN centrală", "Interfon"])
        #expect(try house.customFacts.map { try sealer.open($0.value) } == ["0000", "5555"])
    }

    @Test func aTextChangedSinceItWasShownChangesNothing() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        house.notes = "PIN: 0000"
        try context.save()
        let shown = CodePlace.sectionNote(house).reading

        // Changed meanwhile, here or on another phone: another code, the same code elsewhere.
        house.notes = "PIN: 0000\nPUK: 12345678"
        try context.save()
        #expect(throws: CodeKeepingError.changedSinceShown) {
            try actions.keepCodes(from: .sectionNote(house), shown: shown)
        }
        #expect(house.notes == "PIN: 0000\nPUK: 12345678")
        #expect(house.customFacts.isEmpty)

        // A row turned secret since its notice was shown is left as it is.
        let row = CustomFact(label: "Cod alarmă", value: "4321")
        try actions.setCustomFacts(house, [row])
        let rowShown = CodePlace.row(house, rowID: row.id).reading
        try actions.setCustomFacts(house, [CustomFact(id: row.id, label: "Cod alarmă", value: "4321", isSecret: true)])
        #expect(throws: CodeKeepingError.changedSinceShown) {
            try actions.keepCodes(from: .row(house, rowID: row.id), shown: rowShown)
        }
    }

    @Test func aRowsNameNeverHoldsAnyPartOfItsCode() throws {
        let context = try makeContext()
        let sealer = SecretSealer.ephemeral()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: sealer)
        let house = try home(actions, in: context)
        house.notes = "Parola 1234 Wi-Fi: 5678\nPIN2: 0000"
        try context.save()
        let receipt = try actions.keepCodes(from: .sectionNote(house), shown: CodePlace.sectionNote(house).reading)
        #expect(house.customFacts.map(\.label) == ["Parola", "Wi-Fi", "PIN"])
        for row in house.customFacts {
            let hasDigit = row.label.contains(where: \.isNumber)
            #expect(!hasDigit, "\(row.label): no digit of a code in a name that shows")
        }
        #expect(try house.customFacts.map { try sealer.open($0.value) } == ["1234", "5678", "0000"])
        try receipt.undo()
        #expect(house.notes == "Parola 1234 Wi-Fi: 5678\nPIN2: 0000")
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
            #expect(throws: CodeKeepingError.nowhere) { try actions.keepCodes(from: place, shown: place.reading) }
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

        let step = CodesInNotesStep(sealer: sealer, dismissals: Self.freshDismissals())
        #expect(step.isSuggestion)
        var scan = DataRepairScan(context: context, calendar: .bucharest)
        let findings = try step.findings(&scan)
        #expect(findings.count == 2)
        for finding in findings {
            // Not „0000”: a random id may hold it.
            for code in ["12345678", "Exemplu2024"] {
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

    @Test func whatLostItsSectionIsntTheHouseholdsAndWaitsUntilItHasOne() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        let deadline = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
            .create(title: "Revizie centrală", kind: .maintenance, dueDay: CalendarDay("2027-03-01"), for: house, notes: "PIN centrală 0000")
        let note = try HistoryActions(context: context, now: { noon("2026-12-23") }).addNote(on: house, "Interfon: 5555").value
        let id = house.id
        // Another device deletes the section: on the context, outside the app's steps.
        context.delete(house)
        try context.save()
        try #require(deadline.asset == nil && deadline.assetID == id && note.assetID == id)

        for place in [CodePlace.deadlineNote(deadline), .recordNote(note)] {
            #expect(place.offer == nil, "The notice says nothing, by the same answer")
            #expect(throws: CodeKeepingError.nothingToKeep) { try actions.keepCodes(from: place, shown: place.reading) }
        }
        let step = CodesInNotesStep(sealer: .ephemeral(), dismissals: Self.freshDismissals())
        var scan = DataRepairScan(context: context, calendar: .bucharest)
        #expect(try step.findings(&scan).isEmpty)

        // Kept again in a section, both are offered there.
        let kept = try home(actions, in: context, name: "Recuperate")
        deadline.asset = kept
        note.asset = kept
        try UnitOfWork.save(context)
        var again = DataRepairScan(context: context, calendar: .bucharest)
        let finding = try #require(try step.findings(&again).first)
        #expect(finding.isFixable && finding.message.contains("Recuperate"))
    }

    @Test func aRecordIsReadByItsDeadlineWhereItHasNoSectionOfItsOwn() throws {
        let context = try makeContext()
        let obligations = ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") })
        let tax = try obligations.create(title: "Impozit locuință", kind: .tax, dueDay: CalendarDay("2027-03-31"), for: nil)
        let paid = try obligations.complete(tax, note: "Parola ghișeul online: Exemplu2024").value
        let step = CodesInNotesStep(sealer: .ephemeral(), dismissals: Self.freshDismissals())
        var scan = DataRepairScan(context: context, calendar: .bucharest)
        let finding = try #require(try step.findings(&scan).first)
        #expect(!finding.isFixable && finding.message.contains("„Impozit locuință”"), "Named by its deadline, so it can be found")

        tax.title = "Impozit, PIN 4321"
        #expect(CodePlace.recordNote(paid).nameOutside == nil, "Never by a name that holds a code")

        let house = try home(AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral()), in: context)
        tax.asset = house
        #expect(CodePlace.recordNote(paid).section === house, "Its deadline's section keeps it")
    }

    @Test func theSuggestionFollowsWhatWasKeptPutAwayOrTakenBack() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        house.notes = "PIN: 0000"
        try context.save()
        let ledger = DataRepairLedger(defaults: try #require(UserDefaults(suiteName: "codes-kept-\(UUID().uuidString)")))
        let center = DataRepairCenter(ledger: ledger)
        try center.refresh(in: context, announce: false)
        #expect(center.suggestions.map(\.step) == [.codesInNotes])
        let waiting = DataRepairFinding(id: "x", step: .codesInNotes, message: "x", subject: .codeWithoutSection(recordID: UUID()))
        center.announcement = [waiting]

        let receipt = try actions.keepCodes(from: .sectionNote(house), shown: CodePlace.sectionNote(house).reading)
        try center.refreshSuggestions(of: .codesInNotes, in: context)
        #expect(center.suggestions.isEmpty, "Urmează's note goes at once")
        #expect(center.announcement == [waiting], "What the prompt has to say stays")

        try receipt.undo()
        try center.refreshSuggestions(of: .codesInNotes, in: context)
        #expect(center.suggestions.map(\.step) == [.codesInNotes], "Taken back, it is offered again")

        CodeNoticeDismissals.standard.dismiss(.sectionNote(house))
        try center.refreshSuggestions(of: .codesInNotes, in: context)
        #expect(center.suggestions.isEmpty)
    }

    private static func freshDismissals() -> CodeNoticeDismissals {
        let name = "CodesKeptAsSecretsTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defaults.removePersistentDomain(forName: name)
        return CodeNoticeDismissals(defaults: defaults)
    }

    @Test func aNoticePutAwayStaysAwayUntilItsRecordChanges() throws {
        let context = try makeContext()
        var clock = noon("2026-12-23")
        let actions = AssetActions(context: context, calendar: .bucharest, now: { clock }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        try actions.setCustomFacts(house, [CustomFact(label: "Notă", value: "Parola: Exemplu2024")])
        let place = CodePlace.row(house, rowID: try #require(house.customFacts.first).id)
        let dismissals = Self.freshDismissals()

        dismissals.dismiss(place)
        #expect(dismissals.isDismissed(place))
        let step = CodesInNotesStep(sealer: .ephemeral(), dismissals: dismissals)
        var scan = DataRepairScan(context: context, calendar: .bucharest)
        #expect(try step.findings(&scan).isEmpty, "Put away here, it isn't suggested either")
        let kept = dismissals.defaults.stringArray(forKey: "codeNotices.dismissed") ?? []
        #expect(kept.allSatisfy { !$0.contains("Exemplu2024") && !$0.contains("Parola") }, "Only ids and a time are kept")

        clock = noon("2026-12-24")
        try actions.setCustomFacts(house, [CustomFact(id: try #require(house.customFacts.first).id, label: "Notă", value: "Parola: Exemplu2025")])
        #expect(!dismissals.isDismissed(place), "A change to the record brings it back")
    }

    @Test func theNoticeSaysWhatItFoundByItsNamesNeverItsValues() {
        let one = CodeKeepingWording.notice(for: .inText(CodesInText.find(in: "Parola Wi-Fi: Soare2024")), inRow: false)
        #expect(one.title == "Nota pare să aibă un cod: „Parola Wi-Fi”.")
        #expect(one.keep == "Păstrează-l ca cod secret")
        #expect(one.notACode == "Nu e un cod")
        #expect(one.nowhere == "Aici nu-l pot păstra ca secret: codurile secrete stau în Date importante, într-o secțiune.")
        #expect(String(localized: one.kept) == "Am păstrat „Parola Wi-Fi” ca cod secret, în Date importante.")

        let two = CodeKeepingWording.notice(for: .inText(CodesInText.find(in: "PUK: 12345678\nPIN: 0000")), inRow: false)
        #expect(two.title == "Nota pare să aibă 2 coduri: „PUK” și „PIN”.")
        #expect(two.keep == "Păstrează-le ca coduri secrete")
        #expect(two.notACode == "Nu sunt coduri")
        #expect(String(localized: two.kept) == "Am păstrat „PUK” și „PIN” ca coduri secrete, în Date importante.")

        let inRow = CodeKeepingWording.notice(for: .inText(CodesInText.find(in: "Sus, parola admin: Exemplu#1")), inRow: true)
        #expect(inRow.title == "Rândul pare să aibă un cod: „Parola admin”.")
        let wholeRow = CodeKeepingWording.notice(for: .wholeRow(label: "Cod alarmă"), inRow: true)
        #expect(wholeRow.title == "Rândul pare un cod.")
        #expect(wholeRow.keep == "Fă-l cod secret")
        #expect(String(localized: wholeRow.kept) == "Am păstrat „Cod alarmă” ca cod secret, în Date importante.")

        for words in [one, two, inRow, wholeRow] {
            for said in [words.title, words.keep, words.nowhere, words.notACode, String(localized: words.kept)] {
                for code in ["Soare2024", "12345678", "0000", "Exemplu#1"] {
                    #expect(!said.contains(code), "\(said): a code's value is never said")
                }
            }
        }
    }

    @Test func theSuggestionCountsCodesWhereverTheyStandAndALockedSectionsNeverNamesIt() {
        #expect(CodeKeepingWording.suggestion(section: "Casa din exemplu", count: 2) == "„Casa din exemplu”: 2 coduri de păstrat ca secrete",
                "Two codes may stand in one note, or in a row: counted by the codes alone")
        #expect(CodeKeepingWording.lockedSuggestion(count: 1) == "Secțiune protejată: un cod de păstrat ca secret")
        #expect(CodeKeepingWording.nowhereSuggestion(of: "Impozit locuință", count: 1)
                == "„Impozit locuință”: un cod într-o notă. Scoate-l din notă: aici nu poate fi păstrat ca secret.")
        #expect(CodeKeepingWording.nowhereSuggestion(of: nil, count: 2)
                == "2 coduri într-o notă. Scoate-le din notă: aici nu pot fi păstrate ca secrete.", "One note, its codes counted in it")
        #expect(CodeKeepingWording.nowhereSuggestion(of: nil, count: 1).hasPrefix("Un cod"), "On its own, it starts with a capital")
    }

    @Test func aNoteHoldingACodeKeepsDateImportanteOnThePageUntilItIsPutAway() throws {
        let context = try makeContext()
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-23") }, sealer: .ephemeral())
        let house = try home(actions, in: context)
        let templates = try context.fetch(FetchDescriptor<CategoryTemplate>())
        let definition = try #require(templates.first { $0.key == house.templateKey }).definition
        try #require(definition.pockets.contains(.keyFacts))
        func layout() -> SectionPageLayout {
            PocketContents(asset: house, definition: definition, templates: templates, providers: [])
                .layout(pockets: definition.pockets, folds: true)
        }
        #expect(!layout().shown.contains(.listed(.keyFacts)), "Nothing in it, folded into „Adaugă…”")

        house.notes = "Parola Wi-Fi: Soare2024"
        try context.save()
        #expect(layout().shown.contains(.listed(.keyFacts)), "The notice alone keeps the card, where the code would land")

        CodeNoticeDismissals.standard.dismiss(.sectionNote(house))
        #expect(!layout().shown.contains(.listed(.keyFacts)), "„Nu e un cod” folds it away again")
        #expect(layout().additions.contains(.keyFact))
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
