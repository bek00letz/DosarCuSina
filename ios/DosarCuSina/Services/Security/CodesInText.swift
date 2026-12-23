import Foundation

/// A code typed into ordinary text (a note, the value of a row under Date importante):
/// „Parola Wi-Fi: Soare2024”, „PIN card 1234”. The one rule that finds one, so it can be offered
/// to keep as a „Cod secret” row; written with its answers to
/// `shared/test-vectors/secret-rows/codes-in-text.json`, which the Android app reads.
///
/// A code needs two things side by side: a word that names one (`CodeWords`, the same words a
/// row's name is read by) and a value after it. „Schimbă parola” alone, or „parola expiră lunar”,
/// says nothing. Read line by line, in words apart by spaces:
///
/// 1. **The name** starts at a word that names a code („Parola”, „PIN-ul”, „Wi Fi” as two words),
///    with „cod” or „codul” just before it („Cod alarmă”). Further words that name a code go on
///    with it („Parola Wi-Fi”), and so do up to `mostWordsBetween` other words before the value
///    („Parola de la router”), joining words at its end („e”, „este”) left out of the name.
/// 2. **The value** is one word. After a separator (a word ending in „:” or „=”, or a „:”, „=”
///    or dash alone) it is the next word, even on the next line. Without one it has to look like a
///    code: at least `shortestBareValue` characters, with a digit, a symbol among letters or a
///    capital inside a word in small letters („Soare2024”, „SoareMare”), never a day („12.05.2024”),
///    a time („10:30”) or a year after „în” („parola schimbată în 2024”).
/// 3. **Nothing** when the name's line ends in a sentence („parola, …”, „parola.”), when more than
///    `mostWordsBetween` words come first, or when a word with a digit too short for a value
///    stands where it would be („de 3 luni”).
///
/// A word with „:” or „=” inside is two words there („PIN:1234”), unless digits stand on both
/// sides („10:30”). Quotes around the value and „,” „;” „.” „)” after it stay in the text.
///
/// The name never holds a digit, which may be part of a code: it ends before the first one
/// („PIN 2: 0000” is „PIN”), and a name that would hold the value finds nothing. A value an
/// identifier's name stands before is the identifier's („PIN și cod client: 12345678”), by the
/// names a subscription's codes are declared with (`SubscriptionCode`).
public enum CodesInText {
    /// A code found in a text.
    public struct Found: Hashable, Sendable {
        /// The row's name, in the text's own words („Parola Wi-Fi”), its first letter a capital.
        public let label: String
        /// The code as typed.
        public let value: String
        /// Where the code stands in the text it was found in.
        public let valueRange: Range<String.Index>
    }

    /// Words that may stand just before a code's word and belong to its name („Cod alarmă”).
    public static let leads = ["cod", "codul", "code"]
    /// Words that join a name to its value and are left out of the name („Parola e Soare2024”).
    public static let joiners = ["e", "este", "era", "is", "sunt"]
    /// Words before a year that make it a moment, not a code („în 2024”).
    public static let beforeAYear = ["in", "din", "anul", "since"]
    /// A word alone that parts a name from its value.
    public static let separators = [":", "=", "-", "–", "—"]
    /// Symbols that make a word among letters look like a code („Casa#1”, „soare!mare”).
    public static let valueSymbols = "!@#$%^&*_+?~"
    /// How many words other than a code's may stand between its word and the value.
    public static let mostWordsBetween = 3
    /// How long a value with no separator before it has to be: a PIN's four digits.
    public static let shortestBareValue = 4

    /// Every code in `text`, in order.
    public static func find(in text: String) -> [Found] {
        let tokens = Token.split(text)
        var found: [Found] = []
        var index = 0
        var free = 0
        while index < tokens.count {
            guard let name = nameStarting(at: index, in: tokens) else {
                index += 1
                continue
            }
            var first = name.lowerBound
            if first > free, first > 0, tokens[first - 1].line == tokens[first].line,
               leads.contains(RomanianText.compact(String(tokens[first - 1].text)).lowercased()) {
                first -= 1
            }
            guard let value = value(after: name, in: tokens),
                  !holdsAnIdentifiersName(tokens[first..<value.token]) else {
                index = name.upperBound
                continue
            }
            let code = String(text[value.range])
            let rowName = label(tokens[first..<value.nameEnd])
            // Never a name that holds the code: it is said where the code isn't hidden.
            if !RomanianText.compact(rowName).contains(RomanianText.compact(code)) {
                found.append(Found(label: rowName, value: code, valueRange: value.range))
            }
            index = value.token + 1
            free = index
        }
        return found
    }

    /// The tokens of a code's word at `index`: one, or two for a word written in two („Wi Fi”).
    private static func nameStarting(at index: Int, in tokens: [Token]) -> Range<Int>? {
        if CodeWords.namesACode(String(tokens[index].text)) { return index..<(index + 1) }
        let next = index + 1
        guard next < tokens.count, tokens[next].line == tokens[index].line,
              !CodeWords.namesACode(String(tokens[next].text)),
              CodeWords.namesACode("\(tokens[index].text) \(tokens[next].text)") else { return nil }
        return index..<(next + 1)
    }

    private struct Value {
        let token: Int
        let range: Range<String.Index>
        /// Where the name ends, the value's token or before.
        let nameEnd: Int
    }

    private static func value(after name: Range<Int>, in tokens: [Token]) -> Value? {
        var nameEnd = name.upperBound
        var separated = tokens[nameEnd - 1].endsInSeparator
        if !separated, tokens[nameEnd - 1].endsASentence { return nil }
        var between = 0
        var index = nameEnd
        while index < tokens.count {
            let token = tokens[index]
            if token.line != tokens[index - 1].line, !separated { return nil }
            if separated {
                guard let range = token.valueRange else { return nil }
                return Value(token: index, range: range, nameEnd: trimmingJoiners(nameEnd, tokens))
            }
            if separators.contains(String(token.text)) {
                separated = true
                index += 1
                continue
            }
            if CodeWords.namesACode(String(token.text)) {
                nameEnd = index + 1
            } else if let range = token.valueRange, looksLikeAValue(token, range, after: tokens[index - 1]) {
                return Value(token: index, range: range, nameEnd: trimmingJoiners(nameEnd, tokens))
            } else {
                between += 1
                guard between <= mostWordsBetween else { return nil }
                nameEnd = index + 1
            }
            separated = token.endsInSeparator
            if !separated, token.endsASentence { return nil }
            index += 1
        }
        return nil
    }

    /// Whether an identifier's name stands between a code's word and the value, so the value is
    /// the identifier's („PIN și cod client: 12345678”): the names of a subscription's codes, as
    /// they are declared (`SubscriptionCode.label`).
    private static func holdsAnIdentifiersName(_ tokens: ArraySlice<Token>) -> Bool {
        guard let first = tokens.first, let last = tokens.last else { return false }
        let between = String(first.source[first.range.lowerBound..<last.range.upperBound])
        return identifierNames.contains { RomanianText.containsWord($0, in: between, as: .word) }
    }

    /// The names of what identifies a contract rather than opens something: a subscription's codes.
    public static var identifierNames: [String] { SubscriptionCode.allCases.map(\.label) }

    private static func trimmingJoiners(_ end: Int, _ tokens: [Token]) -> Int {
        var end = end
        while end > 1, joiners.contains(RomanianText.fold(String(tokens[end - 1].text))) { end -= 1 }
        return end
    }

    private static func looksLikeAValue(_ token: Token, _ range: Range<String.Index>, after previous: Token) -> Bool {
        let value = token.source[range]
        guard value.count >= shortestBareValue else { return false }
        if value.wholeMatch(of: #/\d{1,4}[.\/\-]\d{1,2}[.\/\-]\d{1,4}/#) != nil { return false }
        if value.wholeMatch(of: #/\d{1,2}:\d{2}/#) != nil { return false }
        if value.wholeMatch(of: #/(19|20)\d\d/#) != nil,
           beforeAYear.contains(RomanianText.fold(String(previous.text))) { return false }
        if value.contains(where: \.isNumber) { return true }
        if value.contains(where: \.isLetter), value.contains(where: { valueSymbols.contains($0) }) { return true }
        return value.dropFirst().contains(where: \.isUppercase) && value.contains(where: \.isLowercase)
    }

    /// The name in the text's words up to the first digit, which may be part of a code
    /// („PIN 2: 0000” and „PIN2: 0000” are both „PIN”).
    private static func label(_ tokens: ArraySlice<Token>) -> String {
        guard let first = tokens.first else { return "" }
        var end = first.range.lowerBound
        for token in tokens {
            if let digit = token.text.firstIndex(where: \.isNumber) {
                end = max(end, digit)
                break
            }
            end = token.range.upperBound
        }
        var label = String(first.source[first.range.lowerBound..<end])
        while let last = label.last, ":=,.;-–(".contains(last) || last.isWhitespace { label.removeLast() }
        return label.prefix(1).uppercased() + label.dropFirst()
    }

    /// A word of the text, apart from the next by spaces, with the line it is on.
    private struct Token {
        let source: String
        let range: Range<String.Index>
        let line: Int
        var text: Substring { source[range] }

        var endsInSeparator: Bool { text.count > 1 && (text.hasSuffix(":") || text.hasSuffix("=")) }
        var endsASentence: Bool { text.last.map { ",.;!?".contains($0) } ?? false }

        /// Where the value is in this word: without the quotes around it and the punctuation
        /// after it. Nil when nothing is left.
        var valueRange: Range<String.Index>? {
            var lower = range.lowerBound
            var upper = range.upperBound
            while lower < upper, "„“\"'«".contains(source[lower]) { lower = source.index(after: lower) }
            while lower < upper {
                let before = source.index(before: upper)
                let character = source[before]
                let unopened = character == ")" && !source[lower..<before].contains("(")
                guard "”“\"'»,;.".contains(character) || unopened else { break }
                upper = before
            }
            return lower < upper ? lower..<upper : nil
        }

        static func split(_ text: String) -> [Token] {
            var tokens: [Token] = []
            var line = 0
            var index = text.startIndex
            while index < text.endIndex {
                if text[index].isNewline { line += 1 }
                guard !text[index].isWhitespace else {
                    index = text.index(after: index)
                    continue
                }
                var end = index
                while end < text.endIndex, !text[end].isWhitespace { end = text.index(after: end) }
                tokens += parts(of: index..<end, in: text).map { Token(source: text, range: $0, line: line) }
                index = end
            }
            return tokens
        }

        /// A word cut after its first „:” or „=” that has something after it, unless digits stand
        /// on both sides.
        private static func parts(of range: Range<String.Index>, in text: String) -> [Range<String.Index>] {
            var index = range.lowerBound
            while index < range.upperBound {
                let next = text.index(after: index)
                if ":=".contains(text[index]), next < range.upperBound {
                    let between = index > range.lowerBound && text[text.index(before: index)].isNumber && text[next].isNumber
                    if !between { return [range.lowerBound..<next, next..<range.upperBound] }
                }
                index = next
            }
            return [range]
        }
    }
}
