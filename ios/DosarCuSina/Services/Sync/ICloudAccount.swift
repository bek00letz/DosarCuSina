import CloudKit
import CryptoKit
import Foundation

/// The iCloud account the phone is signed into, as far as the binder needs to know: whether
/// there is one, and which one (an opaque id, kept only as a digest on this phone).
///
/// It is an input to whether the binder syncs (`PersistenceController.choice`): iCloud's
/// mirroring clears a store's local copy when the account it synced with goes or changes, so
/// the store opens with iCloud only for the account it synced with before (or the first one),
/// and only once that is known.
public enum ICloudAccount: Equatable, Sendable {
    /// Signed in. `id` is a digest of the account's id for this app; nil when iCloud didn't say.
    case signedIn(id: String?)
    /// No account, iCloud is off for the app, or a restriction keeps it out.
    case none
    /// iCloud couldn't say just now (no network the first time, the account being set up).
    case unknown
}

/// Reads the account. The app's own reads CloudKit; tests give one of their own.
public protocol ICloudAccountReader: Sendable {
    func current() async -> ICloudAccount
}

/// The account as CloudKit sees it, for the binder's container.
public struct SystemICloudAccountReader: ICloudAccountReader {
    let containerIdentifier: String

    public init(containerIdentifier: String = PersistenceController.cloudKitContainer) {
        self.containerIdentifier = containerIdentifier
    }

    public func current() async -> ICloudAccount {
        let container = CKContainer(identifier: containerIdentifier)
        let status: CKAccountStatus
        do {
            status = try await container.accountStatus()
        } catch {
            return .unknown
        }
        switch status {
        case .available:
            guard let record = try? await container.userRecordID() else { return .signedIn(id: nil) }
            return .signedIn(id: Self.digest(of: record.recordName))
        case .noAccount, .restricted:
            return .none
        case .temporarilyUnavailable, .couldNotDetermine:
            return .unknown
        @unknown default:
            return .unknown
        }
    }

    /// The account's id is never kept as it is: a digest is enough to tell two apart.
    static func digest(of recordName: String) -> String {
        MachineText.hex(SHA256.hash(data: Data(recordName.utf8)))
    }
}

/// What this phone remembers about sync between launches, beside the store and never in it:
/// which account the binder synced with, whether that account's binder finished coming down the
/// first time (so a new device knows whether one may still be on its way), and whether the person
/// chose to sync (so settings that are lost don't lose it: `AppPreferences.personOpenedTheApp`).
public protocol SyncMemory: AnyObject {
    /// The digest of the account the binder last synced with; nil before it ever synced.
    var syncedAccount: String? { get set }
    /// The digest of the account whose first download finished on this phone.
    var firstDownloadFinishedFor: String? { get set }
    /// Whether the person chose to sync („Sincronizează cu iCloud”), as last kept; nil before it was.
    var syncChosen: Bool? { get set }
    /// True while what is kept can't be read: every value reads as nil and nothing is written,
    /// and a signed-in account counts as another one (`PersistenceController.accountMatch`).
    var isUnread: Bool { get }
    /// The person chose to sync with the phone's account (`syncWithThisAccount`): what couldn't
    /// be read is set aside, never written over, and a new memory starts.
    func startAfresh() throws
}

/// The phone's own copy, in a file of its own beside the store (as the section locks are,
/// `SectionLocks`), kept as they are (readable from the phone's first unlock on) and safe from
/// any thread. It is not the app's settings, so settings that are lost leave it. Taken over once
/// from the settings, where earlier versions kept it. A file that is there and can't be read is
/// never written over: what it holds is unknown until it reads, or until the person chooses to
/// sync with the phone's account (`startAfresh`), which sets it aside beside the new one
/// ("<file>.unread-<id>", as `SectionLocks` does). With no file where one was set aside, it is
/// unread too.
public final class DeviceSyncMemory: SyncMemory, @unchecked Sendable {
    public static let shared = DeviceSyncMemory(file: file(forStoreAt: PersistenceController.defaultStoreURL), takingOverFrom: .standard)

    private let url: URL
    /// The settings earlier versions kept it in, read only while the file isn't there yet.
    private let earlier: UserDefaults?
    private let mutex = NSLock()

    private enum Key {
        static let syncedAccount = "sync.syncedAccount"
        static let firstDownload = "sync.firstDownloadFinishedFor"
        static let syncsWithICloud = "preferences.syncsWithICloud"
    }

    struct Kept: Codable, Equatable {
        var syncedAccount: String?
        var firstDownloadFinishedFor: String?
        var syncChosen: Bool?
    }

    public init(file: URL, takingOverFrom earlier: UserDefaults? = nil) {
        self.url = file
        self.earlier = earlier
    }

    /// Its file, beside the store's.
    public static func file(forStoreAt url: URL) -> URL {
        url.deletingLastPathComponent().appending(path: url.lastPathComponent + ".sync-memory.json")
    }

    public var syncedAccount: String? {
        get { read()?.syncedAccount }
        set { change { $0.syncedAccount = newValue } }
    }

    public var firstDownloadFinishedFor: String? {
        get { read()?.firstDownloadFinishedFor }
        set { change { $0.firstDownloadFinishedFor = newValue } }
    }

    public var syncChosen: Bool? {
        get { read()?.syncChosen }
        set { change { $0.syncChosen = newValue } }
    }

    public var isUnread: Bool { read() == nil }

    public func startAfresh() throws {
        mutex.lock()
        defer { mutex.unlock() }
        guard load() == nil else { return }
        let fileManager = FileManager.default
        if fileManager.fileExists(atPath: url.path(percentEncoded: false)) {
            let aside = url.deletingLastPathComponent().appending(path: url.lastPathComponent + Self.setAsideMark + UUID().uuidString)
            try fileManager.moveItem(at: url, to: aside)
        }
        try write(Kept())
    }

    /// How a memory that couldn't be read is named once set aside, after its own name.
    static let setAsideMark = ".unread-"

    /// What is kept; nil while it can't be read.
    private func read() -> Kept? {
        mutex.lock()
        defer { mutex.unlock() }
        return load()
    }

    private func change(_ edit: (inout Kept) -> Void) {
        mutex.lock()
        defer { mutex.unlock() }
        guard var kept = load() else { return }
        let before = kept
        edit(&kept)
        guard kept != before || !FileManager.default.fileExists(atPath: url.path(percentEncoded: false)) else { return }
        do {
            try write(kept)
        } catch {
            PersistenceLog.failed("sync memory", error)
        }
    }

    private func write(_ kept: Kept) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try MachineText.jsonEncoder().encode(kept).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// What is kept: nil while the file is there and can't be read, or isn't there where one
    /// was set aside (a new one that couldn't be written after it).
    private func load() -> Kept? {
        guard FileManager.default.fileExists(atPath: url.path(percentEncoded: false)) else {
            if wasSetAside { return nil }
            return Kept(syncedAccount: earlier?.string(forKey: Key.syncedAccount),
                        firstDownloadFinishedFor: earlier?.string(forKey: Key.firstDownload),
                        syncChosen: earlier?.object(forKey: Key.syncsWithICloud) as? Bool)
        }
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? MachineText.jsonDecoder().decode(Kept.self, from: data)
    }

    /// Whether a memory that couldn't be read was set aside beside this one. A folder that can't
    /// be listed may hold one; a folder that isn't there holds nothing.
    private var wasSetAside: Bool {
        let folder = url.deletingLastPathComponent().path(percentEncoded: false)
        guard FileManager.default.fileExists(atPath: folder) else { return false }
        guard let names = try? FileManager.default.contentsOfDirectory(atPath: folder) else { return true }
        return names.contains { $0.hasPrefix(url.lastPathComponent + Self.setAsideMark) }
    }
}

/// A memory that lives only as long as it is kept, for tests and previews.
public final class InMemorySyncMemory: SyncMemory {
    public var syncedAccount: String?
    public var firstDownloadFinishedFor: String?
    public var syncChosen: Bool?
    public var isUnread: Bool
    public init(syncedAccount: String? = nil, firstDownloadFinishedFor: String? = nil, syncChosen: Bool? = nil, isUnread: Bool = false) {
        self.syncedAccount = syncedAccount
        self.firstDownloadFinishedFor = firstDownloadFinishedFor
        self.syncChosen = syncChosen
        self.isUnread = isUnread
    }
    public func startAfresh() throws {
        guard isUnread else { return }
        isUnread = false
        syncedAccount = nil
        firstDownloadFinishedFor = nil
        syncChosen = nil
    }
}
