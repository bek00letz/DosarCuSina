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

    /// A draft found when the form opened, not answered yet.
    fileprivate(set) var waiting: Waiting?
    /// „Continuă” after typing: whether to replace what was typed.
    var asksToReplace = false
    /// The draft put back left a code out.
    fileprivate(set) var saysCodeLeftOut = false
    /// Saved or given up: nothing more is kept.
    @ObservationIgnored fileprivate(set) var hasEnded = false
    /// A draft is there that couldn't be read as the form opened: nothing is kept over it.
    @ObservationIgnored fileprivate(set) var holdsUnread = false
    /// When the draft the form keeps was started: the one put back, else the first write.
    /// Kept here, so a write as the phone locks never starts it again.
    @ObservationIgnored fileprivate(set) var startedAt: Date?
    /// Puts the waiting draft's value back in the form (set by the modifier).
    @ObservationIgnored fileprivate var putBack: (() -> Void)?
    /// Whether the person typed since the form opened (kept by the modifier).
    @ObservationIgnored var hasTyped = false
    @ObservationIgnored fileprivate var pendingKeep: Task<Void, Never>?

    /// - Parameter key: the form and its record; nil keeps nothing (an example's form).
    init(_ key: FormDrafts.Key?, store: FormDrafts = .standard) {
        self.key = key
        self.store = store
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
        if let key { store.remove(key) }
        waiting = nil
        startedAt = nil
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
        guard waiting == nil, !holdsUnread, let key else { return }
        store.remove(key)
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
    /// `kept` says what of the value a draft keeps: never a code (say whether one was left out),
    /// card numbers masked as any save masks them.
    func formDraft<Value: FormDraftValue>(_ draft: FormDraft, value: Value, hasChanges: Bool,
                                          kept: @escaping (Value) -> DraftKept<Value>,
                                          apply: @escaping (Value) -> Void) -> some View {
        modifier(FormDraftKeeping(draft: draft, value: value, hasChanges: hasChanges, kept: kept, apply: apply))
    }
}

private struct FormDraftKeeping<Value: FormDraftValue>: ViewModifier {
    let draft: FormDraft
    let value: Value
    let hasChanges: Bool
    let kept: (Value) -> DraftKept<Value>
    let apply: (Value) -> Void

    @Environment(\.scenePhase) private var scenePhase
    /// The value the form opened with, to tell whether the person typed since.
    @State private var opening: Value?

    func body(content: Content) -> some View {
        content
            .environment(\.dsDiscardDraft, DSDiscardDraftAction(draft: draft))
            .task { look() }
            .onChange(of: value) { _, new in
                draft.hasTyped = opening.map { $0 != new } ?? false
                keepSoon()
            }
            .onChange(of: scenePhase) { _, phase in if phase != .active { keepNow() } }
            .onDisappear { keepNow() }
    }

    /// Finds a draft kept for this form, once, as it opens.
    private func look() {
        guard opening == nil else { return }
        opening = value
        guard draft.waiting != nil, let key = draft.key else { return }
        switch draft.store.read(key, as: Value.self) {
        case .found(let saved):
            draft.putBack = { apply(saved.value) }
        case .notNow:
            // Locked again before it was read: it stays, and the form keeps nothing over it.
            draft.waiting = nil
            draft.holdsUnread = true
        case .none:
            // Not a draft this form can read (another build's): gone without a word.
            draft.waiting = nil
        }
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

    /// Keeps the form as it is now, or takes the draft away when nothing differs from its start.
    /// Never while a found draft waits for its answer, and never once the form ended.
    private func keep() {
        guard let key = draft.key, draft.waiting == nil, !draft.holdsUnread, !draft.hasEnded else { return }
        guard hasChanges else {
            draft.store.remove(key)
            draft.startedAt = nil
            return
        }
        let keeping = kept(value)
        let now = Date()
        let startedAt = draft.startedAt ?? now
        draft.startedAt = startedAt
        do {
            try draft.store.write(keeping.value, leftOutCode: keeping.leftOutCode, startedAt: startedAt, for: key, now: now)
        } catch {
            // A draft that can't be kept leaves the form as it is: it is only a safety net.
            PersistenceLog.failed("Keeping a draft (\(key.form.rawValue))", error)
        }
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
