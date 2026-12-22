import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Turns what the person picked (camera pages, photos, a file, an item shared
/// from another app) into one `CaptureRequest` for `CaptureEngine`.
enum CaptureInput {
    enum InputError: LocalizedError, Equatable {
        case unreadable
        case unsupported
        /// Larger than one file of a backup may be (`largestFile`).
        case tooLarge

        var errorDescription: String? {
            switch self {
            case .unreadable: return String(localized: "Fișierul nu se poate deschide. Poate s-a trimis doar pe jumătate; trimite-l din nou.")
            case .unsupported: return String(localized: "Pot citi poze, PDF-uri și text. Alege documentul ca poză sau PDF.")
            case .tooLarge:
                let limit = ByteCountFormatStyle(style: .memory, locale: .dosarDefault).format(Int64(CaptureInput.largestFile))
                return String(localized: "Fișierul e prea mare. Un document poate avea cel mult \(limit), cât încape într-o copie de siguranță. Alege o variantă mai mică a lui, de exemplu scanată la o rezoluție mai mică.", comment: "A picked file is larger than one document may be. The argument is the limit, such as 128 MB.")
            }
        }
    }

    /// The largest file a document may keep: one file of a backup, both ways
    /// (`DosarZipEngine.Limits.standard`), so every document picked fits in every backup and
    /// every copy kept before a change.
    static var largestFile: Int { DosarZipEngine.Limits.standard.maxEntryBytes }

    /// A picked file's bytes, refused before it is read when it is larger than a document may be.
    /// Its size is asked first; when the file doesn't say, it is read only up to one byte past the limit.
    static func contents(of url: URL, largest: Int = largestFile) throws -> Data {
        if let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > largest { throw InputError.tooLarge }
        guard let handle = try? FileHandle(forReadingFrom: url) else { throw InputError.unreadable }
        defer { try? handle.close() }
        guard let data = try? handle.read(upToCount: largest + 1) else { throw InputError.unreadable }
        guard data.count <= largest else { throw InputError.tooLarge }
        return data
    }

    /// Long edge for recognition; plenty for small print, and it keeps memory low.
    static let maxPixelSize = 4000

    /// An image from encoded bytes (JPEG, HEIC, PNG), upright.
    static func image(from data: Data) -> CGImage? {
        ImageScaling.decoded(data, maxLongEdge: maxPixelSize)
    }

    /// Photos (from Photos or a share), read together as the pages of one document.
    static func payload(photos: [Data]) throws -> CaptureRequest.Payload {
        guard photos.allSatisfy({ $0.count <= largestFile }) else { throw InputError.tooLarge }
        let images = photos.compactMap { data in image(from: data).map { CaptureImage(image: $0, sourceData: data) } }
        guard !images.isEmpty else { throw InputError.unreadable }
        return .images(images)
    }

    /// Pages from the document camera, already flattened.
    static func payload(scannedPages: [CGImage]) throws -> CaptureRequest.Payload {
        guard !scannedPages.isEmpty else { throw InputError.unreadable }
        return .images(scannedPages.map { CaptureImage(image: $0, isPerspectiveCorrected: true) })
    }

    /// A file from Files or Mail: a PDF, an image or plain text.
    static func payload(files urls: [URL]) throws -> CaptureRequest.Payload {
        guard let first = urls.first else { throw InputError.unreadable }
        let type = UTType(filenameExtension: first.pathExtension) ?? .data
        if type.conforms(to: .pdf) {
            let data = try contents(of: first)
            guard !data.isEmpty else { throw InputError.unreadable }
            return .pdf(data)
        }
        if type.conforms(to: .image) {
            return try payload(photos: urls.map { try contents(of: $0) })
        }
        if type.conforms(to: .plainText) {
            let text = try urls.map { String(decoding: try contents(of: $0), as: UTF8.self) }.joined(separator: "\n")
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw InputError.unreadable }
            return .text(text)
        }
        throw InputError.unsupported
    }

    /// An item from the share inbox.
    static func payload(inboxItem item: InboxItem, files: [URL]) throws -> CaptureRequest.Payload {
        switch item.payload {
        case .pdf:
            guard let url = files.first, let data = try? Data(contentsOf: url), !data.isEmpty else { throw InputError.unreadable }
            return .pdf(data)
        case .images:
            return try payload(photos: files.compactMap { try? Data(contentsOf: $0) })
        case .text:
            let text = files.compactMap { try? String(contentsOf: $0, encoding: .utf8) }.joined(separator: "\n")
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw InputError.unreadable }
            return .text(text)
        }
    }
}
