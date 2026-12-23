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
}

/// The phone's own copy, in a file of its own beside the store (as the section locks are,
/// `SectionLocks`), kept as they are (readable from the phone's first unlock on) and safe from
/// any thread. It is not the app's settings, so settings that are lost leave it. Taken over once
/// from the settings, where earlier versions kept it. A file that is there and can't be read is
/// never written over: what it holds is unknown until it reads.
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

    /// What is kept; nil while the file is there and can't be read.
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
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try MachineText.jsonEncoder().encode(kept).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            PersistenceLog.failed("sync memory", error)
        }
    }

    private func load() -> Kept? {
        guard FileManager.default.fileExists(atPath: url.path(percentEncoded: false)) else {
            return Kept(syncedAccount: earlier?.string(forKey: Key.syncedAccount),
                        firstDownloadFinishedFor: earlier?.string(forKey: Key.firstDownload),
                        syncChosen: earlier?.object(forKey: Key.syncsWithICloud) as? Bool)
        }
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? MachineText.jsonDecoder().decode(Kept.self, from: data)
    }
}

/// A memory that lives only as long as it is kept, for tests and previews.
public final class InMemorySyncMemory: SyncMemory {
    public var syncedAccount: String?
    public var firstDownloadFinishedFor: String?
    public var syncChosen: Bool?
    public init(syncedAccount: String? = nil, firstDownloadFinishedFor: String? = nil, syncChosen: Bool? = nil) {
        self.syncedAccount = syncedAccount
        self.firstDownloadFinishedFor = firstDownloadFinishedFor
        self.syncChosen = syncChosen
    }
}
