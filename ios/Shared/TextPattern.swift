import Foundation
import Synchronization

/// Small wrapper over `NSRegularExpression` that returns capture groups as strings. A pattern is
/// made once and kept, however many texts it is run on, as the Android app's `TextPattern` does.
enum TextPattern {
    struct Match {
        let groups: [String?]
        let range: Range<String.Index>
        subscript(_ index: Int) -> String? { index < groups.count ? groups[index] : nil }
    }

    private struct Key: Hashable {
        let pattern: String
        let caseInsensitive: Bool
    }

    private static let kept = Mutex<[Key: NSRegularExpression]>([:])

    #if DEBUG
    /// Told of every pattern made while it is set: how the tests pin that a rule run on many texts
    /// makes its patterns once.
    @TaskLocal static var whenMade: (@Sendable (String) -> Void)?
    #endif

    /// Makes `pattern`: the one place a text pattern is compiled, which takes far longer than
    /// running it. Whoever makes one to use on many texts keeps it.
    static func make(_ pattern: String, options: NSRegularExpression.Options = []) -> NSRegularExpression? {
        #if DEBUG
        whenMade?(pattern)
        #endif
        return try? NSRegularExpression(pattern: pattern, options: options)
    }

    private static func regex(_ pattern: String, caseInsensitive: Bool) -> NSRegularExpression? {
        let key = Key(pattern: pattern, caseInsensitive: caseInsensitive)
        if let made = kept.withLock({ $0[key] }) { return made }
        guard let made = make(pattern, options: caseInsensitive ? [.caseInsensitive] : []) else { return nil }
        kept.withLock { $0[key] = made }
        return made
    }

    static func matches(_ pattern: String, in text: String, caseInsensitive: Bool = true) -> [Match] {
        guard let regex = regex(pattern, caseInsensitive: caseInsensitive) else {
            assertionFailure("Invalid pattern: \(pattern)")
            return []
        }
        let nsRange = NSRange(text.startIndex..., in: text)
        return regex.matches(in: text, range: nsRange).compactMap { result in
            guard let whole = Range(result.range, in: text) else { return nil }
            let groups = (0..<result.numberOfRanges).map { index -> String? in
                guard let range = Range(result.range(at: index), in: text) else { return nil }
                return String(text[range])
            }
            return Match(groups: groups, range: whole)
        }
    }

    static func first(_ pattern: String, in text: String, caseInsensitive: Bool = true) -> Match? {
        matches(pattern, in: text, caseInsensitive: caseInsensitive).first
    }
}
