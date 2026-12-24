import Foundation
import Testing
@testable import DosarCuSina

/// A draft kept before an update still opens after it: one of each form, as the first version
/// that kept drafts wrote it. Never edit these to make a change pass: a value a form gains is read
/// with a default (`KeyedDecodingContainer.kept`), so what the person typed isn't lost.
@MainActor
@Suite("Drafts from before an update")
struct OldDraftsTests {
    private let id = UUID()

    /// `value` as the first version's file for `form`, read as this build reads it.
    private func opened<Value: FormDraftValue>(_ form: FormDrafts.Form, _ value: String, as type: Value.Type) throws -> FormDrafts.Saved<Value> {
        let drafts = FormDrafts(directory: URL.temporaryDirectory.appending(path: "old-drafts-\(UUID().uuidString)", directoryHint: .isDirectory))
        defer { drafts.removeAll() }
        try FileManager.default.createDirectory(at: drafts.directory, withIntermediateDirectories: true)
        let file = #"{"changedAt":"2026-12-22T12:31:00Z","leftOutCode":true,"startedAt":"2026-12-21T12:30:00Z","value":\#(value),"version":1}"#
        try Data(file.utf8).write(to: drafts.directory.appending(path: "\(form.rawValue)-\(id.uuidString.lowercased()).json"))
        let key = FormDrafts.Key(form, id)
        #expect(drafts.keys() == [key])
        #expect(FormDraft(key, store: drafts).waiting != nil, "The form offers it")
        return try #require(drafts.read(key, as: type).value)
    }

    @Test("A section's „Editează”")
    func sectionEdit() throws {
        let saved = try opened(.sectionEdit, #"""
        {"name":"VW Golf 2018","notes":"Cheia de rezervă e acasă",
         "start":{"name":"VW Golf","notes":"Cheia","values":{"vehicle.plate":{"type":"text","value":"B-123-ABC"}}},
         "values":{"a":{"type":"number","value":90000},"b":{"amount":"450.5","currency":"RON","type":"money"},
                   "c":{"type":"date","value":"2027-05-14"},"d":{"type":"bool","value":true},
                   "e":{"type":"choices","value":["x","y"]},"vehicle.plate":{"type":"text","value":"B-123-ABC"}}}
        """#, as: SectionEditDraft.self)
        #expect(saved.leftOutCode)
        #expect(saved.startedAt == MachineText.moment("2026-12-21T12:30:00Z"))
        #expect(saved.changedAt == MachineText.moment("2026-12-22T12:31:00Z"))
        let draft = saved.value
        #expect(draft.name == "VW Golf 2018" && draft.notes == "Cheia de rezervă e acasă")
        #expect(draft.values.storage == [
            "a": .number(90_000), "b": .money(Money(Decimal(string: "450.5")!, currency: "RON")), "c": .date(CalendarDay("2027-05-14")),
            "d": .bool(true), "e": .choices(["x", "y"]), "vehicle.plate": .text("B-123-ABC"),
        ])
        #expect(draft.start == AssetActions.SectionEditStart(name: "VW Golf", values: FieldValues(["vehicle.plate": .text("B-123-ABC")]), notes: "Cheia"))
    }

    @Test("A document's „Editează”, with no note at its start")
    func documentEdit() throws {
        let draft = try opened(.documentEdit, #"""
        {"name":"Pașaport","notes":"","start":{"name":"Pașaport","values":{}},"values":{"document.type":{"type":"text","value":"x"}}}
        """#, as: SectionEditDraft.self).value
        #expect(draft.start.notes == nil && draft.start.values.isEmpty)
        #expect(draft.values.storage == ["document.type": .text("x")])
    }

    @Test("A deadline's „Editează”")
    func deadlineEdit() throws {
        let draft = try opened(.deadlineEdit, #"""
        {"edit":{"closesWhenDone":false,"dueDay":"2027-01-31","importance":"money","isPersonsOwn":true,
                 "recurrence":{"anchor":"dueDate","every":1,"type":"interval","unit":"month"},"reminderMinuteOfDay":540,
                 "reminders":{"consequence":"financial","followUpAfterLapse":true,"graceDays":0,"leadDays":[7,1]},"title":"Chirie"},
         "start":{"closesWhenDone":false,"dueDay":"2027-01-15","isPersonsOwn":false,"recurrence":{"type":"none"},
                  "reminders":{"consequence":"legal","followUpAfterLapse":false,"graceDays":3,"leadDays":[30],"travelMarginDays":180},"title":"Pașaport"}}
        """#, as: DeadlineEditDraft.self).value
        #expect(draft.edit == DeadlineEdit(title: "Chirie", importance: .money, dueDay: CalendarDay("2027-01-31"),
                                           recurrence: .interval(RecurrenceInterval(every: 1, unit: .month), anchor: .dueDate),
                                           reminders: ReminderProfile(leadDays: [7, 1], consequence: .financial, followUpAfterLapse: true),
                                           reminderMinuteOfDay: 540, isPersonsOwn: true))
        #expect(draft.start == DeadlineEdit(title: "Pașaport", importance: nil, dueDay: CalendarDay("2027-01-15"), recurrence: .none,
                                            reminders: ReminderProfile(leadDays: [30], consequence: .legal, graceDays: 3, followUpAfterLapse: false, travelMarginDays: 180),
                                            reminderMinuteOfDay: nil, isPersonsOwn: false))
    }

    @Test("A new deadline, one of the person's own and one of the category's")
    func newDeadline() throws {
        let own = try opened(.newDeadline, #"""
        {"choice":{"own":{}},"due":"2027-03-01","importance":"reminder","ownTitle":"Schimb filtrul","reminderMinute":600,
         "repeatRule":{"anchor":"completion","every":6,"type":"interval","unit":"month"},"repeats":"monthly"}
        """#, as: DeadlineFormDraft.self).value
        #expect(own == DeadlineFormDraft(choice: .own, ownTitle: "Schimb filtrul", importance: .reminder, repeats: .monthly,
                                         repeatRule: .interval(RecurrenceInterval(every: 6, unit: .month), anchor: .completion),
                                         reminderMinute: 600, due: CalendarDay("2027-03-01")))
        let usual = try opened(.newDeadline, #"""
        {"choice":{"blueprint":{"_0":"vehicle.itp"}},"ownTitle":"","repeatRule":{"type":"none"}}
        """#, as: DeadlineFormDraft.self).value
        #expect(usual == DeadlineFormDraft(choice: .blueprint("vehicle.itp"), ownTitle: "", importance: nil, repeats: nil,
                                           repeatRule: .none, reminderMinute: nil, due: nil))
    }

    @Test("A document being read: what was changed in its review")
    func captureReview() throws {
        let section = UUID()
        let draft = try opened(.captureReview, #"""
        {"edits":[{"key":"expiryDate","value":{"day":{"_0":"2027-06-01"}}},{"key":"licensePlate"}],"isAnotherBill":true,"kind":"rcaPolicy",
         "pageChoices":{"0":{"quarterTurns":1}},"place":{"section":{"_0":"\#(section.uuidString)"}},"removed":["vin"],"title":"RCA Golf"}
        """#, as: CaptureReviewDraft.self).value
        #expect(draft.edits == [.init(key: .expiryDate, value: .day(CalendarDay("2027-06-01"))), .init(key: .licensePlate, value: nil)])
        #expect(draft.kind == .rcaPolicy && draft.title == "RCA Golf" && draft.place == .section(section) && draft.removed == [.vin])
        #expect(draft.pageChoices == [0: PageChoice(quarterTurns: 1)] && draft.isAnotherBill)
        #expect(draft.remindsToPay == nil && !draft.turnsOnDirectDebit && !draft.keepsPhotoOnRequest)
    }

    @Test("A visit and „Am rezolvat” kept before they had every value they have now")
    func fewerValues() throws {
        let visit = try opened(.visit, #"{"date":"2026-12-20T10:00:00Z","note":"Ulei schimbat","rating":"later form"}"#, as: VisitFormDraft.self).value
        #expect(visit.note == "Ulei schimbat" && visit.rating == nil && visit.ticked.isEmpty)
        #expect(visit.currency == Money.defaultCurrency && !visit.photoLeftOut && !visit.paperWaits)

        let done = try opened(.completion, #"{"currency":"RON","amount":120.5,"paper":{"kind":"later form"}}"#, as: CompletionFormDraft.self).value
        #expect(done.amount == Decimal(string: "120.5") && done.note.isEmpty)
        #expect(done.paper == nil && done.photoLeftOut, "A reading it can't read is left out alone, and the form says so")
    }
}
