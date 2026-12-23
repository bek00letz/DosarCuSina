import Foundation
import Testing
@testable import DosarCuSina

/// A sealed value is recognised whatever its version (`SecretSealer.isSealed`), by the cases in
/// `shared/test-vectors/sealed/sealed-forms.json`, written by hand and read by the Android app's
/// tests too: masked, never indexed, never read as words, though only this app's own version opens.
@Suite("Sealed forms")
struct SealedFormsTests {
    struct Vectors: Decodable {
        struct Case: Decodable {
            let text: String
            let sealed: Bool
        }
        let cases: [Case]
    }

    static func vectors() throws -> Vectors {
        let url = URL(filePath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appending(path: "shared/test-vectors/sealed/sealed-forms.json")
        return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url))
    }

    @Test("Every case reads as the shared file says")
    func everyCase() throws {
        let cases = try Self.vectors().cases
        #expect(cases.contains { $0.sealed } && cases.contains { !$0.sealed })
        for vector in cases {
            #expect(SecretSealer.isSealed(vector.text) == vector.sealed, "\(vector.text)")
        }
    }

    @Test("Another version is kept as sealed, and only this app's own opens")
    func anotherVersionStaysSealed() throws {
        let other = "sealed:v2:AAAA"
        #expect(SecretFields.isSealed(.text(other)))
        #expect(!SearchPrivacy.redacting("PIN \(other)").contains("sealed"))
        #expect(!SearchPrivacy.shown("PIN \(other)").contains("sealed"))
        let sealer = SecretSealer.ephemeral()
        #expect(throws: SecretFieldError.unreadable) { try sealer.open(other) }
        let own = try sealer.seal("0000")
        #expect(own.hasPrefix(SecretSealer.prefix))
        #expect(try sealer.open(own) == "0000")
    }
}
