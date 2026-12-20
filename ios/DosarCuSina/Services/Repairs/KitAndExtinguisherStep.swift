import Foundation
import SwiftData

// MARK: - A car's kit and extinguisher, apart

/// Before catalog 28 a car had one deadline, „Trusă medicală și stingător”, for two things that
/// expire on different dates. Catalog 28 keeps its key (`BuiltInBlueprints.vehicleKit`) for the
/// kit and adds „Stingător” (`vehicleExtinguisher`), each with its own date. A car with a kit
/// deadline still open and no extinguisher deadline is offered the extinguisher, on the kit's
/// date, its kit deadline taking the kit's name. Nothing changes until the person says so: nothing
/// was saved wrongly, so its findings are suggestions (`isSuggestion`), one calm note in Urmează.
///
/// The same on every device: the extinguisher's id is worked out from the kit deadline's id
/// (`extinguisherID(for:)`), so two devices that each add it keep one record (`RecordsMeet`), and
/// nothing is offered while the binder may still be arriving (`CloudArrival`), when the car's
/// extinguisher may be on its way. Examples are left as they are. The kit's date stays as stored.
struct KitAndExtinguisherStep: DataRepairStep {
    static let id = DataRepairStepID.kitAndExtinguisher
    var title: String { String(localized: "Trusa medicală și stingătorul", comment: "Suggestion group: a car's single deadline for its first-aid kit and extinguisher, now two.") }
    var isSuggestion: Bool { true }
    var applyTitle: String { String(localized: "Adaugă", comment: "Applies a suggestion that adds the extinguisher's own deadline to a car.") }

    /// A car's kit deadline with no extinguisher beside it, and the two blueprints of its category.
    struct Candidate {
        let kit: Obligation
        let car: Asset
        let kitBlueprint: ObligationBlueprint
        let extinguisher: ObligationBlueprint
    }

    /// The extinguisher a kit deadline is split into: one id for it on every device.
    static func extinguisherID(for kitID: UUID) -> UUID {
        NameBasedID.make("kit-extinguisher", [kitID.uuidString.lowercased()])
    }

    @MainActor
    static func candidates(in context: ModelContext) throws -> [Candidate] {
        guard CloudArrival.of(context.container).isWhole else { return [] }
        let templates = try TemplateStore.templatesByKey(in: context)
        return try context.fetch(FetchDescriptor<Obligation>())
            .filter { $0.blueprintKey == BuiltInBlueprints.vehicleKit && $0.status == .active && !$0.isExample }
            .compactMap { kit -> Candidate? in
                guard let car = kit.asset, !car.isDeleted, !car.isExample,
                      let blueprints = templates[car.templateKey]?.definition.blueprints,
                      let kitBlueprint = blueprints.first(where: { $0.key == BuiltInBlueprints.vehicleKit }),
                      let extinguisher = blueprints.first(where: { $0.key == BuiltInBlueprints.vehicleExtinguisher }),
                      !(car.obligations ?? []).contains(where: { $0.blueprintKey == BuiltInBlueprints.vehicleExtinguisher })
                else { return nil }
                return Candidate(kit: kit, car: car, kitBlueprint: kitBlueprint, extinguisher: extinguisher)
            }
            .sorted { ($0.car.name, $0.kit.id.uuidString) < ($1.car.name, $1.kit.id.uuidString) }
    }

    func findings(_ scan: inout DataRepairScan) throws -> [DataRepairFinding] {
        try Self.candidates(in: scan.context).map { found in
            DataRepairFinding(
                id: "\(Self.id.rawValue):\(found.kit.id.uuidString)",
                step: Self.id,
                message: Self.message(car: found.car.name, due: DueDate(found.kit.dueDay, precision: found.extinguisher.duePrecision)),
                subject: .kitAndExtinguisher(kitID: found.kit.id)
            )
        }
    }

    static func message(car: String, due: DueDate) -> String {
        let when = DosarFormat.day(due)
        return String(localized: "La „\(car)”, trusa medicală și stingătorul au acum termene separate. Adaug „Stingător”, tot în \(when)? Poți schimba apoi data fiecăruia.",
                      comment: "Suggestion: split a car's kit-and-extinguisher deadline. First: the car's name. Second: the month and year, „mai 2028”.")
    }

    func apply(_ findings: [DataRepairFinding], in context: ModelContext, calendar: Calendar) throws {
        let approved = Set(findings.compactMap { finding -> UUID? in
            guard case .kitAndExtinguisher(let id) = finding.subject else { return nil }
            return id
        })
        let today = CalendarDay(Date(), calendar: calendar)
        // Checked again: still open, and still no extinguisher on the car.
        for found in try Self.candidates(in: context) where approved.contains(found.kit.id) {
            let kit = found.kit
            kit.title = found.kitBlueprint.title
            if !kit.remindersCustomized {
                kit.reminders = found.kitBlueprint.reminders(for: found.car.values)
            }
            let extinguisher = try HouseholdMutations.makeObligation(from: found.extinguisher, for: found.car, firstDue: kit.dueDay,
                                                                     today: today, calendar: calendar, in: context)
            extinguisher.id = Self.extinguisherID(for: kit.id)
            // The date the person typed for both, as it is stored.
            extinguisher.dueDay = kit.dueDay
        }
    }
}
