import CryptoKit
import Foundation
import UniformTypeIdentifiers

/// Something another app sent with the share sheet, waiting in the App Group
/// until the person reviews it in Adaugă › De verificat; or a document captured in the app
/// itself and not saved (`capture`), which waits there too.
///
/// On disk: `<App Group>/Inbox/<uuid>/manifest.json` plus the files, all with
/// complete file protection. The share extension writes it (the app, for a capture of its own);
/// the app reads it and removes the folder once the item is filed or dismissed.
public struct InboxItem: Codable, Hashable, Sendable, Identifiable {
    public enum Payload: String, Codable, Sendable {
        /// One or more photos, read together as the pages of one document.
        case images
        /// One PDF.
        case pdf
        /// Text copied from a message or an email.
        case text
    }

    /// The manifest's format. Items written before it had a version read as 1.
    /// The app reads every version up to `currentVersion`; a newer one is set aside
    /// as unreadable rather than guessed at.
    public static let currentVersion = 2

    public var version: Int
    public var id: UUID
    public var receivedAt: Date
    public var payload: Payload
    /// File names inside the item's folder, in page order.
    public var files: [String]
    /// The name the file had in the app it came from, for the list row, with any card number
    /// in it masked (`PaymentCardNumbers.redact`) as it is written, and again when an item an
    /// earlier version wrote is read: the App Group never keeps one, even until the item is filed.
    public private(set) var originalName: String?
    /// The sample invoice from the share practice, not a real document. Set when
    /// the item arrives, from the file's fingerprint (`expectPractice`), never its name.
    public var isPractice: Bool
    /// Captured in the app and not saved yet: where it was started. Nil for what another app sent.
    public var capture: Capture?

    /// The order De verificat lists items in: what was started in the app and not saved first,
    /// then what other apps sent, each newest first.
    public static func comesFirst(_ first: InboxItem, _ second: InboxItem) -> Bool {
        if (first.capture == nil) != (second.capture == nil) { return first.capture != nil }
        return first.receivedAt > second.receivedAt
    }

    /// What the app keeps of a capture of its own, so it goes on from De verificat as it was started.
    public struct Capture: Codable, Hashable, Sendable {
        /// The section it was started from.
        public var sectionID: UUID?
        /// How a document started from a person's own is filed (`HolderDocumentFiling`).
        public var personsDocuments: String?
        /// The files whose page is already flattened (the document scanner's).
        public var flattened: [String]
        /// The categories it is headed for, so one of a locked category names nothing in De
        /// verificat; nil when its place isn't known, which counts as locked.
        public var headedFor: [String]?

        public init(sectionID: UUID? = nil, personsDocuments: String? = nil, flattened: [String] = [], headedFor: [String]?) {
            self.sectionID = sectionID
            self.personsDocuments = personsDocuments
            self.flattened = flattened
            self.headedFor = headedFor
        }
    }

    public init(version: Int = InboxItem.currentVersion, id: UUID = UUID(), receivedAt: Date, payload: Payload, files: [String], originalName: String?, isPractice: Bool,
                capture: Capture? = nil) {
        self.version = version
        self.id = id
        self.receivedAt = receivedAt
        self.payload = payload
        self.files = files
        self.originalName = originalName.map { PaymentCardNumbers.redact($0) }
        self.isPractice = isPractice
        self.capture = capture
    }

    private enum CodingKeys: String, CodingKey {
        case version, id, receivedAt, payload, files, originalName, isPractice, capture
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        version = try container.decodeIfPresent(Int.self, forKey: .version) ?? 1
        id = try container.decode(UUID.self, forKey: .id)
        receivedAt = try container.decode(Date.self, forKey: .receivedAt)
        payload = try container.decode(Payload.self, forKey: .payload)
        files = try container.decode([String].self, forKey: .files)
        originalName = try container.decodeIfPresent(String.self, forKey: .originalName).map { PaymentCardNumbers.redact($0) }
        isPractice = try container.decodeIfPresent(Bool.self, forKey: .isPractice) ?? false
        capture = try container.decodeIfPresent(Capture.self, forKey: .capture)
    }
}

/// What the app learned about a waiting item by reading its first page on the phone,
/// so the list can tell items apart: what it is, how many pages, a small picture.
///
/// Kept beside the manifest (`preview.json`, and `thumbnail.jpg` when there is a
/// picture), written by the app only, never by the extension. It is a cache: one
/// that is missing, damaged or from a newer version is made again, never set aside.
public struct InboxPreview: Codable, Hashable, Sendable {
    /// The preview's own format, separate from the manifest's.
    public static let currentVersion = 1

    public var version: Int
    /// What the reading found (`CaptureDocumentKind`'s raw value). Nil when the page
    /// couldn't be read, or reads as nothing the binder knows.
    public var kind: String?
    /// What it is, in a few words ("Factură ENGIE Romania S.A.", "Carte de identitate"),
    /// already without anything that may not be shown (`SearchPrivacy.outsideText`).
    public var title: String?
    /// The category it would be filed in, so an item of a locked one names nothing.
    public var categoryKey: String?
    /// Pages in the document: a PDF's own, or the photos shared together.
    public var pageCount: Int
    /// A first-page picture was kept beside it.
    public var hasThumbnail: Bool

    public init(version: Int = InboxPreview.currentVersion, kind: String?, title: String?, categoryKey: String?, pageCount: Int, hasThumbnail: Bool = false) {
        self.version = version
        self.kind = kind
        self.title = title
        self.categoryKey = categoryKey
        self.pageCount = pageCount
        self.hasThumbnail = hasThumbnail
    }
}

/// Something in the inbox the app couldn't open: a damaged manifest, a missing
/// file, or a format from a newer version. It is moved aside, never retried
/// forever, and shown calmly so the person can send it again or remove it.
public struct UnreadableInboxItem: Hashable, Sendable, Identifiable {
    /// The folder's name in the aside folder.
    public var id: String
    /// When it was set aside.
    public var setAsideAt: Date

    public init(id: String, setAsideAt: Date) {
        self.id = id
        self.setAsideAt = setAsideAt
    }
}

/// The folder in the App Group where shared items wait. A plain value over a
/// directory, so tests run it against a temporary folder.
public struct ShareInbox: Sendable {
    public static let folderName = "Inbox"
    static let manifestName = "manifest.json"
    static let stagingPrefix = ".staging-"
    /// Where items the app couldn't open are moved, inside the inbox.
    static let asideFolderName = ".unreadable"
    /// The fingerprint of the practice invoice the app is waiting for.
    static let practiceMarkerName = ".practice.json"
    /// How long the app waits for the practice invoice to come back.
    static let practiceWindow: TimeInterval = 3600

    /// The name the practice invoice is sent under, so it reads well in the share sheet.
    public static let practiceFileName = "Factura exemplu - Dosar cu Sina.pdf"

    /// Whether a sender's file name is the practice invoice's. No longer what marks
    /// the practice (its fingerprint does, `expectPractice`); kept as the way back
    /// until the fingerprint has been seen working on a phone.
    public static func isPracticeName(_ name: String?) -> Bool {
        guard let name else { return false }
        let base = (practiceFileName as NSString).deletingPathExtension
        return name == practiceFileName || name == base
    }

    /// Most files accepted from one share, so a huge selection can't fill the phone.
    public static let maxFiles = 20
    /// Largest single file accepted. A long scanned contract stays well under it.
    public static let maxFileBytes = 40 * 1024 * 1024
    /// Largest text accepted, shared or picked: text is read whole, to show and to read, and a
    /// document's text is far shorter (a long contract is a few hundred kilobytes).
    public static let maxTextBytes = 1024 * 1024
    /// The text limit in words („1 MB”), for what is said when text is longer.
    public static var textLimitWords: String {
        ByteCountFormatStyle(style: .memory, locale: .dosarDefault).format(Int64(maxTextBytes))
    }
    /// Most bytes one share may add to the inbox, across all its files.
    public static let maxShareBytes = 150 * 1024 * 1024

    public let directory: URL

    public init(directory: URL) {
        self.directory = directory
    }

    /// The inbox in the App Group, or nil when the container isn't available.
    public static func shared() -> ShareInbox? {
        AppGroup.containerURL.map { ShareInbox(directory: $0.appending(path: folderName, directoryHint: .isDirectory)) }
    }

    // MARK: Planning

    /// What one shared attachment is.
    public enum IncomingKind: Sendable, Hashable {
        case pdf, image, text
    }

    /// What a shared item is, from its declared type. Apps hand documents over
    /// either typed (a PDF, a photo) or as a link to a file; for a link, pass the
    /// file's own type (`kind(ofFile:)`).
    public static func kind(of type: UTType) -> IncomingKind? {
        if type.conforms(to: .pdf) { return .pdf }
        if type.conforms(to: .image) { return .image }
        if type.conforms(to: .plainText) { return .text }
        return nil
    }

    /// What a shared file is, from its name's extension ("Factura.PDF" is a PDF).
    public static func kind(ofFile url: URL) -> IncomingKind? {
        type(ofFile: url).flatMap(kind(of:))
    }

    /// The type a file says it is: the type its folder keeps for it (Files knows a file's
    /// type even without an extension), else its name's extension. Nil when neither says.
    public static func type(ofFile url: URL) -> UTType? {
        if let kept = try? url.resourceValues(forKeys: [.contentTypeKey]).contentType, !saysNothing(kept) { return kept }
        guard !url.pathExtension.isEmpty else { return nil }
        return UTType(filenameExtension: url.pathExtension)
    }

    /// The type a sender declares that the inbox takes, among the types it registered (in the
    /// sender's own order, best first): a PDF before a picture, a picture before text. A
    /// bundle (a Live Photo's) is a folder, not a page, and is never taken as a picture.
    public static func declaredType(among identifiers: [String]) -> UTType? {
        let types = identifiers.compactMap { UTType($0) }.filter { !$0.conforms(to: .directory) }
        for wanted in [UTType.pdf, .image, .plainText] {
            if let type = types.first(where: { $0.conforms(to: wanted) }) { return type }
        }
        return nil
    }

    /// Whether a type says nothing about what the file is: plain data, or a type with no name
    /// (a "dyn." one, for an extension no app claims). Only the file itself can tell then
    /// (`type(sniffing:)`).
    public static func saysNothing(_ type: UTType) -> Bool {
        type.isDynamic || type == .data || type == .item || type == .content
    }

    /// What to do with a file of a type, before copying it: take it as what it is, look at its
    /// first bytes when its type says nothing, or leave it (a ZIP, a Word document), so a file
    /// the inbox can't take is never downloaded only to be refused.
    public enum Verdict: Sendable, Hashable {
        case take(IncomingKind)
        case look
        case leave
    }

    /// The verdict for a file of `type` (nil: nothing says what it is).
    public static func verdict(for type: UTType?) -> Verdict {
        guard let type, !saysNothing(type) else { return .look }
        return kind(of: type).map(Verdict.take) ?? .leave
    }

    /// How many first bytes `type(sniffing:)` reads.
    public static let headerLength = 1024

    /// What a file is by its first bytes, for a file whose type says nothing: a PDF (its
    /// header may follow a little leading junk, as the format allows), a JPEG, PNG, HEIC, GIF,
    /// TIFF or WebP picture. Nil for anything else: text is never guessed from bytes.
    public static func type(sniffing header: Data) -> UTType? {
        let bytes = [UInt8](header.prefix(headerLength))
        func starts(_ signature: some Sequence<UInt8>, at offset: Int = 0) -> Bool {
            let signature = Array(signature)
            return bytes.count >= offset + signature.count && Array(bytes[offset ..< offset + signature.count]) == signature
        }
        if starts([0xFF, 0xD8, 0xFF]) { return .jpeg }
        if starts([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) { return .png }
        if starts("GIF87a".utf8) || starts("GIF89a".utf8) { return .gif }
        if starts([0x49, 0x49, 0x2A, 0x00]) || starts([0x4D, 0x4D, 0x00, 0x2A]) { return .tiff }
        if starts("RIFF".utf8), starts("WEBP".utf8, at: 8) { return .webP }
        if starts("ftyp".utf8, at: 4), bytes.count >= 12 {
            let brand = String(decoding: bytes[8 ..< 12], as: UTF8.self)
            if ["heic", "heix", "hevc", "hevx", "heim", "heis"].contains(brand) { return .heic }
            if ["mif1", "msf1"].contains(brand) { return .heif }
        }
        if Data(bytes).range(of: Data("%PDF-".utf8)) != nil { return .pdf }
        return nil
    }

    /// The first bytes of a file (`headerLength`), or nil when it can't be read.
    static func header(of url: URL) -> Data? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        return try? handle.read(upToCount: headerLength)
    }

    /// One inbox item to make from a share: its payload and which attachments go in it.
    public struct PlannedItem: Sendable, Hashable {
        public var payload: InboxItem.Payload
        public var indices: [Int]
    }

    /// How a share becomes inbox items: every PDF on its own; photos together, as
    /// the pages of one document; text together. At most `maxFiles` attachments.
    public static func plan(_ kinds: [IncomingKind]) -> [PlannedItem] {
        var items: [PlannedItem] = []
        var imageSlot: Int?
        var textSlot: Int?
        for (index, kind) in kinds.enumerated().prefix(maxFiles) {
            switch kind {
            case .pdf:
                items.append(PlannedItem(payload: .pdf, indices: [index]))
            case .image:
                if let slot = imageSlot { items[slot].indices.append(index) } else {
                    imageSlot = items.count
                    items.append(PlannedItem(payload: .images, indices: [index]))
                }
            case .text:
                if let slot = textSlot { items[slot].indices.append(index) } else {
                    textSlot = items.count
                    items.append(PlannedItem(payload: .text, indices: [index]))
                }
            }
        }
        return items
    }

    // MARK: Writing (share extension)

    public enum InboxError: Error, Equatable {
        case nothingToSave
        case tooLarge
    }

    /// Throws `tooLarge` when a file of `bytes` would pass the per-file limit, or
    /// the share's running total (`sharedSoFar`) would pass the per-share limit.
    public static func checkRoom(for bytes: Int, sharedSoFar: Int) throws {
        guard bytes <= maxFileBytes, sharedSoFar + bytes <= maxShareBytes else { throw InboxError.tooLarge }
    }

    /// How many bytes the next file may have: the per-file limit, or what is left of the share's.
    public static func room(sharedSoFar: Int) -> Int {
        max(0, min(maxFileBytes, maxShareBytes - sharedSoFar))
    }

    /// How much of a file is read at a time while copying or fingerprinting it.
    static let chunkLength = 1 << 20

    /// Copies `source` to `target` a piece at a time, so a large file never sits in memory
    /// whole (a share extension has little memory), and stops with `tooLarge` once it passes
    /// `limit` bytes. A size the file states is checked before anything is read, so a large
    /// file in iCloud isn't downloaded only to be refused. A share stopped with „Renunță”
    /// (`stop`) stops it between two pieces with `CancellationError`. Nothing is left at
    /// `target` when it fails. Returns the bytes copied.
    @discardableResult
    public static func copyStreaming(from source: URL, to target: URL, limit: Int, stop: ShareCancellation? = nil) throws -> Int {
        try stop?.check()
        if let stated = statedSize(of: source), stated > limit {
            throw InboxError.tooLarge
        }
        let input = try FileHandle(forReadingFrom: source)
        defer { try? input.close() }
        guard FileManager.default.createFile(atPath: target.path(percentEncoded: false), contents: nil, attributes: protection) else {
            throw CocoaError(.fileWriteUnknown)
        }
        do {
            let output = try FileHandle(forWritingTo: target)
            defer { try? output.close() }
            var total = 0
            while true {
                try stop?.check()
                let chunk = try autoreleasepool { try input.read(upToCount: chunkLength) }
                guard let chunk, !chunk.isEmpty else { break }
                total += chunk.count
                guard total <= limit else { throw InboxError.tooLarge }
                try output.write(contentsOf: chunk)
            }
            try output.synchronize()
            return total
        } catch {
            try? FileManager.default.removeItem(at: target)
            throw error
        }
    }

    /// The size of a file where it lives, known before anything of it is brought down: read with
    /// coordinated reading of what is there at once (its metadata, never its contents), which a
    /// file still in iCloud or another cloud service answers without downloading. Nil when it
    /// states none. It may wait for the file's owner, so it never runs on the main thread;
    /// „Renunță” (`stop`) ends the wait.
    static func sizeBeforeDownloading(_ source: URL, stop: ShareCancellation? = nil) -> Int? {
        var size: Int?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        stop?.onStop { coordinator.cancel() }
        coordinator.coordinate(readingItemAt: source, options: .immediatelyAvailableMetadataOnly, error: nil) { readable in
            size = (try? readable.promisedItemResourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? statedSize(of: readable)
        }
        return size
    }

    /// Copies a file where it lives (in Files, iCloud Drive or another app's storage) with
    /// coordinated reading (`NSFileCoordinator`), which first brings down a file whose
    /// contents are still in the cloud, then streams it (`copyStreaming`). A file too large is
    /// refused before it is downloaded (`sizeBeforeDownloading`). It waits while the file downloads,
    /// so it never runs on the main thread; „Renunță” (`stop`) ends the wait.
    @discardableResult
    public static func coordinatedCopy(of source: URL, to target: URL, limit: Int, stop: ShareCancellation? = nil) throws -> Int {
        try stop?.check()
        if let size = sizeBeforeDownloading(source, stop: stop), size > limit {
            throw InboxError.tooLarge
        }
        var coordination: NSError?
        var copied: Result<Int, any Error> = .failure(CocoaError(.fileReadUnknown))
        let coordinator = NSFileCoordinator(filePresenter: nil)
        stop?.onStop { coordinator.cancel() }
        coordinator.coordinate(readingItemAt: source, options: [], error: &coordination) { readable in
            copied = Result { try copyStreaming(from: readable, to: target, limit: limit, stop: stop) }
        }
        try stop?.check()
        if let coordination { throw coordination }
        return try copied.get()
    }

    /// The size a file states without being read: its own, or for a file still in iCloud the
    /// size it will have once down. Nil when it states none.
    static func statedSize(of url: URL) -> Int? {
        let values = try? url.resourceValues(forKeys: [.fileSizeKey, .totalFileSizeKey])
        return values?.fileSize ?? values?.totalFileSize
    }

    /// Whether a file's contents are still only in iCloud, not on the phone.
    public static func isWaitingInCloud(_ url: URL) -> Bool {
        guard let values = try? url.resourceValues(forKeys: [.isUbiquitousItemKey, .ubiquitousItemDownloadingStatusKey]),
              values.isUbiquitousItem == true else { return false }
        return values.ubiquitousItemDownloadingStatus == .notDownloaded
    }

    /// The size of a staged file, for the share's running total.
    public static func byteCount(of name: String, in staging: URL) -> Int {
        (try? staging.appending(path: name).resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
    }

    /// A private folder to copy incoming files into before they are committed.
    /// Half-copied items are never visible to the app.
    public func makeStagingFolder() throws -> URL {
        let folder = directory.appending(path: Self.stagingPrefix + UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: Self.protection)
        return folder
    }

    /// Copies a file into a staging folder under a safe name, a piece at a time
    /// (`copyStreaming`). Returns the name used.
    @discardableResult
    public func stage(copyOf source: URL, into staging: URL, index: Int, sharedSoFar: Int = 0) throws -> String {
        let name = Self.safeName(index: index, extension: source.pathExtension)
        try Self.copyStreaming(from: source, to: staging.appending(path: name), limit: Self.room(sharedSoFar: sharedSoFar))
        return name
    }

    /// Moves a file the share already received (`ShareReceiving`) into a staging folder under
    /// a safe name. Both are in the inbox, so nothing is copied again. Returns the name used.
    @discardableResult
    public func stage(received file: URL, into staging: URL, index: Int) throws -> String {
        let name = Self.safeName(index: index, extension: file.pathExtension)
        try FileManager.default.moveItem(at: file, to: staging.appending(path: name))
        return name
    }

    /// What a file the share received is, once it is in the inbox: what its sender declared
    /// (`declared`), else its first bytes, else the type its name or link gave (`hint`). A file
    /// known by its bytes takes that type's extension, so the app reads it as what it is.
    /// Returns nil, and removes the file, when it is nothing the inbox takes.
    public func settle(received file: URL, declared: IncomingKind?, hint: UTType?) -> (file: URL, kind: IncomingKind)? {
        if let declared { return (file, declared) }
        let sniffed = Self.header(of: file).flatMap(Self.type(sniffing:))
        guard let type = sniffed ?? hint, let kind = Self.kind(of: type) else {
            try? FileManager.default.removeItem(at: file)
            return nil
        }
        guard let sniffed, let ext = sniffed.preferredFilenameExtension,
              UTType(filenameExtension: file.pathExtension)?.conforms(to: sniffed) != true else { return (file, kind) }
        let renamed = file.deletingPathExtension().appendingPathExtension(ext)
        do {
            try FileManager.default.moveItem(at: file, to: renamed)
            return (renamed, kind)
        } catch {
            // Read by its payload in the app either way; only the extension stays as it was.
            return (file, kind)
        }
    }

    /// Writes bytes into a staging folder. Returns the name used.
    @discardableResult
    public func stage(data: Data, fileExtension: String, into staging: URL, index: Int, sharedSoFar: Int = 0) throws -> String {
        try Self.checkRoom(for: data.count, sharedSoFar: sharedSoFar)
        let name = Self.safeName(index: index, extension: fileExtension)
        try data.write(to: staging.appending(path: name), options: [.atomic, .completeFileProtection])
        return name
    }

    /// Makes a staged folder visible as an inbox item, in one rename. A capture of the app's own
    /// (`capture`) names its item (`id`), so the same capture with more pages takes its place.
    @discardableResult
    public func commit(staging: URL, payload: InboxItem.Payload, files: [String], originalName: String?, receivedAt: Date = Date(), now: Date = Date(),
                       id: UUID = UUID(), capture: InboxItem.Capture? = nil) throws -> InboxItem {
        guard !files.isEmpty else {
            try? FileManager.default.removeItem(at: staging)
            throw InboxError.nothingToSave
        }
        let item = InboxItem(
            id: id,
            receivedAt: receivedAt,
            payload: payload,
            files: files,
            originalName: originalName,
            isPractice: capture == nil && isExpectedPractice(staging: staging, files: files, now: now),
            capture: capture
        )
        let manifest = try Self.encoder.encode(item)
        try manifest.write(to: staging.appending(path: Self.manifestName), options: [.atomic, .completeFileProtection])
        let final = folder(for: item.id)
        if capture != nil { try remove(item.id) }
        try FileManager.default.moveItem(at: staging, to: final)
        Self.protect(final)
        return item
    }

    /// Writes again what the app keeps of a capture of its own (its place changed); the files stay.
    @discardableResult
    public func keep(_ capture: InboxItem.Capture, for item: InboxItem) throws -> InboxItem {
        var item = item
        item.capture = capture
        try Self.encoder.encode(item).write(to: folder(for: item.id).appending(path: Self.manifestName), options: [.atomic, .completeFileProtection])
        return item
    }

    /// Removes a staging folder that was never committed.
    public func discard(staging: URL) {
        try? FileManager.default.removeItem(at: staging)
    }

    // MARK: Practice

    private struct PracticeMarker: Codable {
        var sha256: String
        var expiresAt: Date
    }

    /// The app calls this with the practice invoice before it shows the share
    /// sheet. Whatever the sending app calls the file, the item that brings these
    /// exact bytes back within the hour is the practice.
    public func expectPractice(fileAt url: URL, now: Date = Date()) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: Self.protection)
        guard let fingerprint = Self.fingerprint(ofFileAt: url) else { throw CocoaError(.fileReadUnknown) }
        let marker = PracticeMarker(sha256: fingerprint, expiresAt: now.addingTimeInterval(Self.practiceWindow))
        try Self.encoder.encode(marker).write(to: directory.appending(path: Self.practiceMarkerName), options: [.atomic, .completeFileProtection])
    }

    /// Whether one of the staged files is the practice invoice the app is waiting for.
    func isExpectedPractice(staging: URL, files: [String], now: Date) -> Bool {
        guard let data = try? Data(contentsOf: directory.appending(path: Self.practiceMarkerName)),
              let marker = try? Self.decoder.decode(PracticeMarker.self, from: data),
              marker.expiresAt > now else { return false }
        return files.contains { name in
            Self.fingerprint(ofFileAt: staging.appending(path: name)) == marker.sha256
        }
    }

    static func fingerprint(of data: Data) -> String {
        hex(SHA256.hash(data: data))
    }

    /// A file's fingerprint, read a piece at a time so a large one never sits in memory
    /// whole. Nil when it can't be read.
    static func fingerprint(ofFileAt url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            let chunk: Data?
            do {
                chunk = try autoreleasepool { try handle.read(upToCount: chunkLength) }
            } catch {
                return nil
            }
            // No more to read: nil (or nothing) at the end of the file.
            guard let chunk, !chunk.isEmpty else { break }
            hasher.update(data: chunk)
        }
        return hex(hasher.finalize())
    }

    private static func hex(_ digest: SHA256.Digest) -> String {
        let hex = Array("0123456789abcdef")
        return digest.map { byte in "\(hex[Int(byte >> 4)])\(hex[Int(byte & 0x0f)])" }.joined()
    }

    // MARK: Reading (app)

    /// What the inbox holds.
    public struct Contents: Sendable, Equatable {
        /// Items waiting for review, in De verificat's order (`InboxItem.comesFirst`).
        public var items: [InboxItem] = []
        /// Items that couldn't be opened, newest first.
        public var unreadable: [UnreadableInboxItem] = []
    }

    /// Every committed item, in De verificat's order (`InboxItem.comesFirst`). A folder that can't be read (a damaged
    /// manifest, a missing file, a newer format) is moved aside the first time it
    /// is seen and listed under `unreadable`, so it is never skipped silently. One that can't
    /// be read just now (the phone is locked) is left as it is, for a later read.
    ///
    /// The app reads the inbox here, so this is where a manifest an earlier version wrote is
    /// tidied, once: a name it kept whole is written again masked (`maskStoredName`), and the
    /// staging no share owns any more goes (`removeAbandonedStaging`).
    public func contents(now: Date = Date()) -> Contents {
        // What a share ended mid-copy left behind goes as the app reads the inbox.
        removeAbandonedStaging(now: now)
        var items: [InboxItem] = []
        for name in (try? folderNames()) ?? [] {
            switch read(named: name) {
            case .item(let item):
                maskStoredName(of: item)
                items.append(item)
            case .damaged:
                setAside(name, now: now)
            case .notNow:
                continue
            }
        }
        return Contents(items: items.sorted(by: InboxItem.comesFirst), unreadable: unreadable())
    }

    /// Every committed item, in De verificat's order (`contents()`).
    public func items() -> [InboxItem] {
        contents().items
    }

    /// The items waiting now, in the same order, read without changing anything: an item that
    /// can't be opened is left where it is for the app to set aside. For the share
    /// extension's notice and the app's coordinator, which only look. Nil when what waits
    /// can't be told just now (the phone is locked, and its files with it): never read as
    /// nothing waiting, so the share's notice stays until it can be told (`InboxNotice.follow`).
    public func waitingItems() -> [InboxItem]? {
        guard let names = try? folderNames() else { return nil }
        var items: [InboxItem] = []
        for name in names {
            switch read(named: name) {
            case .item(let item): items.append(item)
            case .damaged: continue
            case .notNow: return nil
            }
        }
        return items.sorted(by: InboxItem.comesFirst)
    }

    /// Posted in the app's own process whenever what waits in the inbox changes (an item
    /// arrived, was filed or dismissed), so the coordinator can follow the inbox notice.
    public static let didChangeNotification = Notification.Name("ShareInbox.didChange")

    /// One committed folder, read: its item, a folder that can't be opened, or one that can't
    /// be read just now.
    private enum FolderRead {
        case item(InboxItem)
        case damaged
        /// The phone is locked and the manifest with it: nothing is known about it yet.
        case notNow
    }

    /// The committed folders' names; throws only when the inbox can't be read just now. An
    /// inbox not made yet holds nothing.
    private func folderNames() throws -> [String] {
        do {
            return try FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false)).filter { !$0.hasPrefix(".") }
        } catch let error as CocoaError where Self.isNotNow(error) {
            throw error
        } catch {
            return []
        }
    }

    /// Whether a read failed only because the file can't be read now (the phone's files are
    /// locked), not because it is missing or damaged.
    private static func isNotNow(_ error: CocoaError) -> Bool {
        error.code == .fileReadNoPermission
    }

    private func read(named name: String) -> FolderRead {
        let folder = directory.appending(path: name, directoryHint: .isDirectory)
        let data: Data
        do {
            data = try Data(contentsOf: folder.appending(path: Self.manifestName))
        } catch let error as CocoaError where Self.isNotNow(error) {
            return .notNow
        } catch {
            return .damaged
        }
        guard let item = try? Self.decoder.decode(InboxItem.self, from: data),
              item.version <= InboxItem.currentVersion,
              folder.lastPathComponent == item.id.uuidString.lowercased(),
              !item.files.isEmpty,
              item.files.allSatisfy({ FileManager.default.fileExists(atPath: folder.appending(path: $0).path(percentEncoded: false)) })
        else { return .damaged }
        return .item(item)
    }

    /// The name a manifest keeps on disk, as written.
    private struct StoredName: Decodable {
        let originalName: String?
    }

    /// A manifest written before the share extension masked names may keep a card number in the
    /// shared file's name until the item is filed or dismissed. Read, the item is masked by the
    /// shared rule (`InboxItem.originalName`); when the name on disk differs, the manifest is
    /// written again with it, once: the next read finds them the same. Its version and everything
    /// else stay as they were. Only the app does this; the share extension never needs to.
    func maskStoredName(of item: InboxItem) {
        let url = folder(for: item.id).appending(path: Self.manifestName)
        guard let data = try? Data(contentsOf: url),
              let stored = try? Self.decoder.decode(StoredName.self, from: data),
              stored.originalName != item.originalName,
              let rewritten = try? Self.encoder.encode(item) else { return }
        // Can't write it now (the phone is locked): the next read tries again.
        try? rewritten.write(to: url, options: [.atomic, .completeFileProtection])
    }

    private var asideFolder: URL {
        directory.appending(path: Self.asideFolderName, directoryHint: .isDirectory)
    }

    private func setAside(_ name: String, now: Date) {
        let fileManager = FileManager.default
        try? fileManager.createDirectory(at: asideFolder, withIntermediateDirectories: true, attributes: Self.protection)
        let target = asideFolder.appending(path: name)
        if fileManager.fileExists(atPath: target.path(percentEncoded: false)) { try? fileManager.removeItem(at: target) }
        do {
            try fileManager.moveItem(at: directory.appending(path: name), to: target)
            try? fileManager.setAttributes([.modificationDate: now], ofItemAtPath: target.path(percentEncoded: false))
        } catch {
            // Can't move it: it stays where it is and is tried again next time.
        }
    }

    /// Items set aside because they couldn't be opened, newest first.
    public func unreadable() -> [UnreadableInboxItem] {
        let fileManager = FileManager.default
        let names = (try? fileManager.contentsOfDirectory(atPath: asideFolder.path(percentEncoded: false))) ?? []
        return names.filter { !$0.hasPrefix(".") }.map { name in
            let date = (try? fileManager.attributesOfItem(atPath: asideFolder.appending(path: name).path(percentEncoded: false))[.modificationDate]) as? Date
            return UnreadableInboxItem(id: name, setAsideAt: date ?? .distantPast)
        }
        .sorted { $0.setAsideAt > $1.setAsideAt }
    }

    /// Removes an item that couldn't be opened. Removing a missing one is fine.
    public func removeUnreadable(_ id: String) throws {
        guard !id.isEmpty, !id.contains("/"), !id.hasPrefix(".") else { return }
        let target = asideFolder.appending(path: id)
        guard FileManager.default.fileExists(atPath: target.path(percentEncoded: false)) else { return }
        try FileManager.default.removeItem(at: target)
    }

    /// The item's files in page order.
    public func fileURLs(of item: InboxItem) -> [URL] {
        item.files.map { folder(for: item.id).appending(path: $0) }
    }

    // MARK: Previews (app)

    static let previewName = "preview.json"
    static let thumbnailName = "thumbnail.jpg"

    /// What the app learned about an item, or nil when it hasn't read it yet (or the
    /// preview can't be used and should be made again).
    public func preview(of item: InboxItem) -> InboxPreview? {
        guard let data = try? Data(contentsOf: folder(for: item.id).appending(path: Self.previewName)),
              let preview = try? Self.decoder.decode(InboxPreview.self, from: data),
              preview.version <= InboxPreview.currentVersion else { return nil }
        return preview
    }

    /// Keeps what the app learned about an item beside it, with its first-page picture.
    /// Does nothing for an item that has already left.
    public func savePreview(_ preview: InboxPreview, thumbnail: Data?, for item: InboxItem) throws {
        let folder = folder(for: item.id)
        guard FileManager.default.fileExists(atPath: folder.path(percentEncoded: false)) else { return }
        var preview = preview
        if let thumbnail {
            try thumbnail.write(to: folder.appending(path: Self.thumbnailName), options: [.atomic, .completeFileProtection])
        }
        preview.hasThumbnail = thumbnail != nil
        try Self.encoder.encode(preview).write(to: folder.appending(path: Self.previewName), options: [.atomic, .completeFileProtection])
    }

    /// The item's first-page picture, when the app kept one.
    public func thumbnailURL(of item: InboxItem) -> URL? {
        let url = folder(for: item.id).appending(path: Self.thumbnailName)
        return FileManager.default.fileExists(atPath: url.path(percentEncoded: false)) ? url : nil
    }

    /// Removes an item once it was filed or dismissed. Removing a missing item is fine.
    public func remove(_ id: UUID) throws {
        let target = folder(for: id)
        guard FileManager.default.fileExists(atPath: target.path(percentEncoded: false)) else { return }
        try FileManager.default.removeItem(at: target)
    }

    /// The longest a share runs: it copies at most `maxShareBytes`, and the system ends a share
    /// extension long before this. A staging folder no share touched for longer belongs to none.
    public static let longestShare: TimeInterval = 3600

    /// Removes the staging folders no share owns any more: those a share extension ended
    /// mid-copy left behind (the system stopped it, the phone restarted). Only a folder untouched
    /// for longer than a share can take (`longestShare`, from the later of when it was made and
    /// when a file last went in), so a share running at the same moment keeps its own. Run by
    /// every share as it starts, by the app at launch, and whenever the app reads the inbox
    /// (`contents`). A folder that can't be looked at just now is left for the next time.
    public func removeAbandonedStaging(now: Date = Date()) {
        let fileManager = FileManager.default
        let names = (try? fileManager.contentsOfDirectory(atPath: directory.path(percentEncoded: false))) ?? []
        for name in names where name.hasPrefix(Self.stagingPrefix) {
            let url = directory.appending(path: name)
            guard let attributes = try? fileManager.attributesOfItem(atPath: url.path(percentEncoded: false)) else { continue }
            let touched = [attributes[.creationDate], attributes[.modificationDate]].compactMap { $0 as? Date }.max()
            if let touched, now.timeIntervalSince(touched) > Self.longestShare {
                try? fileManager.removeItem(at: url)
            }
        }
    }

    // MARK: Private

    func folder(for id: UUID) -> URL {
        directory.appending(path: id.uuidString.lowercased(), directoryHint: .isDirectory)
    }

    /// Names are ours, never the sender's, so nothing odd ends up in a path.
    static func safeName(index: Int, extension ext: String) -> String {
        let cleaned = ext.lowercased().filter { $0.isLetter || $0.isNumber }.prefix(5)
        return "file-\(index + 1)" + (cleaned.isEmpty ? "" : ".\(cleaned)")
    }

    static var protection: [FileAttributeKey: Any] {
        #if os(iOS)
        return [.protectionKey: FileProtectionType.complete]
        #else
        return [:]
        #endif
    }

    static func protect(_ url: URL) {
        #if os(iOS)
        try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: url.path(percentEncoded: false))
        #endif
    }

    static var encoder: JSONEncoder { MachineText.jsonEncoder() }

    static var decoder: JSONDecoder { MachineText.jsonDecoder() }
}
