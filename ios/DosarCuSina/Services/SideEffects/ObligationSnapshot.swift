import Foundation
import SwiftData

/// A plain, thread-safe copy of an obligation and the bits of its asset and
/// category that ranking, reminders and widgets need. Built once per pass so
/// those pure functions never touch the database.
public struct ObligationSnapshot: Hashable, Sendable, Identifiable {
    public var id: UUID
    public var title: String
    public var kind: ObligationKind
    public var status: ObligationStatus
    public var dueDay: CalendarDay
    /// The day it comes back after "Amână"; hidden until that day starts where the phone is.
    public var snoozedUntil: CalendarDay?
    /// Its reminders as this cycle uses them (`Obligation.cycleReminders`: a lead longer than how
    /// it repeats is left out), so reminders, urgency and the widget read the same leads.
    public var reminders: ReminderProfile
    /// Minutes after midnight for its reminders, when it has a time of its own; nil uses the
    /// general time from Settings (`AppPreferences.reminderMinuteOfDay`).
    public var reminderMinuteOfDay: Int?
    public var estimatedCost: Money?
    /// The section it belongs to, while that section is here; nil for one of the whole household's
    /// and for one whose section is gone (`sectionIsGone`).
    public var assetId: UUID?
    public var assetName: String?
    /// It names a section that can't be found: another device deleted it (`ParentLinks`), until the
    /// repair list keeps it in „Recuperate”. Never one of the whole household's, which names none
    /// (`Obligation.isTheHouseholds`): Urmează lists it apart, as „Rămase fără secțiune”. Said only
    /// once the account's first download has finished on this phone
    /// (`CloudArrival.firstDownloadFinished`): before, its section may be on its way, and it keeps
    /// the household's place. Its lock doesn't wait (`Obligation.lock`).
    public var sectionIsGone: Bool
    public var templateKey: String?
    public var symbol: String
    public var tint: TemplateTint
    /// The category asks for Face ID, so lock-screen text stays generic.
    public var isSensitive: Bool
    public var isExample: Bool
    /// Since when the person could know this cycle as it now is: its due day, its reminders'
    /// leads and that it is active (`Obligation.cycleKnownSince`). Reminders that would have
    /// fired before it never had a chance: `ReminderPlanner` makes up for them with one
    /// catch-up reminder. Nil when unknown (no catch-up).
    public var cycleKnownSince: Date?
    /// What completing it asks in the app, as its blueprint states (`Obligation.completionKind`).
    public var completion: CompletionKind

    public init(
        id: UUID = UUID(),
        title: String,
        kind: ObligationKind,
        status: ObligationStatus = .active,
        dueDay: CalendarDay,
        snoozedUntil: CalendarDay? = nil,
        reminders: ReminderProfile? = nil,
        reminderMinuteOfDay: Int? = nil,
        estimatedCost: Money? = nil,
        assetId: UUID? = nil,
        assetName: String? = nil,
        sectionIsGone: Bool = false,
        templateKey: String? = nil,
        symbol: String = "checklist",
        tint: TemplateTint = .gray,
        isSensitive: Bool = false,
        isExample: Bool = false,
        cycleKnownSince: Date? = nil,
        completion: CompletionKind? = nil
    ) {
        self.id = id
        self.title = title
        self.kind = kind
        self.status = status
        self.dueDay = dueDay
        self.snoozedUntil = snoozedUntil
        self.reminders = reminders ?? kind.defaultProfile
        self.reminderMinuteOfDay = reminderMinuteOfDay
        self.estimatedCost = estimatedCost
        self.assetId = assetId
        self.assetName = assetName
        self.sectionIsGone = sectionIsGone
        self.templateKey = templateKey
        self.symbol = symbol
        self.tint = tint
        self.isSensitive = isSensitive
        self.isExample = isExample
        self.cycleKnownSince = cycleKnownSince
        // A snapshot made by hand (a test, a preview) is a deadline of one's own.
        self.completion = completion ?? .own(kind)
    }
}

extension ObligationSnapshot {
    /// Its due day with how exactly it is known (its reminders carry its blueprint's precision,
    /// `ReminderProfile.duePrecision`): what reminders, Siri, search and Spotlight write it from.
    public var due: DueDate { DueDate(dueDay, precision: reminders.duePrecision) }

    /// Closing it asks what nothing outside the app can ask, a new day or a new document: its
    /// completion's shape says so (`CompletionShape.closesOutsideTheApp`), as the app asks it.
    public var closesInTheApp: Bool { !completion.asked.closesOutsideTheApp }

    /// Still hidden at `now`: the day its snooze ends hasn't started yet where the phone is.
    public func isSnoozed(at now: Date = Date(), calendar: Calendar = .dosar) -> Bool {
        guard let snoozedUntil else { return false }
        return CalendarDay(now, calendar: calendar) < snoozedUntil
    }

    /// The moment its snooze ends, the start of that day where the phone is, while still ahead of `now`.
    public func snoozeEnds(after now: Date, calendar: Calendar = .dosar) -> Date? {
        snoozedUntil.map { $0.startDate(in: calendar) }.flatMap { $0 > now ? $0 : nil }
    }

    /// What may leave the app (reminders, the badge, widgets, Siri and Shortcuts,
    /// Spotlight): every snapshot except examples, which are only for exploring.
    /// Every outside surface reads this one list.
    @MainActor
    public static func fetchForOutside(in context: ModelContext, calendar: Calendar = .dosar) throws -> [ObligationSnapshot] {
        try fetchAll(in: context, calendar: calendar).filter { !$0.isExample }
    }

    /// Snapshots of every obligation that isn't archived, with asset and category details.
    @MainActor
    public static func fetchAll(in context: ModelContext, calendar: Calendar = .dosar) throws -> [ObligationSnapshot] {
        let archived = ObligationStatus.archived.rawValue
        let obligations = try context.fetch(FetchDescriptor<Obligation>(
            predicate: #Predicate { $0.statusRaw != archived },
            sortBy: [Obligation.byDueDay]
        ))
        let templates = try TemplateStore(context: context).templatesByKey()
        // A deadline whose section can't be found has lost it only once the account's first download
        // has finished on this phone: before, its section may still be on its way. A later download,
        // or a launch still asking iCloud, doesn't move it in and out of its group.
        let firstDownloadFinished = CloudArrival.of(context.container).firstDownloadFinished
        // The whole binder's locks, read once and only for a deadline whose section can't be found.
        var binder: BinderLocks?
        let binderLocks: () -> BinderLocks = {
            if let binder { return binder }
            let read = BinderLocks.read(in: context)
            binder = read
            return read
        }
        return obligations.map { obligation in
            let asset = obligation.asset
            let template = asset.flatMap { templates[$0.templateKey] }
            return ObligationSnapshot(
                id: obligation.id,
                title: obligation.title,
                kind: obligation.kind,
                status: obligation.status,
                dueDay: obligation.dueDay,
                snoozedUntil: obligation.snoozedUntil,
                reminders: obligation.cycleReminders(reading: obligation.duePrecision(template: template?.definition)),
                reminderMinuteOfDay: obligation.reminderMinuteOfDay,
                estimatedCost: obligation.estimatedCost,
                assetId: asset?.id,
                assetName: asset?.name,
                sectionIsGone: obligation.lock == .unknownSection && firstDownloadFinished,
                templateKey: asset?.templateKey,
                symbol: asset?.symbolOverride ?? template?.symbol ?? "checklist",
                tint: asset?.tintOverride ?? template?.tint ?? .gray,
                isSensitive: obligation.isSensitive(among: templates, binder: binderLocks),
                isExample: obligation.isExample,
                cycleKnownSince: obligation.cycleKnownSince,
                completion: obligation.completionKind(template: template?.definition)
            )
        }
    }
}
