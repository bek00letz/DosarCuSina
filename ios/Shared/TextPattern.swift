import Foundation
import Synchronization

/// Small wrapper over `NSRegularExpression` that returns capture groups as strings. A pattern is
/// made once and kept, however many texts it is run on, as the Android app's `TextPattern` does:
/// the last `mostKept` used, so patterns made from words that change never pile up. Safe from any
/// thread: capture reads away from the main one.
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

    /// The patterns kept, each with when it was last used, counted in uses.
    private struct Kept {
        var patterns: [Key: (regex: NSRegularExpression, used: Int)] = [:]
        var uses = 0

        mutating func pattern(for key: Key) -> NSRegularExpression? {
            guard let regex = patterns[key]?.regex else { return nil }
            uses += 1
            patterns[key]?.used = uses
            return regex
        }

        mutating func keep(_ regex: NSRegularExpression, for key: Key) {
            uses += 1
            patterns[key] = (regex, uses)
            guard patterns.count > TextPattern.mostKept, let oldest = patterns.min(by: { $0.value.used < $1.value.used }) else { return }
            patterns[oldest.key] = nil
        }
    }

    /// How many patterns are kept: more than the app's own readers use.
    static let mostKept = 1_000
    private static let kept = Mutex(Kept())

    /// How many are kept now.
    static var keptCount: Int { kept.withLock { $0.patterns.count } }

    #if DEBUG
    /// Told of every pattern made while it is set: how the tests pin that a rule run on many texts
    /// makes its patterns once.
    @TaskLocal static var whenMade: (@Sendable (String) -> Void)?
    #endif

    /// Makes `pattern`: the one place a text pattern is compiled, which takes far longer than
    /// running it. It isn't kept here: whoever makes one to use on many texts keeps it for as long
    /// as it needs it (`RomanianText.Keyword`, also made of the household's own words).
    static func make(_ pattern: String, options: NSRegularExpression.Options = []) -> NSRegularExpression? {
        #if DEBUG
        whenMade?(pattern)
        #endif
        return try? NSRegularExpression(pattern: pattern, options: options)
    }

    private static func regex(_ pattern: String, caseInsensitive: Bool) -> NSRegularExpression? {
        let key = Key(pattern: pattern, caseInsensitive: caseInsensitive)
        if let made = kept.withLock({ $0.pattern(for: key) }) { return made }
        guard let made = make(pattern, options: caseInsensitive ? [.caseInsensitive] : []) else { return nil }
        kept.withLock { $0.keep(made, for: key) }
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
