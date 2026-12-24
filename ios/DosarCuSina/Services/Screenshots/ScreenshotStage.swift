#if DEBUG
import Foundation
import SwiftData

/// The App Store's screenshots, in development builds only (never in a release build): the
/// `DosarCuSinaScreenshots` UI tests launch the app with `-DosarScreenshots <scene>` and
/// `-DosarScreenshotsRun <run>`, and the app opens on a binder of its own for that run
/// (`BuildInfo.screenshotStoreName`: its own store, which never syncs), filled at the run's first
/// launch with a made-up household through the same actions a person's steps take, at the
/// scene's screen. `scripts/app-store-screenshots.sh` runs them for every size App Store Connect
/// asks for, in light and dark.
@MainActor
enum ScreenshotStage {
    /// Each screen the App Store shows, by the name the UI tests launch it with.
    enum Scene: String, CaseIterable {
        case binder, upcoming, car, document, capture, trip, search
    }

    /// The launch argument, followed by the scene's name.
    nonisolated static let argument = "-DosarScreenshots"

    /// The launch argument naming the run, which every launch of one run shares.
    nonisolated static let runArgument = "-DosarScreenshotsRun"

    /// The scene this launch is for; nil in every other launch.
    nonisolated static var scene: Scene? { value(after: argument).flatMap(Scene.init(rawValue:)) }

    /// The store of this run's household; nil in every other launch. A run without a name (a
    /// launch by hand) shares one.
    nonisolated static var storeName: String? {
        guard scene != nil else { return nil }
        let run = value(after: runArgument)?.filter { $0.isLetter || $0.isNumber } ?? ""
        return run.isEmpty ? "Screenshots.store" : "Screenshots-\(run).store"
    }

    private nonisolated static func value(after name: String) -> String? {
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: name), arguments.indices.contains(index + 1) else { return nil }
        return arguments[index + 1]
    }

    /// Fills the screenshots' binder at the run's first launch, with its trip, and opens the
    /// scene's screen. Does nothing in any other launch.
    static func prepare(in context: ModelContext, navigator: AppNavigator, calendar: Calendar = .dosar, now: Date = Date()) {
        guard let scene else { return }
        do {
            if try context.fetchCount(FetchDescriptor<Asset>()) == 0 {
                let household = ScreenshotHousehold(context: context, calendar: calendar, now: now)
                try household.fill()
                household.keepTrip()
            }
        } catch {
            PersistenceLog.failed("screenshot household", error)
        }
        if let route = route(for: scene, in: context) { navigator.open(route) }
    }

    /// Where the scene opens. The capture review opens from Adaugă (`captureInput`).
    private static func route(for scene: Scene, in context: ModelContext) -> AppRoute? {
        func section(_ name: String) -> UUID? {
            var descriptor = FetchDescriptor<Asset>(predicate: #Predicate { $0.name == name })
            descriptor.fetchLimit = 1
            return (try? context.fetch(descriptor))?.first?.id
        }
        switch scene {
        case .binder: return .home
        case .upcoming: return .upcoming
        case .car: return section(ScreenshotHousehold.carName).map(AppRoute.asset)
        case .document: return section(ScreenshotHousehold.passportName).map(AppRoute.asset)
        case .capture: return .intake
        case .trip: return .readiness(.trip(holderID: nil))
        case .search: return .search
        }
    }

    /// The practice invoice (`SampleInvoice`, placeholder data) in the household's names: the
    /// garage that services the car, and Ana. Read as if just picked, for the capture scene;
    /// nil in every other launch, and after the first time.
    static func captureInput() -> CaptureFlowInput? {
        guard scene == .capture, !hasOpenedCapture,
              let url = try? SampleInvoice.writePDF(issuer: ScreenshotHousehold.invoiceIssuer, client: ScreenshotHousehold.invoiceClient),
              let data = try? Data(contentsOf: url) else { return nil }
        hasOpenedCapture = true
        // Never kept: the run ends with the review open, and the next scene opens on its own screen.
        return CaptureFlowInput(payload: .pdf(data), keepsUnsaved: false)
    }

    private static var hasOpenedCapture = false
}

/// The screenshots' household: two people with their documents (Ana's passport with a drawn
/// specimen page), a car, a home with its subscriptions and guarantees, PawPaw with his drawn
/// photo, and a health profile. Every value is made up (placeholder plates, firms and numbers, as
/// AGENTS.md asks); dates are counted from the day the screenshots are taken, so every run shows
/// the same picture.
///
/// The household is declared once, as data (`ExampleHousehold.screenshots`), and made by the
/// examples' loader as the person's own (`ExampleDataService.loadAsOwn`): no example marks, so the
/// screens show what a person's binder shows. `ExampleHouseholdExportTests` writes it to
/// shared/catalog/examples/screenshots.json, which Google Play's screenshots load on Android (its
/// debug build's `ScreenshotStage`), and its pictures are drawn by `ScreenshotPictures` for both.
@MainActor
struct ScreenshotHousehold {
    // The names and days the declaration (`ExampleHousehold.screenshots`) reads, outside the main actor.
    nonisolated static let carName = "VW Golf"
    nonisolated static let passportName = DocumentNaming.name(document: "Pașaport", holder: firstPerson)
    nonisolated static let catName = "PawPaw"
    nonisolated static let firstPerson = "Ana"
    nonisolated static let secondPerson = "Mihai"
    nonisolated static let mechanic = "Service Auto Nord"
    nonisolated static let invoiceIssuer = SampleInvoice.screenshotsIssuer
    nonisolated static let invoiceClient = SampleInvoice.screenshotsClient
    /// When the passport was issued and when it expires, in days from the day the pictures are taken.
    nonisolated static let passportIssued = -1_650
    nonisolated static let passportExpires = 1_410

    let context: ModelContext
    let calendar: Calendar
    let now: Date

    private var today: CalendarDay { CalendarDay(now, calendar: calendar) }
    private func day(_ offset: Int) -> CalendarDay { today.adding(days: offset, calendar: calendar) }

    /// Adds the household as the person's own, then its pictures.
    func fill() throws {
        try ExampleDataService(context: context, calendar: calendar, now: { now }).loadAsOwn(.screenshots)
        try addPictures()
    }

    /// The passport's page, a drawn specimen plainly marked, with the household's own dates, and
    /// PawPaw's drawn photo.
    private func addPictures() throws {
        let sections = try context.fetch(FetchDescriptor<Asset>())
        if let passport = sections.first(where: { $0.name == Self.passportName }) {
            let issued = day(Self.passportIssued), expires = day(Self.passportExpires)
            let specimen = ScreenshotPictures.Passport(issued: (issued.year, issued.month, issued.day), expires: (expires.year, expires.month, expires.day))
            if let page = ScreenshotPictures.jpeg(width: 1600, height: 1126, { ScreenshotPictures.drawPassport(specimen, size: $0, in: $1) }) {
                try AttachmentActions(context: context, calendar: calendar).file(
                    DocumentDraft(title: Self.passportName, fileName: "pasaport.jpg", kind: .identity, contentType: "public.jpeg", pageImages: [page]),
                    asset: passport
                )
            }
        }
        if let cat = sections.first(where: { $0.name == Self.catName }),
           let photo = ScreenshotPictures.jpeg(width: 1200, height: 1200, { ScreenshotPictures.drawPawPaw(size: $0, in: $1) }) {
            try AssetActions(context: context, calendar: calendar, now: { now }).setPhoto(cat, photo)
        }
    }

    /// The trip the trip checklist opens on, kept on this phone like a person's, in place of
    /// any an earlier run kept (its people are another run's).
    func keepTrip() {
        let trips = TripPlanStore()
        trips.clear()
        let sections = (try? context.fetch(FetchDescriptor<Asset>())) ?? []
        let people = sections.filter { $0.templateKey == BuiltInTemplates.Key.member }
        let cars = sections.filter { $0.templateKey == BuiltInTemplates.Key.vehicle }
        let trip = ScreenshotTrip.screenshots
        trips.save(TripPlan(
            start: day(trip.startsInDays), end: day(trip.endsInDays), region: trip.region, destination: trip.destination,
            travellers: Set(people.map { .member($0.id) }), vehicles: Set(cars.map(\.id))
        ))
    }
}

/// The trip the store screenshots' checklist opens on: everyone in the household, by car, in a few
/// weeks. Written with the household to shared/catalog/examples/screenshots.json
/// (`ExampleHouseholdExportTests`), so Google Play's screenshots keep the same trip.
struct ScreenshotTrip: Encodable, Sendable {
    var startsInDays: Int
    var endsInDays: Int
    var region: TripPlan.Region
    var destination: String

    static let screenshots = ScreenshotTrip(startsInDays: 24, endsInDays: 34, region: .europeanUnion, destination: "Grecia")
}

extension ExampleHousehold {
    /// The App Store's and Google Play's screenshots' household (`ScreenshotHousehold`), in the order
    /// it is made: the people with their documents, the car, the home with what lives in it, PawPaw
    /// and a health profile.
    static var screenshots: ExampleHousehold {
        typealias Shot = ScreenshotHousehold
        let romanian: Value = .kept(.choices([Citizenship.key("RO")]))
        let people: [Step] = [
            .section(Section(ref: "ana", category: BuiltInTemplates.Key.member, name: Shot.firstPerson, values: [MemberFields.citizenship: romanian])),
            .section(Section(ref: "mihai", category: BuiltInTemplates.Key.member, name: Shot.secondPerson, values: [MemberFields.citizenship: romanian])),
            .section(Section(
                ref: "passport", category: BuiltInTemplates.Key.documents, name: Shot.passportName,
                values: [
                    "document.type": .kept(.text(DocumentType.passport)),
                    DocumentFields.number: .kept(.text("050000000")),
                    DocumentFields.issueDate: .dayFromToday(Shot.passportIssued),
                    DocumentFields.expiry: .dayFromToday(Shot.passportExpires),
                ],
                parent: "ana"
            )),
            .section(Section(
                ref: "anaCard", category: BuiltInTemplates.Key.documents,
                name: DocumentNaming.name(document: "Carte de identitate", holder: Shot.firstPerson),
                values: ["document.type": .kept(.text(DocumentType.idCard)), DocumentFields.expiry: .dayFromToday(1_210)],
                parent: "ana"
            )),
            .section(Section(
                ref: "licence", category: BuiltInTemplates.Key.documents,
                name: DocumentNaming.name(document: "Permis de conducere", holder: Shot.firstPerson),
                values: ["document.type": .kept(.text(DocumentType.drivingLicence)), DocumentFields.expiry: .dayFromToday(2_300)],
                parent: "ana"
            )),
            .section(Section(
                ref: "mihaiCard", category: BuiltInTemplates.Key.documents,
                name: DocumentNaming.name(document: "Carte de identitate", holder: Shot.secondPerson),
                values: ["document.type": .kept(.text(DocumentType.idCard)), DocumentFields.expiry: .dayFromToday(1_830)],
                parent: "mihai"
            )),
        ]
        let car: [Step] = [
            .section(Section(
                ref: "car", category: BuiltInTemplates.Key.vehicle, name: Shot.carName,
                values: [
                    VehicleFields.plate: .kept(.text("B-123-ABC")),
                    VehicleFields.make: .kept(.text("Volkswagen")),
                    VehicleFields.model: .kept(.text("Golf")),
                    VehicleFields.year: .kept(.number(2018)),
                    "vehicle.fuel": .kept(.text(FuelType.petrol)),
                    VehicleFields.usage: .kept(.text(VehicleUse.personal)),
                    VehicleFields.odometer: .kept(.number(142_500)),
                ],
                firstDue: [
                    "vehicle.vignette": .init(.soon, marginDays: 5),
                    "vehicle.itp": .init(.soon, marginDays: 22),
                    "vehicle.rca": .init(.later, marginDays: 27),
                    "vehicle.service": .init(.later, marginDays: 81),
                    "vehicle.tyres": .init(.later),
                ]
            )),
            .pastCompletion(PastCompletion(section: "car", deadline: "vehicle.itp", daysFromNow: -707, cost: Money(170))),
            .firm(Firm(ref: "mechanic", name: Shot.mechanic, trades: [.mechanic, .tyreShop], phone: "0700 000 001",
                       linkedTo: ["car"], wouldCallAgain: true)),
            .record(Record(
                section: "car", kind: .maintenance, title: "Revizie anuală", daysFromNow: -380,
                metricReading: 124_800, totalCost: Money(1_150),
                items: [
                    Item(name: "Schimb ulei și filtru", partBrandOrCode: "5W-30", cost: Money(420)),
                    Item(name: "Plăcuțe frână față", cost: Money(380)),
                    Item(name: "Filtru de aer", cost: Money(120)),
                ],
                firms: ["mechanic"], rating: 5
            )),
            .record(Record(
                section: "car", kind: .maintenance, title: "Revizie", daysFromNow: -95,
                metricReading: 138_900, totalCost: Money(690),
                items: [Item(name: "Schimb ulei și filtru", partBrandOrCode: "5W-30", cost: Money(450))],
                firms: ["mechanic"], rating: 4
            )),
        ]
        let home: [Step] = [
            .section(Section(
                ref: "home", category: BuiltInTemplates.Key.home, name: "Apartament",
                values: ["home.address": .kept(.text("Str. Teilor nr. 7, Cluj-Napoca")), "home.area": .kept(.number(74))],
                firstDue: [
                    "home.pad": .init(.later),
                    "home.boilerCheck": .init(.later, marginDays: 109),
                    "home.buildingTax": .init(.later),
                    "home.gasCheck": .init(.later, marginDays: 379),
                ]
            )),
            .firm(Firm(ref: "plumber", name: "Instalații Rapid", trades: [.plumber], phone: "0700 000 002", linkedTo: ["home"])),
            .record(Record(
                section: "home", kind: .repair, title: "Baterie nouă la bucătărie", daysFromNow: -210, totalCost: Money(340),
                items: [Item(name: "Baterie bucătărie", cost: Money(240))], firms: ["plumber"], rating: 5
            )),
            .section(Section(
                ref: "internet", category: BuiltInTemplates.Key.subscription, name: "Internet și TV",
                values: [
                    "subscription.provider": .kept(.text("FibraNet")),
                    SubscriptionFields.service: .kept(.text(ServiceKind.internetTV)),
                    "subscription.price": .kept(.money(Money(55))),
                    "subscription.cycle": .kept(.text(BillingCycle.monthly)),
                    "subscription.contractEnd": .dayFromToday(48),
                ],
                parent: "home"
            )),
            .section(Section(
                ref: "power", category: BuiltInTemplates.Key.subscription, name: "Curent",
                values: [
                    "subscription.provider": .kept(.text("Energia Casei S.A.")),
                    SubscriptionFields.service: .kept(.text(ServiceKind.electricity)),
                    "subscription.price": .kept(.money(Money(180))),
                    "subscription.cycle": .kept(.text(BillingCycle.monthly)),
                ],
                parent: "home"
            )),
            .section(Section(
                ref: "music", category: BuiltInTemplates.Key.subscription, name: "Muzică",
                values: [
                    "subscription.provider": .kept(.text("Muzică online")),
                    SubscriptionFields.service: .kept(.text(ServiceKind.streaming)),
                    "subscription.price": .kept(.money(Money(Decimal(string: "59.99") ?? 60))),
                    "subscription.cycle": .kept(.text(BillingCycle.yearly)),
                    "subscription.renewalDate": .dayFromToday(12),
                ]
            )),
            .section(Section(
                ref: "washer", category: BuiltInTemplates.Key.purchase, name: "Mașină de spălat",
                values: [
                    "purchase.brand": .kept(.text("Mașină de spălat rufe")),
                    "purchase.retailer": .kept(.text("Magazinul de electrocasnice")),
                    "purchase.price": .kept(.money(Money(2_199))),
                    "purchase.date": .dayFromToday(-640),
                ],
                parent: "home"
            )),
            .section(Section(
                ref: "laptop", category: BuiltInTemplates.Key.purchase, name: "Laptop",
                values: [
                    "purchase.retailer": .kept(.text("Magazinul de electrocasnice")),
                    "purchase.price": .kept(.money(Money(4_850))),
                    "purchase.date": .dayFromToday(-150),
                ]
            )),
        ]
        // PawPaw: a grey tabby with green eyes, a white belly and large paws.
        let pet: [Step] = [
            .section(Section(
                ref: "cat", category: BuiltInTemplates.Key.pet, name: Shot.catName,
                values: [
                    "pet.species": .kept(.text(PetSpecies.cat)),
                    "pet.breed": .kept(.text("Europeană, tabby gri")),
                    "pet.birthDate": .kept(.date(CalendarDay(year: 2021, month: 4, day: 18))),
                    PetFields.microchip: .kept(.text("642000000000002")),
                    "pet.weight": .kept(.number(5.4)),
                ],
                firstDue: [
                    "pet.vaccine": .init(.later, marginDays: 3),
                    "pet.rabies": .init(.later, marginDays: 3),
                    "pet.dewormInternal": .init(.upcoming, marginDays: 2),
                    "pet.dewormExternal": .init(.upcoming, marginDays: 13),
                ]
            )),
            .firm(Firm(ref: "vet", name: "Cabinet veterinar Lăbuța", trades: [.vet], phone: "0700 000 003", linkedTo: ["cat"], rating: 5)),
        ]
        let health: [Step] = [
            .section(Section(
                ref: "health", category: BuiltInTemplates.Key.health, name: "Profil medical",
                values: ["health.bloodType": .kept(.text("bloodType.aPositive")), "health.allergies": .kept(.text("Fără alergii cunoscute"))],
                firstDue: [
                    "health.checkup": .init(.later, marginDays: 14),
                    "health.dentist": .init(.upcoming, marginDays: 1),
                ]
            )),
        ]
        return ExampleHousehold(steps: people + car + home + pet + health)
    }
}
#endif
