import Foundation
import SwiftData

/// What a form keeps of what the person typed and hasn't saved, so closing the app, the lock
/// coming back or a crash never loses it: one draft per form and record, on this phone only.
///
/// - **Where:** Application Support/Drafts, one small JSON file each, kept out of the phone's
///   own backups, never synced and never in a `.dosar` backup.
/// - **Protection:** `completeUnlessOpen`, so the write as the phone locks still lands; a draft is
///   read only while the phone is unlocked (a form is on screen).
/// - **What is kept:** only what the form says it keeps (`DraftKept`, from `formDraft`'s `kept`):
///   never a code typed into a secret field, card numbers masked as on any save.
/// - **How long:** seven days from its last change (`sweep`), or until it is saved, given up, or
///   its record goes (`forgetMissing`); „Pornește cu un dosar gol” takes them all (`removeAll`).
/// - **A paper** the form holds (a visit's invoice, „Am rezolvat”'s new document) waits beside its
///   draft in a folder of its own (`keepPaper`), protected alike, and goes with it.
/// - **After an update:** a value a form gains later is read with a default (`KeyedDecodingContainer.kept`),
///   so a draft kept before it still opens; the version is raised only when an older draft can't
///   be read at all. `OldDraftsTests` reads one of each form as the first version wrote it.
/// - **A draft this build can't read** (another form's, a newer version's) is dropped without a word.
struct FormDrafts: Sendable {
    /// The app's own.
    static let standard = FormDrafts(directory: URL.applicationSupportDirectory.appending(path: "Drafts", directoryHint: .isDirectory))

    /// How long a draft waits after its last change.
    static let keptFor: TimeInterval = 7 * 24 * 60 * 60

    /// The form a draft belongs to; with `Key.id`, the record or the place it was opened for.
    enum Form: String, Codable, CaseIterable, Sendable {
        /// A section's „Editează” (`AssetEditSheet`), for the section.
        case sectionEdit
        /// A document's „Editează” (`DocumentEditSheet`), for the document.
        case documentEdit
        /// A deadline's „Editează” (`DeadlineEditSheet`), for the deadline.
        case deadlineEdit
        /// A new deadline (`DeadlineForm`), for the section it is added to.
        case newDeadline
        /// A visit, repair or purchase (`AddVisitFlow`), for its section.
        case visit
        /// „Am rezolvat” (`ObligationCompleteSheet`), for the deadline and its cycle.
        case completion
        /// The review of a document being read (`CaptureReviewView`), for the item it waits as in
        /// De verificat (`UnsavedCapture`).
        case captureReview
        /// The visit form a document being read opens instead, for the same item.
        case capturedVisit

        /// Whether the draft's id names a record whose deletion takes the draft with it.
        var record: RecordKind {
            switch self {
            case .sectionEdit, .documentEdit, .newDeadline, .visit: .section
            case .deadlineEdit, .completion: .deadline
            case .captureReview, .capturedVisit: .inboxItem
            }
        }

        enum RecordKind: Sendable { case section, deadline, inboxItem }
    }

    struct Key: Hashable, Sendable {
        var form: Form
        /// The record's id, and for a completion its cycle too (`<id>-<day>`).
        var id: String

        init(_ form: Form, _ id: UUID) {
            self.form = form
            self.id = id.uuidString.lowercased()
        }

        init(_ form: Form, _ id: UUID, cycle: CalendarDay) {
            self.form = form
            self.id = "\(id.uuidString.lowercased())_\(cycle.isoString)"
        }

        /// The record it names.
        var recordID: UUID? {
            UUID(uuidString: String(id.prefix(36)))
        }

        fileprivate var fileName: String { "\(baseName).json" }
        /// The folder its paper waits in.
        fileprivate var paperName: String { "\(baseName)\(FormDrafts.paperSuffix)" }
        private var baseName: String { "\(form.rawValue)-\(id)" }

        fileprivate init?(fileName: String) {
            guard fileName.hasSuffix(".json") else { return nil }
            let base = fileName.dropLast(5)
            guard let dash = base.firstIndex(of: "-"), let form = Form(rawValue: String(base[..<dash])) else { return nil }
            self.form = form
            self.id = String(base[base.index(after: dash)...])
        }
    }

    /// A draft as kept: when it was started and last changed, whether a code was left out, and
    /// the form's value.
    struct Saved<Value: Codable>: Codable {
        /// What this build writes; any other is dropped.
        static var currentVersion: Int { 1 }

        var version = Self.currentVersion
        var startedAt: Date
        var changedAt: Date
        /// A code was typed and not kept: after „Continuă” the form says it must be typed again.
        var leftOutCode: Bool
        var value: Value
    }

    let directory: URL

    /// What is kept for a key: nothing, a file that can't be read now (the phone is locked: it
    /// stays as it is), or what it holds. A file read but not a draft this build knows (another
    /// form's, another version's) is dropped, and reads as nothing.
    enum Found<Value> {
        case none
        case notNow
        case found(Value)

        var value: Value? {
            if case .found(let value) = self { return value }
            return nil
        }
    }

    /// The draft kept for `key`, read as `Value`.
    func read<Value: Codable>(_ key: Key, as: Value.Type) -> Found<Saved<Value>> {
        decoded(key) { saved in saved.version == Saved<Value>.currentVersion }
    }

    /// What the notice says of the draft kept for `key`, without reading its value: when it was
    /// started and whether it left a code out.
    func stamp(_ key: Key) -> Found<Stamp> {
        decoded(key) { $0.version == Saved<JSONValue>.currentVersion }
    }

    private func decoded<Value: Decodable>(_ key: Key, accepts: (Value) -> Bool) -> Found<Value> {
        let url = file(key)
        guard FileManager.default.fileExists(atPath: url.path(percentEncoded: false)) else { return .none }
        guard let data = try? Data(contentsOf: url) else { return .notNow }
        guard let value = try? MachineText.jsonDecoder().decode(Value.self, from: data), accepts(value) else {
            remove(key)
            return .none
        }
        return .found(value)
    }

    struct Stamp: Decodable, Equatable {
        var version: Int
        var startedAt: Date
        var changedAt: Date
        var leftOutCode: Bool
    }

    /// Keeps `value` for `key`, started at `startedAt` (the form keeps it, so a write while the
    /// file can't be read never starts it again), changed at `now`.
    func write<Value: Codable>(_ value: Value, leftOutCode: Bool, startedAt: Date, for key: Key, now: Date = Date()) throws {
        let saved = Saved(startedAt: startedAt, changedAt: now, leftOutCode: leftOutCode, value: value)
        let data = try MachineText.jsonEncoder().encode(saved)
        try prepareDirectory()
        try data.write(to: file(key), options: [.atomic, .completeFileProtectionUnlessOpen])
    }

    func remove(_ key: Key) {
        try? FileManager.default.removeItem(at: file(key))
        removePaper(key)
    }

    // MARK: Its paper

    fileprivate static let paperSuffix = ".paper"
    private static let paperManifest = "paper.json"
    /// How long pages wait for their draft, which is written a moment after them.
    static let paperAloneFor: TimeInterval = 60 * 60

    /// What a kept paper's folder says of its pages.
    private struct Paper: Codable {
        var document: StoredDocument
        var framing: DocumentFraming
    }

    /// Keeps the pages of the paper the form holds, in place of any kept before: whole, or not at
    /// all (they are written beside and moved in).
    func keepPaper(_ paper: ProcessedDocument, for key: Key) throws {
        try prepareDirectory()
        let staging = directory.appending(path: "\(UUID().uuidString.lowercased())\(Self.paperSuffix)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: staging) }
        func write(_ data: Data, _ name: String) throws {
            try data.write(to: staging.appending(path: name), options: .completeFileProtectionUnlessOpen)
        }
        for (page, data) in zip(paper.document.pages, paper.pageData) { try write(data, page.name) }
        if let thumbnail = paper.document.thumbnail, let data = paper.thumbnailData { try write(data, thumbnail.name) }
        if let original = paper.document.original, let data = paper.originalPDF { try write(data, original.name) }
        try write(try MachineText.jsonEncoder().encode(Paper(document: paper.document, framing: paper.framing)), Self.paperManifest)
        removePaper(key)
        try FileManager.default.moveItem(at: staging, to: paperFolder(key))
    }

    /// The pages kept for `key`, or nil when there are none or one of them can't be read.
    func paper(for key: Key) -> ProcessedDocument? {
        let folder = paperFolder(key)
        func read(_ name: String) -> Data? { try? Data(contentsOf: folder.appending(path: name)) }
        guard let manifest = read(Self.paperManifest), let paper = try? MachineText.jsonDecoder().decode(Paper.self, from: manifest) else { return nil }
        let pages = paper.document.pages.compactMap { read($0.name) }
        let original = paper.document.original.flatMap { read($0.name) }
        guard pages.count == paper.document.pages.count, (original == nil) == (paper.document.original == nil) else { return nil }
        return ProcessedDocument(document: paper.document, pageData: pages, thumbnailData: paper.document.thumbnail.flatMap { read($0.name) },
                                 originalPDF: original, framing: paper.framing)
    }

    func removePaper(_ key: Key) {
        try? FileManager.default.removeItem(at: paperFolder(key))
    }

    private func paperFolder(_ key: Key) -> URL {
        directory.appending(path: key.paperName, directoryHint: .isDirectory)
    }

    /// Takes away pages whose draft was never written, or that were never whole.
    private func sweepPapers(now: Date) {
        let kept = Set(keys().map(\.paperName))
        let names = (try? FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false))) ?? []
        for name in names where name.hasSuffix(Self.paperSuffix) && !kept.contains(name) {
            let folder = directory.appending(path: name, directoryHint: .isDirectory)
            let made = (try? folder.resourceValues(forKeys: [.creationDateKey]))?.creationDate ?? .distantPast
            if now.timeIntervalSince(made) > Self.paperAloneFor { try? FileManager.default.removeItem(at: folder) }
        }
    }

    /// Every draft, by its key.
    func keys() -> [Key] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false))) ?? []
        return names.compactMap(Key.init(fileName:))
    }

    /// Takes away every draft last changed more than `keptFor` before `now`, and every one this
    /// build can't read. One that can't be read now (the phone is locked) stays as it is.
    func sweep(now: Date = Date()) {
        for key in keys() {
            switch stamp(key) {
            case .found(let found) where now.timeIntervalSince(found.changedAt) > Self.keptFor: remove(key)
            case .none, .notNow, .found: continue
            }
        }
        sweepPapers(now: now)
    }

    /// Takes away every draft whose record is gone (`exists` says which still are).
    func forgetMissing(exists: (Form.RecordKind, UUID) -> Bool) {
        for key in keys() {
            guard let id = key.recordID, exists(key.form.record, id) else {
                remove(key)
                continue
            }
        }
    }

    /// Takes away every draft („Pornește cu un dosar gol”).
    func removeAll() {
        try? FileManager.default.removeItem(at: directory)
    }

    private func file(_ key: Key) -> URL {
        directory.appending(path: key.fileName)
    }

    private func prepareDirectory() throws {
        guard !FileManager.default.fileExists(atPath: directory.path(percentEncoded: false)) else { return }
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var folder = directory
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
    }
}

/// What a form keeps in a draft: its own value, compared to tell a change and written as JSON.
/// What of it is kept (never a code, card numbers masked) is the form's to say, with no default
/// (`formDraft(_:value:hasChanges:kept:apply:)`). Sendable, because a value read from the file is
/// handed to the form's own closure on the main actor (`FormDraft.putBack`).
typealias FormDraftValue = Codable & Equatable & Sendable

extension KeyedDecodingContainer {
    /// A draft's value, or `fallback` when the draft was kept before the form had it, or holds
    /// something this build can't read there: the rest of the draft still opens.
    func kept<Value: Decodable>(_ key: Key, else fallback: Value) -> Value {
        (try? decodeIfPresent(Value.self, forKey: key)) ?? fallback
    }

    /// The same, for a value that may be empty.
    func kept<Value: Decodable>(_ key: Key) -> Value? {
        try? decodeIfPresent(Value.self, forKey: key)
    }
}

/// A value as a draft keeps it, and whether a code was left out of it.
struct DraftKept<Value> {
    var value: Value
    var leftOutCode: Bool
}

extension FormDrafts {
    /// As the store opens: drafts past their seven days go, and so does every draft whose
    /// section or deadline is no longer in the binder (deleted here, or on another device) or whose
    /// item is no longer in De verificat (`inbox`), once everything iCloud is bringing has come
    /// (`CloudArrival`).
    @MainActor
    func tidy(in context: ModelContext, inbox: ShareInbox? = .shared(), now: Date = Date()) {
        sweep(now: now)
        guard CloudArrival.of(context.container).isWhole else { return }
        // Nil when what waits can't be told now: those drafts stay.
        let waiting = inbox?.waitingItems().map { Set($0.map(\.id)) }
        forgetMissing { kind, id in
            switch kind {
            case .inboxItem:
                waiting?.contains(id) ?? true
            case .section:
                (try? context.fetchCount(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id }))).map { $0 > 0 } ?? true
            case .deadline:
                (try? context.fetchCount(FetchDescriptor<Obligation>(predicate: #Predicate { $0.id == id }))).map { $0 > 0 } ?? true
            }
        }
    }
}
