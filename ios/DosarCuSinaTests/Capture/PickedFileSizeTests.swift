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

    @Test("Text is read up to its own limit in all; longer text is refused")
    func textHasItsLimit() throws {
        let first = URL.temporaryDirectory.appending(path: "text-\(UUID().uuidString).txt")
        let second = URL.temporaryDirectory.appending(path: "text-\(UUID().uuidString).txt")
        try Data("Factura ENGIE".utf8).write(to: first)
        try Data("Romania S.A.".utf8).write(to: second)
        defer { try? FileManager.default.removeItem(at: first); try? FileManager.default.removeItem(at: second) }
        #expect(try CaptureInput.text(of: [first, second], longest: 26) == "Factura ENGIE\nRomania S.A.")
        #expect(throws: CaptureInput.InputError.textTooLong) { try CaptureInput.text(of: [first, second], longest: 25) }
        #expect(throws: CaptureInput.InputError.textTooLong) { try CaptureInput.text(of: [first], longest: 12) }
        #expect(ShareInbox.maxTextBytes == 1 << 20)
        let words = try #require(CaptureInput.InputError.textTooLong.errorDescription)
        #expect(words.contains("1 MB"))
    }

    private func text(_ data: Data) throws -> URL {
        let url = URL.temporaryDirectory.appending(path: "text-\(UUID().uuidString).txt")
        try data.write(to: url)
        return url
    }

    @Test("Text keeps its Romanian letters, with or without a byte order mark")
    func utf8KeepsItsLetters() throws {
        let plain = try text(Data("Factură: Întreținere, șină".utf8))
        let marked = try text(Data([0xEF, 0xBB, 0xBF]) + Data("Poliță ț".utf8))
        defer { try? FileManager.default.removeItem(at: plain); try? FileManager.default.removeItem(at: marked) }
        #expect(try CaptureInput.text(of: [plain]) == "Factură: Întreținere, șină")
        #expect(try CaptureInput.text(of: [plain, marked]) == "Factură: Întreținere, șină\nPoliță ț")
    }

    @Test("Text in another encoding is refused, never read with its letters replaced")
    func otherEncodingsAreRefused() throws {
        // „Factură” in Windows-1250 (ă is E3) and in UTF-16, with and without its mark.
        let windows = try text(Data("Factur".utf8) + Data([0xE3]))
        let utf16 = try text(try #require("Factură".data(using: .utf16)))
        let utf16Bare = try text(try #require("Factură".data(using: .utf16LittleEndian)))
        let good = try text(Data("Factură".utf8))
        defer { for url in [windows, utf16, utf16Bare, good] { try? FileManager.default.removeItem(at: url) } }
        for url in [windows, utf16, utf16Bare] {
            #expect(throws: CaptureInput.InputError.unreadable) { try CaptureInput.text(of: [url]) }
        }
        // One file that can't be read refuses the whole pick, before or after a good one.
        #expect(throws: CaptureInput.InputError.unreadable) { try CaptureInput.text(of: [good, windows]) }
        #expect(throws: CaptureInput.InputError.unreadable) { try CaptureInput.text(of: [windows, good]) }
    }
}
