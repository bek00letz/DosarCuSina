import CryptoKit
import Foundation

/// An id worked out from a name: the same space and parts give the same id on every device, so
/// what two devices make by the same rule is one record (`RecordsMeet` joins the copies). A
/// name-based UUID in version 5's layout, from SHA-256. A capture lesson's id
/// (`CaptureLesson.id`) and the extinguisher a repair adds to a car (`KitAndExtinguisherStep`)
/// are made this way.
enum NameBasedID {
    /// The id of `parts` within `space`, each joined by the unit separator.
    static func make(_ space: String, _ parts: [String]) -> UUID {
        let name = ([space] + parts).joined(separator: "\u{1F}")
        var bytes = Array(SHA256.hash(data: Data(name.utf8)).prefix(16))
        bytes[6] = (bytes[6] & 0x0F) | 0x50
        bytes[8] = (bytes[8] & 0x3F) | 0x80
        return UUID(uuid: (bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
                           bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15]))
    }
}
