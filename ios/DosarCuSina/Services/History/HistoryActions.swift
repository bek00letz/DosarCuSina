import Foundation
import SwiftData

/// A confirmed line item to add to a history entry. Capture produces drafts the
/// person reviews; only confirmed values reach the engine.
public struct LineItemDraft {
    public var name: String
    /// A catalog key; when nil it is worked out from `name` and the template's components.
    public var componentKey: String?
    public var group: String?
    public var partBrandOrCode: String?
    public var partSerialNumber: String?
    public var cost: Money?
    public var laborCost: Money?
    public var partsCost: Money?
    public var warrantyMonths: Int?
    public var daysInService: Int?
    public var locationDetail: String?
    public var batchOrTicket: String?
    public var notes: String?
    public var supplier: Provider?

    public init(
        name: String,
        componentKey: String? = nil,
        group: String? = nil,
        partBrandOrCode: String? = nil,
        partSerialNumber: String? = nil,
        cost: Money? = nil,
        laborCost: Money? = nil,
        partsCost: Money? = nil,
        warrantyMonths: Int? = nil,
        daysInService: Int? = nil,
        locationDetail: String? = nil,
        batchOrTicket: String? = nil,
        notes: String? = nil,
        supplier: Provider? = nil
    ) {
        self.name = name
        self.componentKey = componentKey
        self.group = group
        self.partBrandOrCode = partBrandOrCode
        self.partSerialNumber = partSerialNumber
        self.cost = cost
        self.laborCost = laborCost
        self.partsCost = partsCost
        self.warrantyMonths = warrantyMonths
        self.daysInService = daysInService
        self.locationDetail = locationDetail
        self.batchOrTicket = batchOrTicket
        self.notes = notes
        self.supplier = supplier
    }
}

/// Logging what happened to an asset: repairs, visits, purchases. Completing an
/// obligation goes through `ObligationActions` and lands in the same history.
@MainActor
public final class HistoryActions {
    public let context: ModelContext
    /// The clock its steps give their change times by (`UnitOfWork`).
    let now: () -> Date

    public init(context: ModelContext, now: @escaping () -> Date = { Date() }) {
        self.context = context
        self.now = now
    }

    /// Logs one record (a repair, a purchase, a bill) in the section's history, with its line
    /// items and the counter reading it read, in one save. A lower counter asks before
    /// anything is written (`LowerReadingQuestion`, answered with `lowerReading`).
    ///
    /// `replacing` is the entry the same bill logged when it was filed before (the same
    /// document, or another photo of it: `PaperIdentity`): that entry takes these values
    /// instead of a second one being added, and moves to `asset` if the bill did. Never a
    /// completion, which belongs to its deadline. `reference` is the number of the paper the
    /// entry records (a bill's invoice number).
    @discardableResult
    public func record(
        on asset: Asset,
        kind: HistoryKind,
        title: String,
        occurredAt: Date? = nil,
        metricReading: Double? = nil,
        totalCost: Money? = nil,
        note: String? = nil,
        reference: String? = nil,
        items: [LineItemDraft] = [],
        providers: [Provider] = [],
        rating: Int? = nil,
        asExample: Bool = false,
        lowerReading: LowerReadingAnswer? = nil,
        replacing earlier: HistoryEntry? = nil
    ) throws -> HistoryEntry {
        // Every question first, before anything is written (`StepQuestion`).
        let isExample = try ExampleOwnership.requireReal(asset, creatingExample: asExample)
        let date = occurredAt ?? now()
        let earlier = Self.replaceable(earlier)
        let reading = plannedReading(metricReading, on: asset, at: date, replacing: earlier)
        try HouseholdMutations.askAboutReading(reading, answer: lowerReading)
        return try UnitOfWork.perform(in: context, now: now()) {
            let entry = entryToWrite(replacing: earlier, kind: kind, title: title, on: date, in: asset)
            entry.metricReading = metricReading
            entry.totalCost = totalCost
            entry.note = note
            entry.reference = reference
            entry.rating = rating.map { min(max($0, 1), 5) }
            entry.isExample = isExample
            entry.providers = providers
            HouseholdMutations.addItems(items, to: entry, in: context)
            if let reading {
                try HouseholdMutations.recordReading(reading, answer: lowerReading, isExample: isExample, in: context)
            }
            try save()
            return entry
        }
    }

    /// The reading a record or a visit logs with its counter (`metricReading`, the odometer):
    /// in the section's hero unit, on its day. Asked about before the step's unit opens, by
    /// the action and by a flow that files a visit inside a larger step (`CaptureFiler`).
    /// `replacing`'s own reading doesn't count against it: the step takes it away first.
    func plannedReading(_ value: Double?, on asset: Asset, at date: Date, source: ReadingSource = .person,
                        replacing earlier: HistoryEntry? = nil) -> PlannedReading? {
        guard let value else { return nil }
        let template = (try? TemplateStore(context: context).template(forKey: asset.templateKey)) ?? nil
        let unit = template.flatMap { HouseholdMutations.heroMetricUnit(template: $0.definition) }
        let earlier = Self.replaceable(earlier)
        return PlannedReading(value, on: asset, at: date, source: source, unit: unit, replacing: { log in
            earlier.map { HouseholdMutations.isReading(log, recordedBy: $0) } ?? false
        })
    }

    /// An entry a document logged that filing it again may take over: never a completion.
    private static func replaceable(_ entry: HistoryEntry?) -> HistoryEntry? {
        entry.flatMap { $0.isDeleted || $0.isCompletion ? nil : $0 }
    }

    /// A new entry in `asset`'s history, or `earlier` cleared to be written again: its line
    /// items and the reading it recorded go, and it moves to `asset` and `date`.
    private func entryToWrite(replacing earlier: HistoryEntry?, kind: HistoryKind, title: String, on date: Date, in asset: Asset) -> HistoryEntry {
        guard let entry = earlier else {
            let entry = HistoryEntry(kind: kind, title: title, occurredAt: date)
            context.insert(entry)
            entry.asset = asset
            return entry
        }
        HouseholdMutations.removeReading(recordedBy: entry, in: context)
        for item in entry.items ?? [] { context.delete(item) }
        entry.items = []
        entry.kind = kind
        entry.title = title
        entry.occurredAt = date
        entry.asset = asset
        return entry
    }

    /// One ticked component on the visit checklist, with what it cost if known.
    public struct ChecklistItem: Sendable {
        public var componentKey: String
        public var cost: Money?
        public var partBrandOrCode: String?

        public init(componentKey: String, cost: Money? = nil, partBrandOrCode: String? = nil) {
            self.componentKey = componentKey
            self.cost = cost
            self.partBrandOrCode = partBrandOrCode
        }
    }

    /// Records one visit (a service, a repair, a check-up) with every part ticked on
    /// the checklist, all in one save: the entry, its line items, the odometer
    /// reading (also logged as a measurement), the provider and the documents.
    /// The receipt takes it all back ("Anulează vizita"). A lower odometer asks before
    /// anything is written (`LowerReadingQuestion`, answered with `lowerReading`).
    ///
    /// `replacing` is the visit the same invoice was filed with before (the same document, or
    /// another photo of it: `PaperIdentity`): it takes these values, line items and reading
    /// instead of a second visit being added. `reference` is the invoice's number, by which
    /// another photo of it is known.
    @discardableResult
    public func recordVisit(
        on asset: Asset,
        kind: HistoryKind = .maintenance,
        title: String? = nil,
        occurredAt: Date? = nil,
        checklist: [ChecklistItem],
        extraItems: [LineItemDraft] = [],
        totalCost: Money? = nil,
        odometer: Double? = nil,
        provider: Provider? = nil,
        note: String? = nil,
        reference: String? = nil,
        documents: [DocumentDraft] = [],
        rating: Int? = nil,
        calendar: Calendar = .dosar,
        odometerSource: ReadingSource = .person,
        lowerReading: LowerReadingAnswer? = nil,
        replacing earlier: HistoryEntry? = nil
    ) throws -> Undoable<HistoryEntry> {
        // Every question first, before anything is written (`StepQuestion`).
        let isExample = try ExampleOwnership.requireReal(asset)
        let date = occurredAt ?? now()
        let earlier = Self.replaceable(earlier)
        let reading = plannedReading(odometer, on: asset, at: date, source: odometerSource, replacing: earlier)
        try HouseholdMutations.askAboutReading(reading, answer: lowerReading)
        return try UnitOfWork.performUndoable(in: context, now: now()) {
            let template = (try? TemplateStore(context: context).template(forKey: asset.templateKey)) ?? nil
            let catalog = template?.components ?? []
            let ticked = checklist.map { item in
                LineItemDraft(
                    name: catalog.first { $0.key == item.componentKey }?.name ?? item.componentKey,
                    componentKey: item.componentKey,
                    partBrandOrCode: item.partBrandOrCode,
                    cost: item.cost
                )
            }
            let items = ticked + extraItems
            let entry = entryToWrite(replacing: earlier, kind: kind, title: title ?? Self.visitTitle(for: items), on: date, in: asset)
            entry.metricReading = odometer
            entry.totalCost = totalCost
            entry.note = note.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 }
            entry.reference = reference
            entry.rating = rating.map { min(max($0, 1), 5) }
            entry.isExample = isExample
            entry.providers = provider.map { [$0] } ?? []
            HouseholdMutations.addItems(items, to: entry, in: context)
            if let reading {
                try HouseholdMutations.recordReading(reading, answer: lowerReading, isExample: isExample, in: context)
            }
            for draft in documents {
                _ = AttachmentActions.insert(draft, asset: asset, obligation: nil, historyEntry: entry, provider: nil, isExample: isExample, calendar: calendar, in: context)
            }
            try save()
            return entry
        }
    }

    /// "Ulei și filtru, Plăcuțe frână față" for short visits, a plain title for long ones.
    static func visitTitle(for items: [LineItemDraft]) -> String {
        let names = LabourLine.work(items.map(\.name).filter { !$0.isEmpty })
        switch names.count {
        case 0: return String(localized: "Vizită", comment: "History entry title when nothing was listed")
        case 1...2: return names.joined(separator: ", ")
        default: return String(localized: "Revizie: \(names.count) lucrări", locale: .dosarDefault, comment: "History entry title for a visit with many jobs")
        }
    }

    /// Adds line items to an existing entry.
    public func addItems(_ items: [LineItemDraft], to entry: HistoryEntry) throws {
        HouseholdMutations.addItems(items, to: entry, in: context)
        try save()
    }

    /// Writes the note of a record in Istoric ("Adaugă o notă" after a chore's "Gata", or from
    /// the record's page), or clears it with nil or blank text. Undoable: the receipt takes back
    /// only the note. A record that is a note (`addNote`) keeps its first line as its title.
    @discardableResult
    public func setNote(_ entry: HistoryEntry, _ note: String?) throws -> UndoReceipt {
        let text = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        return try UnitOfWork.performUndoable(in: context, now: now()) {
            entry.note = (text?.isEmpty ?? true) ? nil : text
            if entry.kind == .note, let text, let title = Self.noteTitle(text) { entry.title = title }
            try save()
        }.receipt
    }

    /// A dated note of its own in a section's Istoric ("Adaugă o notă" on a plant's page, whose
    /// category takes notes instead of visits, `VisitKind.note`): a record of kind `.note`, its
    /// first line its title, the whole text its note, on `day`. Undoable: the receipt takes it
    /// back. Blank text writes nothing and throws.
    @discardableResult
    public func addNote(on asset: Asset, _ note: String, occurredAt day: Date? = nil) throws -> Undoable<HistoryEntry> {
        let text = note.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let title = Self.noteTitle(text) else { throw HistoryNoteError.empty }
        // Every question first, before anything is written (`StepQuestion`).
        let isExample = try ExampleOwnership.requireReal(asset)
        let date = day ?? now()
        return try UnitOfWork.performUndoable(in: context, now: now()) {
            let entry = entryToWrite(replacing: nil, kind: .note, title: title, on: date, in: asset)
            entry.note = text
            entry.isExample = isExample
            try save()
            return entry
        }
    }

    /// A note's title: its first line that says something; nil for blank text.
    static func noteTitle(_ text: String) -> String? {
        text.split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .first { !$0.isEmpty }
    }

    /// Rates the job 1–5, or clears the rating with nil. The providers' ratings follow.
    public func rate(_ entry: HistoryEntry, _ rating: Int?) throws {
        entry.rating = rating.map { min(max($0, 1), 5) }
        try save()
    }

    /// Deletes a record from Istoric, as `HistoryDeletion` describes: its line items and the
    /// reading it recorded go with it, the documents filed with it stay in the binder, and
    /// a completion moves its deadline back only when it's the latest one. This is for an
    /// older record; the step just taken is undone with its receipt.
    public func delete(_ entry: HistoryEntry) throws {
        let effect = HistoryDeletion(of: entry)
        try UnitOfWork.perform(in: context, now: now()) {
            if let reopened = effect.reopensCycle, let obligation = entry.obligation {
                obligation.dueDay = reopened.day
                obligation.dueMetric = entry.previousDueMetric
                if obligation.status == .done {
                    obligation.status = entry.previousStatusRaw.flatMap(ObligationStatus.init(rawValue:)) ?? .active
                }
            }
            if effect.removedReading != nil { HouseholdMutations.removeReading(recordedBy: entry, in: context) }
            for attachment in entry.attachments ?? [] { attachment.historyEntry = nil }
            RecordContents.delete(entry, in: context)
            try save()
        }
    }

    private func save() throws {
        try UnitOfWork.save(context, now: now())
    }
}

extension HouseholdMutations {
    /// Inserts line items, resolving each component key from the asset's template catalog.
    static func addItems(_ drafts: [LineItemDraft], to entry: HistoryEntry, in context: ModelContext) {
        guard !drafts.isEmpty else { return }
        let template = entry.asset.flatMap { asset in (try? TemplateStore(context: context).template(forKey: asset.templateKey)) ?? nil }
        let components = template?.components ?? []
        for draft in drafts {
            // Labour is the visit's work, never a part: no component, and what it cost is labour.
            let isLabour = draft.componentKey == nil && LabourLine.matches(draft.name)
            let item = ServiceItem(name: draft.name, componentKey: isLabour ? nil : draft.componentKey ?? ComponentCatalog.key(for: draft.name, in: components))
            let currency = (draft.cost ?? draft.laborCost ?? draft.partsCost)?.currency ?? Money.defaultCurrency
            item.currency = currency
            item.costAmount = isLabour && draft.laborCost == nil ? nil : draft.cost?.amount
            item.laborCostAmount = (isLabour ? draft.laborCost ?? draft.cost : draft.laborCost)?.amount
            item.partsCostAmount = draft.partsCost?.amount
            item.group = draft.group ?? components.first { $0.key == item.componentKey }?.group
            item.partBrandOrCode = draft.partBrandOrCode
            item.partSerialNumber = draft.partSerialNumber
            item.warrantyMonths = draft.warrantyMonths
            item.daysInService = draft.daysInService
            item.locationDetail = draft.locationDetail
            item.batchOrTicket = draft.batchOrTicket
            item.notes = draft.notes
            item.isExample = entry.isExample
            context.insert(item)
            item.entry = entry
            item.supplier = draft.supplier
        }
    }
}

/// Why a note wasn't kept.
enum HistoryNoteError: Error {
    /// It says nothing: the sheet's button waits for words.
    case empty
}
