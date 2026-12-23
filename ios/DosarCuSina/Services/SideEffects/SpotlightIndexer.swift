import AppIntents
import CoreSpotlight
import Foundation
import SwiftData
import UIKit
import UniformTypeIdentifiers

/// Keeps the iPhone's search (Spotlight) showing what `SpotlightCatalog` allows, and
/// nothing else. It is the coordinator's one Spotlight indexer: it runs after every
/// pass, so it reacts to saves the way reminders and widgets do.
///
/// Only what changed is written: a ledger on this phone remembers each indexed
/// identifier with a fingerprint of what it shows, so a pass sends only new or changed
/// entries and deletes the ones that went away (deleted, locked, archived, made an
/// example), in one batch. The index keeps a token of the last batch; when it doesn't
/// match the ledger (a phone restored from a backup, an index the system cleared), the
/// app's whole index is deleted and written again, so the two never drift apart.
///
/// With "Arată în căutarea iPhone-ului" off, or with the whole app locked, the app's whole
/// index is deleted once and nothing is written until that changes (`showsAnything`).
///
/// A pass only reads what the index should show, where the binder lives, and hands it on: it
/// never waits for Core Spotlight, which answers on its own queue (`SystemSpotlightIndex`), so
/// an index that is slow to answer, or never does, holds up neither the screen nor the
/// coordinator's next pass (reminders, the badge, widgets). One batch is sent at a time, and
/// always the newest state asked for: a state asked for while a batch was out replaces any
/// other still waiting, and is sent as soon as the index answers. The ledger is written only
/// for a batch the index kept.
///
/// The app has one indexer (`shared`), whichever coordinator is running: when the store opens
/// again under another container, the new coordinator hands its states to the same one, so the
/// two never write at once, and a state read from the retired container that hasn't gone out
/// yet never goes (`ContainerHolder`).
///
/// While a batch is out or waiting, the indexer asks iOS for time in the background
/// (`BackgroundTimeAsking`), so a lock or a change made just before the app leaves the screen, or
/// from a reminder, the widget or Siri, still reaches the iPhone's search. When iOS says the time
/// is up, it lets go; what wasn't sent is sent when the app runs again.
@MainActor
public final class SpotlightIndexer: SideEffectIndexer, ContainerHolder {
    /// The app's one indexer: the phone's index, or in a test run's host one in memory
    /// (`TestHostStandIns`).
    public static let shared: SpotlightIndexer = BuildInfo.isTestHost
        ? SpotlightIndexer(index: TestHostStandIns.Spotlight(), ledger: TestHostStandIns.spotlightLedger,
                           backgroundTime: TestHostStandIns.BackgroundTime())
        : SpotlightIndexer()

    /// What the last pass did, for Settings and tests.
    public struct Change: Equatable, Sendable {
        public var indexed: [String] = []
        public var removed: [String] = []
        public var removedEverything = false
    }

    /// What the index should show: these entries, or nothing of the app at all.
    enum Wanted: Sendable {
        case entries([SpotlightEntry])
        case nothing
    }

    public private(set) var lastChange: Change?

    private let index: any SpotlightIndexClient
    private let ledger: SpotlightLedgerStore
    private let isEnabled: @MainActor () -> Bool
    private let locale: Locale
    private let backgroundTime: any BackgroundTimeAsking
    /// The newest state asked for and not yet sent, with the container it was read from; a newer
    /// one replaces it.
    private var wanted: (state: Wanted, from: ObjectIdentifier)?
    /// The one batch on its way, if any.
    private var writing: Task<Void, Never>?
    /// The time iOS gives while a batch is out or waiting, if it gave any.
    private var heldTime: BackgroundTimeToken?

    public init(
        index: any SpotlightIndexClient = SystemSpotlightIndex(),
        ledger: SpotlightLedgerStore = .standard,
        isEnabled: @escaping @MainActor () -> Bool = { SpotlightIndexer.showsAnything(AppPreferences.shared) },
        locale: Locale = .dosarDefault,
        backgroundTime: any BackgroundTimeAsking = SystemBackgroundTime()
    ) {
        self.index = index
        self.ledger = ledger
        self.isEnabled = isEnabled
        self.locale = locale
        self.backgroundTime = backgroundTime
        ContainerRetirement.add(self)
    }

    /// The store no longer runs on `container`: what was read from it and hasn't gone out never
    /// goes. The coordinator of the container it runs on now sends its own.
    func containerRetired(_ container: ModelContainer) {
        if wanted?.from == ObjectIdentifier(container) { wanted = nil }
    }

    /// Whether anything of the app may be in the iPhone's search: the setting is on and the
    /// whole app isn't locked. Someone who locks the whole app finds nothing of it outside.
    public static func showsAnything(_ preferences: AppPreferences) -> Bool {
        preferences.showsInSpotlight && SearchPrivacy.outsideListsAnything(appLockEnabled: preferences.appLockEnabled)
    }

    /// Reads what the index should show and hands it on, without waiting for the index.
    public func reconcile(obligations: [ObligationSnapshot], context: ModelContext) async {
        // A pass of a container the store no longer runs on says nothing about what it holds now.
        guard !ContainerRetirement.isRetired(context.container) else { return }
        let from = ObjectIdentifier(context.container)
        guard isEnabled() else { return want(.nothing, from: from) }
        guard let entries = try? SpotlightCatalog.entries(obligations: obligations, in: context, locale: locale) else { return }
        want(.entries(entries), from: from)
    }

    /// Returns once every state asked for so far has been sent, or given up on: for tests, which
    /// read the index after a pass. Nothing in the app waits for it.
    public func written() async {
        while let writing { await writing.value }
    }

    private func want(_ state: Wanted, from container: ObjectIdentifier) {
        wanted = (state, container)
        holdTime()
        guard writing == nil else { return }
        writing = Task { [weak self] in await self?.sendWhatIsWanted() }
    }

    /// Sends the newest state asked for, one batch at a time, until none is waiting.
    private func sendWhatIsWanted() async {
        while let next = wanted {
            wanted = nil
            switch next.state {
            case .entries(let entries): await show(entries)
            case .nothing: await removeEverything()
            }
        }
        writing = nil
        letGoOfTime()
    }

    /// Asks iOS to keep the app running while something is out or waiting, once.
    private func holdTime() {
        guard heldTime == nil else { return }
        heldTime = backgroundTime.begin { [weak self] in
            // Time is up: what waits stays wanted, and goes when the app runs again.
            self?.letGoOfTime()
        }
    }

    private func letGoOfTime() {
        guard let held = heldTime else { return }
        heldTime = nil
        backgroundTime.end(held)
    }

    private func show(_ entries: [SpotlightEntry]) async {
        var known = ledger.load()
        var change = Change()
        do {
            // The index and the ledger describe the same batch, or everything is written again.
            if try await index.lastState() != known.state {
                try await index.deleteAll()
                known = .empty
                change.removedEverything = true
            }
            // A newer state was asked for while the index answered: that one is sent instead, from
            // what is in the index now.
            if wanted != nil {
                if change.removedEverything { ledger.save(.empty) }
                return
            }
            let wantedEntries = Dictionary(entries.map { ($0.identifier, $0) }, uniquingKeysWith: { first, _ in first })
            let upserts = wantedEntries.values.filter { known.entries[$0.identifier] != $0.fingerprint }
                .sorted { $0.identifier < $1.identifier }
            let removals = known.entries.keys.filter { wantedEntries[$0] == nil }.sorted()
            if !upserts.isEmpty || !removals.isEmpty {
                let state = Data(UUID().uuidString.utf8)
                try await index.apply(upserts: upserts, removals: removals, state: state)
                known = SpotlightLedger(entries: wantedEntries.mapValues(\.fingerprint), state: state, isCleared: false)
                change.indexed = upserts.map(\.identifier)
                change.removed = removals
            }
            if change != Change() { ledger.save(known) }
            lastChange = change
        } catch {
            // Not written (the phone is locked, the index is busy): the ledger stays as it
            // was, so the next pass sends the same changes again.
        }
    }

    /// Deletes the app's whole index, once, and remembers that it did.
    private func removeEverything() async {
        let known = ledger.load()
        guard !known.isCleared || !known.entries.isEmpty else { return }
        do {
            try await index.deleteAll()
            ledger.save(.cleared)
            lastChange = Change(removedEverything: true)
        } catch {
            // Tried again on the next pass.
        }
    }
}

// MARK: - Time in the background

/// One stretch of time iOS gave the app in the background.
public struct BackgroundTimeToken: Hashable, Sendable {
    let rawValue: Int
}

/// Asks iOS to keep the app running a little while in the background, so work already started
/// can end; tests stand in for it.
@MainActor
public protocol BackgroundTimeAsking {
    /// Asks for time; `timeIsUp` is called when iOS gives no more. Nil when there is none to give.
    func begin(timeIsUp: @escaping @MainActor @Sendable () -> Void) -> BackgroundTimeToken?
    /// The work ended: the time is given back.
    func end(_ token: BackgroundTimeToken)
}

/// The app's background time (`UIApplication.beginBackgroundTask`).
public struct SystemBackgroundTime: BackgroundTimeAsking {
    public init() {}

    public func begin(timeIsUp: @escaping @MainActor @Sendable () -> Void) -> BackgroundTimeToken? {
        let task = UIApplication.shared.beginBackgroundTask(withName: "Spotlight") {
            MainActor.assumeIsolated { timeIsUp() }
        }
        return task == .invalid ? nil : BackgroundTimeToken(rawValue: task.rawValue)
    }

    public func end(_ token: BackgroundTimeToken) {
        UIApplication.shared.endBackgroundTask(UIBackgroundTaskIdentifier(rawValue: token.rawValue))
    }
}

// MARK: - The index

/// The part of Core Spotlight the indexer uses, so tests can stand in for it. Its calls may take
/// as long as the system's index takes to answer, or never return: the indexer never waits for
/// them on the main thread or inside a pass.
public protocol SpotlightIndexClient: Sendable {
    /// The token written with the last batch, or nil when there is none.
    func lastState() async throws -> Data?
    /// Writes and deletes in one batch, then records `state`.
    func apply(upserts: [SpotlightEntry], removals: [String], state: Data) async throws
    /// Deletes everything the app has in the index.
    func deleteAll() async throws
}

/// The app's Core Spotlight index. Its items are readable only while the phone is
/// unlocked (complete file protection), never expire on their own, and a deadline is
/// linked to its Siri and Shortcuts entity on iOS 27.
///
/// Every call to Core Spotlight, making the index and asking whether indexing is available
/// included, runs on a queue of its own, never the main thread and never one of Swift's shared
/// threads: when the system's index is busy and a call waits for it, only this queue waits.
public actor SystemSpotlightIndex: SpotlightIndexClient {
    private let name: String
    private let queue: DispatchSerialQueue
    /// Made on the queue, the first time it is needed.
    private var made: CSSearchableIndex?

    public nonisolated var unownedExecutor: UnownedSerialExecutor { queue.asUnownedSerialExecutor() }

    public init(name: String = "DosarCuSina") {
        self.name = name
        queue = DispatchSerialQueue(label: "com.ar.dosarcusina.spotlight", qos: .utility)
    }

    private var index: CSSearchableIndex {
        if let made { return made }
        let index = CSSearchableIndex(name: name, protectionClass: .complete)
        made = index
        return index
    }

    /// Whether its calls run away from the main thread, as they all do: for tests.
    func runsAwayFromTheMainThread() -> Bool {
        !Thread.isMainThread
    }

    public func lastState() async throws -> Data? {
        guard CSSearchableIndex.isIndexingAvailable() else { return nil }
        let index = self.index
        return try await withCheckedThrowingContinuation { continuation in
            index.fetchLastClientState { state, error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume(returning: state) }
            }
        }
    }

    public func apply(upserts: [SpotlightEntry], removals: [String], state: Data) async throws {
        guard CSSearchableIndex.isIndexingAvailable() else { return }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
            writeBatch(upserts: upserts, removals: removals, state: state) { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            }
        }
    }

    /// One batch from its start to its end, with no suspension between them, so no other call
    /// into the index lands inside it. Ending it with the token commits it; `ended` says whether
    /// it was kept.
    private func writeBatch(
        upserts: [SpotlightEntry], removals: [String], state: Data,
        ended: @escaping @Sendable ((any Error)?) -> Void
    ) {
        let index = self.index
        index.beginBatch()
        if !upserts.isEmpty { index.indexSearchableItems(upserts.map(Self.item), completionHandler: nil) }
        if !removals.isEmpty { index.deleteSearchableItems(withIdentifiers: removals, completionHandler: nil) }
        index.endBatch(withClientState: state, completionHandler: ended)
    }

    public func deleteAll() async throws {
        guard CSSearchableIndex.isIndexingAvailable() else { return }
        let index = self.index
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
            index.deleteAllSearchableItems { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            }
        }
    }

    static func item(_ entry: SpotlightEntry) -> CSSearchableItem {
        let attributes = CSSearchableItemAttributeSet(contentType: .content)
        attributes.title = entry.title
        attributes.displayName = entry.title
        attributes.contentDescription = entry.detail
        attributes.keywords = entry.keywords
        let item = CSSearchableItem(uniqueIdentifier: entry.identifier, domainIdentifier: entry.kind.rawValue, attributeSet: attributes)
        // Items expire after a month unless told otherwise; these live as long as the record.
        item.expirationDate = .distantFuture
        if #available(iOS 27.0, *), case .obligation(let id) = entry.route {
            item.relatedAppEntityIdentifier = EntityIdentifier(for: ObligationEntity.self, identifier: id)
        }
        return item
    }
}

// MARK: - The ledger

/// What the app last wrote to the index: each identifier with the fingerprint of what
/// it shows, and the token written with that batch. No titles, only fingerprints.
public struct SpotlightLedger: Codable, Equatable, Sendable {
    public var entries: [String: String]
    public var state: Data?
    /// The whole index was deleted and nothing written since.
    public var isCleared: Bool

    public static let empty = SpotlightLedger(entries: [:], state: nil, isCleared: false)
    public static let cleared = SpotlightLedger(entries: [:], state: nil, isCleared: true)
}

/// The ledger, kept in a file on this phone, left out of the phone's backups: a
/// restored phone starts with an empty index, so it starts with no ledger either.
public struct SpotlightLedgerStore: Sendable {
    public let url: URL

    public init(url: URL) {
        self.url = url
    }

    public static var standard: SpotlightLedgerStore {
        SpotlightLedgerStore(url: URL.applicationSupportDirectory.appending(path: "Spotlight/ledger.json"))
    }

    public func load() -> SpotlightLedger {
        guard let data = try? Data(contentsOf: url) else { return .empty }
        return (try? JSONDecoder().decode(SpotlightLedger.self, from: data)) ?? .empty
    }

    public func save(_ ledger: SpotlightLedger) {
        do {
            let folder = url.deletingLastPathComponent()
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try JSONEncoder().encode(ledger).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var file = url
            try? file.setResourceValues(values)
        } catch {
            // A ledger that couldn't be written no longer matches the index's token, so
            // the next pass writes everything again.
        }
    }
}
