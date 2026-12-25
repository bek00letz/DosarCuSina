import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// A document being read and not saved (`UnsavedCapture`): kept in De verificat in case the app
/// stops, hidden while it is on screen, gone once it is saved or closed; and the changes made in
/// its review (`CaptureReviewDraft`). Placeholder data only.
@Suite("A document being read waits in De verificat until it is saved")
@MainActor
struct UnsavedCaptureTests {
    private typealias Key = BuiltInTemplates.Key

    private let context: ModelContext
    private let inbox: ShareInbox
    private let drafts: FormDrafts
    private let day = noon("2026-12-20")

    init() throws {
        context = try makeContext()
        let folder = URL.temporaryDirectory.appending(path: "unsaved-\(UUID().uuidString)", directoryHint: .isDirectory)
        inbox = ShareInbox(directory: folder.appending(path: ShareInbox.folderName, directoryHint: .isDirectory))
        drafts = FormDrafts(directory: folder.appending(path: "Drafts", directoryHint: .isDirectory))
        try FileManager.default.createDirectory(at: inbox.directory, withIntermediateDirectories: true)
    }

    // MARK: Helpers

    /// De verificat as the app sees it; a new one is the app opened again.
    private func intake() -> IntakeInbox {
        IntakeInbox(inbox: inbox, drafts: drafts, reader: nil)
    }

    private func reading(_ kind: CaptureDocumentKind = .rcaPolicy, fields: [CaptureField] = []) -> CaptureResult {
        CaptureResult(kind: kind, kindConfidence: 1, fields: fields, suggestions: [], reminder: nil, recognizedText: "",
                      barcodes: [], document: nil, notices: [])
    }

    private func review(_ result: CaptureResult, from start: CaptureStart = CaptureStart()) throws -> CaptureReview {
        start.review(of: result, assets: try sections(), context: context)
    }

    private func sections() throws -> [Asset] {
        try context.fetch(FetchDescriptor<Asset>())
    }

    private func place(_ review: CaptureReview) throws -> UnsavedCapture.Place {
        UnsavedCapture.Place(review, assets: try sections(), context: context)
    }

    @discardableResult
    private func section(_ name: String, _ key: String) throws -> Asset {
        let template = try #require(try TemplateStore(context: context).template(forKey: key))
        return try AssetActions(context: context, calendar: .bucharest).create(name: name, template: template, values: FieldValues(), parent: nil)
    }

    private func capture(_ intake: IntakeInbox, item: InboxItem? = nil, start: CaptureStart = CaptureStart(), inFront: Bool = true) -> UnsavedCapture {
        UnsavedCapture(item: item, start: start, inbox: intake, startedAt: day, isAppInFront: { inFront })
    }

    private func scanned(_ seed: UInt8) -> CaptureImage {
        CaptureImage(image: CaptureDocumentStoreTests.page(width: 200, height: 300, seed: seed), isPerspectiveCorrected: true)
    }

    private func photo(_ seed: UInt8) throws -> CaptureImage {
        let page = CaptureDocumentStoreTests.page(width: 200, height: 300, seed: seed)
        return CaptureImage(image: page, sourceData: try ImageEncoding.encode(page, maxLongEdge: 300, quality: 0.9).data)
    }

    // MARK: While it is on screen, and after

    @Test("Kept from its first reading, hidden while it is on screen, there when the app opens again")
    func waitsWhenTheAppStops() async throws {
        let car = try section("VW Golf 2018", Key.vehicle)
        let intake = intake()
        let start = CaptureStart(sectionID: car.id, personsDocuments: .captureDecides)
        let unsaved = capture(intake, start: start)
        #expect(!unsaved.isWaiting)
        let photo = try photo(2)
        unsaved.keep(.images([scanned(1), photo]), at: try place(review(reading(), from: start)))
        await unsaved.work?.value
        #expect(unsaved.isWaiting)
        intake.refresh()
        #expect(intake.items.map(\.id) == [unsaved.id])
        #expect(intake.waiting.isEmpty && intake.arrivals == 0, "It is on screen: not in the list, and nothing arrived")

        let again = self.intake()
        let item = try #require(again.waiting.first)
        #expect(item.id == unsaved.id && item.receivedAt == day && !item.isPractice)
        #expect(item.capture?.headedFor == [Key.vehicle])
        #expect(CaptureStart(item.capture, in: context) == start)
        guard case .images(let pages) = try CaptureInput.payload(inboxItem: item, files: again.fileURLs(of: item)) else {
            Issue.record("Photos come back as photos")
            return
        }
        #expect(pages.map(\.isPerspectiveCorrected) == [true, false], "A scanned page isn't flattened again")
        #expect(pages.last?.sourceData == photo.sourceData, "A photo is kept as it was taken")
    }

    @Test("Saved or closed, nothing of it stays, its changes included")
    func goesWhenItEnds() async throws {
        let intake = intake()
        let unsaved = capture(intake)
        unsaved.keep(.text("Poliță"), at: try place(review(reading())))
        await unsaved.work?.value
        let key = try #require(unsaved.draftKey(.captureReview))
        try drafts.write(CaptureReviewDraft(try review(reading())), leftOutCode: false, startedAt: day, for: key, now: day)
        unsaved.end()
        #expect(inbox.items().isEmpty && intake.openCaptures.isEmpty && drafts.keys().isEmpty)

        unsaved.keep(.text("Poliță RCA"), at: try place(review(reading())))
        await unsaved.work?.value
        #expect(inbox.items().isEmpty, "An ended capture keeps nothing more")
    }

    @Test("Ended while its pages are being written, it goes too")
    func goesWhenItEndsMidway() async throws {
        let unsaved = capture(intake())
        unsaved.keep(.text("Poliță"), at: try place(review(reading())))
        unsaved.end()
        await unsaved.work?.value
        #expect(inbox.items().isEmpty)
    }

    @Test("Let go of by the person it goes; let go of while the app is away it waits", arguments: [true, false])
    func letGo(inFront: Bool) async throws {
        let intake = intake()
        var unsaved: UnsavedCapture? = capture(intake, inFront: inFront)
        unsaved?.keep(.text("Poliță"), at: try place(review(reading())))
        await unsaved?.work?.value
        #expect(inbox.items().count == 1)
        unsaved = nil
        try await waitUntil("the capture to be let go of") { intake.openCaptures.isEmpty }
        #expect(intake.waiting.count == (inFront ? 0 : 1))
        #expect(inbox.items().count == (inFront ? 0 : 1))
    }

    @Test("More pages take the place of the first ones, in the same item")
    func morePages() async throws {
        let unsaved = capture(intake())
        unsaved.keep(.images([scanned(1)]), at: try place(review(reading())))
        unsaved.keep(.images([scanned(1), scanned(2)]), at: try place(review(reading())))
        await unsaved.work?.value
        let items = inbox.items()
        #expect(items.map(\.id) == [unsaved.id] && items.first?.receivedAt == day)
        #expect(items.first?.files.count == 2 && items.first?.capture?.flattened.count == 2)
    }

    @Test("Another place chosen changes what the item says, not its pages")
    func anotherPlace() async throws {
        let unsaved = capture(intake())
        var review = try review(reading())
        unsaved.keep(.text("Poliță"), at: try place(review))
        await unsaved.work?.value
        #expect(inbox.items().first?.capture?.headedFor == [Key.vehicle])
        review.choosePlace(.newAsset(templateKey: Key.health))
        unsaved.keep(.text("Poliță"), at: try place(review))
        await unsaved.work?.value
        #expect(inbox.items().first?.capture?.headedFor?.contains(Key.health) == true)
        review.choosePlace(.asset(UUID()))
        #expect(try place(review).categories == nil, "A section that can't be found has no known place")
    }

    // MARK: What is never kept

    @Test("A bank card is never kept, nor a document the person says is one")
    func neverACard() async throws {
        let intake = intake()
        let card = capture(intake)
        card.keep(.images([scanned(1)]), at: try place(self.review(reading(.bankCard))))
        await card.work?.value
        #expect(!card.isWaiting && inbox.items().isEmpty)

        let other = capture(intake)
        var review = try review(reading())
        other.keep(.images([scanned(1)]), at: try place(review))
        await other.work?.value
        #expect(other.isWaiting)
        review.kind = .bankCard
        other.keep(.images([scanned(1)]), at: try place(review))
        await other.work?.value
        #expect(!other.isWaiting && inbox.items().isEmpty)
    }

    @Test("What another app sent stays as it arrived, and nothing is written for a screenshot")
    func leavesOthersAlone() async throws {
        let staging = try inbox.makeStagingFolder()
        let name = try inbox.stage(data: Data("Poliță".utf8), fileExtension: "txt", into: staging, index: 0)
        let shared = try inbox.commit(staging: staging, payload: .text, files: [name], originalName: "polita.txt", receivedAt: day)
        let intake = intake()
        let unsaved = capture(intake, item: shared)
        #expect(unsaved.isWaiting && unsaved.id == shared.id)
        unsaved.keep(.text("Altceva"), at: try place(review(reading())))
        await unsaved.work?.value
        unsaved.end()
        #expect(inbox.items() == [shared] && intake.waiting == [shared], "„Mai târziu” leaves it")

        let screenshot = UnsavedCapture(keeps: false, inbox: intake)
        screenshot.keep(.text("Poliță"), at: try place(review(reading())))
        await screenshot.work?.value
        #expect(screenshot.draftKey(.captureReview) == nil && inbox.items() == [shared])
    }

    @Test("Opened again from De verificat, it stays there when closed, and takes the pages added")
    func openedAgain() async throws {
        let first = capture(self.intake(), inFront: false)
        first.keep(.images([scanned(1)]), at: try place(review(reading())))
        await first.work?.value

        let intake = intake()
        let item = try #require(intake.waiting.first)
        let unsaved = capture(intake, item: item)
        unsaved.keep(.images([scanned(1), scanned(2)]), at: try place(review(reading())))
        await unsaved.work?.value
        #expect(intake.waiting.map(\.id) == [item.id])
        #expect(intake.waiting.first?.files.count == 2, "Its row follows")
        unsaved.end()
        #expect(intake.waiting.count == 1)
    }

    @Test("Taken out while its pages are still being written, it never comes back", arguments: [true, false])
    func neverComesBack(reopened: Bool) async throws {
        var item: InboxItem?
        if reopened {
            let first = capture(self.intake(), inFront: false)
            first.keep(.images([scanned(1)]), at: try place(review(reading())))
            await first.work?.value
            let kept: InboxItem = try #require(inbox.items().first)
            item = kept
        }
        let intake = intake()
        let unsaved = capture(intake, item: item)
        unsaved.keep(.images([scanned(1), scanned(2)]), at: try place(review(reading())))
        // Saved with nothing to take back: the item leaves at once.
        unsaved.end()
        if let item { intake.remove(item) }
        await unsaved.work?.value
        #expect(inbox.items().isEmpty)

        // The late write itself, whenever it lands: the list never shows it, and it goes.
        try inbox.commit(.images([scanned(1)]), id: unsaved.id, startedAt: day, capture: InboxItem.Capture(headedFor: [Key.vehicle]))
        intake.refresh()
        #expect(intake.items.isEmpty && intake.arrivals == 0 && inbox.items().isEmpty)
    }

    @Test("A document said to be a bank card, then not, is kept again")
    func keptAgainAfterACard() async throws {
        let intake = intake()
        let unsaved = capture(intake)
        var review = try review(reading())
        unsaved.keep(.text("Poliță"), at: try place(review))
        await unsaved.work?.value
        review.kind = .bankCard
        unsaved.keep(.text("Poliță"), at: try place(review))
        review.kind = .rcaPolicy
        unsaved.keep(.text("Poliță"), at: try place(review))
        await unsaved.work?.value
        intake.refresh()
        #expect(unsaved.isWaiting && inbox.items().map(\.id) == [unsaved.id])
    }

    // MARK: Around it

    @Test("The share's notice counts only what other apps sent; an empty binder keeps none of the app's own")
    func aroundIt() async throws {
        let unsaved = capture(self.intake(), inFront: false)
        unsaved.keep(.text("Poliță"), at: try place(review(reading())))
        await unsaved.work?.value
        #expect(InboxNotice.content(waiting: inbox.items()) == nil)

        let intake = intake()
        intake.removeCaptures()
        #expect(intake.items.isEmpty && inbox.items().isEmpty)
    }

    @Test("A section gone since leaves the place to the reading")
    func goneSection() {
        let kept = InboxItem.Capture(sectionID: UUID(), headedFor: [Key.vehicle])
        #expect(CaptureStart(kept, in: context) == CaptureStart())
        #expect(CaptureStart(nil, in: context) == CaptureStart())
    }

    @Test("It comes first, above what other apps sent later")
    func comesFirst() async throws {
        let unsaved = capture(self.intake(), inFront: false)
        unsaved.keep(.text("Poliță"), at: try place(review(reading())))
        await unsaved.work?.value
        let started = try #require(inbox.items().first)
        func share(_ seconds: TimeInterval) throws -> UUID {
            let staging = try inbox.makeStagingFolder()
            let name = try inbox.stage(data: Data("Factură".utf8), fileExtension: "txt", into: staging, index: 0)
            return try inbox.commit(staging: staging, payload: .text, files: [name], originalName: nil,
                                    receivedAt: started.receivedAt.addingTimeInterval(seconds)).id
        }
        let older = try share(60), newer = try share(120)

        let order = [started.id, newer, older]
        #expect(intake().waiting.map(\.id) == order)
        #expect(inbox.waitingItems()?.map(\.id) == order, "One order, whoever reads")
    }

    @Test("Its row says it isn't saved and when it was started, and names nothing when it is headed for a locked category")
    func itsRow() {
        func row(headedFor: [String]?, unlocked: Bool = false) -> InboxWording.Row {
            let item = InboxItem(receivedAt: day, payload: .images, files: ["file-1.heic"], originalName: nil, isPractice: false,
                                 capture: InboxItem.Capture(headedFor: headedFor))
            let preview = InboxPreview(kind: CaptureDocumentKind.rcaPolicy.rawValue, title: "Poliță RCA", categoryKey: Key.vehicle, pageCount: 1)
            return InboxWording.row(for: item, preview: preview, lockedCategories: [Key.health], isSessionUnlocked: unlocked, now: day, calendar: .bucharest)
        }
        let open = row(headedFor: [Key.vehicle])
        #expect(open.title == "Nesalvat · Poliță RCA" && open.detail.contains("Început azi") && !open.isProtected)
        #expect(open.name == "Poliță RCA", "The toast names the document alone")
        let locked = row(headedFor: [Key.health])
        #expect(locked.title == LockedWording.document && locked.name == LockedWording.document)
        #expect(row(headedFor: nil).isProtected, "A place that isn't known counts as locked")
        #expect(!row(headedFor: [Key.health], unlocked: true).isProtected)
    }

    @Test("Before it is read it says what it is made of, and „Renunță” takes it out where a shared one has „Șterge”")
    func notReadYet() {
        func item(_ capture: InboxItem.Capture?) -> InboxItem {
            InboxItem(receivedAt: day, payload: .images, files: ["file-1.heic"], originalName: nil, isPractice: false, capture: capture)
        }
        func title(_ item: InboxItem) -> String {
            InboxWording.row(for: item, preview: nil, lockedCategories: [], isSessionUnlocked: true, now: day, calendar: .bucharest).title
        }
        let started = item(InboxItem.Capture(headedFor: [Key.vehicle])), shared = item(nil)
        #expect(title(started) == "Nesalvat · O poză" && title(shared) == "O poză")
        #expect(InboxWording.removal(of: started) == "Renunță" && InboxWording.removal(of: shared) == "Șterge")
    }

    @Test("A review's changes go once their item is gone, and stay while it waits")
    func tidied() async throws {
        let unsaved = capture(intake(), inFront: false)
        unsaved.keep(.text("Poliță"), at: try place(review(reading())))
        await unsaved.work?.value
        let kept = FormDrafts.Key(.captureReview, unsaved.id)
        for key in [kept, FormDrafts.Key(.capturedVisit, UUID())] {
            try drafts.write(CaptureReviewDraft(try review(reading())), leftOutCode: false, startedAt: day, for: key, now: day)
        }
        drafts.tidy(in: context, inbox: inbox, now: day)
        #expect(drafts.keys() == [kept])
    }

    // MARK: The review's changes

    private var policy: CaptureResult {
        reading(fields: [
            CaptureField(key: .expiryDate, value: .day(CalendarDay("2027-05-14")), confidence: 1, tier: .deterministic),
            CaptureField(key: .licensePlate, value: .text("B-123-ABC"), confidence: 1, tier: .deterministic),
        ])
    }

    private func throughFile(_ value: CaptureReviewDraft) throws -> CaptureReviewDraft {
        try MachineText.jsonDecoder().decode(CaptureReviewDraft.self, from: MachineText.jsonEncoder().encode(value))
    }

    @Test("What the person changed is laid over a fresh reading of the page; the rest is as read")
    func changesComeBack() throws {
        let car = try section("VW Golf 2018", Key.vehicle)
        try section("Dacia Logan 2020", Key.vehicle)
        var review = try review(policy)
        #expect(!review.hasPersonsChanges)
        let index = try #require(review.fields.firstIndex { $0.key == .expiryDate })
        review.fields[index].confirm(.day(CalendarDay("2027-06-01")))
        review.fields.removeAll { $0.key == .licensePlate }
        review.title = "RCA Golf"
        review.choosePlace(.asset(car.id))
        review.pageChoices = [0: PageChoice(quarterTurns: 1)]

        let draft = try throughFile(CaptureReviewDraft(review).kept(as: review.kind).value)
        let back = draft.applied(to: try self.review(policy), assets: try sections(), context: context)
        #expect(back.value(.expiryDate)?.day == CalendarDay("2027-06-01") && back.value(.licensePlate) == nil)
        #expect(back.title == "RCA Golf" && back.destination == .asset(car.id) && back.placeConfirmed)
        #expect(back.pageChoices == review.pageChoices && back.hasPersonsChanges)
        #expect(CaptureReviewDraft(back) == draft, "Kept again, it is the same draft")
    }

    @Test("The kind the person chose comes back; a section gone since doesn't")
    func kindAndGonePlace() throws {
        var chosen = try review(policy).choosingKind(.warrantyCertificate, assets: try sections(), context: context)
        chosen.choosePlace(.asset(UUID()))
        let fresh = try review(policy)
        let back = try throughFile(CaptureReviewDraft(chosen)).applied(to: fresh, assets: try sections(), context: context)
        #expect(back.kind == .warrantyCertificate && back.kindEdited)
        #expect(back.destination != chosen.destination && !back.placeConfirmed)
    }

    @Test("A new section's category comes back while it is there, and is left out once it was deleted")
    func gonePlaceCategory() throws {
        let store = TemplateStore(context: context)
        let tools = try store.createCustom(name: "Unelte", symbol: "hammer", pockets: [.keyFacts])
        var chosen = try review(policy)
        chosen.choosePlace(.newAsset(templateKey: tools.key))
        let draft = try throughFile(CaptureReviewDraft(chosen))
        #expect(draft.applied(to: try review(policy), assets: try sections(), context: context).destination == chosen.destination)
        try store.delete(tools)
        let fresh = try review(policy)
        let back = draft.applied(to: fresh, assets: try sections(), context: context)
        #expect(back.destination == fresh.destination && !back.placeConfirmed)
    }

    @Test("Card numbers are masked in every word a review's draft keeps")
    func masksCardNumbers() throws {
        let card = "4111 1111 1111 1111"
        var review = try review(policy)
        review.title = card
        review.newAssetName = card
        let index = try #require(review.fields.firstIndex { $0.key == .licensePlate })
        review.fields[index].confirm(.text(card))
        for kind in [CaptureDocumentKind.rcaPolicy, .bankCard] {
            let kept = CaptureReviewDraft(review).kept(as: kind).value
            let words = [kept.title, kept.newSectionName, kept.edits.first { $0.key == .licensePlate }?.value?.text]
            #expect(words.allSatisfy { $0 != nil && !$0!.contains(card) })
        }
    }
}
