import Foundation
import SwiftData

/// Writes a decoded package into a context. The caller saves (once) or rolls back.
///
/// An archive brings the household's records and the choices a person can make
/// themselves. It never changes what the app defines, whatever it says:
/// - built-in categories always take the app's own definition (name, fields,
///   field types, reminders); an archive brings only their order, whether they
///   show on the binder and their lock;
/// - a lock is never made weaker: a category or field locked on this phone stays locked;
/// - codes (PIN codes, secret rows) come only from the archive's own list of them
///   (`DossierV3.Secret`), with the record they belong to: the archive's code where the
///   archive's copy of the record is written (always in "Înlocuiește tot", when it changed
///   later when adding), sealed with this phone's key; an archive never clears a code, so the
///   phone's own stay wherever the archive carries none, and one the phone can't open, or for
///   a field or a section that isn't there, is left out and counted (`codesNotBack`);
/// - parents follow the same rule as "Mută la…", so nothing ends up filed under itself;
/// - no record's last change is later than now;
/// - a record that is both here and in the archive is merged by one rule, whatever its
///   type (`ArchiveMerge`): the archive's copy only when it changed later;
/// - what a newer build wrote that this one can't read (a recurrence, a template's
///   section, tint, hero or pocket, a row under Date importante, a field value, a
///   deadline's status, a kind) comes in raw and is kept.
///
/// - examples a backup carries stay out of a binder that syncs (`keepsExamples`);
/// - "Înlocuiește tot" replaces the binder in place: a record that is both here and in the
///   archive is the same record, with the archive's values, and only what the archive doesn't
///   have goes. A record keeps the copy it is (`copyID`), so on a binder that syncs the
///   person's other devices see it changed, never one copy gone and another made in its place
///   (`RecordsMeet`, which would otherwise keep the old copy, then lose it).
///
/// It touches only the context it is given, so a backup is written away from the
/// main thread (`DossierArchiveService.importPackageAway`).
struct DossierImporter {
    let context: ModelContext
    let package: DossierV3.Package
    let mode: ArchiveImportMode
    let calendar: Calendar
    /// False for a binder that syncs: a backup's examples stay out, so none reaches the person's
    /// other devices (`PersistenceController.syncs`).
    var keepsExamples = true
    /// Seals the codes the archive carries as the code itself, and opens those it carries sealed.
    var sealer: SecretSealer = .device
    var now = Date()
    /// Every record the archive's records were written onto, or a built-in it didn't mention:
    /// what "Înlocuiește tot" keeps.
    private let kept = KeptRecords()

    private final class KeptRecords {
        var records: Set<ObjectIdentifier> = []
        func add(_ record: AnyObject) { records.insert(ObjectIdentifier(record)) }
        func contains(_ record: AnyObject) -> Bool { records.contains(ObjectIdentifier(record)) }
    }

    private func uuid(_ raw: String?) -> UUID? { raw.flatMap(UUID.init(uuidString:)) }

    /// An archive's timestamp, never later than now.
    private func clamped(_ date: Date) -> Date { min(date, now) }

    /// An archive's change time for a record: never later than now, and `ChangeTime.unknown`
    /// when it carries none (history, line items, readings and documents before version 8).
    private func changeTime(_ date: Date?) -> Date { clamped(date ?? ChangeTime.unknown) }

    func run() throws -> ArchiveImportResult {
        var result = ArchiveImportResult()
        let phone = try PhoneKeeps.capture(in: context)

        let definitions = try importTemplates(&result, phone: phone)
        let assets = try importAssets(&result, definitions: definitions, phone: phone)
        let providers = try importProviders(&result, assets: assets)
        let obligations = try importObligations(&result, assets: assets)
        let entries = try importHistory(&result, assets: assets, obligations: obligations, providers: providers)
        let serviceItems = try importServiceItems(&result, entries: entries, providers: providers)
        let measurements = try importMeasurements(&result, assets: assets)
        try importAttachments(&result, assets: assets, obligations: obligations, entries: entries, serviceItems: serviceItems, measurements: measurements, providers: providers)
        try importIssuerLessons(&result)
        // The codes for sections the archive doesn't have, and those it can't read, don't come back.
        let archived = Set(package.assets.compactMap { uuid($0.id) })
        result.codesNotBack += package.secretsNotRead + package.secrets.filter { uuid($0.asset).map { !archived.contains($0) } ?? true }.count
        if mode == .replace { try removeWhatTheArchiveLacks() }
        // The app's own step inside the import's writer, which gives no change times: what it
        // changes keeps the time it had (the archive's, or the phone's), and the deadline it
        // makes has the time it was made, as at launch (`ChangeOrigin.app`).
        try HouseholdRules.reconcile(in: context, today: CalendarDay(now, calendar: calendar), calendar: calendar)
        // What capture learned, as the binder and the backup learned it together: of a label the two
        // give two different values, the one learned last stands (`IssuerLessons.settle`'s rule,
        // inside the import's step).
        try IssuerLessons.dropOutranked(in: context)
        return result
    }

    // MARK: What the phone keeps

    /// What stays as this phone has it, whatever the archive says. Read before
    /// anything changes, so replacing everything keeps it too.
    struct PhoneKeeps {
        /// Category key → whether it is locked here.
        var locks: [String: Bool] = [:]
        /// Custom category key → its fields that are secret or sensitive here.
        var guardedFields: [String: [String: FieldDefinition]] = [:]
        /// Record id → its sealed values, read or not.
        var secrets: [UUID: FieldValues] = [:]
        /// Record id → its secret rows as stored here, read or not (`SecretFields.secretFacts`).
        var secretFacts: [UUID: KeptList<CustomFact>] = [:]

        static func capture(in context: ModelContext) throws -> PhoneKeeps {
            var keeps = PhoneKeeps()
            for template in try context.fetch(FetchDescriptor<CategoryTemplate>()) {
                keeps.locks[template.key] = (keeps.locks[template.key] ?? false) || template.isSensitive
                guard template.isCustom else { continue }
                for field in template.definition.allFields where field.isSecret || field.isSensitive {
                    keeps.guardedFields[template.key, default: [:]][field.key] = field
                }
            }
            for asset in try context.fetch(FetchDescriptor<Asset>()) {
                let sealed = SecretFields.sealedValues(in: asset.values)
                if sealed != FieldValues() { keeps.secrets[asset.id] = sealed }
                let facts = SecretFields.secretFacts(of: asset.keptFacts)
                if !facts.isEmpty || !facts.isFullyRead { keeps.secretFacts[asset.id] = facts }
            }
            return keeps
        }

        /// A category's lock after the import: on if it was on here or in the archive.
        func lock(_ key: String, archive: Bool, default fallback: Bool) -> Bool {
            archive || (locks[key] ?? fallback)
        }

        /// A custom category's definition with every field locked here kept locked.
        func guarding(_ definition: TemplateDefinition) -> TemplateDefinition {
            guard let guarded = guardedFields[definition.key] else { return definition }
            var result = definition
            for (sectionIndex, section) in result.sections.enumerated() {
                for (fieldIndex, field) in section.fields.enumerated() {
                    guard let here = guarded[field.key] else { continue }
                    if here.isSecret { result.sections[sectionIndex].fields[fieldIndex].type = .secret }
                    if here.isSensitive { result.sections[sectionIndex].fields[fieldIndex].isSensitive = true }
                }
            }
            return result
        }
    }

    // MARK: Replace

    /// "Înlocuiește tot", once every record of the archive is written: what the phone has and
    /// the archive doesn't goes, the records that hang off others first. A record of the archive
    /// that was here is kept and was written over (`ArchiveMerge.outcome` in `.replace`).
    private func removeWhatTheArchiveLacks() throws {
        func remove<T: PersistentModel>(_ type: T.Type) throws {
            // With what each holds, as the database no longer deletes it (`RecordContents`).
            for item in try context.fetch(FetchDescriptor<T>()) where !kept.contains(item) { RecordContents.delete(item, in: context) }
        }
        try remove(IssuerLesson.self)
        try remove(Attachment.self)
        try remove(MeasurementLog.self)
        try remove(ServiceItem.self)
        try remove(HistoryEntry.self)
        try remove(Provider.self)
        try remove(Obligation.self)
        try remove(Asset.self)
        try remove(CategoryTemplate.self)
    }

    /// How "Înlocuiește tot" worked before it replaced in place: everything deleted first, then
    /// every record made again (with a new `copyID`). Kept, unused, until replacing in place is
    /// proven on the person's devices; ask the owner before removing it.
    private func deleteEverything() throws {
        for item in try context.fetch(FetchDescriptor<AttachmentPage>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<Attachment>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<MeasurementLog>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<ServiceItem>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<HistoryEntry>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<Provider>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<Obligation>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<Asset>()) { context.delete(item) }
        for item in try context.fetch(FetchDescriptor<CategoryTemplate>()) { context.delete(item) }
    }

    /// The phone's records of `type`, by id: the ones an archive's record is written onto, in
    /// both modes. Copies of one id not joined yet: the one written onto is the copy joining
    /// keeps on every device (`RecordsMeet.staysBefore`), whatever order they are read in, and in
    /// "Înlocuiește tot" the others go.
    private func existing<T: UndoableRecord>(_ type: T.Type, id: KeyPath<T, UUID>) throws -> [UUID: T] {
        var map: [UUID: T] = [:]
        for item in try context.fetch(FetchDescriptor<T>()) {
            let key = item[keyPath: id]
            if let here = map[key], !RecordsMeet.staysBefore(item, here) { continue }
            map[key] = item
        }
        return map
    }

    // MARK: The merge rule

    /// The record an archive's record is written onto, by the one merge rule (`ArchiveMerge`),
    /// or nil when the phone's own copy stays. A new record is made with `make` and inserted.
    /// Every type of record comes through here, in both modes; what it returns is kept.
    private func place<Key: Hashable, Record: ChangeTimed>(
        _ key: Key,
        changedAt: Date?,
        in map: inout [Key: Record],
        _ result: inout ArchiveImportResult,
        make: () -> Record
    ) -> Record? {
        switch ArchiveMerge.outcome(archive: changeTime(changedAt), here: map[key]?.updatedAt, mode: mode) {
        case .keepHere:
            result.skipped += 1
            if let here = map[key] { kept.add(here) }
            return nil
        case .update:
            result.updated += 1
            if let here = map[key] { kept.add(here) }
            return map[key]
        case .insert:
            let record = make()
            context.insert(record)
            map[key] = record
            kept.add(record)
            result.inserted += 1
            return record
        }
    }

    // MARK: Templates

    /// Imports templates and returns every definition in effect after the import, by key.
    private func importTemplates(_ result: inout ArchiveImportResult, phone: PhoneKeeps) throws -> [String: TemplateDefinition] {
        var byKey: [String: CategoryTemplate] = [:]
        // Copies of one category not joined yet: the one joining keeps (`existing`'s rule).
        for template in try context.fetch(FetchDescriptor<CategoryTemplate>()) {
            if let here = byKey[template.key], !RecordsMeet.staysBefore(template, here) { continue }
            byKey[template.key] = template
        }
        let mentioned = Set(package.templates.map(\.key))
        for dto in package.templates {
            let catalog = BuiltInTemplates.definition(for: dto.key)
            // A category of one's own is named as one thing already: its sections take its name,
            // whatever an archive says one of them is called (`TemplateDefinition.sectionName`).
            let behavior = dto.behavior.map { stored -> KeptObject<CategoryBehavior> in
                var cleared = stored
                cleared.value.singular = nil
                return cleared
            }
            // A built-in is the app's, whatever the archive says; anything else is the person's own.
            let definition = catalog ?? phone.guarding(TemplateDefinition(
                key: dto.key, name: dto.name, summary: dto.summary, symbol: dto.symbol,
                tint: TemplateTint(rawValue: dto.tint) ?? .gray, heroStyle: HeroStyle(rawValue: dto.heroStyle) ?? .standard,
                isOnHomeByDefault: dto.isOnHome, isSensitiveByDefault: dto.isSensitive,
                sections: dto.sections.items, blueprints: dto.blueprints.items, components: dto.components?.items ?? [],
                pockets: dto.pockets.map { $0.compactMap(SectionPocket.init(rawValue:)) } ?? SectionPocket.standard,
                behavior: behavior?.value ?? .standard,
                version: 0
            ))
            let isLocked = phone.lock(dto.key, archive: dto.isSensitive, default: catalog?.isSensitiveByDefault ?? false)
            guard let template = place(dto.key, changedAt: dto.updatedAt, in: &byKey, &result, make: {
                let template = CategoryTemplate(definition: definition, isBuiltIn: catalog != nil, homeOrder: CategoryOrder.place(dto.homeOrder))
                template.createdAt = clamped(dto.createdAt)
                return template
            }) else {
                // The phone's copy stays, but a lock the backup has still locks it here (`SectionLocks`):
                // a lock isn't in the record, so it doesn't wait for a newer copy.
                if dto.isSensitive { try byKey[dto.key]?.setLock(true) }
                continue
            }
            template.isBuiltIn = catalog != nil
            // Replaced in place, it was made when the archive's was.
            if mode == .replace { template.createdAt = clamped(dto.createdAt) }
            template.apply(definition)
            if catalog == nil {
                // The archive's own sections, deadlines and parts, with any this build can't read.
                template.keptSections = dto.sections.replacingItems(definition.sections)
                template.keptBlueprints = dto.blueprints.replacingItems(definition.blueprints)
                template.keptComponents = (dto.components ?? KeptList()).replacingItems(definition.components)
                template.keptBehavior = behavior
                // Its tint, hero and pockets as the archive has them: one from a newer build is
                // shown as the nearest this build knows and goes out again unchanged.
                template.tintRaw = dto.tint
                template.heroStyleRaw = dto.heroStyle
                template.pocketsRaw = dto.pockets ?? SectionPocket.standard.map(\.rawValue)
            }
            // Its place as the archive has it, within the places a binder gives (`CategoryOrder`).
            template.homeOrder = CategoryOrder.place(dto.homeOrder)
            template.isOnHome = dto.isOnHome
            // As written: a choice from a newer build goes out again unchanged.
            template.boxGroupingRaw = dto.boxGrouping
            // Never opens what is locked here now: while this device's locks couldn't be read, every
            // category the backup brings stays locked until they are chosen again.
            try template.setLock(isLocked || template.isSensitive)
            template.updatedAt = changeTime(dto.updatedAt)
        }
        // Built-ins the archive didn't mention: added when missing, and in "Înlocuiește tot" as
        // if just installed, on the record already here.
        var order = CategoryOrder.after(byKey.filter { mentioned.contains($0.key) || mode == .merge }.values.map(\.homeOrder))
        for definition in BuiltInTemplates.all where !mentioned.contains(definition.key) {
            let template: CategoryTemplate
            if let here = byKey[definition.key] {
                guard mode == .replace else { continue }
                template = here
                template.isBuiltIn = true
                template.apply(definition)
                template.homeOrder = order
                template.isOnHome = definition.isOnHomeByDefault
                template.boxGroupingRaw = nil
            } else {
                template = CategoryTemplate(definition: definition, isBuiltIn: true, homeOrder: order)
                context.insert(template)
                byKey[definition.key] = template
            }
            kept.add(template)
            try template.setLock(phone.lock(definition.key, archive: false, default: definition.isSensitiveByDefault))
            // Installed from the catalog, not changed by anyone (`ChangeTimes`).
            template.updatedAt = ChangeTime.unknown
            order += 1
        }
        return byKey.mapValues(\.definition)
    }

    // MARK: Records

    private func importAssets(_ result: inout ArchiveImportResult, definitions: [String: TemplateDefinition], phone: PhoneKeeps) throws -> [UUID: Asset] {
        var map = try existing(Asset.self, id: \.id)
        var written: [(Asset, DossierV3.Asset)] = []
        let codes = Dictionary(grouping: package.secrets) { uuid($0.asset) }
        for dto in package.assets where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.assets) }
            let here = map[id]
            guard let asset = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                Asset(id: id, name: dto.name, templateKey: dto.templateKey)
            }) else {
                // The phone's copy stays; only a code of it that no longer opens may take the backup's.
                if let here {
                    result.codesNotBack += layOverDead(codes[id] ?? [], on: here, sameVersion: isSameVersion(dto.updatedAt, here.updatedAt),
                                                       definition: definitions[dto.templateKey])
                }
                continue
            }
            asset.name = dto.name
            asset.templateKey = dto.templateKey
            asset.symbolOverride = dto.symbolOverride
            asset.tintOverrideRaw = dto.tintOverride
            asset.notes = dto.notes
            // Choice values written as display text (v2 backups, older builds) become option keys.
            let definition = definitions[dto.templateKey]
            // No card number comes in with a backup: the unit that writes it masks every one (`FreeText`).
            let values = definition.map { dto.values.replacingValue(dto.values.value.normalizingChoices(for: $0)) } ?? dto.values
            // Secrets this phone keeps for the record stay; an archive never brings any.
            asset.keptValues = SecretFields.keepingLocalSecrets(values, from: phone.secrets[id] ?? FieldValues(), definition: definition)
            asset.keptFacts = SecretFields.keepingLocalSecretFacts(dto.customFacts ?? KeptList(), from: phone.secretFacts[id] ?? KeptList())
            // The archive's codes over the phone's, for this copy of the record.
            result.codesNotBack += lay(codes[id] ?? [], on: asset, definition: definition)
            asset.photoData = try dto.photoPath.flatMap { try package.files.data(at: $0) }
            asset.isExample = dto.isExample
            asset.createdAt = clamped(dto.createdAt)
            asset.updatedAt = changeTime(dto.updatedAt)
            written.append((asset, dto))
        }
        // Parents are linked once every asset exists, so order in the file doesn't
        // matter, and through the app's own rule, so nothing is filed under itself.
        // A parent that can't be used leaves the section at the top of the binder.
        for (asset, dto) in written {
            let parent = uuid(dto.parentId).flatMap { map[$0] }
            if let parent, AssetActions.canFile(asset, under: parent) {
                asset.parent = parent
            } else {
                asset.parent = nil
                if dto.parentId != nil { result.movedToTop += 1 }
            }
        }
        return map
    }

    /// Lays the archive's codes for `asset` over what it keeps: each code the archive carries
    /// takes the place of the phone's for the same field or row, sealed with this phone's key, and
    /// the phone's other codes stay. Returns how many didn't come: a code sealed with a key this
    /// phone doesn't have, one for a field the section's category doesn't keep secret, an entry
    /// that names neither a field nor a row.
    private func lay(_ entries: [DossierV3.Secret], on asset: Asset, definition: TemplateDefinition?) -> Int {
        var notBack = 0
        var values = asset.keptValues
        var facts = asset.keptFacts
        let secretKeys = Set(definition.map(SecretFields.fields(in:))?.map(\.key) ?? [])
        for entry in entries {
            guard let sealed = sealedCode(entry) else {
                if entry.value?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty != true { notBack += 1 }
                continue
            }
            switch (entry.field, entry.fact) {
            case (let field?, nil) where secretKeys.contains(field):
                values.value[field] = .text(sealed)
            case (nil, var row?):
                row.isSecret = true
                row.isSensitive = true
                row.value = sealed
                facts = facts.replacingEntries(with: KeptList([row]))
            default:
                notBack += 1
            }
        }
        asset.keptValues = values
        asset.keptFacts = facts
        return notBack
    }

    /// Adding a backup whose copy of a section stays the phone's: the backup's code goes only where
    /// the phone keeps a code for the same field or row that none of its keys opens (its key is
    /// gone). When both copies are the same version of the section, the backup's code takes its
    /// place: nothing newer is lost. When the phone's is newer, its code stays (another device may
    /// still open it, and the change would sync over the backup's), and it counts as not back. A
    /// field or row with no code on the phone stays as it is: it may have been cleared on purpose.
    /// Returns how many didn't come back.
    private func layOverDead(_ entries: [DossierV3.Secret], on asset: Asset, sameVersion: Bool, definition: TemplateDefinition?) -> Int {
        let dead = entries.filter { entry in
            let here: String? = if let field = entry.field, entry.fact == nil {
                asset.keptValues.value[field]?.textValue
            } else if let fact = entry.fact, entry.field == nil {
                asset.keptFacts.items.first { $0.id == fact.id && $0.isSecret }?.value
            } else {
                nil
            }
            guard let here, SecretSealer.isSealed(here) else { return false }
            return (try? sealer.open(here)) == nil
        }
        guard !dead.isEmpty else { return 0 }
        return sameVersion ? lay(dead, on: asset, definition: definition) : dead.count
    }

    /// Whether the archive's copy of a record and the phone's are the same version: the same change
    /// time, as the archive writes times (to the second).
    private func isSameVersion(_ archive: Date?, _ here: Date) -> Bool {
        changeTime(archive).timeIntervalSince1970.rounded(.down) == here.timeIntervalSince1970.rounded(.down)
    }

    /// An entry's code as this phone keeps it: the code itself sealed with its key, or a sealed
    /// code it can open. Nil for one it can't, or an empty one.
    private func sealedCode(_ entry: DossierV3.Secret) -> String? {
        if let sealed = entry.sealed {
            return (try? sealer.open(sealed)) == nil ? nil : sealed
        }
        let plain = PaymentCardNumbers.redact(entry.value?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "")
        guard !plain.isEmpty else { return nil }
        return try? sealer.seal(plain)
    }

    private func importObligations(_ result: inout ArchiveImportResult, assets: [UUID: Asset]) throws -> [UUID: Obligation] {
        var map = try existing(Obligation.self, id: \.id)
        for dto in package.obligations where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.obligations) }
            guard let obligation = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                Obligation(id: id, title: dto.title, kind: .routine, dueDay: dto.dueDate)
            }) else { continue }
            obligation.title = dto.title
            obligation.notes = dto.notes
            obligation.blueprintKey = dto.blueprintKey
            // Kept as the archive has it: a kind from a newer build reads as the loudest.
            obligation.kindRaw = dto.kind
            obligation.dueDay = dto.dueDate
            obligation.dueMetric = dto.dueMetric
            obligation.keptReminders = dto.reminders
            obligation.remindersCustomized = dto.remindersCustomized ?? false
            // Within the day, as the page shows it and the reminder fires (`ReminderClock`).
            obligation.reminderMinuteOfDay = dto.reminderMinuteOfDay.map(ReminderClock.clamped)
            // A rule from a newer build is kept as it was written (`RecurrenceRule.unreadable`), and
            // so is what it wrote inside a rule this build reads (`KeptObject`).
            obligation.keptRecurrence = dto.recurrence
            obligation.estimatedCost = dto.estimatedCost
            obligation.provider = dto.provider
            obligation.reference = dto.reference
            // Kept as the archive has it: a status from a newer build reads as the loudest (`ObligationStatus(stored:)`).
            obligation.statusRaw = dto.status
            obligation.snoozedUntil = dto.snoozedUntil.map { StoredDay.day(of: $0, storedAs: .startOfDay, calendar: calendar) }
            obligation.isExample = dto.isExample
            obligation.createdAt = clamped(dto.createdAt)
            obligation.updatedAt = changeTime(dto.updatedAt)
            // A backup doesn't carry since when its cycle is known: the copy it brings reads as
            // known since its change time (`Obligation.cycleKnownSince`), as before version 11.
            obligation.cycleKnownAt = nil
            obligation.asset = uuid(dto.assetId).flatMap { assets[$0] }
        }
        return map
    }

    private func importProviders(_ result: inout ArchiveImportResult, assets: [UUID: Asset]) throws -> [UUID: Provider] {
        var map = try existing(Provider.self, id: \.id)
        for dto in package.providers where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.providers) }
            let archivedSections = dto.assetIds.compactMap { uuid($0).flatMap { assets[$0] } }
            // Both copies of a firm meet by one rule (`FirmCopies`): the newer one's details stand,
            // and what only the other knows (a detail, a trade, a section) comes along. In
            // "Înlocuiește tot" the archive's copy is the firm, whatever the phone knew.
            let here = mode == .merge ? map[id].map { (details: FirmCopies.details(of: $0), sections: $0.assets ?? []) } : nil
            guard let provider = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                Provider(id: id, name: dto.name)
            }) else {
                if let phone = map[id] {
                    FirmCopies.gather(FirmCopies.details(of: dto), into: phone)
                    let sections = FirmCopies.sections(phone.assets ?? [], archivedSections)
                    if sections.count != (phone.assets ?? []).count { phone.assets = sections }
                }
                continue
            }
            defer {
                if let here {
                    FirmCopies.gather(here.details, into: provider)
                    provider.assets = FirmCopies.sections(provider.assets ?? [], here.sections)
                }
            }
            provider.name = dto.name
            provider.trades = dto.trades
            provider.phone = dto.phone
            provider.email = dto.email
            provider.address = dto.address
            provider.notes = dto.notes
            provider.manualRating = dto.manualRating
            provider.wouldCallAgain = dto.wouldCallAgain
            provider.taxID = ProviderTaxID.normalized(dto.taxID)
            provider.isExample = dto.isExample
            provider.createdAt = clamped(dto.createdAt)
            provider.updatedAt = changeTime(dto.updatedAt)
            provider.assets = archivedSections
        }
        return map
    }

    private func importHistory(
        _ result: inout ArchiveImportResult,
        assets: [UUID: Asset],
        obligations: [UUID: Obligation],
        providers: [UUID: Provider]
    ) throws -> [UUID: HistoryEntry] {
        var map = try existing(HistoryEntry.self, id: \.id)
        for dto in package.historyEntries where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.history) }
            guard let entry = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                HistoryEntry(id: id, kind: .note, title: dto.title, occurredAt: dto.occurredAt)
            }) else { continue }
            // Kept as the archive has it: a kind from a newer build reads as a note.
            entry.kindRaw = dto.kind
            entry.title = dto.title
            entry.occurredAt = dto.occurredAt
            entry.metricReading = dto.metricReading
            entry.totalCost = dto.totalCost
            entry.note = dto.note
            entry.reference = dto.reference
            entry.rating = dto.rating
            entry.cycleDueDay = dto.cycleDueDate
            entry.nextDueDay = dto.nextDueDate
            entry.previousStatusRaw = dto.previousStatus
            entry.previousDueMetric = dto.previousDueMetric
            entry.isExample = dto.isExample
            entry.updatedAt = changeTime(dto.updatedAt)
            entry.asset = uuid(dto.assetId).flatMap { assets[$0] }
            entry.obligation = uuid(dto.obligationId).flatMap { obligations[$0] }
            entry.providers = dto.providerIds.compactMap { uuid($0).flatMap { providers[$0] } }
        }
        return map
    }

    private func importServiceItems(_ result: inout ArchiveImportResult, entries: [UUID: HistoryEntry], providers: [UUID: Provider]) throws -> [UUID: ServiceItem] {
        var map = try existing(ServiceItem.self, id: \.id)
        for dto in package.serviceItems where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.serviceItems) }
            guard let item = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                ServiceItem(id: id, name: dto.name, componentKey: dto.componentKey)
            }) else { continue }
            item.name = dto.name
            item.componentKey = dto.componentKey
            item.group = dto.group
            item.partBrandOrCode = dto.partBrandOrCode
            item.partSerialNumber = dto.partSerialNumber
            item.currency = (dto.cost ?? dto.laborCost ?? dto.partsCost)?.currency ?? Money.defaultCurrency
            item.costAmount = dto.cost?.amount
            item.laborCostAmount = dto.laborCost?.amount
            item.partsCostAmount = dto.partsCost?.amount
            item.batchOrTicket = dto.batchOrTicket
            item.locationDetail = dto.locationDetail
            item.daysInService = dto.daysInService
            item.warrantyMonths = dto.warrantyMonths
            item.notes = dto.notes
            item.isExample = dto.isExample
            item.updatedAt = changeTime(dto.updatedAt)
            item.entry = uuid(dto.entryId).flatMap { entries[$0] }
            item.supplier = uuid(dto.supplierId).flatMap { providers[$0] }
        }
        return map
    }

    private func importMeasurements(_ result: inout ArchiveImportResult, assets: [UUID: Asset]) throws -> [UUID: MeasurementLog] {
        var map = try existing(MeasurementLog.self, id: \.id)
        for dto in package.measurements where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.measurements) }
            guard let log = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                MeasurementLog(id: id, kind: .custom, name: dto.name, value: dto.value, recordedAt: dto.recordedAt)
            }) else { continue }
            // Kept as the archive has it: a kind from a newer build reads as custom.
            log.kindRaw = dto.kind
            log.name = dto.name
            log.value = dto.value
            log.recordedAt = dto.recordedAt
            // Any label an earlier version wrote ("m³", "mc", "kWh") is kept as its key; no unit stays none.
            log.unit = MeasurementUnit.storedKey(for: dto.unit)
            log.secondaryValue = dto.secondaryValue
            log.unitPriceAmount = dto.unitPrice?.amount
            log.unitPriceCurrency = dto.unitPrice?.currency
            log.isSelfRead = dto.isSelfRead
            log.referenceMin = dto.referenceMin
            log.referenceMax = dto.referenceMax
            log.source = dto.source
            log.notes = dto.notes
            log.isExample = dto.isExample
            log.updatedAt = changeTime(dto.updatedAt)
            // An archive from before version 10 says nothing: one counter, as it was.
            log.startsCounter = dto.startsCounter ?? false
            // An archive from before version 14 says nothing about how a reading was taken.
            log.basisRaw = dto.basis
            log.asset = uuid(dto.assetId).flatMap { assets[$0] }
        }
        return map
    }

    /// What capture learned of each issuer's papers. A lesson whose label isn't shaped like one
    /// (`CaptureLessonLearner.isLabelShaped`: a few words, no digits) stays out, whatever the
    /// backup says.
    private func importIssuerLessons(_ result: inout ArchiveImportResult) throws {
        var map = try existing(IssuerLesson.self, id: \.id)
        for dto in package.issuerLessons where CaptureLessonLearner.isLabelShaped(dto.label) {
            guard let id = uuid(dto.id), !dto.issuerKey.isEmpty, !dto.kind.isEmpty, !dto.field.isEmpty else {
                throw ArchiveError.brokenReference(DossierV3.Path.issuerLessons)
            }
            let lesson = CaptureLesson(issuer: IssuerKey(rawValue: dto.issuerKey), kind: .other, field: CaptureFieldKey(rawValue: dto.field), label: dto.label)
            let learnedAt = ArchiveMerge.learnedAt(archive: clamped(dto.createdAt), here: map[id]?.createdAt, mode: mode)
            guard let record = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                IssuerLesson(lesson, issuerName: dto.issuerName)
            }) else {
                // The phone's copy stays as it is, but for when it was last learned.
                if let here = map[id], here.createdAt != learnedAt { here.createdAt = learnedAt }
                continue
            }
            record.id = id
            record.issuerKey = dto.issuerKey
            record.issuerName = dto.issuerName
            // Kept as the archive has it: a kind from a newer build stays, unread.
            record.kindRaw = dto.kind
            record.fieldKey = dto.field
            record.label = dto.label
            record.categoryKey = dto.categoryKey
            record.createdAt = learnedAt
            record.updatedAt = changeTime(dto.updatedAt)
        }
    }

    private func importAttachments(
        _ result: inout ArchiveImportResult,
        assets: [UUID: Asset],
        obligations: [UUID: Obligation],
        entries: [UUID: HistoryEntry],
        serviceItems: [UUID: ServiceItem],
        measurements: [UUID: MeasurementLog],
        providers: [UUID: Provider]
    ) throws {
        var map = try existing(Attachment.self, id: \.id)
        var written: [(Attachment, DossierV3.Attachment)] = []
        for dto in package.attachments where keepsExamples || !dto.isExample {
            guard let id = uuid(dto.id) else { throw ArchiveError.brokenReference(DossierV3.Path.attachments) }
            let original = try dto.path.map { path -> Data in
                guard let data = try package.files.data(at: path) else { throw ArchiveError.missingFile(path) }
                return data
            }
            guard let attachment = place(id, changedAt: dto.updatedAt, in: &map, &result, make: {
                Attachment(id: id, fileName: dto.fileName, contentType: dto.contentType, data: original)
            }) else { continue }
            attachment.title = dto.title
            attachment.fileName = dto.fileName
            attachment.contentType = dto.contentType
            attachment.fileData = original
            // Kept as the archive has it: a kind from a newer build reads as other.
            attachment.kindRaw = dto.kind
            attachment.byteCount = dto.byteCount
            attachment.sha256 = dto.sha256 ?? original.map(Hashing.sha256)
            attachment.thumbnailData = try dto.thumbnailPath.flatMap { try package.files.data(at: $0) }
            // A backup from anywhere brings no card number into a document’s text: the unit that writes it masks it (`FreeText`).
            attachment.extractedText = dto.extractedText
            attachment.documentDay = dto.documentDate
            attachment.validUntil = dto.validUntil
            attachment.keptFraming = dto.framing
            attachment.isArchived = dto.isArchived
            attachment.createdAt = clamped(dto.createdAt)
            attachment.isExample = dto.isExample
            attachment.updatedAt = changeTime(dto.updatedAt)
            replacePages(of: attachment, with: try dto.pagePaths.map { try package.files.data(at: $0) })
            attachment.asset = uuid(dto.assetId).flatMap { assets[$0] }
            attachment.obligation = uuid(dto.obligationId).flatMap { obligations[$0] }
            attachment.historyEntry = uuid(dto.historyEntryId).flatMap { entries[$0] }
            attachment.serviceItem = uuid(dto.serviceItemId).flatMap { serviceItems[$0] }
            attachment.measurement = uuid(dto.measurementId).flatMap { measurements[$0] }
            attachment.provider = uuid(dto.providerId).flatMap { providers[$0] }
            written.append((attachment, dto))
        }
        // Once every document exists, so order in the file doesn't matter.
        for (attachment, dto) in written {
            attachment.supersededBy = uuid(dto.supersededById).flatMap { map[$0] }
        }
    }

    /// The archive's pages in place of the ones here, when they differ. Pages this phone made
    /// smaller that the archive replaces aren't the ones it made smaller any more.
    private func replacePages(of attachment: Attachment, with images: [Data?]) {
        let current = attachment.orderedPages
        guard current.map(\.imageData) != images else { return }
        for page in current { context.delete(page) }
        for (index, data) in images.enumerated() {
            let page = AttachmentPage(index: index, imageData: data)
            context.insert(page)
            page.attachment = attachment
        }
        if !current.isEmpty { attachment.compactedAt = nil }
    }
}

/// The one rule an import follows for a record that is both on the phone and in the archive,
/// whatever its type: the archive's copy replaces the phone's only when it changed later.
/// A change time a record doesn't carry (an archive from before version 8 of the database,
/// for history, line items, readings and documents) is `ChangeTime.unknown`, older than any
/// change; on a tie the phone's own copy stays. "Înlocuiește tot" writes the archive's copy
/// over the phone's, whenever it changed, on the same record (`DossierImporter`).
enum ArchiveMerge {
    enum Outcome: Equatable {
        /// Not on the phone: the archive's copy is added.
        case insert
        /// The archive's copy changed later: it replaces the phone's.
        case update
        /// The phone's copy is as new or newer: it stays.
        case keepHere
    }

    static func outcome(archive: Date, here: Date?, mode: ArchiveImportMode = .merge) -> Outcome {
        guard let here else { return .insert }
        if mode == .replace { return .update }
        return archive > here ? .update : .keepHere
    }

    /// When a lesson both sides have was learned: the later of the two, whichever copy stays, as
    /// when two devices' copies meet (`StoredProperty.later`), since that says which of two lessons
    /// that contradict each other stands. "Înlocuiește tot" takes the archive's.
    static func learnedAt(archive: Date, here: Date?, mode: ArchiveImportMode = .merge) -> Date {
        guard let here, mode == .merge else { return archive }
        return max(archive, here)
    }
}
