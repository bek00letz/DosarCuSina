import CommonCrypto
import CryptoKit
import Foundation

/// A password-protected `.dosar`: the plain archive, encrypted with a key made
/// from the person's password. Nothing of the household can be read without it,
/// and the password itself is never stored anywhere.
///
/// The layout, as `shared/schemas/dosar-v3.md` describes it (integers big-endian):
///
///     header  "DOSARENC" (8 bytes) · version 1 (1 byte) · key derivation 1 = PBKDF2-HMAC-SHA256 (1 byte)
///             · iterations (4 bytes) · salt (16 bytes) · chunk size (4 bytes) · nonce prefix (8 bytes)
///     body    the plain archive in chunks of `chunk size` bytes (the last one may be shorter), each
///             encrypted with AES-256-GCM and followed by its 16-byte tag
///
/// Chunk `i` uses the nonce `prefix ‖ i` (4 bytes) and authenticates the whole
/// header plus one byte, 1 for the last chunk and 0 for the others, so chunks
/// can't be reordered, dropped or cut off without the archive refusing to open.
///
/// A reader tells its failures apart by one rule, the same in the Android app
/// (`shared/test-vectors/archive/password-refusals.tsv`): the password first, by the
/// archive's first four bytes, which are always a ZIP's local header (`passwordOpens`);
/// then whether the file is whole, by its last chunk; then each chunk as it is read.
///
/// Both sides stream: `EncryptingSink` seals a chunk as soon as the next byte shows it
/// isn't the last, and `DecryptingSource` opens only the chunks a read needs, so neither
/// holds more than a chunk or two, whatever the archive's size.
public enum ArchiveEncryption {
    public static let magic = Data("DOSARENC".utf8)
    static let version: UInt8 = 1
    static let pbkdf2SHA256: UInt8 = 1
    /// Slow enough to make guessing expensive, quick enough on a phone (well under a second).
    public static let defaultIterations: UInt32 = 600_000
    /// The rounds a protected archive may ask for, written and read alike. Every protected
    /// archive this app has made used `defaultIterations`; the range leaves room for one step
    /// up, and keeps every try of a password about as quick as the app's own.
    public static let acceptedIterations: ClosedRange<UInt32> = 1...1_000_000
    public static let defaultChunkSize = 1 << 20
    /// The chunk sizes written and read: a reader never holds more than two chunks.
    public static let acceptedChunkSizes: ClosedRange<Int> = 1...(16 << 20)
    static let saltSize = 16
    static let noncePrefixSize = 8
    static let tagSize = 16
    static let headerSize = magic.count + 1 + 1 + 4 + saltSize + 4 + noncePrefixSize
    /// The most chunks one archive has: a chunk's place is four bytes of its nonce.
    static let maxChunks = Int(UInt32.max) + 1

    /// Passwords shorter than this are refused when exporting.
    public static let minimumPasswordLength = 8

    public enum Failure: Error, Equatable {
        /// The password doesn't open this archive (or its very first bytes were changed, which
        /// can't be told from it).
        case wrongPassword
        /// The password is right, or nothing was there to check it on, but the file stops before
        /// its end (or was changed at its end, which reads the same): it didn't arrive whole.
        case incomplete
        /// The password is right and the file is whole, but a chunk was changed after it was made.
        case changed
        /// The file says it is protected but its header can't be read as such.
        case damaged
    }

    /// The bytes every plain archive starts with: a ZIP's local file header, which both apps'
    /// writers put first.
    static let plainStart = Data([0x50, 0x4B, 0x03, 0x04])

    /// Whether the source is a password-protected archive.
    public static func isEncrypted(_ source: ArchiveByteSource) -> Bool {
        guard source.size >= magic.count, let start = try? source.read(at: 0, count: magic.count) else { return false }
        return start == magic
    }

    // MARK: Writing

    /// Seals what it is given in chunks and passes them on. Call `finish()` once, after the
    /// last byte: it seals the last chunk, which may be shorter or even empty.
    public final class EncryptingSink: ArchiveByteSink {
        private let inner: ArchiveByteSink
        private let key: SymmetricKey
        private let header: Data
        private let prefix: Data
        private let chunkSize: Int
        private var pending = Data()
        private var index = 0
        private var finished = false

        public init(_ inner: ArchiveByteSink, password: String, iterations: UInt32 = defaultIterations, chunkSize: Int = defaultChunkSize) throws {
            precondition(acceptedIterations.contains(iterations), "Write only rounds a reader accepts.")
            precondition(acceptedChunkSizes.contains(chunkSize), "Write only chunk sizes a reader accepts.")
            self.inner = inner
            self.chunkSize = chunkSize
            let salt = randomBytes(saltSize)
            prefix = randomBytes(noncePrefixSize)
            var header = magic
            header.append(version)
            header.append(pbkdf2SHA256)
            header.appendUInt32BE(iterations)
            header.append(salt)
            header.appendUInt32BE(UInt32(chunkSize))
            header.append(prefix)
            self.header = header
            key = try deriveKey(password: password, salt: salt, iterations: iterations)
            try inner.write(header)
        }

        public func write(_ data: Data) throws {
            precondition(!finished, "Nothing is written after the last chunk.")
            pending.append(data)
            // A chunk is sealed once a byte after it arrives: then it can't be the last one.
            var consumed = 0
            while pending.count - consumed > chunkSize {
                let start = pending.startIndex + consumed
                try seal(pending[start..<(start + chunkSize)], isLast: false)
                consumed += chunkSize
            }
            if consumed > 0 { pending = Data(pending.dropFirst(consumed)) }
        }

        public func finish() throws {
            precondition(!finished, "An archive is finished once.")
            finished = true
            try seal(pending, isLast: true)
            pending = Data()
        }

        private func seal(_ chunk: Data, isLast: Bool) throws {
            // More chunks than a nonce can count: more than one protected archive holds.
            guard index < maxChunks else { throw DosarZipEngine.ZipError.tooLargeToWrite }
            let box = try AES.GCM.seal(chunk, using: key, nonce: try nonce(prefix: prefix, index: index), authenticating: header + [isLast ? 1 : 0])
            index += 1
            try inner.write(box.ciphertext + box.tag)
        }
    }

    // MARK: Reading

    /// The plain archive inside a protected one, opened a chunk at a time where it is read.
    /// Opening checks the password on the archive's first bytes and then that the file is whole
    /// by its last chunk, so either fails at once; every chunk read afterwards is checked too,
    /// and its place: one changed or moved fails.
    public final class DecryptingSource: ArchiveByteSource {
        private let inner: ArchiveByteSource
        private let key: SymmetricKey
        private let header: Data
        private let prefix: Data
        private let chunkSize: Int
        private let chunkCount: Int
        private let body: Int
        /// The plain archive's size.
        public let size: Int
        /// The last two chunks opened, by index: a read across a chunk's end needs both.
        private var opened: [(index: Int, plain: Data)] = []

        public init(_ inner: ArchiveByteSource, password: String) throws {
            self.inner = inner
            guard inner.size >= magic.count, try inner.read(at: 0, count: magic.count) == magic else { throw Failure.damaged }
            // Protected, by its first bytes, but cut before its header ends.
            guard inner.size >= headerSize else { throw Failure.incomplete }
            let header = try inner.read(at: 0, count: headerSize)
            var cursor = header.startIndex + magic.count
            guard header[cursor] == version, header[cursor + 1] == pbkdf2SHA256 else { throw Failure.damaged }
            cursor += 2
            let iterations = header.readUInt32BE(at: cursor - header.startIndex)
            cursor += 4
            let salt = header.subdata(in: cursor..<(cursor + saltSize))
            cursor += saltSize
            let chunkSize = Int(header.readUInt32BE(at: cursor - header.startIndex))
            cursor += 4
            prefix = header.subdata(in: cursor..<(cursor + noncePrefixSize))
            guard acceptedIterations.contains(iterations), acceptedChunkSizes.contains(chunkSize) else { throw Failure.damaged }
            self.header = header
            self.chunkSize = chunkSize

            body = inner.size - headerSize
            let sealedChunk = chunkSize + tagSize
            chunkCount = (body + sealedChunk - 1) / sealedChunk
            // More chunks than a nonce can count: larger than any protected archive can be.
            guard chunkCount <= maxChunks else { throw DosarZipEngine.ZipError.sizeLimitExceeded }
            // The archive's first bytes that its first chunk holds: all four but in the tiniest chunks.
            let checked = min(plainStart.count, chunkSize)
            // Cut before anything of the archive inside it.
            guard body >= checked else { throw Failure.incomplete }
            key = try deriveKey(password: password, salt: salt, iterations: iterations)
            // The password first, whatever else is wrong with the file.
            guard try passwordOpens(start: inner.read(at: headerSize, count: checked), key: key, prefix: prefix) else {
                throw Failure.wrongPassword
            }
            // A last chunk shorter than its tag is a chunk cut off.
            guard body - (chunkCount - 1) * sealedChunk >= tagSize else { throw Failure.incomplete }
            size = body - chunkCount * tagSize
            // Whole only if its last chunk says it is the last.
            do {
                _ = try chunk(chunkCount - 1)
            } catch Failure.changed {
                throw Failure.incomplete
            }
        }

        public func read(at offset: Int, count: Int) throws -> Data {
            guard offset >= 0, count >= 0, count <= size - offset else { throw DosarZipEngine.ZipError.invalidZipArchive }
            var result = Data(capacity: count)
            var position = offset
            while position < offset + count {
                let index = position / chunkSize
                let plain = try chunk(index)
                let from = position - index * chunkSize
                let take = min(plain.count - from, offset + count - position)
                guard take > 0 else { throw Failure.damaged }
                result.append(plain[(plain.startIndex + from)..<(plain.startIndex + from + take)])
                position += take
            }
            return result
        }

        private func chunk(_ index: Int) throws -> Data {
            if let hit = opened.first(where: { $0.index == index }) { return hit.plain }
            let sealedChunk = chunkSize + tagSize
            let start = headerSize + index * sealedChunk
            let length = min(sealedChunk, body - index * sealedChunk)
            let sealed = try inner.read(at: start, count: length)
            let plain: Data
            do {
                let box = try AES.GCM.SealedBox(
                    nonce: try nonce(prefix: prefix, index: index),
                    ciphertext: sealed.prefix(length - tagSize),
                    tag: sealed.suffix(tagSize)
                )
                plain = try AES.GCM.open(box, using: key, authenticating: header + [index == chunkCount - 1 ? 1 : 0])
            } catch {
                // The password opened the archive's first bytes: this chunk was changed or moved.
                throw Failure.changed
            }
            opened.append((index, plain))
            if opened.count > 2 { opened.removeFirst() }
            return plain
        }
    }

    // MARK: Pieces

    static func deriveKey(password: String, salt: Data, iterations: UInt32) throws -> SymmetricKey {
        let passwordBytes = Array(password.precomposedStringWithCanonicalMapping.utf8)
        var derived = [UInt8](repeating: 0, count: 32)
        let status = salt.withUnsafeBytes { saltBuffer in
            CCKeyDerivationPBKDF(
                CCPBKDFAlgorithm(kCCPBKDF2),
                passwordBytes.map { CChar(bitPattern: $0) }, passwordBytes.count,
                saltBuffer.bindMemory(to: UInt8.self).baseAddress, salt.count,
                CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), iterations,
                &derived, derived.count
            )
        }
        guard status == kCCSuccess else { throw Failure.damaged }
        return SymmetricKey(data: derived)
    }

    /// Whether the key opens the archive: the first bytes of its first chunk, decrypted with the
    /// keystream AES-GCM encrypts them with (AES in counter mode, from the counter block
    /// `prefix ‖ 0 ‖ 2` of a 12-byte nonce), are a ZIP's local header. Checked before any tag, so a
    /// file cut short, whose last chunk can't be checked, still tells a wrong password apart.
    static func passwordOpens(start: Data, key: SymmetricKey, prefix: Data) throws -> Bool {
        var counter = prefix
        counter.appendUInt32BE(0)
        counter.appendUInt32BE(2)
        var block = [UInt8](repeating: 0, count: 16)
        var written = 0
        let status = key.withUnsafeBytes { keyBuffer in
            counter.withUnsafeBytes { counterBuffer in
                CCCrypt(
                    CCOperation(kCCEncrypt), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionECBMode),
                    keyBuffer.baseAddress, keyBuffer.count, nil,
                    counterBuffer.baseAddress, counterBuffer.count,
                    &block, block.count, &written
                )
            }
        }
        guard status == kCCSuccess, written == block.count else { throw Failure.damaged }
        return zip(start, block).map { $0 ^ $1 }.elementsEqual(plainStart.prefix(start.count))
    }

    private static func nonce(prefix: Data, index: Int) throws -> AES.GCM.Nonce {
        guard let place = UInt32(exactly: index) else { throw Failure.damaged }
        var bytes = prefix
        bytes.appendUInt32BE(place)
        return try AES.GCM.Nonce(data: bytes)
    }

    private static func randomBytes(_ count: Int) -> Data {
        SymmetricKey(size: SymmetricKeySize(bitCount: count * 8)).withUnsafeBytes { Data($0) }
    }
}

private extension Data {
    mutating func appendUInt32BE(_ value: UInt32) {
        append(contentsOf: [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)])
    }

    func readUInt32BE(at offset: Int) -> UInt32 {
        let base = startIndex + offset
        return UInt32(self[base]) << 24 | UInt32(self[base + 1]) << 16 | UInt32(self[base + 2]) << 8 | UInt32(self[base + 3])
    }
}
