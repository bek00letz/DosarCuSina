import SwiftData
import SwiftUI

/// Something to read and file: what was picked, and the share-inbox item it
/// came from (removed once filed or dismissed).
struct CaptureFlowInput: Identifiable {
    let id = UUID()
    var payload: CaptureRequest.Payload
    var inboxItem: InboxItem?
    /// Where the person started, which every reading's review and the question before sending follow.
    let start: CaptureStart
    /// The reading and its pages. It lives as long as this input: when the screen that
    /// presents the capture lets go of it (the sheet closed or swiped down), any reading
    /// still running stops and the pages are let go.
    let session: CaptureSession
    /// What is kept of it until it is saved, in case the app stops: it waits in De verificat.
    let unsaved: UnsavedCapture

    /// - Parameter keepsUnsaved: false keeps nothing (the App Store's screenshots).
    @MainActor
    init(payload: CaptureRequest.Payload, inboxItem: InboxItem? = nil, preferredAssetID: UUID? = nil, fromPersonsDocuments: HolderDocumentFiling? = nil,
         keepsUnsaved: Bool = true) {
        self.payload = payload
        self.inboxItem = inboxItem
        let start = CaptureStart(sectionID: preferredAssetID, personsDocuments: fromPersonsDocuments)
        self.start = start
        self.unsaved = UnsavedCapture(item: inboxItem, start: start, keeps: keepsUnsaved)
        self.session = CaptureSession(payload: payload, ownerID: preferredAssetID,
                                      sending: { start.sending($0, in: PersistenceController.shared.container?.mainContext) })
    }
}

/// What happened when the flow closed, with the toast that says so for the screen
/// underneath. A filing's toast offers "Anulează", which takes the whole filing back.
enum CaptureFlowResult {
    /// `assetID` is the section the document was filed in, so the screen underneath can open it.
    case filed(toast: DSToast, assetID: UUID?)
    case visitSaved(toast: DSToast)
    /// The person took the item it was read from out of De verificat ("Șterge din De verificat"):
    /// its toast's "Anulează" brings it back (`IntakeInbox.dismissal`).
    case removedFromInbox(toast: DSToast)
    case dismissed

    /// The toast for a filing: where it went, and "Anulează" when the receipt can take it back.
    @MainActor
    static func filing(in place: String?, assetID: UUID?, receipt: UndoReceipt?) -> CaptureFlowResult {
        let message: LocalizedStringResource = place.map { "Salvat în \($0)." } ?? "Documentul e salvat."
        let toast = receipt.map { DSToast.undo(message, receipt: $0) } ?? DSToast(title: message, actionTitle: nil)
        return .filed(toast: toast, assetID: assetID)
    }

    /// A visit saved with its paper, its toast in the kind's words (`VisitShape.toast`) with
    /// "Anulează", which takes the visit, its paper and its firm back.
    @MainActor
    static func visit(receipt: UndoReceipt, saying words: String) -> CaptureFlowResult {
        .visitSaved(toast: VisitEnding.toast(receipt, saying: words))
    }

    /// The toast the flow closes with; nil when nothing was saved.
    var toast: DSToast? {
        switch self {
        case .filed(let toast, _), .visitSaved(let toast), .removedFromInbox(let toast): toast
        case .dismissed: nil
        }
    }

    /// The same result, closing with `toast` instead.
    func showing(_ toast: DSToast) -> CaptureFlowResult {
        switch self {
        case .filed(_, let assetID): .filed(toast: toast, assetID: assetID)
        case .visitSaved: .visitSaved(toast: toast)
        case .removedFromInbox: .removedFromInbox(toast: toast)
        case .dismissed: .dismissed
        }
    }

    /// What the share-inbox item the capture was read from does when the flow closes with this
    /// result. Saved, and "Anulează" can still take it back (a filing or a visit): the item
    /// waits, hidden, until the toast is gone, and comes back to De verificat with the undo.
    /// Saved with nothing to take back: it leaves at once. Not saved: it stays. Taken out of De
    /// verificat: its own toast already says when it leaves.
    @MainActor
    func leaving(_ item: InboxItem, inbox: IntakeInbox) -> CaptureFlowResult {
        if case .removedFromInbox = self { return self }
        guard var toast = self.toast else { return self }
        guard toast.offersAction else {
            inbox.remove(item)
            return self
        }
        inbox.setAside(item)
        let afterUndo = toast.afterUndo
        toast.afterUndo = { inbox.keep(item); afterUndo?() }
        let whenGone = toast.whenGone
        toast.whenGone = { inbox.remove(item); whenGone?() }
        return showing(toast)
    }
}

/// Reads a document and walks the person through confirming it: a skeleton
/// while capture runs, then the review (or the visit flow for an invoice with
/// parts), then the one save. Present it in a sheet.
struct CaptureFlowView: View {
    let input: CaptureFlowInput
    let onClose: (CaptureFlowResult) -> Void

    @Environment(\.modelContext) private var context
    @Query(sort: \Asset.name) private var assets: [Asset]

    private var session: CaptureSession { input.session }

    var body: some View {
        NavigationStack {
            Group {
                switch session.phase {
                case .idle, .reading:
                    // Reading can be left at any moment: closing stops it and lets go of the pages.
                    CaptureReadingView { finish(.dismissed) }
                case .read(let result):
                    content(for: result)
                case .failed:
                    DSErrorState("Nu am putut citi documentul", message: "Încearcă din nou. Dacă tot nu merge, fă o poză mai clară, cu documentul întins și fără umbre.") {
                        session.read()
                    }
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Închide") { finish(.dismissed) }
                        }
                    }
                }
            }
        }
        // Starts once; a sheet SwiftUI rebuilds finds the reading already running.
        .task {
            guard session.phase == .idle else { return }
            session.read()
        }
    }

    @ViewBuilder private func content(for result: CaptureResult) -> some View {
        let review = input.start.review(of: result, assets: assets, context: context)
        if let id = CaptureStart.visitSection(for: review, assets: assets) {
            let place = UnsavedCapture.Place(review, assets: assets, context: context)
            AddVisitFlow(assetID: id, prefill: result, draftKey: place.mayWait ? input.unsaved.draftKey(.capturedVisit) : nil) { toast in
                finish(toast.map { .visitSaved(toast: $0) } ?? .dismissed)
            }
            .onChange(of: place, initial: true) { _, place in keepUnsaved(at: place) }
        } else {
            reviewView(review)
        }
    }

    private func reviewView(_ review: CaptureReview) -> some View {
        let addPages: ((CaptureRequest.Payload) -> Void)? = canAddPages ? { added in self.addPages(added) } : nil
        // Read from De verificat: the review can take the item out of it.
        var removeFromInbox: (() -> Void)?
        if let item = input.inboxItem {
            removeFromInbox = { finish(.removedFromInbox(toast: inboxDismissal(of: item))) }
        }
        // One review for the whole flow: each new reading is merged into it, keeping
        // everything the person changed (`CaptureReview.carryingEdits`).
        return CaptureReviewView(
            review: review,
            assets: assets,
            onReadWithCloud: { session.readAgain(.cloud) },
            onAddPages: addPages,
            rereading: session.rereading,
            rereadResult: session.rereadResult,
            readAgainError: session.readAgainError,
            asksToSendToProvider: session.asksToSendToProvider,
            onAnswerSending: { session.answerSending($0) },
            onRemoveFromInbox: removeFromInbox,
            start: input.start,
            draftKey: input.unsaved.draftKey(.captureReview),
            isWaiting: input.unsaved.isWaiting,
            onPlace: { keepUnsaved(at: $0) },
            onClose: { finish($0) }
        )
    }

    /// Keeps the document as it is now, headed for `place`, until it is saved or closed.
    private func keepUnsaved(at place: UnsavedCapture.Place) {
        input.unsaved.keep(session.payload ?? input.payload, at: place)
    }

    /// Photos and scans can take more pages; a PDF or pasted text can't.
    private var canAddPages: Bool {
        if case .images = session.payload ?? input.payload { return true }
        return false
    }

    /// Reads the document again with the added pages as one document.
    private func addPages(_ added: CaptureRequest.Payload) {
        guard case .images(let existing) = session.payload ?? input.payload, case .images(let more) = added, !more.isEmpty else { return }
        session.readAgain(.pages, payload: .images(existing + more))
    }

    /// Takes the item this capture was read from out of De verificat, with "Anulează", named as
    /// its row there names it.
    private func inboxDismissal(of item: InboxItem) -> DSToast {
        let inbox = IntakeInbox.shared
        // The person opened it, so it is unlocked here whatever its category.
        let title = inbox.row(for: item, lockedCategories: [], isSessionUnlocked: true).title
        return inbox.dismissal(of: item, title: title)
    }

    private func finish(_ result: CaptureFlowResult) {
        // Saved or not, this capture is over: nothing keeps reading, its pages are let go.
        session.close()
        input.unsaved.end()
        // Something shared from another app waits in De verificat while "Anulează" can bring it back.
        onClose(input.inboxItem.map { result.leaving($0, inbox: .shared) } ?? result)
    }
}

/// The skeleton shown while capture reads the document. The layout matches the
/// review, so nothing jumps when the values arrive.
private struct CaptureReadingView: View {
    /// "Închide": stops the reading and ends the capture.
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DS.Space.l) {
                DSCard {
                    HStack(spacing: DS.Space.s) {
                        RoundedRectangle(cornerRadius: DS.Radius.control, style: .continuous)
                            .fill(DS.Palette.fill)
                            .frame(width: 64, height: 84)
                        VStack(alignment: .leading, spacing: DS.Space.xs) {
                            Text(verbatim: "Poliță RCA").dsFont(.title)
                            Text(verbatim: "Citit pe telefon").dsFont(.footnote)
                        }
                    }
                }
                DSCard {
                    VStack(alignment: .leading, spacing: DS.Space.s) {
                        ForEach(0..<4, id: \.self) { _ in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(verbatim: "Număr poliță").dsFont(.footnote)
                                Text(verbatim: "RO/00/000000000").dsFont(.headline)
                            }
                        }
                    }
                }
            }
            .padding(DS.Space.m)
            .dsSkeleton(true)
            .dsReadableWidth()
            DSDelayedProgress(label: "Citesc documentul…")
                .padding(.top, DS.Space.m)
        }
        .background(DS.Palette.background)
        .navigationTitle("Citesc documentul")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("Închide", action: onClose)
            }
        }
    }
}
