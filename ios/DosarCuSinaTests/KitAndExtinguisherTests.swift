import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// A car's first-aid kit and extinguisher (owner, 2026-12-20): two deadlines, each with its own
/// date, known only by their month („EXP 05/2028”). The month is declared on the kind of deadline
/// (`ObligationBlueprint.duePrecision`), stored as the month's last day, picked and written as a
/// month, reminded about before the month starts; cars that had the one deadline are offered the
/// extinguisher (`KitAndExtinguisherStep`).
@MainActor
@Suite("Kit and extinguisher")
struct KitAndExtinguisherTests {
    let calendar = Calendar.bucharest

    private func vehicle(_ context: ModelContext) throws -> CategoryTemplate {
        try #require(try TemplateStore(context: context).template(forKey: BuiltInTemplates.Key.vehicle))
    }

    private func blueprint(_ key: String, in context: ModelContext) throws -> ObligationBlueprint {
        try #require(try vehicle(context).blueprints.first { $0.key == key })
    }

    private func car(_ name: String = "VW Golf 2018", in context: ModelContext, isExample: Bool = false) throws -> Asset {
        let car = Asset(name: name, templateKey: BuiltInTemplates.Key.vehicle, values: FieldValues())
        car.isExample = isExample
        context.insert(car)
        return car
    }

    // MARK: The split

    @Test func theKitAndTheExtinguisherAreTwoDeadlinesKnownByTheirMonth() throws {
        let context = try makeContext()
        let kit = try blueprint(BuiltInBlueprints.vehicleKit, in: context)
        let extinguisher = try blueprint(BuiltInBlueprints.vehicleExtinguisher, in: context)
        #expect(BuiltInBlueprints.vehicleKit == "vehicle.kit", "The key deadlines people have keeps meaning the kit")
        #expect(kit.title == "Trusă medicală" && extinguisher.title == "Stingător")
        for one in [kit, extinguisher] {
            #expect(one.duePrecision == .month)
            #expect(!one.isSuggested && one.completion == .safetyKit && !one.recurrence.repeats)
            #expect(one.deadlineNote != nil)
        }
        #expect(kit.deadlineNote != extinguisher.deadlineNote, "Each says where its own date is printed")
        #expect(TemplateDefinition.builtInCatalogVersion >= 28)
        let byMonth = BuiltInTemplates.all.flatMap(\.blueprints).filter { $0.duePrecision == .month }.map(\.key)
        #expect(Set(byMonth) == [BuiltInBlueprints.vehicleKit, BuiltInBlueprints.vehicleExtinguisher],
                "Only these two are known by their month; every other deadline by its day")
    }

    @Test func aBlueprintSaysItsPrecisionOnlyWhenItIsAMonth() throws {
        let context = try makeContext()
        let kit = try blueprint(BuiltInBlueprints.vehicleKit, in: context)
        let itp = try blueprint("vehicle.itp", in: context)
        let kitJSON = try #require(String(data: try MachineText.jsonEncoder().encode(kit), encoding: .utf8))
        let itpJSON = try #require(String(data: try MachineText.jsonEncoder().encode(itp), encoding: .utf8))
        #expect(kitJSON.contains("\"duePrecision\":\"month\""))
        #expect(!itpJSON.contains("duePrecision"), "A day's blueprint is written as before")
        #expect(try MachineText.jsonDecoder().decode(ObligationBlueprint.self, from: Data(kitJSON.utf8)).duePrecision == .month)
        #expect(try MachineText.jsonDecoder().decode(ObligationBlueprint.self, from: Data(itpJSON.utf8)).duePrecision == .day)
    }

    @Test func theUrgencyRuleCarriesThePrecisionToTheWidget() throws {
        let month = UrgencyRule(graceDays: 0, firstLeadDays: 7, maxWindowDays: 30, duePrecision: .month)
        let day = UrgencyRule(graceDays: 0, firstLeadDays: 7, maxWindowDays: 30)
        let monthJSON = try #require(String(data: try MachineText.jsonEncoder().encode(month), encoding: .utf8))
        #expect(monthJSON.contains("\"duePrecision\":\"month\""))
        #expect(!(String(data: try MachineText.jsonEncoder().encode(day), encoding: .utf8) ?? "").contains("duePrecision"))
        #expect(try MachineText.jsonDecoder().decode(UrgencyRule.self, from: Data(monthJSON.utf8)) == month)
    }

    // MARK: Stored on the month's last day

    @Test(arguments: [
        ("2027-02-10", "2027-02-28"),
        ("2028-02-03", "2028-02-29"),
        ("2026-04-05", "2026-04-30"),
        ("2026-05-05", "2026-05-31"),
        ("2026-12-31", "2026-12-31"),
    ])
    func aMonthIsKeptAsItsLastDay(picked: String, stored: String) {
        #expect(DuePrecision.month.stored(CalendarDay(picked), calendar: calendar) == CalendarDay(stored))
        #expect(DuePrecision.day.stored(CalendarDay(picked), calendar: calendar) == CalendarDay(picked))
        #expect(DuePrecision.month.reminderAnchor(for: CalendarDay(stored)).day == 1)
    }

    @Test func everyWayADayIsChosenKeepsTheMonthsLastDay() throws {
        let context = try makeContext()
        let golf = try car(in: context)
        let actions = ObligationActions(context: context, calendar: calendar, now: { noon("2026-12-20") })
        let kit = try actions.create(from: try blueprint(BuiltInBlueprints.vehicleKit, in: context), for: golf, firstDue: CalendarDay("2028-05-12"))
        #expect(kit.dueDay == CalendarDay("2028-05-31"), "Made")
        #expect(kit.due == DueDate(CalendarDay("2028-05-31"), precision: .month))
        try actions.reschedule(kit, to: CalendarDay("2028-02-01"))
        #expect(kit.dueDay == CalendarDay("2028-02-29"), "Moved, in a leap year")
    }

    @Test func thePickerKeepsADayAlreadyInTheMonthChosen() {
        let typed = CalendarDay("2028-05-12")
        #expect(DSMonthYearPicker.picking(month: 5, year: 2028, current: typed, calendar: calendar) == typed,
                "A date typed before stays as stored, never moved later")
        #expect(DSMonthYearPicker.picking(month: 6, year: 2028, current: typed, calendar: calendar) == CalendarDay("2028-06-30"))
        #expect(DSMonthYearPicker.picking(month: 2, year: 2029, current: typed, calendar: calendar) == CalendarDay("2029-02-28"))
        let years = DSMonthYearPicker.years(around: CalendarDay("2010-03-31"), today: CalendarDay("2026-12-20"))
        #expect(years.contains(2010) && years.contains(2046), "Always the year shown")
    }

    // MARK: Reminders

    private func monthOnly(due: String, title: String = "Trusă medicală") -> ObligationSnapshot {
        var item = snapshot(title, kind: .legal, due: due, asset: (UUID(), "VW Golf 2018"), offsets: [7, 0])
        item.reminders = item.reminders.reading(.month)
        return item
    }

    @Test(arguments: [
        // A 28-day month, a 30-day one, a 31-day one and a leap February.
        ("2027-02-28", "2027-01-25", "2027-02-01", "2027-03-01"),
        ("2027-04-30", "2027-03-25", "2027-04-01", "2027-05-01"),
        ("2027-05-31", "2027-04-24", "2027-05-01", "2027-06-01"),
        ("2028-02-29", "2028-01-25", "2028-02-01", "2028-03-01"),
    ])
    func remindersComeAWeekBeforeTheMonthAndAsItStarts(due: String, weekBefore: String, firstDay: String, dayAfter: String) {
        let item = monthOnly(due: due)
        let plan = ReminderPlanner.plan([item], now: noon("2026-12-20"), calendar: calendar)
        let days = Set(plan.map { CalendarDay($0.fireDate, calendar: calendar) })
        var expected: Set<CalendarDay> = [CalendarDay(weekBefore), CalendarDay(firstDay)]
        if item.reminders.followUpAfterLapse { expected.insert(CalendarDay(dayAfter)) }
        #expect(days == expected)

        let rule = item.reminders.urgencyRule
        let dueDay = CalendarDay(due)
        #expect(rule.urgency(of: dueDay, today: CalendarDay(weekBefore).adding(days: -1, calendar: calendar), calendar: calendar) != .soon)
        #expect(rule.urgency(of: dueDay, today: CalendarDay(weekBefore), calendar: calendar) == .soon, "It needs the person from its first reminder")
        #expect(rule.urgency(of: dueDay, today: CalendarDay(firstDay), calendar: calendar) == .soon)
        #expect(rule.urgency(of: dueDay, today: dueDay, calendar: calendar) == .today, "Good through its last day")
        let late = rule.urgency(of: dueDay, today: CalendarDay(dayAfter), calendar: calendar)
        #expect(late == .overdue || late == .withinGrace, "Late only once the month is over")
    }

    @Test func aDayTypedBeforeRemindsFromItsOwnMonthNeverLater() {
        // Typed as 12 May before the month was declared: kept, reminded from 1 May.
        let item = monthOnly(due: "2028-05-12")
        let plan = ReminderPlanner.plan([item], now: noon("2026-12-20"), calendar: calendar)
        let days = Set(plan.map { CalendarDay($0.fireDate, calendar: calendar) })
        #expect(days.contains(CalendarDay("2028-04-24")) && days.contains(CalendarDay("2028-05-01")))
        #expect(item.due.day == CalendarDay("2028-05-12"))
    }

    @Test func aReminderSaysTheMonth() throws {
        let item = monthOnly(due: "2027-02-28")
        let plan = ReminderPlanner.plan([item], now: noon("2026-12-20"), calendar: calendar)
        let onTheFirst = try #require(plan.first { CalendarDay($0.fireDate, calendar: calendar) == CalendarDay("2027-02-01") })
        #expect(onTheFirst.title == "Luna aceasta: Trusă medicală")
        #expect(onTheFirst.body.contains("până la sfârșitul lui februarie 2027"))
        #expect(!onTheFirst.body.contains("28 februarie"), "Never the day the app stores for it")
        let weekBefore = try #require(plan.first { CalendarDay($0.fireDate, calendar: calendar) == CalendarDay("2027-01-25") })
        #expect(weekBefore.title == "Luna viitoare: Trusă medicală")
    }

    // MARK: Written as a month

    @Test func everyWordingWritesTheMonthAndYear() {
        let due = DueDate(CalendarDay("2028-05-31"), precision: .month)
        let today = CalendarDay("2026-12-20")
        #expect(DosarFormat.day(due) == "mai 2028")
        #expect(DosarFormat.longDay(due) == "mai 2028")
        #expect(DosarFormat.dayMonth(due) == "mai 2028")
        #expect(DueWording.date(due, today: today) == "mai 2028")
        #expect(DueWording.line(kind: .legal, due: due, today: today, calendar: calendar).hasSuffix(" · mai 2028"))
        #expect(WhenWording.phrase(.later, due: due, daysRemaining: 528) == "în mai 2028")
        #expect(WhenWording.standalone(.later, due: due, daysRemaining: 528) == "În mai 2028")
        #expect(WhenWording.phrase(.today, due: due, daysRemaining: 0) == "azi", "Its last day is said as the day it is")
        #expect(WhenWording.phrase(.overdue, due: due, daysRemaining: -3).hasPrefix("depășit"), "Late, it counts the days")
        // A deadline known by its day keeps every wording it had.
        let byDay = DueDate(CalendarDay("2028-05-31"))
        #expect(DosarFormat.day(byDay) == DosarFormat.day(CalendarDay("2028-05-31")))
        #expect(WhenWording.phrase(.later, due: byDay, daysRemaining: 9) == WhenWording.phrase(.later, daysRemaining: 9))
    }

    @Test func whatLeavesTheAppCarriesTheMonth() throws {
        let context = try makeContext()
        let golf = try car(in: context)
        let actions = ObligationActions(context: context, calendar: calendar, now: { noon("2026-12-20") })
        _ = try actions.create(from: try blueprint(BuiltInBlueprints.vehicleExtinguisher, in: context), for: golf, firstDue: CalendarDay("2028-05-01"))
        _ = try actions.create(from: try blueprint("vehicle.itp", in: context), for: golf, firstDue: CalendarDay("2027-03-10"))
        let snapshots = try ObligationSnapshot.fetchForOutside(in: context, calendar: calendar)
        let extinguisher = try #require(snapshots.first { $0.title == "Stingător" })
        #expect(extinguisher.due == DueDate(CalendarDay("2028-05-31"), precision: .month))
        #expect(extinguisher.reminders.urgencyRule.duePrecision == .month, "Reminders, the widget and Siri read it")
        let itp = try #require(snapshots.first { $0.title != "Stingător" })
        #expect(itp.due.precision == .day)
    }

    // MARK: The suggestion for cars that had the one deadline

    /// A car as an earlier version left it: the one deadline, its typed day.
    private func oldKit(on car: Asset, due: String, in context: ModelContext) -> Obligation {
        let kit = Obligation(title: "Trusă medicală și stingător", kind: .legal, dueDay: CalendarDay(due), recurrence: .none,
                             reminders: ReminderProfile(leadDays: [14, 0], consequence: .legal))
        kit.blueprintKey = BuiltInBlueprints.vehicleKit
        kit.isExample = car.isExample
        context.insert(kit)
        kit.asset = car
        return kit
    }

    private func repairs(_ context: ModelContext) -> DataRepairs {
        DataRepairs(context: context, calendar: calendar, ledger: DataRepairLedger(defaults: UserDefaults(suiteName: "kit-\(UUID().uuidString)")!))
    }

    @Test func aCarWithTheOneDeadlineIsOfferedTheExtinguisherOnce() throws {
        let context = try makeContext()
        let golf = try car(in: context)
        let kit = oldKit(on: golf, due: "2028-05-12", in: context)
        try context.save()

        let list = repairs(context)
        let found = try list.detect().filter { $0.step == .kitAndExtinguisher }
        try #require(found.count == 1)
        #expect(DataRepairs.isSuggestion(found[0]), "A calm note in Urmează, never the repair list")
        #expect(found[0].message.contains("VW Golf 2018") && found[0].message.contains("mai 2028"))
        #expect(kit.title == "Trusă medicală și stingător", "Nothing changes until the person says so")

        try list.apply(found)
        #expect(kit.title == "Trusă medicală")
        #expect(kit.dueDay == CalendarDay("2028-05-12"), "The date the person typed stays as stored")
        let extinguishers = (golf.obligations ?? []).filter { $0.blueprintKey == BuiltInBlueprints.vehicleExtinguisher }
        let extinguisher = try #require(extinguishers.first)
        #expect(extinguishers.count == 1)
        #expect(extinguisher.title == "Stingător")
        #expect(extinguisher.dueDay == CalendarDay("2028-05-12"), "On the kit's date, as stored")
        #expect(extinguisher.notes == "Data expirării e pe eticheta stingătorului.")
        #expect(extinguisher.id == KitAndExtinguisherStep.extinguisherID(for: kit.id), "The same id on every device")

        #expect(try list.detect().filter { $0.step == .kitAndExtinguisher }.isEmpty, "Found once")
        try list.apply(found)
        #expect((golf.obligations ?? []).filter { $0.blueprintKey == BuiltInBlueprints.vehicleExtinguisher }.count == 1, "Applied once")
        #expect(context.hasChanges == false)
    }

    @Test func nothingIsOfferedForACarThatHasBothOrAnExample() throws {
        let context = try makeContext()
        let actions = ObligationActions(context: context, calendar: calendar, now: { noon("2026-12-20") })
        let both = try car("Dacia Logan 2020", in: context)
        _ = oldKit(on: both, due: "2028-05-12", in: context)
        _ = try actions.create(from: try blueprint(BuiltInBlueprints.vehicleExtinguisher, in: context), for: both, firstDue: CalendarDay("2029-01-01"))
        let example = try car("Exemplu", in: context, isExample: true)
        _ = oldKit(on: example, due: "2028-05-12", in: context)
        try context.save()
        #expect(try repairs(context).detect().filter { $0.step == .kitAndExtinguisher }.isEmpty)
    }

    @Test func theExtinguishersIdIsWorkedOutFromTheKit() {
        let kit = UUID(uuidString: "00000000-0000-4000-8000-000000000001")!
        #expect(KitAndExtinguisherStep.extinguisherID(for: kit) == KitAndExtinguisherStep.extinguisherID(for: kit))
        #expect(KitAndExtinguisherStep.extinguisherID(for: kit) != KitAndExtinguisherStep.extinguisherID(for: UUID()))
        #expect(KitAndExtinguisherStep.extinguisherID(for: kit) != kit)
    }
}
