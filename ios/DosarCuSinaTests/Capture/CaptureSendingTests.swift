import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// "Citește automat" follows the place the review proposes (`CaptureStart.sending`): a weak reading
/// headed for a protected place asks first and sends nothing; one headed for an open place is read
/// by the AI provider once. Placeholder data only.
@Suite("The automatic reading asks by the place the review proposes")
@MainActor
struct CaptureSendingTests {
    private typealias Key = BuiltInTemplates.Key

    private let context: ModelContext

    init() throws {
        context = try makeContext()
    }

    // MARK: Helpers

    /// A reading with little certainty about what the document is: weak, so the provider may read it.
    private func weak(_ kind: CaptureDocumentKind, fields: [CaptureField] = [], document: CapturedDocumentRef? = nil) -> CaptureResult {
        CaptureResult(kind: kind, kindConfidence: 0.4, fields: fields, suggestions: [], reminder: nil, recognizedText: "",
                      barcodes: [], document: document, notices: [])
    }

    @discardableResult
    private func section(_ name: String, _ key: String, under parent: Asset? = nil) throws -> Asset {
        let template = try #require(try TemplateStore(context: context).template(forKey: key))
        return try AssetActions(context: context, calendar: .bucharest).create(name: name, template: template, values: FieldValues(), parent: parent)
    }

    private func lock(_ key: String) throws {
        let store = TemplateStore(context: context)
        try store.setSensitive(try #require(try store.template(forKey: key)), true)
    }

    private func destination(_ result: CaptureResult, from start: CaptureStart = CaptureStart()) -> CaptureSession.Destination {
        start.sending(result, in: context)
    }

    private final class Calls: @unchecked Sendable {
        private let lock = NSLock()
        private var _cloud: [Bool] = []
        var cloud: [Bool] { lock.withLock { _cloud } }
        func read(cloud: Bool) { lock.withLock { _cloud.append(cloud) } }
    }

    /// What one capture did by itself, with "Citește automat când nu sunt sigur" on.
    private struct Read {
        let asked: Bool
        /// Each reading, in order: true for one by the AI provider.
        let readings: [Bool]
    }

    /// Reads `result` as a capture from `start` does; without a start, as a screen with no review does.
    private func read(_ result: CaptureResult, from start: CaptureStart?) async throws -> Read {
        let settings = AIProviderTests.settings()
        settings.saveKey(AIProviderTests.placeholderKey, for: .gemini)
        settings.readsAutomaticallyWhenUnsure = true
        defer { settings.deleteKey(for: .gemini) }
        #expect(settings.automaticReading(after: result) == .read, "On its own, this reading would be sent")

        let calls = Calls()
        let reader: CaptureSession.Reader = { _, cloud, _ in
            calls.read(cloud: cloud)
            return result
        }
        let automatic: @MainActor (CaptureResult, CaptureSession.Destination) -> AIProviderSettings.AutomaticReading = {
            settings.automaticReading(after: $0, headedForProtectedPlace: $1.isProtected, staysOnPhone: $1.staysOnPhone)
        }
        let binder = self.context
        let session: CaptureSession
        if let start {
            session = CaptureSession(payload: .text("Document"), sending: { start.sending($0, in: binder) }, reader: reader, automaticReading: automatic)
        } else {
            session = CaptureSession(payload: .text("Document"), reader: reader, automaticReading: automatic)
        }
        session.read()
        // Asking or sending is decided in the same step as the reading comes in.
        try await waitUntil("the reading to end") { session.result != nil }
        try await waitUntil("any reading by the provider to end") { session.rereading == nil }
        return Read(asked: session.asksToSendToProvider, readings: calls.cloud)
    }

    // MARK: The session

    @Test("From De verificat, a weak reading headed for a locked section asks first and sends nothing")
    func aLockedSectionAsksFirst() async throws {
        try section("Dosar medical", Key.health)
        let read = try await read(weak(.medicalResult), from: CaptureStart())
        #expect(read.asked)
        #expect(read.readings == [false])
    }

    @Test("A weak reading headed for an open section is read by the provider, once")
    func anOpenSectionReadsOnce() async throws {
        try section("VW Golf 2018", Key.vehicle)
        let read = try await read(weak(.rcaPolicy), from: CaptureStart())
        #expect(!read.asked)
        #expect(read.readings == [false, true])
    }

    @Test("A reading that opens the visit form, which has no question to show, is read on the phone")
    func aVisitIsReadOnThePhone() async throws {
        let car = try section("VW Golf 2018", Key.vehicle)
        let invoice = weak(.serviceInvoice)
        #expect(!destination(invoice).showsReview, "The only car: its visit form opens")
        let read = try await read(invoice, from: CaptureStart(sectionID: car.id))
        #expect(!read.asked)
        #expect(read.readings == [false])
    }

    @Test("A screen with no review (the visit form, „Am rezolvat”) reads on the phone")
    func aScreenWithoutAReviewReadsOnThePhone() async throws {
        let read = try await read(weak(.rcaPolicy), from: nil)
        #expect(!read.asked)
        #expect(read.readings == [false])
    }

    // MARK: The place

    @Test("The lock is read as it is now: locking the category while a document waits counts")
    func theLockIsReadNow() throws {
        try section("VW Golf 2018", Key.vehicle)
        #expect(!destination(weak(.rcaPolicy)).isProtected)
        try lock(Key.vehicle)
        #expect(destination(weak(.rcaPolicy)).isProtected)
    }

    @Test("A new section of a locked category is protected; one of an open category isn't")
    func aNewSection() {
        #expect(destination(weak(.medicalResult)).isProtected, "Sănătate is locked, and has no section yet")
        #expect(!destination(weak(.warrantyCertificate)).isProtected)
    }

    @Test("While the place isn't chosen yet, its category's lock counts")
    func anUndecidedPlace() throws {
        try section("Dosar medical Ion", Key.health)
        try section("Dosar medical Ana", Key.health)
        try section("VW Golf 2018", Key.vehicle)
        try section("Dacia Logan 2020", Key.vehicle)
        let sections = try context.fetch(FetchDescriptor<Asset>())
        #expect(CaptureStart().review(of: weak(.medicalResult), assets: sections, context: context).destination == CaptureReview.Destination.none)
        #expect(destination(weak(.medicalResult)).isProtected)
        #expect(!destination(weak(.rcaPolicy)).isProtected)
    }

    @Test("A section under a locked one is protected")
    func underALockedSection() throws {
        let home = try section("Apartament", Key.home)
        let plant = try section("Monstera", Key.plants, under: home)
        let start = CaptureStart(sectionID: plant.id)
        #expect(!destination(weak(.other), from: start).isProtected)
        try lock(Key.home)
        #expect(destination(weak(.other), from: start).isProtected)
    }

    @Test("A bill for an open home is protected when the subscriptions it is kept in are locked")
    func whatTheHomeKeepsIt() throws {
        let home = try section("Apartament", Key.home)
        let start = CaptureStart(sectionID: home.id)
        #expect(!destination(weak(.utilityInvoice), from: start).isProtected)
        try lock(Key.subscription)
        #expect(destination(weak(.utilityInvoice), from: start).isProtected)
    }

    @Test("Started from a person's documents, or from a section that is gone: protected")
    func startsThatAreAlwaysProtected() throws {
        let person = try section("Ion Exemplu", Key.member)
        #expect(destination(weak(.other), from: CaptureStart(sectionID: person.id, personsDocuments: .captureDecides)).isProtected)
        #expect(destination(weak(.other), from: CaptureStart(sectionID: UUID())).isProtected)
    }

    @Test("While the binder isn't open, every place counts as protected")
    func noBinder() throws {
        try section("VW Golf 2018", Key.vehicle)
        #expect(!destination(weak(.rcaPolicy)).isProtected)
        #expect(CaptureStart().sending(weak(.rcaPolicy), in: nil).isProtected)
    }

    @Test("A paper the binder already keeps in a locked section is protected, wherever it is headed")
    func aPaperKeptInALockedSection() throws {
        let health = try section("Dosar medical", Key.health)
        let car = try section("VW Golf 2018", Key.vehicle)
        let files = AttachmentActions(context: context)
        let medical = try files.file(DocumentDraft(fileName: "a.heic", kind: .other, pageImages: [Data([1])]), asset: health)
        let policy = try files.file(DocumentDraft(fileName: "b.heic", kind: .other, pageImages: [Data([2])]), asset: car)
        #expect(destination(weak(.rcaPolicy, document: .kept(attachmentID: medical.id))).isProtected)
        #expect(!destination(weak(.rcaPolicy, document: .kept(attachmentID: policy.id))).isProtected)
    }

    @Test("A bank card's own page stays on the phone, for its review and its session alike")
    func aBankCardsPage() throws {
        let template = try #require(try TemplateStore(context: context).template(forKey: Key.documents))
        let card = try AssetActions(context: context, calendar: .bucharest)
            .create(name: "Card", template: template, values: FieldValues([DocumentType.typeFieldKey: .text(DocumentType.bankCard)]))
        let start = CaptureStart(sectionID: card.id)
        #expect(destination(weak(.other), from: start).staysOnPhone)
        #expect(start.review(of: weak(.other), assets: [card], context: context).staysOnPhone)
    }
}
