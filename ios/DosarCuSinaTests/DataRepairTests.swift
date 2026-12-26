import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// The repair list: each step finds its fixture, changes it only when applied, and finds
/// nothing the second time; applying the same finding twice changes nothing more.
@MainActor
@Suite("Data repairs")
struct DataRepairTests {
    private func ledger() -> DataRepairLedger {
        DataRepairLedger(defaults: UserDefaults(suiteName: "repairs-\(UUID().uuidString)")!)
    }

    private func repairs(_ context: ModelContext, ledger: DataRepairLedger? = nil) -> DataRepairs {
        DataRepairs(context: context, calendar: .bucharest, ledger: ledger ?? self.ledger())
    }

    /// Applies `step`'s findings, then checks a second detection finds none and a second
    /// apply of the same findings changes nothing.
    @discardableResult
    private func applyTwice(_ step: DataRepairStepID, in context: ModelContext, check: () throws -> Void) throws -> [DataRepairFinding] {
        let list = repairs(context)
        let found = try list.detect().filter { $0.step == step }
        try #require(!found.isEmpty, "\(step) finds its fixture")
        try list.apply(found)
        try check()
        #expect(try list.detect().filter { $0.step == step }.isEmpty, "\(step) finds nothing once applied")
        try list.apply(found)
        try check()
        #expect(context.hasChanges == false)
        return found
    }

    private func golf(_ context: ModelContext, km: Double) throws -> Asset {
        var values = FieldValues()
        values["vehicle.odometer"] = .number(km)
        let car = Asset(name: "VW Golf 2018", templateKey: BuiltInTemplates.Key.vehicle, values: values)
        context.insert(car)
        return car
    }

    @discardableResult
    private func reading(_ value: Double, on day: String, of asset: Asset, in context: ModelContext) -> MeasurementLog {
        let log = MeasurementLog(kind: .odometer, name: "", value: value, unit: .kilometres, recordedAt: noon(day))
        context.insert(log)
        log.asset = asset
        return log
    }

    // MARK: Counters

    /// The owner's car: 45.724 km became 457 when an earlier version read its own field back.
    @Test func aReadingThatLostItsDigitsIsOfferedBack() throws {
        let context = try makeContext()
        let car = try golf(context, km: 457)
        reading(45_724, on: "2026-01-10", of: car, in: context)
        let wrong = reading(457, on: "2026-02-01", of: car, in: context)
        try context.save()

        let found = try applyTwice(.counterOutliers, in: context) {
            #expect(wrong.value == 45_724)
            #expect(car.value("vehicle.odometer") == .number(45_724))
        }
        #expect(found.map(\.message) == ["Kilometrajul la VW Golf 2018 pare greșit: 457\u{00A0}km. Corectez la 45.724?"])
        #expect(try repairs(context).detect().isEmpty, "The hero value is right too, so nothing else is offered")
    }

    @Test func aReadingTenTimesOffBothNeighboursIsOfferedForRemoval() throws {
        let context = try makeContext()
        let car = try golf(context, km: 47_000)
        reading(45_000, on: "2026-01-10", of: car, in: context)
        reading(4_600_000, on: "2026-02-10", of: car, in: context)
        reading(47_000, on: "2026-03-10", of: car, in: context)
        try context.save()

        try applyTwice(.counterOutliers, in: context) {
            #expect(car.measurements?.map(\.value).sorted() == [45_000, 47_000])
        }
    }

    @Test func aNewCarsFirstSmallReadingIsLeftAlone() throws {
        let context = try makeContext()
        let car = try golf(context, km: 1_000)
        reading(100, on: "2026-01-10", of: car, in: context)
        reading(1_000, on: "2026-06-10", of: car, in: context)
        try context.save()
        #expect(try repairs(context).detect().isEmpty)
    }

    @Test func aVisitsRoundEstimateAboveTheNextReadingIsOffered() throws {
        let context = try makeContext()
        let car = try golf(context, km: 45_950)
        reading(45_000, on: "2026-01-10", of: car, in: context)
        let visit = HistoryEntry(kind: .maintenance, title: "Revizie", occurredAt: noon("2026-03-01"))
        visit.metricReading = 46_000
        context.insert(visit)
        visit.asset = car
        reading(46_000, on: "2026-03-01", of: car, in: context)
        reading(45_950, on: "2026-04-01", of: car, in: context)
        try context.save()

        try applyTwice(.estimatedVisitReadings, in: context) {
            #expect(visit.metricReading == nil, "The visit stays; its guessed reading goes")
            #expect(car.measurements?.map(\.value).sorted() == [45_000, 45_950])
        }
    }

    @Test func aHeroValueThatDiffersFromItsReadingsIsOffered() throws {
        let context = try makeContext()
        let car = try golf(context, km: 457)
        reading(45_724, on: "2026-01-10", of: car, in: context)
        try context.save()

        let found = try applyTwice(.heroFromReadings, in: context) {
            #expect(car.value("vehicle.odometer") == .number(45_724))
        }
        #expect(found.first?.message == "Kilometrajul la VW Golf 2018 pare greșit: 457\u{00A0}km. Corectez la 45.724?")
    }

    // MARK: Deadlines

    @Test func aFirstVersionITPGetsItsBlueprintAndTheLegalRule() throws {
        let context = try makeContext()
        let car = try golf(context, km: 45_724)
        let itp = Obligation(title: "ITP", kind: .legal, dueDay: CalendarDay("2027-05-01"),
                             recurrence: DossierV2Converter.recurrence(cadenceDays: 730))
        context.insert(itp)
        itp.asset = car
        try context.save()

        let found = try applyTwice(.firstVersionDeadlines, in: context) {
            #expect(itp.blueprintKey == "vehicle.itp")
            #expect(itp.recurrence == .legal(.vehicleITP))
            #expect(itp.dueDay == CalendarDay("2027-05-01"), "The date the person has stays")
        }
        #expect(found.first?.message == "„ITP” la VW Golf 2018 a venit dintr-o copie de siguranță veche, fără regula lui. Îi pun regula obișnuită?")
    }

    @Test func aFirstVersionBackupsDeadlinesAreOffered() throws {
        let container = try makeInMemoryContainer()
        try DossierArchiveService(container: container, calendar: .bucharest).importArchive(try Fixtures.archive("dosar-v2/ios-export"), mode: .replace)
        let context = container.mainContext
        let rca = try #require(try context.fetch(FetchDescriptor<Obligation>()).first { $0.title == "RCA" })
        #expect(rca.blueprintKey == nil)
        try applyTwice(.firstVersionDeadlines, in: context) {
            #expect(rca.blueprintKey == "vehicle.rca")
        }
    }

    @Test func aDeadlineClosedTwiceIsOfferedForUndo() throws {
        let context = try makeContext()
        let car = try golf(context, km: 45_724)
        let rent = Obligation(title: "Rată leasing", kind: .payment, dueDay: CalendarDay("2026-05-10"),
                              recurrence: .interval(.months(1), anchor: .dueDate))
        context.insert(rent)
        rent.asset = car
        try context.save()
        _ = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-05-08") }).complete(rent)
        _ = try ObligationActions(context: context, calendar: .bucharest, now: { noon("2026-05-10") }).complete(rent)
        #expect(rent.dueDay == CalendarDay("2026-07-10"))

        try applyTwice(.doubleCompletions, in: context) {
            #expect(rent.dueDay == CalendarDay("2026-06-10"))
            #expect(rent.history.count == 1)
        }
    }

    // MARK: Capture repairs

    @Test func firmsKeptTwiceAreOfferedForMerging() throws {
        let context = try makeContext()
        _ = try ProviderActions(context: context).create(name: "Service Exemplu SRL", trades: [.mechanic])
        _ = try ProviderActions(context: context).create(name: "SERVICE EXEMPLU SRL", trades: [.mechanic])
        try applyTwice(.duplicateProviders, in: context) {
            let firms = try context.fetchCount(FetchDescriptor<Provider>())
            #expect(firms == 1)
        }
    }

    // MARK: The list itself

    @Test func choiceKeysRunByThemselvesWithDetection() throws {
        let context = try makeContext()
        var values = FieldValues()
        values["vehicle.fuel"] = .text("Benzină")
        let car = Asset(name: "VW Golf 2018", templateKey: BuiltInTemplates.Key.vehicle, values: values)
        context.insert(car)
        try context.save()
        #expect(try repairs(context).detect().isEmpty, "Nothing to ask")
        #expect(car.value("vehicle.fuel") == .text(FuelType.petrol))
        #expect(context.hasChanges == false)
    }

    @Test func aDismissalIsRemembered() throws {
        let context = try makeContext()
        let car = try golf(context, km: 457)
        reading(45_724, on: "2026-01-10", of: car, in: context)
        try context.save()
        let kept = ledger()
        let list = repairs(context, ledger: kept)
        let found = try list.detect()
        #expect(found.count == 1)
        list.dismiss(found)
        #expect(try list.detect().isEmpty)
        #expect(car.value("vehicle.odometer") == .number(457), "Lasă așa changes nothing")
        #expect(try repairs(context).detect().count == 1, "Another phone's list would still show it")
    }

    @Test func thePromptAnnouncesOnlyWhatIsNew() throws {
        let context = try makeContext()
        let car = try golf(context, km: 457)
        reading(45_724, on: "2026-01-10", of: car, in: context)
        try context.save()
        let center = DataRepairCenter(ledger: ledger())
        try center.refresh(in: context, announce: true)
        #expect(center.announcement.count == 1)
        center.announcement = []
        try center.refresh(in: context, announce: true)
        #expect(center.announcement.isEmpty, "Said once")
        #expect(center.pending.count == 1, "Still in the list")
    }

    // MARK: Service notes

    @Test("A service deadline's note an earlier version copied from its rule is offered for removal; the person's own stays")
    func aServiceRuleKeptAsANoteIsOffered() throws {
        let context = try makeContext()
        func deadline(_ notes: String?, counter: CategorySwitches.Counter) -> Obligation {
            let obligation = Obligation(title: "Revizie periodică", kind: .maintenance, dueDay: CalendarDay("2027-05-03"))
            obligation.blueprintKey = CategorySwitches.serviceBlueprintKey(counter)
            obligation.notes = notes
            context.insert(obligation)
            return obligation
        }
        // Written with a phone's region: the digits grouped by a comma.
        let copied = deadline("La 10,000 de km sau o dată pe an, ce vine întâi.", counter: .kilometres)
        let hours = deadline("La 100 de ore de motor sau o dată pe an, ce vine întâi.", counter: .engineHours)
        let monthly = deadline("O dată la 12 luni.", counter: .time)
        let own = deadline("Uleiul de la Service Exemplu SRL.", counter: .kilometres)
        let changed = deadline("La 10.000 de km sau o dată pe an, ce vine întâi. Și filtrul.", counter: .kilometres)
        try context.save()

        let found = try applyTwice(.serviceNotes, in: context) {
            #expect(copied.notes == nil)
            #expect(hours.notes == nil)
            #expect(monthly.notes == nil)
            #expect(own.notes == "Uleiul de la Service Exemplu SRL.", "A note the person wrote stays")
            #expect(changed.notes?.hasSuffix("Și filtrul.") == true, "A note the person changed stays")
        }
        #expect(found.count == 3)
    }

    @Test("A service of one's own says its rule where it is offered, written the app's way, and a new deadline keeps no copy of it")
    func aServiceSaysItsRuleWhenShown() throws {
        let context = try makeContext()
        let store = TemplateStore(context: context)
        let boats = try store.createCustom(name: "Barca", symbol: "sailboat.fill", switches: CategorySwitches(service: .init(.kilometres, every: 10_000)))
        let blueprint = try #require(boats.definition.blueprints.first { CategorySwitches.isServiceBlueprint($0.key) })
        #expect(blueprint.note == nil, "Nothing is stored")
        #expect(blueprint.shownNote == "La fiecare 10.000\u{00A0}km sau în fiecare an, ce vine mai întâi.")
        #expect(blueprint.deadlineNote == nil)
        var stored = blueprint
        stored.note = "La 10,000 de km sau o dată pe an, ce vine întâi."
        #expect(stored.shownNote == blueprint.shownNote, "A note an earlier version stored is never shown")
    }

    // MARK: Deadlines that close when done

    @Test("A health card deadline an earlier catalog kept repeating is offered to stop repeating, as a correction; others keep their repeat")
    func aRenewalKeptRepeatingIsOffered() throws {
        let context = try makeContext()
        let health = try #require(try TemplateStore(context: context).template(forKey: BuiltInTemplates.Key.health))
        let file = try AssetActions(context: context).create(name: "Fișa medicală", template: health, values: FieldValues())
        func deadline(_ key: String) throws -> Obligation {
            let blueprint = try #require(health.definition.blueprints.first { $0.key == key })
            return try ObligationActions(context: context).create(from: blueprint, for: file, firstDue: CalendarDay("2027-03-01"))
        }
        let card = try deadline(BuiltInBlueprints.healthEUCard)
        // As an earlier catalog made it.
        card.recurrence = .interval(.years(2), anchor: .completion)
        let flu = try deadline("health.flu")
        try UnitOfWork.save(context)
        #expect(!DeadlineEdit(card).offersRepeat, "Editează offers no repeat for a deadline that closes when done")

        let found = try applyTwice(.renewalRepeats, in: context) {
            #expect(card.recurrence == .none)
            #expect(card.dueDay == CalendarDay("2027-03-01") && card.status == .active, "Only what its page says changes")
            #expect(flu.recurrence.repeats, "A vaccine keeps repeating")
        }
        #expect(found.count == 1)
        #expect(!DataRepairs.step(.renewalRepeats).isSuggestion, "A correction: in De corectat, not a suggestion")
        #expect(DeadlineEdit(flu).offersRepeat == (RepeatChoice(rule: flu.recurrence) != nil))
    }

    // MARK: Subscription codes

    @Test("A code an earlier version kept under another code's name moves only where the subscription's papers say what it is")
    func aCodeMovesWhereItsPapersSaySo() throws {
        let context = try makeContext()
        func subscription(_ name: String, service: String, _ codes: [SubscriptionCode: String], paper: String?) -> Asset {
            var values = FieldValues()
            values[SubscriptionFields.service] = .text(service)
            for (code, value) in codes { values[code.fieldKey] = .text(value) }
            let asset = Asset(name: name, templateKey: BuiltInTemplates.Key.subscription, values: values)
            context.insert(asset)
            if let paper {
                let document = Attachment(fileName: "factura.pdf", contentType: "application/pdf", data: nil)
                document.extractedText = paper
                context.insert(document)
                document.asset = asset
            }
            return asset
        }
        // The billing account, kept as the client code by the reader before subscriptions had one.
        let internet = subscription("Internet Exemplu", service: ServiceKind.internetTV, [.clientCode: "3000000000"],
                                    paper: SubscriptionsByServiceTests.telecomContract)
        // A client code that is one.
        let rightly = subscription("Internet acasă", service: ServiceKind.internetTV, [.clientCode: "2000000000"],
                                   paper: SubscriptionsByServiceTests.telecomContract)
        // A water bill's place code, kept as a gas code.
        let water = subscription("Apă", service: ServiceKind.water, [.clc: "400000001"], paper: """
        Apa Nova București S.A.
        FACTURĂ FISCALĂ seria EX nr. 000000001
        Apă potabilă și canalizare
        Cod client: 1000000000
        Cod loc de consum: 400000001
        Data scadenței: 25.10.2026
        Total de plată: 85,30 lei
        """)
        // Nothing to tell by: typed by hand, no paper.
        let typed = subscription("Telefon", service: ServiceKind.mobile, [.clientCode: "3000000000"], paper: nil)
        // Its account already holds another value: not certain.
        let taken = subscription("Internet birou", service: ServiceKind.internetTV, [.clientCode: "3000000000", .account: "3000000009"],
                                 paper: SubscriptionsByServiceTests.telecomContract)
        try context.save()

        let found = try applyTwice(.subscriptionCodes, in: context) {
            #expect(internet.value(SubscriptionFields.account) == .text("3000000000"))
            #expect(internet.value(SubscriptionFields.clientCode) == nil)
            #expect(water.value(SubscriptionFields.placeCode) == .text("400000001"))
            #expect(water.value(SubscriptionFields.clc) == nil)
            #expect(rightly.value(SubscriptionFields.clientCode) == .text("2000000000"), "A client code its paper calls one stays")
            #expect(typed.value(SubscriptionFields.clientCode) == .text("3000000000"), "Nothing is guessed without a paper")
            #expect(taken.value(SubscriptionFields.clientCode) == .text("3000000000"))
            #expect(taken.value(SubscriptionFields.account) == .text("3000000009"))
        }
        #expect(found.count == 2)
        #expect(found.allSatisfy { $0.isFixable } && !DataRepairs.step(.subscriptionCodes).isSuggestion)
    }

    // MARK: Lessons whose label is the household's

    @Test("A learned label that holds a person's name, a home's locality or a plate is offered to be forgotten; an issuer's own label stays")
    func lessonsHoldingTheHouseholdsValuesAreForgotten() throws {
        let context = try makeContext()
        context.insert(Asset(name: "Ion Exemplu", templateKey: BuiltInTemplates.Key.member))
        var home = FieldValues()
        home[HomeFields.address] = .text("Strada Exemplu nr. 1, Exempluville")
        context.insert(Asset(name: "Apartament", templateKey: BuiltInTemplates.Key.home, values: home))
        var car = FieldValues()
        car[VehicleFields.plate] = .text("B-123-ABC")
        context.insert(Asset(name: "VW Golf 2018", templateKey: BuiltInTemplates.Key.vehicle, values: car))
        let issuer = IssuerKey(rawValue: "cui:12345674")
        let own = IssuerLesson(CaptureLesson(issuer: issuer, kind: .utilityInvoice, field: .dueDate, label: "Ultima zi de plată"),
                               issuerName: "ENGIE Romania S.A.", categoryKey: BuiltInTemplates.Key.subscription)
        let name = IssuerLesson(CaptureLesson(issuer: issuer, kind: .utilityInvoice, field: .total, label: "Titular Exemplu"),
                                issuerName: "ENGIE Romania S.A.", categoryKey: BuiltInTemplates.Key.subscription)
        let locality = IssuerLesson(CaptureLesson(issuer: issuer, kind: .utilityInvoice, field: .issueDate, label: "Exempluville"),
                                    issuerName: "ENGIE Romania S.A.", categoryKey: BuiltInTemplates.Key.subscription)
        let plate = IssuerLesson(CaptureLesson(issuer: issuer, kind: .serviceInvoice, field: .odometer, label: "Mașina ABC"),
                                 issuerName: "Service Exemplu SRL", categoryKey: BuiltInTemplates.Key.vehicle)
        for lesson in [own, name, locality, plate] { context.insert(lesson) }
        try context.save()

        let found = try applyTwice(.personalLessonLabels, in: context) {
            let labels = try context.fetch(FetchDescriptor<IssuerLesson>()).map(\.label)
            #expect(labels == ["Ultima zi de plată"])
        }
        #expect(found.count == 3)
        #expect(found.allSatisfy { $0.isFixable } && !DataRepairs.step(.personalLessonLabels).isSuggestion)
        let ids = DataRepairs.steps.map { type(of: $0).id }
        #expect(ids.firstIndex(of: .personalLessonLabels) == ids.firstIndex(of: .citizenships).map { $0 + 1 },
                "Added after the steps there were; later steps follow it")
        #expect(found.contains { $0.message.contains("„Titular Exemplu”") }, "Named, from an open category's papers")
    }

    @Test("A lesson from a locked category's papers is offered without naming its issuer")
    func aLockedCategorysLessonIsNotNamed() throws {
        let context = try makeContext()
        context.insert(Asset(name: "Ion Exemplu", templateKey: BuiltInTemplates.Key.member))
        let clinic = IssuerLesson(CaptureLesson(issuer: IssuerKey(rawValue: "name:CLINICAEXEMPLU"), kind: .medicalResult, field: .issueDate,
                                                label: "Pacient Exemplu"), issuerName: "Clinica Exemplu SRL", categoryKey: BuiltInTemplates.Key.health)
        context.insert(clinic)
        try context.save()
        let found = try repairs(context).detect().filter { $0.step == .personalLessonLabels }
        #expect(found.count == 1)
        #expect(found.allSatisfy { !$0.message.contains("Clinica") && !$0.message.contains("Pacient") })

        // The same firm's ordinary bill names it no more than that paper does.
        context.insert(IssuerLesson(CaptureLesson(issuer: IssuerKey(rawValue: "name:CLINICAEXEMPLU"), kind: .serviceInvoice, field: .total,
                                                  label: "Client Exemplu"), issuerName: "Clinica Exemplu SRL", categoryKey: BuiltInTemplates.Key.subscription))
        try context.save()
        let both = try repairs(context).detect().filter { $0.step == .personalLessonLabels }
        #expect(both.count == 2)
        #expect(both.allSatisfy { !$0.message.contains("Clinica") })
    }

    @Test("A learned label that is an email address is offered to be forgotten, though the binder names no one")
    func anEmailAddressIsNoLabel() throws {
        let context = try makeContext()
        context.insert(IssuerLesson(CaptureLesson(issuer: IssuerKey(rawValue: "cui:12345674"), kind: .utilityInvoice, field: .dueDate, label: "nume@exemplu"),
                                    issuerName: "ENGIE Romania S.A.", categoryKey: BuiltInTemplates.Key.subscription))
        try context.save()
        #expect(try repairs(context).detect().filter { $0.step == .personalLessonLabels }.count == 1)
    }

    @Test func everyStepHasItsOwnStoredID() {
        let ids = DataRepairs.steps.map { type(of: $0).id }
        #expect(Set(ids).count == ids.count)
        #expect(Set(ids) == Set(DataRepairStepID.allCases))
    }

    // MARK: Unknown stored values

    @Test func unknownStoredValuesAreKeptAndReadLoudest() throws {
        let raw = Data(#"{"vehicle.plate":{"type":"text","value":"B-123-ABC"},"vehicle.future":{"type":"hologram","value":42}}"#.utf8)
        var values = try JSONDecoder().decode(FieldValues.self, from: raw)
        #expect(values["vehicle.plate"] == .text("B-123-ABC"))
        values["vehicle.plate"] = .text("B-456-ABC")
        let written = String(decoding: try JSONEncoder().encode(values), as: UTF8.self)
        #expect(written.contains("hologram"), "A value this build can't read is written back unchanged")

        let context = try makeContext()
        let obligation = Obligation(title: "ITP", kind: .legal, dueDay: CalendarDay("2027-05-01"))
        context.insert(obligation)
        obligation.consequenceRaw = "catastrophic"
        obligation.kindRaw = "spaceLaw"
        #expect(obligation.reminders.consequence == .legal)
        #expect(obligation.kind == .legal)
        var reminders = obligation.reminders
        reminders.leadDays = [14]
        obligation.reminders = reminders
        #expect(obligation.consequenceRaw == "catastrophic", "Never written back downgraded")
        let decoded = try JSONDecoder().decode(ReminderProfile.self, from: Data(#"{"leadDays":[7],"consequence":"catastrophic"}"#.utf8))
        #expect(decoded.consequence == .legal)
    }
}
