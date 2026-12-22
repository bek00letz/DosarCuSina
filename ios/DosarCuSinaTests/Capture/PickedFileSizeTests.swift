import Foundation
import Testing
@testable import DosarCuSina

/// A document picked from Files is refused when it is larger than one file of a backup may be,
/// before it is read, so every document in the binder fits in every backup and every kept copy.
@Suite("A picked file too large for a backup")
struct PickedFileSizeTests {
    private func file(bytes: Int) throws -> URL {
        let url = URL.temporaryDirectory.appending(path: "picked-\(UUID().uuidString).pdf")
        try Data(repeating: 0x25, count: bytes).write(to: url)
        return url
    }

    @Test("The limit is a backup's own, one file of it")
    func theLimitIsTheBackups() {
        #expect(CaptureInput.largestFile == DosarZipEngine.Limits.standard.maxEntryBytes)
        #expect(CaptureInput.largestFile == 128 << 20)
    }

    @Test("A file up to the limit is read whole; one byte more is refused")
    func refusedPastTheLimit() throws {
        let fits = try file(bytes: 1_000)
        let over = try file(bytes: 1_001)
        defer { try? FileManager.default.removeItem(at: fits); try? FileManager.default.removeItem(at: over) }
        #expect(try CaptureInput.contents(of: fits, largest: 1_000).count == 1_000)
        #expect(throws: CaptureInput.InputError.tooLarge) { try CaptureInput.contents(of: over, largest: 1_000) }
    }

    @Test("A photo larger than a document may be is refused")
    func photoRefused() {
        #expect(throws: CaptureInput.InputError.tooLarge) {
            try CaptureInput.payload(photos: [Data(count: CaptureInput.largestFile + 1)])
        }
    }

    @Test("The refusal says the limit in plain words")
    func saysTheLimit() throws {
        let words = try #require(CaptureInput.InputError.tooLarge.errorDescription)
        #expect(words.contains("128 MB"))
        #expect(!words.contains("!"))
    }
}
