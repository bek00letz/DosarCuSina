import CoreData
import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// Locking travels, opening doesn't (database version 19): a category locked on one device is
/// locked on every device that hasn't opened it since, a new one included; opening it with Face ID
/// opens it only on the device that opens it; and each device sends up the locks it already had,
/// once (`LockPublishing`). Every value is a placeholder.
@MainActor
@Suite("Locks travel, opening stays")
struct LocksTravelTests {
    let earlier = noon("2026-11-20")
    let later = noon("2026-11-25")

    // MARK: Database version 19

    @Test func versionNineteenOnlyAddsWhenACategoryWasLockedEverywhere() throws {
        let eighteen = try #require(NSManagedObjectModel.makeManagedObjectModel(for: DosarSchemaV18.models))
        let nineteen = try #require(NSManagedObjectModel.makeManagedObjectModel(for: CurrentSchema.models))
        for (entity, hash) in eighteen.entityVersionHashesByName where entity != "CategoryTemplate" {
            #expect(nineteen.entityVersionHashesByName[entity] == hash, "\(entity) is as version 18 shipped it")
        }
        let before = try #require(eighteen.entitiesByName["CategoryTemplate"]), after = try #require(nineteen.entitiesByName["CategoryTemplate"])
        #expect(Set(after.attributesByName.keys).subtracting(before.attributesByName.keys) == ["lockedEverywhereAt"])
        #expect(after.attributesByName["lockedEverywhereAt"]?.isOptional == true, "Optional, as CloudKit needs")

        // The frozen version 18 is version 17 with the ids of what holds each record, and no cascade.
        let seventeen = try #require(NSManagedObjectModel.makeManagedObjectModel(for: DosarSchemaV17.models))
        let ids: [String: Set<String>] = [
            "Obligation": ["assetID"], "Attachment": ["assetID"], "HistoryEntry": ["assetID"],
            "MeasurementLog": ["assetID"], "ServiceItem": ["entryID"], "AttachmentPage": ["attachmentID"],
        ]
        for (name, entity) in eighteen.entitiesByName {
            let old = try #require(seventeen.entitiesByName[name])
            #expect(Set(entity.attributesByName.keys).subtracting(old.attributesByName.keys) == ids[name, default: []], "\(name)")
            #expect(entity.relationshipsByName.values.allSatisfy { $0.deleteRule != .cascadeDeleteRule }, "\(name)")
        }
    }

    @Test func aStoreFromVersionEighteenOpensWithItsCategoriesNeverLockedEverywhere() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "migration-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appending(path: "Dosar-v18.store")
        do {
            let schema = Schema(versionedSchema: DosarSchemaV18.self)
            let container = try ModelContainer(for: schema, configurations: [ModelConfiguration(schema: schema, url: url, cloudKitDatabase: .none)])
            let context = ModelContext(container)
            let cars = DosarSchemaV18.CategoryTemplate(key: BuiltInTemplates.Key.vehicle)
            cars.isBuiltIn = true
            cars.homeOrder = 3
            context.insert(cars)
            try context.save()
        }
        let context = ModelContext(try PersistenceController.makeContainer(storeURL: url))
        let cars = try #require(try context.fetch(FetchDescriptor<CategoryTemplate>()).first)
        #expect(cars.homeOrder == 3)
        #expect(cars.lockedEverywhereAt == nil)
    }

    // MARK: The rule

    @Test func aLockMadeElsewhereLocksUnlessThisDeviceOpenedItSince() throws {
        let locks = SectionLocks(file: nil)
        let key = "custom.exemplu"
        #expect(!locks.isLocked(key, byDefault: false), "Never locked anywhere, never chosen here")
        #expect(locks.isLocked(key, byDefault: false, lockedEverywhereAt: earlier), "Locked on another device: locked here, a new device included")

        try locks.set(false, for: key, knowing: earlier)
        #expect(!locks.isLocked(key, byDefault: false, lockedEverywhereAt: earlier), "Opened here since: open here")
        #expect(locks.isLocked(key, byDefault: false, lockedEverywhereAt: noon("2026-11-26")), "Locked again elsewhere since: locked here again")

        try locks.set(true, for: key, knowing: later)
        #expect(locks.isLocked(key, byDefault: false, lockedEverywhereAt: nil), "Locked here stays locked here")
    }

    @Test func theLockEachChoiceKnewIsKeptBesideTheChoices() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "locks-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appending(path: "Dosar.store.section-locks.json")
        try SectionLocks(file: file).set(false, for: "custom.exemplu", knowing: earlier)

        let reopened = SectionLocks(file: file)
        #expect(!reopened.isLocked("custom.exemplu", byDefault: false, lockedEverywhereAt: earlier), "The lock it knew came back with it")
        #expect(SectionLocks.timesFile(for: file).lastPathComponent.hasPrefix(file.lastPathComponent),
                "Named after the choices, so „Începe din nou” leaves both")

        try FileManager.default.removeItem(at: SectionLocks.timesFile(for: file))
        #expect(SectionLocks(file: file).isLocked("custom.exemplu", byDefault: false, lockedEverywhereAt: earlier),
                "A choice whose known lock is lost is older than any lock made elsewhere: locked")
    }

    /// A choice an earlier version kept with when it was made: open for every lock made before it.
    @Test func aChoiceFromAnEarlierVersionStillCounts() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "locks-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appending(path: "Dosar.store.section-locks.json")
        try Data(#"{"custom.exemplu":false}"#.utf8).write(to: file)
        try MachineText.jsonEncoder().encode(["custom.exemplu": later]).write(to: SectionLocks.timesFile(for: file))
        let locks = SectionLocks(file: file)
        #expect(!locks.isLocked("custom.exemplu", byDefault: false, lockedEverywhereAt: earlier))
        #expect(locks.isLocked("custom.exemplu", byDefault: false, lockedEverywhereAt: noon("2026-11-26")))
    }

    @Test func aNewLockAlwaysComesAfterTheOneBeforeIt() {
        #expect(SectionLocks.lockTime(later, after: nil) == later)
        #expect(SectionLocks.lockTime(later, after: earlier) == later)
        #expect(SectionLocks.lockTime(earlier, after: later) == later.addingTimeInterval(1), "Made on a device whose clock is behind")
        #expect(SectionLocks.lockTime(later.addingTimeInterval(0.4), after: later) == later.addingTimeInterval(1), "Twice within a second")
    }

    // MARK: Locking and opening

    @Test func lockingACategoryLocksItEverywhereAndOpeningOpensItHereOnly() async throws {
        let context = try makeContext()
        let store = TemplateStore(context: context)
        let template = try store.createCustom(name: "Colecție", symbol: "star", pockets: [.documents])
        #expect(template.lockedEverywhereAt == nil, "Made open: nothing to send")

        try store.setSensitive(template, true)
        let lockedAt = try #require(template.lockedEverywhereAt, "Locking it is written on its record, which iCloud carries")
        #expect(template.isSensitive)

        try store.setSensitive(template, false, lowering: try await faceIDConfirmed())
        #expect(!template.isSensitive, "Open on this device")
        #expect(template.lockedEverywhereAt == lockedAt, "Opening never clears it: no device opens a section on another")

        try store.setSensitive(template, true)
        #expect(try #require(template.lockedEverywhereAt) >= lockedAt, "Locked again: the newest lock travels")
    }

    /// The other device's clock runs five minutes ahead, then five minutes behind.
    @Test("Clocks a few minutes apart decide nothing", arguments: [300.0, -300.0])
    func clocksAFewMinutesApartDecideNothing(difference: TimeInterval) async throws {
        let context = try makeContext()
        let store = TemplateStore(context: context)
        let template = try store.createCustom(name: "Colecție", symbol: "star", pockets: [.documents])
        let lowering = try await faceIDConfirmed()

        // Locked on the other device, a moment ago by its clock.
        let first = Date().addingTimeInterval(difference)
        template.lockedEverywhereAt = first
        #expect(template.isSensitive)

        try store.setSensitive(template, false, lowering: lowering)
        #expect(!template.isSensitive, "The switch moves, whatever the clocks say")

        // Locked again on the other device, a minute later by its clock.
        template.lockedEverywhereAt = SectionLocks.lockTime(first.addingTimeInterval(60), after: first)
        #expect(template.isSensitive, "A lock made since still arrives")

        // Opened here, then locked here: newer than the last one, so it travels too.
        let second = try #require(template.lockedEverywhereAt)
        try store.setSensitive(template, false, lowering: lowering)
        try store.setSensitive(template, true)
        #expect(try #require(template.lockedEverywhereAt) > second)
    }

    /// The phone's clock is set to days before the category was locked.
    @Test func faceIDOpensACategoryWhateverTheClockSays() async throws {
        let context = try makeContext()
        let template = try TemplateStore(context: context).createCustom(name: "Colecție", symbol: "star", pockets: [.documents])
        try template.setLock(true, now: later)
        let lockedAt = try #require(template.lockedEverywhereAt)

        #expect(throws: LockLowering.Needed.self, "Moving the clock alone opens nothing") { try template.setLock(false, now: earlier) }
        #expect(template.isSensitive)

        try template.setLock(false, lowering: try await faceIDConfirmed(), now: earlier)
        #expect(!template.isSensitive, "Face ID opens it on this phone")
        #expect(template.lockedEverywhereAt == lockedAt, "Only on this phone: its last lock stays on its record")
        // iCloud brings the same lock again.
        template.lockedEverywhereAt = lockedAt
        #expect(!template.isSensitive, "It stays open")

        // Locked later on another device, whose clock is behind too.
        template.lockedEverywhereAt = SectionLocks.lockTime(earlier, after: lockedAt)
        #expect(template.isSensitive, "A lock made since still locks it")
    }

    @Test func aCategoryOfOnesOwnMadeLockedIsLockedEverywhere() throws {
        let context = try makeContext()
        let template = try TemplateStore(context: context).createCustom(name: "Medical", symbol: "cross", pockets: [.documents], isSensitive: true)
        #expect(template.lockedEverywhereAt != nil)
        #expect(template.isSensitive)
    }

    // MARK: Sending up the locks a device already had

    @Test func eachDeviceSendsUpTheLocksItHadOnce() throws {
        let context = try makeContext()
        let store = TemplateStore(context: context)
        let locked = try store.createCustom(name: "Colecție", symbol: "star", pockets: [.documents])
        let open = try store.createCustom(name: "Plante rare", symbol: "leaf", pockets: [.documents])
        // A lock chosen before locking travelled: on this device only.
        try SectionLocks.of(context.container).set(true, for: locked.key)
        #expect(locked.lockedEverywhereAt == nil)

        #expect(try LockPublishing.publish(in: context, now: later))
        #expect(locked.lockedEverywhereAt == later, "Locked everywhere from now on")
        #expect(open.lockedEverywhereAt == nil, "An open category sends nothing")
        #expect(try !LockPublishing.publish(in: context, now: later), "Once")
    }
}
