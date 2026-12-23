import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// What a form keeps of what was typed and not saved (`FormDrafts`): on this phone only, for
/// seven days, never a code, and gone with its record.
@MainActor
@Suite("Form drafts")
struct FormDraftsTests {
    private struct Note: FormDraftValue {
        var text: String
    }

    private func store() throws -> FormDrafts {
        FormDrafts(directory: URL.temporaryDirectory.appending(path: "drafts-\(UUID().uuidString)", directoryHint: .isDirectory))
    }

    @Test("A draft keeps when it was started; each write moves when it last changed")
    func keepsItsStart() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.sectionEdit, UUID())
        try drafts.write(Note(text: "Revizie"), leftOutCode: false, startedAt: noon("2026-12-01"), for: key, now: noon("2026-12-01"))
        try drafts.write(Note(text: "Revizie la 90.000 km"), leftOutCode: true, startedAt: noon("2026-12-01"), for: key, now: noon("2026-12-03"))
        let saved = try #require(drafts.read(key, as: Note.self).value)
        #expect(saved.value.text == "Revizie la 90.000 km")
        #expect(saved.startedAt == noon("2026-12-01"))
        #expect(saved.changedAt == noon("2026-12-03"))
        #expect(saved.leftOutCode)
        #expect(drafts.stamp(key).value?.startedAt == noon("2026-12-01"))
        #expect(drafts.keys() == [key])
    }

    @Test("A draft this build can't read is dropped without a word")
    func unreadableIsDropped() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.deadlineEdit, UUID())
        try drafts.write(Note(text: "Chirie"), leftOutCode: false, startedAt: .now, for: key)
        #expect(drafts.read(key, as: DeadlineFormDraft.self).value == nil, "Another form's value")
        #expect(drafts.keys().isEmpty)

        let newer = FormDrafts.Key(.sectionEdit, UUID())
        try drafts.write(Note(text: "Chirie"), leftOutCode: false, startedAt: .now, for: newer)
        let url = drafts.directory.appending(path: "sectionEdit-\(newer.id).json")
        let text = try String(contentsOf: url, encoding: .utf8).replacingOccurrences(of: "\"version\":1", with: "\"version\":2")
        try Data(text.utf8).write(to: url)
        #expect(drafts.stamp(newer).value == nil)
        #expect(drafts.read(newer, as: Note.self).value == nil)
        #expect(drafts.keys().isEmpty)
    }

    @Test("Drafts last seven days from their last change")
    func sevenDays() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        let old = FormDrafts.Key(.sectionEdit, UUID())
        let recent = FormDrafts.Key(.documentEdit, UUID())
        try drafts.write(Note(text: "Vechi"), leftOutCode: false, startedAt: noon("2026-12-01"), for: old, now: noon("2026-12-01"))
        try drafts.write(Note(text: "Nou"), leftOutCode: false, startedAt: noon("2026-12-01"), for: recent, now: noon("2026-12-01"))
        try drafts.write(Note(text: "Nou, schimbat"), leftOutCode: false, startedAt: noon("2026-12-01"), for: recent, now: noon("2026-12-06"))
        drafts.sweep(now: noon("2026-12-09"))
        #expect(drafts.keys() == [recent])
    }

    @Test("A draft that can't be read now (the phone is locked) is left as it is")
    func lockedDraftStays() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.sectionEdit, UUID())
        try drafts.write(Note(text: "Revizie"), leftOutCode: false, startedAt: noon("2026-12-01"), for: key, now: noon("2026-12-01"))
        let url = drafts.directory.appending(path: "sectionEdit-\(key.id).json")
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: url.path(percentEncoded: false))
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path(percentEncoded: false)) }

        drafts.sweep(now: noon("2026-12-20"))
        #expect(drafts.keys() == [key], "Not readable is not unreadable")
        if case .notNow = drafts.stamp(key) {} else { Issue.record("Reads as not now") }
        if case .notNow = drafts.read(key, as: Note.self) {} else { Issue.record("Reads as not now") }

        let form = FormDraft(key, store: drafts)
        #expect(form.waiting == nil)
        form.finish()
        #expect(drafts.keys() == [key], "A form that couldn't read it never takes it away")
    }

    @Test("Only an answer takes a waiting draft away")
    func onlyAnAnswer() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.documentEdit, UUID())
        func kept() throws { try drafts.write(Note(text: "Carte de identitate"), leftOutCode: true, startedAt: noon("2026-12-01"), for: key, now: noon("2026-12-01")) }
        try kept()

        let gaveUp = FormDraft(key, store: drafts)
        #expect(gaveUp.waiting?.startedAt == noon("2026-12-01"))
        gaveUp.discard()
        #expect(drafts.keys() == [key], "„Renunță la modificări” gives up what was typed now, not the draft")

        let savedNothing = FormDraft(key, store: drafts)
        savedNothing.finish()
        #expect(drafts.keys() == [key], "„Salvează” with nothing changed leaves it")

        let asked = FormDraft(key, store: drafts)
        asked.hasTyped = true
        asked.continueDraft()
        #expect(asked.asksToReplace)
        asked.asksToReplace = false
        #expect(asked.waiting != nil && drafts.keys() == [key], "Closing the question without an answer changes nothing")
        asked.keepTyped()
        #expect(asked.waiting == nil && drafts.keys().isEmpty, "„Păstrează ce am scris” drops it")

        try kept()
        let continued = FormDraft(key, store: drafts)
        continued.continueDraft()
        #expect(continued.waiting == nil && continued.saysCodeLeftOut, "Put back, with the note about the code")
        continued.finish()
        #expect(drafts.keys().isEmpty, "Answered, then saved: it goes")

        try kept()
        let dropped = FormDraft(key, store: drafts)
        dropped.dropWaiting()
        #expect(drafts.keys().isEmpty)
    }

    @Test("Drafts stay out of the phone's own backups")
    func outOfBackups() throws {
        let drafts = try store()
        defer { drafts.removeAll() }
        try drafts.write(Note(text: "Revizie"), leftOutCode: false, startedAt: .now, for: FormDrafts.Key(.sectionEdit, UUID()))
        let values = try drafts.directory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        #expect(values.isExcludedFromBackup == true)
    }

    @Test("A draft goes with its record, and with an empty binder")
    func goesWithItsRecord() throws {
        let container = try makeInMemoryContainer()
        let context = container.mainContext
        try TemplateStore(context: context).installBuiltIns()
        let templates = TemplateStore(context: context)
        let vehicle = try #require(try templates.template(forKey: BuiltInTemplates.Key.vehicle))
        let actions = AssetActions(context: context, calendar: .bucharest, now: { noon("2026-12-01") })
        let car = try actions.create(name: "VW Golf 2018", template: vehicle, values: FieldValues())
        let drafts = try store()
        defer { drafts.removeAll() }
        let kept = FormDrafts.Key(.sectionEdit, car.id)
        let orphan = FormDrafts.Key(.sectionEdit, UUID())
        let deadline = FormDrafts.Key(.completion, UUID(), cycle: CalendarDay("2026-12-05"))
        for key in [kept, orphan, deadline] {
            try drafts.write(Note(text: "B-123-ABC"), leftOutCode: false, startedAt: noon("2026-12-01"), for: key, now: noon("2026-12-01"))
        }
        drafts.tidy(in: context, now: noon("2026-12-02"))
        #expect(drafts.keys() == [kept])

        drafts.removeAll()
        #expect(drafts.keys().isEmpty)
    }

    @Test("A section's draft never keeps a code, and puts back the codes the form holds")
    func noCodes() throws {
        let definition = BuiltInTemplates.documents
        let start = AssetActions.SectionEditStart(name: "Carte de identitate", values: FieldValues([
            DocumentType.typeFieldKey: .text(DocumentType.idCard),
            DocumentType.variantFieldKey: .text(DocumentType.Variant.idCardElectronic),
            "document.pinSigning": .text("000000"),
        ]), notes: nil)
        var values = start.values
        values["document.pinAuthentication"] = .text("0000")
        let typed = SectionEditDraft(name: "Carte de identitate", values: values,
                                     notes: "Card 4111 1111 1111 1111 în portofel", start: start)
        let kept = typed.kept(definition: definition)
        #expect(kept.leftOutCode, "A code was typed")
        #expect(kept.value.values["document.pinAuthentication"] == nil)
        #expect(kept.value.values["document.pinSigning"] == nil)
        #expect(kept.value.start.values["document.pinSigning"] == nil, "Nor the one the form started with")
        #expect(!kept.value.notes.contains("4111 1111 1111 1111"), "Card numbers masked as a save masks them")
        #expect(kept.value.values[DocumentType.typeFieldKey] == .text(DocumentType.idCard))

        let untouched = SectionEditDraft(name: "Carte de identitate (nouă)", values: start.values, notes: "", start: start)
        #expect(!untouched.kept(definition: definition).leftOutCode, "The code it opened with wasn't typed")

        let back = kept.value.puttingBack(over: untouched, definition: definition)
        #expect(back.values["document.pinSigning"] == .text("000000"), "The code the form holds stays")
        #expect(back.values["document.pinAuthentication"] == nil, "The one typed must be typed again")
        #expect(back.start.values["document.pinSigning"] == .text("000000"))
    }
}
