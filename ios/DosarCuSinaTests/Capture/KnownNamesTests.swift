import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// The names the binder already has, offered beside a holder's name read in doubt from a new
/// document: only when one fits, never filled in. Placeholder names and CNPs only.
@Suite("Names the binder already has")
@MainActor
struct KnownNamesTests {
    private typealias Person = KnownNames.Person
    private typealias Reading = KnownNames.Reading

    private static let ana = Person(name: "Exemplu Ana", isSurnameFirst: true)
    private static let cnp = "1800101990006"
    private static let otherCNP = "2900520990015"

    private func offers(_ surname: String?, _ given: String?, holder: String? = nil, sure: Set<CaptureFieldKey> = [], cnp: String? = nil,
                        among people: [Person]) -> [CaptureFieldKey: String] {
        var readings: [CaptureFieldKey: Reading] = [:]
        let parts: [(CaptureFieldKey, String?)] = [(.surname, surname), (.givenNames, given), (.holderName, holder)]
        for (key, text) in parts {
            if let text { readings[key] = Reading(text: text, isDoubtful: !sure.contains(key)) }
        }
        return KnownNames.offers(for: readings, personalNumber: cnp, among: people)
    }

    @Test("A surname a letter away is offered when the given names agree")
    func aLetterAway() {
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], among: [Self.ana]) == [.surname: "Exemplu"])
        #expect(offers("Exempiu", "Ana Maria", sure: [.givenNames], among: [Self.ana]) == [.surname: "Exemplu"],
                "A document may print more given names than the binder keeps")
        // As the person typed it, in either order.
        let typed = Person(name: "Ana Exemplu", isSurnameFirst: false)
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], among: [typed]) == [.surname: "Exemplu"])
    }

    @Test("In capitals beside a name read in capitals")
    func capitals() {
        #expect(offers("EXEMPIU", "ANA", sure: [.givenNames], among: [Self.ana]) == [.surname: "EXEMPLU"])
    }

    @Test("Someone new in the family is offered the surname its documents have, never one only typed")
    func theFamilysSurname() {
        #expect(offers("Exempiu", "Dan", sure: [.givenNames], among: [Self.ana]) == [.surname: "Exemplu"])
        let typed = Person(name: "Ana Exemplu", isSurnameFirst: false)
        #expect(offers("Exempiu", "Dan", sure: [.givenNames], among: [typed]).isEmpty, "Which word is the surname isn't known")
    }

    @Test("Nothing is offered for a name read well, one the binder has as read, one far off or a short one")
    func nothingToOffer() {
        #expect(offers("Exempiu", "Ana", sure: [.surname, .givenNames], among: [Self.ana]).isEmpty)
        #expect(offers("Exemplu", "Ana", among: [Self.ana]).isEmpty)
        #expect(offers("Altcineva", "Ana", sure: [.givenNames], among: [Self.ana]).isEmpty)
        #expect(offers("Exemplu", "Ina", sure: [.surname], among: [Self.ana]).isEmpty, "Ana and Ina are two people")
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], among: []).isEmpty)
    }

    @Test("Two names that fit offer neither")
    func twoThatFit() {
        let other = Person(name: "Exempru Ana", isSurnameFirst: true)
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], among: [Self.ana, other]).isEmpty)
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], among: [Self.ana, Self.ana]) == [.surname: "Exemplu"], "One name on two documents is one")
    }

    @Test("A CNP says whose document it is: someone else's rules a person out, theirs leaves only them")
    func theCNPDecides() {
        let ana = Person(name: "Exemplu Ana", isSurnameFirst: true, personalNumbers: [Self.cnp])
        let other = Person(name: "Exempru Ana", isSurnameFirst: true, personalNumbers: [Self.otherCNP])
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], cnp: Self.cnp, among: [ana, other]) == [.surname: "Exemplu"])
        #expect(offers("Exempiu", "Ana", sure: [.givenNames], cnp: Self.otherCNP, among: [ana, other]) == [.surname: "Exempru"])
    }

    @Test("A holder's whole name is offered in the order it was read")
    func theWholeName() {
        #expect(offers(nil, nil, holder: "Ana Exempiu", among: [Self.ana]) == [.holderName: "Ana Exemplu"])
        #expect(offers(nil, nil, holder: "Exempiu Ana", among: [Self.ana]) == [.holderName: "Exemplu Ana"])
    }

    // MARK: In the review

    private func licence(surname: String) -> CaptureResult {
        let fields = [
            CaptureField(key: .surname, value: .text(surname), confidence: 0.3, sourceText: nil, tier: .heuristic),
            CaptureField(key: .givenNames, value: .text("ANA"), confidence: 0.97, sourceText: nil, tier: .deterministic),
        ]
        let routing = CaptureRouter.route(kind: .drivingLicence, kindConfidence: 0.95, fields: fields)
        return CaptureResult(kind: .drivingLicence, kindConfidence: 0.95, fields: fields, suggestions: routing.suggestions,
                             reminder: routing.reminder, recognizedText: "", barcodes: [], document: nil, notices: [])
    }

    @Test("Taking the binder's name makes it the person's own, keeps what was read beside it, and heads for that person")
    func takingTheName() throws {
        let context = try makeContext()
        let ana = Asset(name: "Ana Exemplu", templateKey: BuiltInTemplates.Key.member)
        context.insert(ana)
        try context.save()
        let assets = try context.fetch(FetchDescriptor<Asset>())
        var review = CaptureReview(result: licence(surname: "EXEMPIU"), assets: assets, context: context)
        #expect(review.fields.first { $0.key == .surname }?.needsCheck == true)
        #expect(review.destination != .asset(ana.id))
        #expect(review.knownNames(among: assets) { _ in true } == [.surname: "EXEMPLU"])
        #expect(review.knownNames(among: assets) { _ in false }.isEmpty, "Never from a locked section")

        review.useKnownName("EXEMPLU", for: .surname, assets: assets)
        let field = try #require(review.fields.first { $0.key == .surname })
        #expect(field.value == .text("EXEMPLU"))
        #expect(field.isEdited && !field.needsCheck)
        #expect(field.alternatives.map(\.value) == [.text("EXEMPIU")])
        #expect(review.destination == .asset(ana.id))
        #expect(review.knownNames(among: assets) { _ in true }.isEmpty)
    }
}
