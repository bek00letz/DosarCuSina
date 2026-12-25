import SwiftUI

/// One form's draft: the place its notice reads (`FormDraftNotice`), the steps it takes when the
/// person answers, and how the form ends it (`finish` after a save). The keeping itself, as the
/// person types, is `.formDraft(_:value:hasChanges:apply:)` on the form's root.
///
/// The rules, the same on every form:
/// - A draft found when the form opens waits for an answer at the top of the form: „Continuă”
///   puts it back, „Renunță” takes it away. Until then nothing new is kept, and nothing but an
///   answer takes it away: not a save, not giving up what was typed, not closing the form. It
///   waits for the next time, until its seven days are up.
/// - „Continuă” after the person typed asks first whether to replace what they typed
///   (`asksToReplace`); keeping what they typed takes the draft away; closing the question
///   without an answer changes nothing.
/// - A draft that can't be read as the form opens (the phone locked meanwhile) is left as it
///   is, and the form keeps nothing over it.
/// - After „Continuă”, a draft that left a code out says it must be typed again.
/// - A paper the form holds is kept with its pages (`.formDraftPaper`), written once, off the
///   main thread, and again when the draft went and is kept anew: whenever a draft is there, so are
///   its pages. „Continuă” brings them back (`putPaperBack`), or says the photo must be added again.
/// - Kept a moment after each change and whenever the form leaves the screen (the app goes to the
///   background, the lock comes back over it); taken away when nothing differs from the start,
///   on a save (`finish`) and when the person gives up the changes (`dsDiscardGuard`).
@MainActor
@Observable
final class FormDraft {
    /// How long after the last change it is kept: once per pause in typing, not per letter.
    static let settle: Duration = .seconds(1)

    struct Waiting: Equatable {
        var startedAt: Date
        var leftOutCode: Bool
    }

    let key: FormDrafts.Key?
    @ObservationIgnored let store: FormDrafts
    /// Where captured pages wait while a form holds them.
    @ObservationIgnored let documents: CaptureDocumentStore

    /// A draft found when the form opened, not answered yet.
    private(set) var waiting: Waiting?
    /// „Continuă” after typing: whether to replace what was typed.
    var asksToReplace = false
    /// The draft put back left a code out.
    private(set) var saysCodeLeftOut = false
    /// The draft put back came without its paper: its photo is kept only on request, or its
    /// pages are gone.
    private(set) var saysPaperLeftOut = false
    /// The draft's paper is on its way back: saving waits for it, and nothing is kept meanwhile.
    private(set) var isPuttingPaperBack = false
    /// The paper the form holds now, whose pages go with its draft.
    @ObservationIgnored private var heldPaper: CapturedDocumentRef?
    /// The pages on disk beside the draft, or on their way there, by their captured document: nil
    /// once they were taken away or couldn't be written, so the next keep writes them.
    @ObservationIgnored private var paperID: UUID?
    @ObservationIgnored private(set) var paperWork: Task<Void, Never>?
    /// Saved or given up: nothing more is kept.
    @ObservationIgnored private(set) var hasEnded = false
    /// A draft is there that couldn't be read as the form opened: nothing is kept over it.
    @ObservationIgnored private(set) var holdsUnread = false
    /// When the draft the form keeps was started: the one put back, else the first write.
    /// Kept here, so a write as the phone locks never starts it again.
    @ObservationIgnored private var startedAt: Date?
    /// Puts the waiting draft's value back in the form (`look`).
    @ObservationIgnored private var putBack: (() -> Void)?
    /// Whether the form holds something of the person's now (kept by the modifier).
    @ObservationIgnored var hasTyped = false
    @ObservationIgnored fileprivate var pendingKeep: Task<Void, Never>?

    /// - Parameter key: the form and its record; nil keeps nothing (an example's form).
    init(_ key: FormDrafts.Key?, store: FormDrafts = .standard, documents: CaptureDocumentStore = .shared()) {
        self.key = key
        self.store = store
        self.documents = documents
        // Read as the form is made, so its notice is there on the first frame, never popping in.
        switch key.map(store.stamp) {
        case .found(let stamp)?: waiting = Waiting(startedAt: stamp.startedAt, leftOutCode: stamp.leftOutCode)
        case .notNow?: holdsUnread = true
        case .none?, nil: break
        }
    }

    /// „Continuă”.
    func continueDraft() {
        if hasTyped {
            asksToReplace = true
        } else {
            putDraftBack()
        }
    }

    /// „Înlocuiește”: the draft replaces what was typed.
    func replaceTyped() {
        putDraftBack()
    }

    /// „Păstrează ce am scris”: what was typed stays, the draft goes.
    func keepTyped() {
        dropWaiting()
    }

    /// „Renunță” on the notice: the draft goes, the form stays as it opened.
    func dropWaiting() {
        guard waiting != nil else { return }
        takeAway()
        waiting = nil
    }

    /// The form closed after saving, or with nothing to save: what it kept goes, and nothing
    /// more is kept. A draft still waiting for its answer stays.
    func finish() {
        end()
    }

    /// The person gave up what they typed: what the form kept goes. A draft still waiting for
    /// its answer stays: they gave up what they typed now, not that.
    func discard() {
        end()
    }

    private func end() {
        hasEnded = true
        pendingKeep?.cancel()
        guard waiting == nil, !holdsUnread else { return }
        takeAway()
    }

    /// The draft goes, and its pages with it.
    private func takeAway() {
        if let key { store.remove(key) }
        paperID = nil
        startedAt = nil
    }

    // MARK: Keeping it

    /// Finds a draft kept for this form, once, as it opens; `apply` puts its value back in the form
    /// when the person says so.
    func look<Value: FormDraftValue>(apply: @escaping (Value) -> Void) {
        guard waiting != nil, let key else { return }
        switch store.read(key, as: Value.self) {
        case .found(let saved):
            putBack = { apply(saved.value) }
        case .notNow:
            // Locked again before it was read: it stays, and the form keeps nothing over it.
            waiting = nil
            holdsUnread = true
        case .none:
            // Not a draft this form can read (another build's): gone without a word.
            waiting = nil
        }
    }

    /// Keeps the form as it is now, or takes the draft away when nothing differs from its start.
    /// Never while a found draft waits for its answer, and never once the form ended.
    func keep<Value: FormDraftValue>(_ value: Value, hasChanges: Bool, now: Date = Date(), kept: (Value) -> DraftKept<Value>) {
        guard let key, waiting == nil, !holdsUnread, !hasEnded, !isPuttingPaperBack else { return }
        guard hasChanges else { return takeAway() }
        // Its pages may have gone with an earlier draft of this form.
        keepPages()
        let keeping = kept(value)
        let startedAt = self.startedAt ?? now
        self.startedAt = startedAt
        do {
            try store.write(keeping.value, leftOutCode: keeping.leftOutCode, startedAt: startedAt, for: key, now: now)
        } catch {
            // A draft that can't be kept leaves the form as it is: it is only a safety net.
            PersistenceLog.failed("Keeping a draft (\(key.form.rawValue))", error)
        }
    }

    // MARK: Its paper

    /// Keeps the pages of the paper the form holds now, once each, or takes away the ones kept
    /// when it holds none. Nothing while a found draft waits for its answer: they are its pages.
    func keepPaper(_ ref: CapturedDocumentRef?) {
        if ref != nil { saysPaperLeftOut = false }
        heldPaper = ref
        keepPages()
    }

    private func keepPages() {
        let id = heldPaper?.pendingID
        guard let key, waiting == nil, !holdsUnread, !hasEnded, !isPuttingPaperBack, id != paperID else { return }
        paperID = id
        let earlier = paperWork
        paperWork = Task { [store, documents] in
            // One after another, so the newest paper is the one that stays.
            await earlier?.value
            guard !self.hasEnded, self.paperID == id else { return }
            guard let id else { return store.removePaper(key) }
            var isWritten = false
            if let paper = await documents.processed(id: id) {
                do {
                    try await Task.detached(priority: .utility) { try store.keepPaper(paper, for: key) }.value
                    isWritten = true
                } catch {
                    PersistenceLog.failed("Keeping a draft's paper (\(key.form.rawValue))", error)
                }
            }
            if isWritten, !self.hasEnded, self.paperID == id { return }
            // Not whole, or the draft ended, went or took another paper while they were written.
            store.removePaper(key)
            if self.paperID == id { self.paperID = nil }
        }
    }

    /// Brings back the paper of a draft just put back, called from the form's `apply`: `take` gets
    /// it once its pages wait in capture's store again, or the kept document it was, and isn't
    /// called when there is none to give; the notice then says to add it again.
    /// - Parameters:
    ///   - leftOut: the draft had a paper and left it out (its photo is kept only on request).
    ///   - isInBinder: whether a document the binder kept is still there.
    func putPaperBack(_ ref: CapturedDocumentRef?, leftOut: Bool, isInBinder: (UUID) -> Bool, take: @escaping @MainActor (CapturedDocumentRef) -> Void) {
        switch ref {
        case nil:
            saysPaperLeftOut = leftOut
        case .kept(let id)?:
            if isInBinder(id) { take(.kept(attachmentID: id)) } else { saysPaperLeftOut = true }
        case .pending?:
            guard let key else { return }
            isPuttingPaperBack = true
            paperWork = Task { [store, documents] in
                let paper = await Task.detached(priority: .userInitiated) { store.paper(for: key) }.value
                var back: CapturedDocumentRef?
                if let paper { back = await documents.restore(paper) }
                self.isPuttingPaperBack = false
                guard let back else {
                    self.saysPaperLeftOut = true
                    return
                }
                // Closed meanwhile: the pages stay with the draft, not in memory.
                guard !self.hasEnded else { return await documents.release(back) }
                self.paperID = paper?.document.id
                self.heldPaper = back
                take(back)
            }
        }
    }

    private func putDraftBack() {
        guard let found = waiting else { return }
        putBack?()
        waiting = nil
        startedAt = found.startedAt
        saysCodeLeftOut = found.leftOutCode
    }
}

extension View {
    /// Keeps `value` as `draft`'s while `hasChanges`, puts a found draft back through `apply` when
    /// the person says so, and lets `dsDiscardGuard` take it away when they give up. Apply it to
    /// the form's root, beside `dsDiscardGuard`; put `FormDraftNotice(draft)` at the top of the
    /// form's content.
    ///
    /// `hasTyped` says whether what the form holds is the person's, when that is less than
    /// `hasChanges` (a paper read for them): „Continuă” asks before replacing only what is theirs.
    ///
    /// `kept` says what of the value a draft keeps: never a code (say whether one was left out),
    /// card numbers masked as any save masks them.
    func formDraft<Value: FormDraftValue>(_ draft: FormDraft, value: Value, hasChanges: Bool, hasTyped: Bool? = nil,
                                          kept: @escaping (Value) -> DraftKept<Value>,
                                          apply: @escaping (Value) -> Void) -> some View {
        modifier(FormDraftKeeping(draft: draft, value: value, hasChanges: hasChanges, hasTyped: hasTyped ?? hasChanges, kept: kept, apply: apply))
    }
}

extension View {
    /// Keeps the pages of the paper a form holds beside its draft (`FormDraft.keepPaper`). Pass nil
    /// for a paper whose photo isn't kept. Beside `.formDraft`.
    func formDraftPaper(_ draft: FormDraft, _ paper: CapturedDocumentRef?) -> some View {
        onChange(of: FormDraftPaperState(paper: paper, waits: draft.waiting != nil), initial: true) { _, now in draft.keepPaper(now.paper) }
    }
}

private struct FormDraftPaperState: Equatable {
    var paper: CapturedDocumentRef?
    /// A draft waits for its answer: once it has one, the form's own paper is kept.
    var waits: Bool
}

private struct FormDraftKeeping<Value: FormDraftValue>: ViewModifier {
    let draft: FormDraft
    let value: Value
    let hasChanges: Bool
    let hasTyped: Bool
    let kept: (Value) -> DraftKept<Value>
    let apply: (Value) -> Void

    @Environment(\.scenePhase) private var scenePhase
    /// A kept draft was looked for, once, as the form opened.
    @State private var hasLooked = false

    func body(content: Content) -> some View {
        content
            .environment(\.dsDiscardDraft, DSDiscardDraftAction(draft: draft))
            .task {
                guard !hasLooked else { return }
                hasLooked = true
                draft.look(apply: apply)
            }
            .onChange(of: hasTyped, initial: true) { _, holds in draft.hasTyped = holds }
            .onChange(of: value) { keepSoon() }
            // What it goes with may start or stop being kept while the value stays (a document read).
            .onChange(of: hasChanges) { keepSoon() }
            .onChange(of: scenePhase) { _, phase in if phase != .active { keepNow() } }
            .onDisappear { keepNow() }
    }

    private func keepSoon() {
        guard draft.waiting == nil, !draft.hasEnded else { return }
        draft.pendingKeep?.cancel()
        let snapshot = self
        draft.pendingKeep = Task { @MainActor in
            try? await Task.sleep(for: FormDraft.settle)
            guard !Task.isCancelled else { return }
            snapshot.keep()
        }
    }

    private func keepNow() {
        draft.pendingKeep?.cancel()
        keep()
    }

    private func keep() {
        draft.keep(value, hasChanges: hasChanges, kept: kept)
    }
}

/// The action `dsDiscardGuard` calls when the person gives up the changes: the draft goes too.
struct DSDiscardDraftAction: Equatable {
    fileprivate let draft: FormDraft

    @MainActor func callAsFunction() { draft.discard() }

    static func == (lhs: Self, rhs: Self) -> Bool { lhs.draft === rhs.draft }
}

extension EnvironmentValues {
    @Entry var dsDiscardDraft: DSDiscardDraftAction? = nil
}
