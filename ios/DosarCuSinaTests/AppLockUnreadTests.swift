import Foundation
import Testing
@testable import DosarCuSina

/// The device's choices fail closed: when they can't be read (a launch in the background before
/// the phone's first unlock, when the settings read as empty, or settings that lost them while
/// the mark outside them says they were kept), the whole app counts as locked, nothing syncs or
/// reminds, nothing is written over them, and they are read again once they can be, before the
/// store settles sync, or chosen again with Face ID.
@Suite("The app's choices while they can't be read")
@MainActor
struct AppLockUnreadTests {
    private func suite() throws -> UserDefaults {
        try #require(UserDefaults(suiteName: "AppLockUnreadTests.\(UUID().uuidString)"))
    }

    /// Settings as a phone keeps them once read: the person's choices and the sign they were read.
    private func keptChoices(in defaults: UserDefaults, appLock: Bool = false, sync: Bool = false) {
        defaults.set(appLock, forKey: "preferences.appLockEnabled")
        defaults.set(true, forKey: "preferences.hasCompletedOnboarding")
        defaults.set(sync, forKey: "preferences.syncsWithICloud")
        defaults.set(10 * 60, forKey: "preferences.reminderMinuteOfDay")
        defaults.set(true, forKey: "preferences.wereRead")
    }

    @Test("Before the first unlock: locked, no sync, no reminders, then the person's choices")
    func cautiousUntilRead() throws {
        let defaults = try suite()
        let unlocked = Flag(false)
        let preferences = AppPreferences(defaults: defaults, canRead: { unlocked.value }, mark: MemoryChoicesMark(exists: true))
        #expect(preferences.isUnread)
        #expect(preferences.appLockEnabled, "Unknown counts as locked")
        #expect(!preferences.syncsWithICloud, "An unread „off” is never taken for the default „on”")
        #expect(!preferences.notificationsOn, "Nothing reminds on a choice that wasn't read")
        #expect(!SpotlightIndexer.showsAnything(preferences))
        #expect(preferences.hasCompletedOnboarding, "Onboarding doesn't come back over choices that may have been made")

        unlocked.value = true
        preferences.readAgainIfUnread()
        #expect(preferences.isUnread, "Unlocked, but the settings still read as empty while the mark says they were kept")

        keptChoices(in: defaults)
        preferences.readAgainIfUnread()
        #expect(!preferences.isUnread)
        #expect(!preferences.appLockEnabled, "The person's choice, once it can be read")
        #expect(!preferences.syncsWithICloud)
        #expect(preferences.reminderMinuteOfDay == 10 * 60)
    }

    @Test("Lost settings are settled once the person opens the app, the lock kept on")
    func lostSettingsSettleOnOpening() throws {
        let defaults = try suite()
        let preferences = AppPreferences(defaults: defaults, canRead: { true }, mark: MemoryChoicesMark(exists: true))
        #expect(preferences.isUnread, "The phone is unlocked, yet the mark says choices were kept that the settings don't hold")
        #expect(throws: LockLowering.Needed.self) { try preferences.setAppLock(false) }
        #expect(preferences.appLockEnabled, "The switch waits")

        preferences.personOpenedTheApp()
        #expect(!preferences.isUnread)
        #expect(preferences.appLockEnabled, "The lock stays on")
        #expect(!preferences.syncsWithICloud, "A phone that never synced doesn't start now")
        #expect(preferences.notificationsOn)
        #expect(defaults.object(forKey: "preferences.appLockEnabled") as? Bool == true, "Settled, so kept")
        #expect(!AppPreferences(defaults: defaults, canRead: { false }, mark: MemoryChoicesMark(exists: true)).isUnread)

        let synced = AppPreferences(defaults: try suite(), canRead: { true }, mark: MemoryChoicesMark(exists: true),
                                    syncMemory: InMemorySyncMemory(syncedAccount: "a"))
        synced.personOpenedTheApp()
        #expect(synced.syncsWithICloud, "A phone that synced before goes on syncing")
    }

    @Test("A run that began before the first unlock never decides, so it never writes over the choices")
    func lockedRunDecidesNothing() throws {
        let defaults = try suite()
        let unlocked = Flag(false)
        let preferences = AppPreferences(defaults: defaults, canRead: { unlocked.value }, mark: MemoryChoicesMark(exists: true),
                                         syncMemory: InMemorySyncMemory(syncedAccount: "a"))
        unlocked.value = true
        preferences.personOpenedTheApp()
        #expect(preferences.isUnread, "Its settings may only be stuck: the next launch decides")
        #expect(defaults.dictionaryRepresentation().keys.filter { $0.hasPrefix("preferences.") }.isEmpty, "Nothing written")
    }

    @Test("A pass while the choices are unread leaves the reminders as they are")
    func passLeavesRemindersAlone() async throws {
        let now = noon("2026-12-03")
        let container = try makeInMemoryContainer()
        try TemplateStore(context: container.mainContext).installBuiltIns()
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let center = FakeNotificationCenter(status: .authorized)
        let defaults = try suite()
        let readable = Flag(true)
        let read = AppPreferences(defaults: defaults, canRead: { readable.value })
        let coordinator = SideEffectsCoordinator(container: container, notificationClient: center,
                                                 widgetWriter: WidgetSnapshotWriter(directory: folder),
                                                 preferences: read, calendar: { .bucharest }, now: { now })
        let actions = ObligationActions(context: container.mainContext, calendar: .bucharest, now: { now })
        _ = try actions.create(title: "Chirie", kind: .payment, dueDay: CalendarDay("2026-12-05"), for: nil)
        await coordinator.reconcileNow()
        let planned = await center.pendingReminders
        #expect(!planned.isEmpty)

        let lost = try suite()
        let unread = AppPreferences(defaults: lost, canRead: { true }, mark: MemoryChoicesMark(exists: true))
        let waiting = SideEffectsCoordinator(container: container, notificationClient: center,
                                             widgetWriter: WidgetSnapshotWriter(directory: folder),
                                             preferences: unread, calendar: { .bucharest }, now: { now })
        await waiting.reconcileNow()
        #expect(await center.pendingReminders.count == planned.count, "Nothing planned is taken away while the choices are unknown")
    }

    @Test("Nothing chosen while unread is written over the person's choices")
    func writesNothingWhileUnread() throws {
        let defaults = try suite()
        let preferences = AppPreferences(defaults: defaults, canRead: { false })
        preferences.reminderMinuteOfDay = 7 * 60
        preferences.showsInSpotlight = true
        preferences.syncsWithICloud = true
        #expect(defaults.object(forKey: "preferences.reminderMinuteOfDay") == nil)
        #expect(defaults.object(forKey: "preferences.showsInSpotlight") == nil)
        #expect(defaults.object(forKey: "preferences.syncsWithICloud") == nil)
    }

    @Test("Choices read once are trusted in a later launch while the phone is locked")
    func readOnceIsTrusted() throws {
        let defaults = try suite()
        let mark = MemoryChoicesMark()
        let first = AppPreferences(defaults: defaults, canRead: { true }, mark: mark)
        #expect(!first.isUnread)
        #expect(mark.exists, "The mark is kept outside the settings once they were read")
        let later = AppPreferences(defaults: defaults, canRead: { false }, mark: mark)
        #expect(!later.isUnread, "Its settings show they were read")
        #expect(!later.appLockEnabled)
    }

    @Test("Reading them says so, for sync to be settled again")
    func readingIsAnnounced() throws {
        let defaults = try suite()
        let unlocked = Flag(false)
        let preferences = AppPreferences(defaults: defaults, canRead: { unlocked.value })
        let announced = Flag(false)
        let observer = NotificationCenter.default.addObserver(forName: AppPreferences.didReadNotification, object: nil, queue: nil) { _ in
            announced.value = true
        }
        defer { NotificationCenter.default.removeObserver(observer) }
        unlocked.value = true
        keptChoices(in: defaults, sync: true)
        preferences.readAgainIfUnread()
        #expect(announced.value)
        #expect(preferences.syncsWithICloud)
    }

    @Test("The store reads the choices before it asks whether the person wants sync")
    func storeReadsChoicesFirst() throws {
        let defaults = try suite()
        let unlocked = Flag(false)
        let preferences = AppPreferences(defaults: defaults, canRead: { unlocked.value })
        unlocked.value = true
        keptChoices(in: defaults, sync: false)
        let askedWhileUnread = Flag(false)
        _ = PersistenceController(
            storeURL: URL.temporaryDirectory.appending(path: "\(UUID().uuidString).store"),
            isProtectedDataAvailable: { true },
            makeContainer: { _, _ in try makeInMemoryContainer() },
            personWantsSync: {
                if preferences.isUnread { askedWhileUnread.value = true }
                return preferences.syncsWithICloud
            },
            readChoices: { preferences.readAgainIfUnread() }
        )
        #expect(!askedWhileUnread.value)
        #expect(!preferences.isUnread)
        #expect(!preferences.syncsWithICloud, "The person's „off”, read in the step that opens the store")
    }

    // MARK: What can still be read

    private func folder() throws -> URL {
        let folder = URL.temporaryDirectory.appending(path: "AppLockUnreadTests-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    @Test("The app's own choices started readable in this run, asked without an app object")
    func theAppsOwnChoicesStartedReadable() {
        #expect(AppPreferences.shared.startedReadable, "Made before the app object exists, it still knows its files can be read")
        #expect(!AppPreferences.shared.isUnread)
        #expect(AppPreferences.choicesCanBeRead())
    }

    @Test("The probe reads, or is written, as the settings' own files are")
    func probeReadsOrWrites() throws {
        let probe = ProtectionProbe(url: try folder().appending(path: "Preferences.readable"))
        #expect(probe.canRead(), "Written the first time")
        #expect(probe.canRead(), "Read after")
        try Data().write(to: probe.url)
        #expect(!probe.canRead(), "A file that reads as nothing doesn't count as read")
    }

    @Test("A full phone isn't a locked one: the probe's write refused for space still reads")
    func fullPhoneIsReadable() throws {
        let url = try folder().appending(path: "Preferences.readable")
        let full = ProtectionProbe(url: url, write: { _, _ in throw CocoaError(.fileWriteOutOfSpace) })
        #expect(full.canRead())
        let fullDisk = ProtectionProbe(url: url, write: { _, _ in throw POSIXError(.ENOSPC) })
        #expect(fullDisk.canRead())
        let locked = ProtectionProbe(url: url, write: { _, _ in throw CocoaError(.fileWriteNoPermission) })
        #expect(!locked.canRead(), "A refusal of permission is a phone not unlocked yet")
    }

    @Test("Sync's memory, beside the store, outlives settings that are lost, and the person's „off” with it")
    func syncMemoryOutlivesLostSettings() throws {
        let file = DeviceSyncMemory.file(forStoreAt: try folder().appending(path: "Dosar.store"))
        let settings = try suite()
        settings.set("a", forKey: "sync.syncedAccount")
        settings.set("a", forKey: "sync.firstDownloadFinishedFor")
        keptChoices(in: settings, sync: true)
        let memory = DeviceSyncMemory(file: file, takingOverFrom: settings)
        let first = AppPreferences(defaults: settings, canRead: { true }, mark: MemoryChoicesMark(), syncMemory: memory)
        #expect(!first.isUnread)
        #expect(FileManager.default.fileExists(atPath: file.path(percentEncoded: false)), "Taken over from the settings into its own file")

        // The settings are lost under it: the file still says which account, and that it synced.
        for key in settings.dictionaryRepresentation().keys { settings.removeObject(forKey: key) }
        let again = DeviceSyncMemory(file: file, takingOverFrom: settings)
        #expect(again.syncedAccount == "a", "Another account never looks like the first one")
        #expect(again.firstDownloadFinishedFor == "a")
        let lost = AppPreferences(defaults: settings, canRead: { true }, mark: MemoryChoicesMark(exists: true), syncMemory: again)
        #expect(lost.isUnread)
        lost.personOpenedTheApp()
        #expect(lost.syncsWithICloud, "Someone who was syncing goes on syncing")

        // Turned off since: settings lost again, and it stays off.
        lost.syncsWithICloud = false
        for key in settings.dictionaryRepresentation().keys { settings.removeObject(forKey: key) }
        let offAgain = AppPreferences(defaults: settings, canRead: { true }, mark: MemoryChoicesMark(exists: true),
                                      syncMemory: DeviceSyncMemory(file: file, takingOverFrom: settings))
        offAgain.personOpenedTheApp()
        #expect(!offAgain.syncsWithICloud, "Synced once, then turned off: never on again by itself")
    }

    @Test("Sync's memory that can't be read is never written over, and keeps sync off when settling")
    func unreadableSyncMemoryIsKept() throws {
        let file = DeviceSyncMemory.file(forStoreAt: try folder().appending(path: "Dosar.store"))
        try Data("not json".utf8).write(to: file)
        let memory = DeviceSyncMemory(file: file)
        #expect(memory.isUnread)
        #expect(memory.syncedAccount == nil)
        memory.syncedAccount = "b"
        #expect(try Data(contentsOf: file) == Data("not json".utf8))

        let lost = AppPreferences(defaults: try suite(), canRead: { true }, mark: MemoryChoicesMark(exists: true), syncMemory: memory)
        lost.personOpenedTheApp()
        #expect(!lost.isUnread)
        #expect(!lost.syncsWithICloud, "Nothing says it synced: it stays off")
        #expect(try Data(contentsOf: file) == Data("not json".utf8), "Still not written over")
    }

    @Test("Choosing this account sets an unread memory aside, writes a new one, and the next launch reads it")
    func startingAfreshSetsTheUnreadAside() throws {
        let folder = try folder()
        let file = DeviceSyncMemory.file(forStoreAt: folder.appending(path: "Dosar.store"))
        try Data("not json".utf8).write(to: file)
        let memory = DeviceSyncMemory(file: file)
        try memory.startAfresh()
        memory.syncedAccount = "b"
        #expect(!memory.isUnread)
        let names = try FileManager.default.contentsOfDirectory(atPath: folder.path(percentEncoded: false))
        let aside = try #require(names.first { $0.hasPrefix(file.lastPathComponent + DeviceSyncMemory.setAsideMark) })
        #expect(try Data(contentsOf: folder.appending(path: aside)) == Data("not json".utf8), "Kept beside the new one")
        #expect(DeviceSyncMemory(file: file).syncedAccount == "b", "The next launch reads the new one")

        try FileManager.default.removeItem(at: file)
        #expect(DeviceSyncMemory(file: file).isUnread, "None where one was set aside: unread, never taken over from the settings again")
    }

    @Test("Settling keeps „Notificări” off where the App Group's settings still say so")
    func settlingKeepsWhatCanBeRead() throws {
        let group = try suite()
        NotificationSwitch.set(false, in: group)
        let lost = AppPreferences(defaults: try suite(), groupDefaults: group, canRead: { true }, mark: MemoryChoicesMark(exists: true))
        #expect(lost.isUnread)
        lost.personOpenedTheApp()
        #expect(!lost.isUnread)
        #expect(!lost.notificationsOn, "The person's „off” is still there to read")
        #expect(!NotificationSwitch.isOn(in: group), "and nothing writes over it")
        #expect(lost.appLockEnabled)
    }

    @Test("The first run after the update, started before the first unlock, decides nothing on empty settings")
    func firstRunBeforeUnlockWaitsForTheNextLaunch() throws {
        let defaults = try suite()
        let unlocked = Flag(false)
        let mark = MemoryChoicesMark()
        let preferences = AppPreferences(defaults: defaults, canRead: { unlocked.value }, mark: mark, storeExists: { true })
        #expect(preferences.isUnread)
        unlocked.value = true
        preferences.readAgainIfUnread()
        preferences.personOpenedTheApp()
        #expect(preferences.isUnread, "Empty settings beside a binder may only not be read yet")
        #expect(preferences.appLockEnabled)
        #expect(!mark.exists && defaults.object(forKey: "preferences.wereRead") == nil, "Nothing kept: the next launch reads them")

        let stillLocked = Flag(false)
        let newInstall = AppPreferences(defaults: try suite(), canRead: { stillLocked.value }, mark: MemoryChoicesMark(), storeExists: { false })
        #expect(newInstall.isUnread)
        stillLocked.value = true
        newInstall.readAgainIfUnread()
        #expect(!newInstall.isUnread, "With no binder, empty settings are a new install's, read once they can be")
    }
}
