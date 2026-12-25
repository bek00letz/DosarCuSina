import SwiftData
import UIKit

/// A document being read, kept until it is saved: if the app stops while its review or visit form
/// is open, the document waits in De verificat, and what the person changed waits with it as a
/// draft (`FormDraft`).
///
/// - **Where:** the share inbox, as an item of the app's own (`InboxItem.capture`): the pages,
///   where the capture was started and the categories it is headed for. On this phone only,
///   protected like everything there.
/// - **When:** from the first reading, again when pages are added. Never a document whose photo is
///   kept only on request, or that is read only on the phone (`CaptureReview.mayWaitUnsaved`).
/// - **Hidden while it is on screen** (`IntakeInbox.openCaptures`): it shows only once its capture
///   is gone without the person having ended it.
/// - **It goes** when the document is saved, and when the person closes the capture: a button, a
///   swipe, or going somewhere else in the app. A capture let go of while the app is away wasn't
///   closed by them, so it stays.
///
/// An item opened from De verificat already waits there: nothing is written for it, and closing
/// leaves it, as for everything there. One of the app's own takes the pages added to it.
@MainActor
@Observable
final class UnsavedCapture {
    /// Where a review is headed, and whether its document may wait there: kept again when it changes.
    struct Place: Equatable {
        var mayWait: Bool
        /// The categories it is headed for (`CaptureReview.placeCategories`), in order; nil when
        /// its section can't be found.
        var categories: [String]?
        /// The reading: a new one may come with more pages.
        var readingID: UUID

        @MainActor
        init(_ review: CaptureReview, assets: [Asset], templates: [String: CategoryTemplate]) {
            mayWait = review.mayWaitUnsaved
            categories = review.placeCategories(assets: assets, templates: templates)?.sorted()
            readingID = review.result.id
        }

        @MainActor
        init(_ review: CaptureReview, assets: [Asset], context: ModelContext) {
            self.init(review, assets: assets, templates: (try? TemplateStore(context: context).templatesByKey()) ?? [:])
        }
    }

    /// The item it waits as.
    let id: UUID
    /// The document waits in De verificat, or will if the app stops now.
    private(set) var isWaiting: Bool
    /// The last write, for tests to wait on.
    @ObservationIgnored private(set) var work: Task<Void, Never>?

    @ObservationIgnored private let start: CaptureStart
    @ObservationIgnored private let keeps: Bool
    @ObservationIgnored private let startedAt: Date
    /// The item as written, for one of the app's own.
    @ObservationIgnored private var written: InboxItem?
    /// How many pages, and headed where, was asked to be written last.
    @ObservationIgnored private var wanted: Wanted?
    @ObservationIgnored private var hasEnded = false
    private let claim: Claim

    private struct Wanted: Equatable {
        var pages: Int
        var categories: [String]?
    }

    /// - Parameters:
    ///   - item: the item it was opened from, in De verificat.
    ///   - isAppInFront: whether the person is in the app, so a capture that goes was closed by them.
    init(item: InboxItem? = nil, start: CaptureStart = CaptureStart(), keeps: Bool = true, inbox: IntakeInbox = .shared,
         startedAt: Date = Date(), isAppInFront: @escaping @MainActor @Sendable () -> Bool = { UIApplication.shared.applicationState != .background }) {
        let id = item?.id ?? UUID()
        self.id = id
        self.isWaiting = item != nil
        self.start = start
        // What another app sent stays as it arrived.
        self.keeps = keeps && inbox.inbox != nil && (item == nil || item?.capture != nil)
        self.startedAt = item?.receivedAt ?? startedAt
        self.written = item?.capture == nil ? nil : item
        self.wanted = item?.capture.map { Wanted(pages: item?.files.count ?? 0, categories: $0.headedFor) }
        self.claim = Claim(id: id, isOurs: item == nil, inbox: inbox, isAppInFront: isAppInFront)
    }

    deinit {
        claim.letGo()
    }

    /// Where the person's changes are kept with the item; nil when nothing can be kept.
    func draftKey(_ form: FormDrafts.Form) -> FormDrafts.Key? {
        isWaiting || keeps ? FormDrafts.Key(form, id) : nil
    }

    /// Keeps `payload`, headed for `place`; or lets go of what was kept when it may no longer wait
    /// (the person said it is a bank card).
    func keep(_ payload: CaptureRequest.Payload, at place: Place) {
        guard keeps, !hasEnded else { return }
        guard place.mayWait else { return drop() }
        let wanted = Wanted(pages: payload.pageCount, categories: place.categories)
        guard wanted != self.wanted else { return }
        self.wanted = wanted
        if claim.isOurs { claim.inbox.captureOpened(id) }
        let earlier = work
        work = Task {
            // One after another, so the newest is the one that stays.
            await earlier?.value
            await self.write(payload, wanted)
        }
    }

    /// The person saved the document or closed its capture.
    func end() {
        guard !hasEnded else { return }
        hasEnded = true
        if claim.isOurs { claim.inbox.captureClosed(id, byPerson: true) }
    }

    /// Lets go of what was kept of a capture on screen; an item already in De verificat stays there.
    private func drop() {
        guard claim.isOurs, wanted != nil else { return }
        wanted = nil
        written = nil
        isWaiting = false
        claim.inbox.captureClosed(id, byPerson: true)
    }

    private func write(_ payload: CaptureRequest.Payload, _ wanted: Wanted) async {
        guard !hasEnded, self.wanted == wanted, let inbox = claim.inbox.inbox else { return }
        do {
            let item: InboxItem
            if let written, let capture = written.capture, written.files.count == wanted.pages {
                var moved = capture
                moved.headedFor = wanted.categories
                item = try inbox.keep(moved, for: written)
            } else {
                let id = self.id, startedAt = self.startedAt
                let capture = InboxItem.Capture(sectionID: start.sectionID, personsDocuments: start.personsDocuments?.rawValue, headedFor: wanted.categories)
                item = try await Task.detached(priority: .utility) {
                    try inbox.commit(payload, id: id, startedAt: startedAt, capture: capture)
                }.value
            }
            // Saved, closed or no longer to be kept while it was written, or taken out of De
            // verificat meanwhile: what was written goes too.
            guard !claim.inbox.hasRemoved(id) else { return claim.inbox.remove(id) }
            written = item
            isWaiting = true
            // Opened from De verificat: its row follows (more pages, another place).
            if !claim.isOurs { claim.inbox.refresh() }
        } catch {
            // The document stays on screen as it is: keeping it is only a safety net.
            PersistenceLog.failed("Keeping a document being read", error)
        }
    }

    /// The capture's hold on its item, let go of when the capture goes without an end: the screen
    /// closed or swiped down, or iOS taking the app's screens away while it is in the background.
    private final class Claim: Sendable {
        let id: UUID
        /// Made by this capture, not opened from De verificat.
        let isOurs: Bool
        let inbox: IntakeInbox
        private let isAppInFront: @MainActor @Sendable () -> Bool

        init(id: UUID, isOurs: Bool, inbox: IntakeInbox, isAppInFront: @escaping @MainActor @Sendable () -> Bool) {
            self.id = id
            self.isOurs = isOurs
            self.inbox = inbox
            self.isAppInFront = isAppInFront
        }

        /// Nothing once the capture ended: the inbox no longer holds it as open.
        func letGo() {
            guard isOurs else { return }
            Task { @MainActor [id, inbox, isAppInFront] in inbox.captureClosed(id, byPerson: isAppInFront()) }
        }
    }
}

extension CaptureReview {
    /// Whether the document may wait in De verificat until it is saved: never one whose photo is
    /// kept only on request, or that is, or may be, read only on the phone (`InboxPreviewer.mayKeepPicture`).
    var mayWaitUnsaved: Bool {
        !photoIsOnRequest && !staysOnPhone && !PhoneOnlyReading.isPhoneOnly(kind) && InboxPreviewer.mayKeepPicture(of: result)
    }
}

extension CaptureRequest.Payload {
    /// The files it is kept as: one for each photo or page, else one.
    var pageCount: Int {
        if case .images(let images) = self { return images.count }
        return 1
    }
}

extension ShareInbox {
    /// Writes a document captured in the app as an item of its own, whole or not at all: each photo
    /// as it was taken, a scanned page as a picture marked flattened, a PDF or a text as it is.
    @discardableResult
    func commit(_ payload: CaptureRequest.Payload, id: UUID, startedAt: Date, capture: InboxItem.Capture) throws -> InboxItem {
        let staging = try makeStagingFolder()
        do {
            var capture = capture
            var files: [String] = []
            var size = 0
            func add(_ data: Data, _ fileExtension: String) throws {
                files.append(try stage(data: data, fileExtension: fileExtension, into: staging, index: files.count, sharedSoFar: size))
                size += data.count
            }
            let kind: InboxItem.Payload
            switch payload {
            case .images(let images):
                kind = .images
                for image in images {
                    if let data = image.sourceData, !image.isPerspectiveCorrected {
                        try add(data, Self.type(sniffing: data)?.preferredFilenameExtension ?? "img")
                    } else {
                        let page = try ImageEncoding.encode(image.image, maxLongEdge: CaptureInput.maxPixelSize, quality: 0.9)
                        try add(page.data, page.fileExtension)
                    }
                    if image.isPerspectiveCorrected, let name = files.last { capture.flattened.append(name) }
                }
            case .pdf(let data):
                kind = .pdf
                try add(data, "pdf")
            case .text(let text):
                kind = .text
                try add(Data(text.utf8), "txt")
            }
            return try commit(staging: staging, payload: kind, files: files, originalName: nil, receivedAt: startedAt, id: id, capture: capture)
        } catch {
            discard(staging: staging)
            throw error
        }
    }
}
