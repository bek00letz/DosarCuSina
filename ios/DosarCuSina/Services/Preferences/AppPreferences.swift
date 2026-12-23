import Foundation
import Observation
#if canImport(UIKit)
import UIKit
#endif

/// Settings that belong to this device, not to the household data: whether and when to
/// remind, whether the whole app is locked, whether onboarding was seen.
/// Which sections are locked is this device's choice too, kept beside the store
/// (`SectionLocks`, read through `CategoryTemplate.isSensitive`); the two locks are independent.
///
/// The choices fail closed. While they can't be read (`isUnread`: a launch in the background
/// before the phone's first unlock, when the settings read as empty, or a settings file that
/// lost them) the whole app counts as locked, nothing syncs, nothing outside the app is touched
/// (`SideEffectsCoordinator`), Settings' switches wait, and nothing is written over them. They
/// are read again once they can be (`readAgainIfUnread`); settings found lost in a run that
/// started with the phone's files readable are settled once the person opens the app
/// (`personOpenedTheApp`), from what can still be read: „Notificări” in the App Group's settings,
/// and whether the binder synced in what sync remembers beside the store (`SyncMemory`).
@MainActor
@Observable
public final class AppPreferences {
    /// The app's own: its switch for notifications is kept where the share extension reads it too.
    public static let shared = AppPreferences(groupDefaults: NotificationSwitch.store)

    /// Posted after any preference changes, so side effects can be recomputed.
    public nonisolated static let didChangeNotification = Notification.Name("DosarCuSina.preferencesDidChange")
    /// Posted when choices that couldn't be read are read (or chosen again), so what was held
    /// back while they were unknown is settled now (whether the binder syncs).
    public nonisolated static let didReadNotification = Notification.Name("DosarCuSina.preferencesDidRead")

    public nonisolated static let defaultReminderMinuteOfDay = 9 * 60

    private enum Key {
        static let reminderMinuteOfDay = "preferences.reminderMinuteOfDay"
        static let appLockEnabled = "preferences.appLockEnabled"
        static let hasCompletedOnboarding = "preferences.hasCompletedOnboarding"
        static let showsInSpotlight = "preferences.showsInSpotlight"
        static let syncsWithICloud = "preferences.syncsWithICloud"
        /// Written beside the choices whenever they are read: present, the settings were read.
        static let wereRead = "preferences.wereRead"

        static let all = [reminderMinuteOfDay, appLockEnabled, hasCompletedOnboarding, showsInSpotlight, syncsWithICloud, wereRead]
    }

    @ObservationIgnored private let defaults: UserDefaults
    /// Where what the app's extensions read too is kept (`NotificationSwitch`).
    @ObservationIgnored private let groupDefaults: UserDefaults
    /// Whether files kept as the settings are kept can be read now (`choicesCanBeRead`).
    @ObservationIgnored private let canRead: @MainActor () -> Bool
    /// What sync remembers, beside the store: whether the person chose to sync is kept there too,
    /// so settings that are lost don't lose it.
    @ObservationIgnored private let syncMemory: any SyncMemory
    /// Whether a binder is on this phone: a first run after an update, started before the first
    /// unlock, can't tell lost settings from a new install without it.
    @ObservationIgnored private let storeExists: @MainActor () -> Bool
    /// That this device's choices were kept once, outside the settings (`ChoicesMark`).
    @ObservationIgnored private let mark: any ChoicesMark
    /// True while this device's choices couldn't be read (`unread(…)`).
    public private(set) var isUnread = false
    /// Whether the phone's files could be read when this run began: only then may settings
    /// that read as empty be taken as lost, never as merely locked away.
    let startedReadable: Bool
    /// Set while the choices are taken in, so taking them writes nothing back.
    @ObservationIgnored private var isReading = false
    @ObservationIgnored private var observers: [any NSObjectProtocol] = []

    /// „Notificări”: this device sends its reminders, the app badge and the share's notice. Off
    /// stops them all at once; on brings them back (`SideEffectsCoordinator`, the one that acts
    /// on it). iOS's own permission is apart from it. Default on; off while unread.
    public var notificationsOn: Bool {
        didSet {
            guard !isReading, !isUnread else { return }
            NotificationSwitch.set(notificationsOn, in: groupDefaults)
            NotificationCenter.default.post(name: Self.didChangeNotification, object: nil)
        }
    }

    /// Minutes after midnight for reminders, unless an obligation sets its own. Default 09:00.
    public var reminderMinuteOfDay: Int {
        didSet { store(reminderMinuteOfDay, Key.reminderMinuteOfDay) }
    }

    /// Ask for Face ID (or the passcode) to open the app at all. Default off; on while unread.
    /// Section locks work the same whether this is on or off. Changed only through `setAppLock`.
    public private(set) var appLockEnabled: Bool {
        didSet { store(appLockEnabled, Key.appLockEnabled) }
    }

    /// Turns the app lock on or off. Turning it off takes the person's Face ID first, every time
    /// (`lowering`, from `BiometricVaultManager.confirmLowering`); without it, it throws
    /// `LockLowering.Needed` and the lock stays on. While the choices are unread it waits, as
    /// Settings' switch does: the lock stays on.
    public func setAppLock(_ isOn: Bool, lowering: LockLowering? = nil) throws {
        if isUnread { throw LockLowering.Needed() }
        if !isOn, appLockEnabled, lowering == nil { throw LockLowering.Needed() }
        appLockEnabled = isOn
    }

    public var hasCompletedOnboarding: Bool {
        didSet { store(hasCompletedOnboarding, Key.hasCompletedOnboarding) }
    }

    /// "Arată în căutarea iPhone-ului": sections, deadlines and documents from categories
    /// not behind Face ID appear in Spotlight (`SpotlightIndexer`). Default on; off deletes
    /// the app's whole index.
    public var showsInSpotlight: Bool {
        didSet { store(showsInSpotlight, Key.showsInSpotlight) }
    }

    /// "Sincronizează cu iCloud": the binder goes to the person's own private iCloud and comes
    /// back on their other devices, where the build syncs (`PersistenceController.syncIsBuiltIn`).
    /// Default on; off while unread. Off stops syncing and keeps everything on the phone. Read
    /// when the store opens, after the choices are read again (`PersistenceController`).
    public var syncsWithICloud: Bool {
        didSet {
            guard !isReading, !isUnread else { return }
            syncMemory.syncChosen = syncsWithICloud
            store(syncsWithICloud, Key.syncsWithICloud)
        }
    }

    /// - Parameters:
    ///   - groupDefaults: where the switch for notifications is kept; `defaults` when nil (a
    ///     test's own suite).
    ///   - canRead: whether files kept as the settings are can be read now; a test's own answer.
    ///   - mark: that the choices were kept once; the file beside the app's settings for the
    ///     standard defaults, else one in memory (a test's own suite).
    ///   - syncMemory: what sync remembers; the phone's, beside the store, for the standard
    ///     defaults, else one in memory.
    ///   - storeExists: whether a binder is on this phone.
    public init(defaults: UserDefaults = .standard, groupDefaults: UserDefaults? = nil,
                canRead: @escaping @MainActor () -> Bool = AppPreferences.choicesCanBeRead,
                mark: (any ChoicesMark)? = nil,
                syncMemory: (any SyncMemory)? = nil,
                storeExists: @escaping @MainActor () -> Bool = AppPreferences.binderIsOnThePhone) {
        self.defaults = defaults
        self.groupDefaults = groupDefaults ?? defaults
        self.canRead = canRead
        self.startedReadable = canRead()
        let standard = defaults === UserDefaults.standard
        let mark: any ChoicesMark = mark ?? (standard ? FileChoicesMark.standard as any ChoicesMark : MemoryChoicesMark())
        self.mark = mark
        self.syncMemory = syncMemory ?? (standard ? DeviceSyncMemory.shared as any SyncMemory : InMemorySyncMemory())
        self.storeExists = storeExists
        let unread = Self.unread(defaults, mark: mark, canRead: canRead)
        let read = unread ? Stored.whileUnread : Stored(defaults, groupDefaults ?? defaults)
        self.notificationsOn = read.notificationsOn
        self.reminderMinuteOfDay = read.reminderMinuteOfDay
        self.appLockEnabled = read.appLockEnabled
        self.hasCompletedOnboarding = read.hasCompletedOnboarding
        self.showsInSpotlight = read.showsInSpotlight
        self.syncsWithICloud = read.syncsWithICloud
        self.isUnread = unread
        if unread {
            listenForUnlock()
        } else {
            markRead()
        }
    }

    /// Whether the choices weren't read: the settings show no sign of having been read, and
    /// either they were kept before (the mark outside them says so: they are locked away or
    /// lost) or the phone's files are still locked (an install from before the mark).
    private static func unread(_ defaults: UserDefaults, mark: any ChoicesMark, canRead: @MainActor () -> Bool) -> Bool {
        defaults.object(forKey: Key.wereRead) == nil && (mark.exists || !canRead())
    }

    /// Reads this device's choices again when they couldn't be read before and can be now, and
    /// says so (`didChangeNotification`, `didReadNotification`). Nothing is written back but the
    /// sign that they were read. Called where the store opens, before it settles sync, and when
    /// the phone's files can be read or the app comes back.
    public func readAgainIfUnread() {
        guard isUnread, !Self.unread(defaults, mark: mark, canRead: canRead) else { return }
        // The first run after the update that keeps the mark, started before the first unlock:
        // its settings may still read as empty now, so with none of them there while a binder is,
        // nothing is decided; the next launch reads them.
        if !startedReadable, !mark.exists, !holdsAnyChoice, storeExists() { return }
        take(Stored(defaults, groupDefaults))
        markRead()
    }

    /// Whether the settings hold any of this device's choices.
    private var holdsAnyChoice: Bool {
        Key.all.contains { defaults.object(forKey: $0) != nil }
    }

    /// The person opened the app (with Face ID, or on a phone with no passcode). Settings found
    /// lost (the mark says they were kept, the phone's files were readable when this run began
    /// and still are, and they read as empty) are settled from what can still be read: the app
    /// lock stays on, onboarding stays done, sync as the person last chose it where sync
    /// remembers it (`SyncMemory.syncChosen`; else on only on a phone that synced before),
    /// „Notificări” as the App Group's settings keep it, every other choice its default, and the
    /// lost ones are kept. A run that began before the first unlock decides nothing: its settings
    /// may only be locked away, and choosing would write over them; the next launch decides.
    public func personOpenedTheApp() {
        readAgainIfUnread()
        guard isUnread, startedReadable, mark.exists, canRead(), defaults.object(forKey: Key.wereRead) == nil else { return }
        var chosen = Stored(defaults, groupDefaults)
        chosen.appLockEnabled = true
        chosen.hasCompletedOnboarding = true
        chosen.syncsWithICloud = syncMemory.syncChosen ?? (syncMemory.syncedAccount != nil)
        take(chosen)
        defaults.set(chosen.reminderMinuteOfDay, forKey: Key.reminderMinuteOfDay)
        defaults.set(chosen.appLockEnabled, forKey: Key.appLockEnabled)
        defaults.set(chosen.hasCompletedOnboarding, forKey: Key.hasCompletedOnboarding)
        defaults.set(chosen.showsInSpotlight, forKey: Key.showsInSpotlight)
        defaults.set(chosen.syncsWithICloud, forKey: Key.syncsWithICloud)
        markRead()
    }

    private func take(_ stored: Stored) {
        isReading = true
        notificationsOn = stored.notificationsOn
        reminderMinuteOfDay = stored.reminderMinuteOfDay
        appLockEnabled = stored.appLockEnabled
        hasCompletedOnboarding = stored.hasCompletedOnboarding
        showsInSpotlight = stored.showsInSpotlight
        syncsWithICloud = stored.syncsWithICloud
        isReading = false
    }

    private func markRead() {
        let wasUnread = isUnread
        isUnread = false
        defaults.set(true, forKey: Key.wereRead)
        mark.keep()
        // Whether the person syncs is kept beside the store too (and what sync remembered in the
        // settings moves there, the first time): writing what it holds already writes nothing.
        syncMemory.syncChosen = syncsWithICloud
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        guard wasUnread else { return }
        NotificationCenter.default.post(name: Self.didChangeNotification, object: nil)
        NotificationCenter.default.post(name: Self.didReadNotification, object: nil)
    }

    /// The choices as `defaults` holds them, each with its default where it holds none.
    private struct Stored {
        var notificationsOn: Bool
        var reminderMinuteOfDay: Int
        var appLockEnabled: Bool
        var hasCompletedOnboarding: Bool
        var showsInSpotlight: Bool
        var syncsWithICloud: Bool

        init(notificationsOn: Bool, reminderMinuteOfDay: Int, appLockEnabled: Bool,
             hasCompletedOnboarding: Bool, showsInSpotlight: Bool, syncsWithICloud: Bool) {
            self.notificationsOn = notificationsOn
            self.reminderMinuteOfDay = reminderMinuteOfDay
            self.appLockEnabled = appLockEnabled
            self.hasCompletedOnboarding = hasCompletedOnboarding
            self.showsInSpotlight = showsInSpotlight
            self.syncsWithICloud = syncsWithICloud
        }

        init(_ defaults: UserDefaults, _ groupDefaults: UserDefaults) {
            self.init(
                notificationsOn: NotificationSwitch.isOn(in: groupDefaults),
                reminderMinuteOfDay: (defaults.object(forKey: Key.reminderMinuteOfDay) as? Int).map(ReminderClock.clamped)
                    ?? AppPreferences.defaultReminderMinuteOfDay,
                appLockEnabled: defaults.bool(forKey: Key.appLockEnabled),
                hasCompletedOnboarding: defaults.bool(forKey: Key.hasCompletedOnboarding),
                showsInSpotlight: defaults.object(forKey: Key.showsInSpotlight) as? Bool ?? true,
                syncsWithICloud: defaults.object(forKey: Key.syncsWithICloud) as? Bool ?? true
            )
        }

        /// While unread, the cautious answer to each: locked, nothing syncs, nothing reminds,
        /// nothing listed outside, onboarding not shown over choices that may have been made.
        static let whileUnread = Stored(notificationsOn: false, reminderMinuteOfDay: AppPreferences.defaultReminderMinuteOfDay,
                                        appLockEnabled: true, hasCompletedOnboarding: true, showsInSpotlight: false, syncsWithICloud: false)
    }

    private func listenForUnlock() {
        #if canImport(UIKit)
        let center = NotificationCenter.default
        for name in [UIApplication.protectedDataDidBecomeAvailableNotification, UIApplication.didBecomeActiveNotification] {
            observers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.readAgainIfUnread() }
            })
        }
        #endif
    }

    /// Whether files kept as the settings are (readable from the phone's first unlock on) can be
    /// read now: a small file kept with that protection is read, or written when it isn't there
    /// yet. It asks exactly that, needs no app object (this is made before there is one), and
    /// stays true while the phone is locked again after its first unlock.
    public nonisolated static func choicesCanBeRead() -> Bool {
        ProtectionProbe(url: URL.applicationSupportDirectory.appending(path: "Preferences.readable")).canRead()
    }

    /// Whether the binder's store is on this phone.
    public nonisolated static func binderIsOnThePhone() -> Bool {
        FileManager.default.fileExists(atPath: PersistenceController.defaultStoreURL.path(percentEncoded: false))
    }

    /// Keeps a choice, unless the choices are unread: then it would write over them.
    private func store(_ value: Any, _ key: String) {
        guard !isReading, !isUnread else { return }
        defaults.set(value, forKey: key)
        NotificationCenter.default.post(name: Self.didChangeNotification, object: nil)
    }
}

/// That this device's choices were kept at least once, kept apart from them so it reads even
/// when they don't: settings that read as empty while it is there were locked away or lost,
/// not never made. It holds no choice.
@MainActor
public protocol ChoicesMark: AnyObject {
    var exists: Bool { get }
    func keep()
}

/// The mark as an empty file in the app's Application Support folder, readable before the
/// phone's first unlock (no file protection): it holds nothing to protect.
@MainActor
public final class FileChoicesMark: ChoicesMark {
    public static let standard = FileChoicesMark(url: URL.applicationSupportDirectory.appending(path: "Preferences.kept"))

    let url: URL

    init(url: URL) {
        self.url = url
    }

    public var exists: Bool {
        FileManager.default.fileExists(atPath: url.path(percentEncoded: false))
    }

    public func keep() {
        guard !exists else { return }
        let fileManager = FileManager.default
        try? fileManager.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        fileManager.createFile(atPath: url.path(percentEncoded: false), contents: Data(),
                               attributes: [.protectionKey: FileProtectionType.none])
    }
}

/// A small file kept as the settings are (`completeUntilFirstUserAuthentication`): it reads, or
/// can be written, exactly when they can. A write refused because the phone is full
/// (`SaveFailure.isOutOfSpace`) still counts as readable: before the first unlock the refusal is
/// about permission, never space.
struct ProtectionProbe {
    let url: URL
    /// Writes the file; the file system's, or a test's own refusal.
    var write: (Data, URL) throws -> Void = { data, url in
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    func canRead() -> Bool {
        let path = url.path(percentEncoded: false)
        if FileManager.default.fileExists(atPath: path) {
            return (try? Data(contentsOf: url))?.isEmpty == false
        }
        do {
            try write(Data("1".utf8), url)
            return true
        } catch {
            return SaveFailure.isOutOfSpace(error)
        }
    }
}

/// The mark in memory, for a test's own settings.
@MainActor
public final class MemoryChoicesMark: ChoicesMark {
    public var exists: Bool
    public init(exists: Bool = false) { self.exists = exists }
    public func keep() { exists = true }
}
