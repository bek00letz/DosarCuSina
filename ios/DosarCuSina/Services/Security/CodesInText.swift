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
/// 2. **The value** is one word that looks like a code: at least `shortestBareValue` characters,
///    with a digit, a symbol among letters or a capital inside a word in small letters
///    („Soare2024”, „SoareMare”). After a separator (a word ending in „:” or „=”, or a „:”, „=” or
///    dash alone) it is the next word, even on the next line, and there any other word counts too
///    when it stands alone: the last on its line, or before „,” „;” or „.” („Parola: casa”, never
///    „Alarmă: instalată de firmă”). A word there that ends in „:”, or that names a code itself
///    and has no digit, starts a name of its own („Parole:”, then „Wi-Fi: Soare2024”).
/// 3. **Never** a day the calendar has („12.05.2024”, „12 mai 2027”; „12-34-56” is no day, so it is a
///    code), a whole web or email address („www.exemplu.ro”, „nume@exemplu.ro”), a time („10:30”), a
///    year after „în” or a month („parola schimbată în 2024”, „revizie mai 2027”), an amount with
///    its currency („1200 lei”, „1500 de lei”) or a phone number, by the app's own readers
///    (`RomanianFieldExtractor`, `RomanianNumber.statesMoney`). Four to eight digits with nothing
///    between them are never read as a day or a phone („PIN 120527”).
/// 4. **Nothing** when the name's line ends in a sentence („parola, …”, „parola.”), when more than
///    `mostWordsBetween` words come first, or when a word with a digit too short for a value
///    stands where it would be („de 3 luni”).
///
/// The `mark` left where a kept code stood is never a value nor part of a name: a name it stands
/// after is done („Parola Wi-Fi: (cod secret)”).
///
/// A word with „:” or „=” inside is two words there („PIN:1234”), unless digits stand on both
/// sides („10:30”) or the word is an address („https://exemplu.ro”). Quotes and a pair of
/// brackets around the value, and „,” „;” „.” „)” after it, stay in the text.
///
/// A card number the app masked („•••• 1111”, by the mask's own rule,
/// `PaymentCardNumbers.maskedPattern`) is never a value either: its digits are the card's. It is
/// passed over where it says which card a code is for („PIN card •••• 1111: 0000”): it counts as
/// none of the words before the value, and the name ends before it.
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
    /// All of a web address (one that starts with „www.” or a scheme such as „https://”) or an email
    /// address, whatever its capitals, with „<” and „>” around it and a separator after it left in.
    /// A word that only has an „@” or a dot in it may be a password („soare@mare”, „soare.mare”).
    public static let addressPattern = #"^<?(?:[a-z0-9._%+\-]+@(?:[a-z0-9\-]+\.)+[a-z]{2,}|(?:[a-z][a-z0-9+.\-]*://[a-z0-9\-]+(?:\.[a-z0-9\-]+)*|www\.(?:[a-z0-9\-]+\.)+[a-z]{2,})(?::\d+)?(?:[/?#]\S*)?)>?[:=]?\z"#
    /// How many words other than a code's may stand between its word and the value.
    public static let mostWordsBetween = 3
    /// How long a value with no separator before it has to be: a PIN's four digits.
    public static let shortestBareValue = 4

    /// What stands in a text where a code kept as a secret was (`CodeKeepingWording.leftInText`),
    /// read as one word.
    public static var mark: String { CodeKeepingWording.leftInText }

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

    /// Whether `value`, all that a row named as a code's holds, can be one: not a day, a time, an
    /// address, an amount with its currency, a phone number or a card number the app masked, nor
    /// the `mark` of a code kept before.
    static func canBeACode(_ value: String) -> Bool {
        let whole = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if whole == mark || isADayOrATime(whole[...]) || isAnAddress(whole) { return false }
        if maskedCardNumbers(in: whole).contains(whole.startIndex..<whole.endIndex) { return false }
        var words = whole.split(whereSeparator: \.isWhitespace)
        if words.count > 2, RomanianText.fold(String(words[words.count - 2])) == "de" { words.remove(at: words.count - 2) }
        if RomanianNumber.statesMoney(words.joined(separator: " ")) { return false }
        return !daysAndPhones(in: whole).contains(whole.startIndex..<whole.endIndex)
    }

    /// The tokens of a code's word at `index`: one, or two for a word written in two („Wi Fi”).
    private static func nameStarting(at index: Int, in tokens: [Token]) -> Range<Int>? {
        guard !tokens[index].holdsTheMark else { return nil }
        if CodeWords.namesACode(String(tokens[index].text)) { return index..<(index + 1) }
        let next = index + 1
        guard next < tokens.count, tokens[next].line == tokens[index].line, !tokens[next].holdsTheMark,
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
            // Its code was kept already: the name is done.
            if token.holdsTheMark { return nil }
            if separated {
                guard !token.startsItsOwnName, let range = token.valueRange, !isSomethingElse(range, at: index, in: tokens),
                      looksLikeACode(token.source[range]) || standsAlone(range, at: index, in: tokens) else { return nil }
                return Value(token: index, range: range, nameEnd: trimmingJoiners(nameEnd, tokens))
            }
            if separators.contains(String(token.text)) {
                separated = true
                index += 1
                continue
            }
            if CodeWords.namesACode(String(token.text)) {
                nameEnd = index + 1
            } else if let range = token.valueRange, looksLikeACode(token.source[range]),
                      !isSomethingElse(range, at: index, in: tokens) {
                return Value(token: index, range: range, nameEnd: trimmingJoiners(nameEnd, tokens))
            } else {
                if !token.isOfAMaskedCardNumber { between += 1 }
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
        let folded = RomanianText.fold(between)
        return identifiers.contains { $0.isFound(inFolded: folded) }
    }

    /// The names of what identifies a contract rather than opens something: a subscription's codes.
    public static var identifierNames: [String] { SubscriptionCode.allCases.map(\.label) }
    /// The same names, compiled once and looked for in many texts.
    private static let identifiers = identifierNames.map { RomanianText.Keyword($0, as: .word) }

    private static func trimmingJoiners(_ end: Int, _ tokens: [Token]) -> Int {
        var end = end
        while end > 1, joiners.contains(RomanianText.fold(String(tokens[end - 1].text))) { end -= 1 }
        return end
    }

    /// Whether a word looks like a code wherever it stands: long enough, with a digit, a symbol
    /// among letters or a capital inside a word in small letters.
    private static func looksLikeACode(_ value: Substring) -> Bool {
        guard value.count >= shortestBareValue else { return false }
        if value.contains(where: \.isNumber) { return true }
        if value.contains(where: \.isLetter), value.contains(where: { valueSymbols.contains($0) }) { return true }
        return value.dropFirst().contains(where: \.isUppercase) && value.contains(where: \.isLowercase)
    }

    /// Whether the word at `index` is all its name's separator is followed by: the last on its
    /// line, or with „,” „;” or „.” after it.
    private static func standsAlone(_ range: Range<String.Index>, at index: Int, in tokens: [Token]) -> Bool {
        let token = tokens[index]
        guard token.source[range].contains(where: { $0.isLetter || $0.isNumber }) else { return false }
        if token.source[range.upperBound..<token.range.upperBound].contains(where: { ",;.".contains($0) }) { return true }
        return index + 1 == tokens.count || tokens[index + 1].line != token.line
    }

    /// Whether what stands at `range`, in the word at `index`, says something other than a code
    /// wherever it stands: a masked card number, an address, a day, a time, a year after a word that
    /// makes it one, an amount with its currency, a phone number, or a part of one of them.
    private static func isSomethingElse(_ range: Range<String.Index>, at index: Int, in tokens: [Token]) -> Bool {
        let token = tokens[index]
        let value = token.source[range]
        if token.isOfAMaskedCardNumber || isAnAddress(String(value)) { return true }
        guard value.contains(where: \.isNumber) else { return false }
        if isADayOrATime(value) { return true }
        if value.wholeMatch(of: #/(19|20)\d\d/#) != nil {
            let before = RomanianText.fold(String(tokens[index - 1].text))
            if beforeAYear.contains(before) || RomanianFieldExtractor.monthNames.contains(where: { $0.0 == before }) { return true }
        }
        return statesMoney(range, at: index, in: tokens) || isPartOfADayOrAPhone(range, of: token)
    }

    /// „12.05.2024” or „10:30”, and nothing else.
    private static func isADayOrATime(_ value: Substring) -> Bool {
        isADay(value) || value.wholeMatch(of: #/\d{1,2}:\d{2}/#) != nil
    }

    /// Whether three groups of digits are a day the calendar has, in a year a document prints: as
    /// capture reads one („12.05.2024”), or with the year first („2024/05/12”). Any others may be a
    /// code („12-34-56”).
    private static func isADay(_ value: Substring) -> Bool {
        guard let groups = value.wholeMatch(of: #/(\d{1,4})[.\/\-](\d{1,2})[.\/\-](\d{1,4})/#)?.output else { return false }
        if groups.1.count == 4, groups.3.count <= 2, let year = Int(groups.1), let month = Int(groups.2), let day = Int(groups.3) {
            return CalendarDay(printedYear: year, month: month, day: day) != nil
        }
        let written = String(value)
        return RomanianFieldExtractor.dates(inLine: written, index: 0).contains { $0.range == written.startIndex..<written.endIndex }
    }

    /// Whether `value` is all of a web or email address (`addressPattern`).
    private static func isAnAddress(_ value: String) -> Bool {
        TextPattern.first(addressPattern, in: value) != nil
    }

    /// Where the card numbers the app masked stand in `text`, their last digits included.
    private static func maskedCardNumbers(in text: String) -> [Range<String.Index>] {
        TextPattern.matches(PaymentCardNumbers.maskedPattern, in: text).map(\.range)
    }

    /// „1200 lei”, „1500 de lei”, „350€”: the number and the word after it, „de” between them left out.
    private static func statesMoney(_ range: Range<String.Index>, at index: Int, in tokens: [Token]) -> Bool {
        let token = tokens[index]
        let value = token.source[range]
        if RomanianNumber.statesMoney(String(value)) { return true }
        var next = index + 1
        if next < tokens.count, RomanianText.fold(String(tokens[next].text)) == "de" { next += 1 }
        guard range.upperBound == token.range.upperBound, next < tokens.count, tokens[next].line == token.line else { return false }
        let letters = tokens[next].text.prefix { $0.isLetter }
        return RomanianNumber.statesMoney("\(value) \(letters.isEmpty ? tokens[next].text.prefix(1) : letters)")
    }

    /// Read over the word's whole line, since both may be written in several words („0700 000 000”).
    private static func isPartOfADayOrAPhone(_ range: Range<String.Index>, of token: Token) -> Bool {
        let source = token.source
        let end = source[range.upperBound...].firstIndex(where: \.isNewline) ?? source.endIndex
        let line = String(source[token.lineStart..<end])
        let start = line.index(line.startIndex, offsetBy: source.distance(from: token.lineStart, to: range.lowerBound))
        let place = start..<line.index(start, offsetBy: source.distance(from: range.lowerBound, to: range.upperBound))
        return daysAndPhones(in: line).contains { $0.overlaps(place) }
    }

    /// Where the readers capture reads days and phone numbers with find one in `line`. Neither a
    /// short number („*1234”) nor four to eight digits with nothing between them count: each is as
    /// likely a keypad's code.
    private static func daysAndPhones(in line: String) -> [Range<String.Index>] {
        let days = RomanianFieldExtractor.dates(inLine: line, index: 0).map(\.range)
        let phones = RomanianFieldExtractor.phoneMatches(inLine: line).filter { !$0.phone.hasPrefix("*") }.map(\.range)
        return (days + phones).filter { line[$0].wholeMatch(of: #/\d{4,8}/#) == nil }
    }

    /// The name in the text's words up to the first digit, which may be part of a code
    /// („PIN 2: 0000” and „PIN2: 0000” are both „PIN”), or to a card number the app masked.
    private static func label(_ tokens: ArraySlice<Token>) -> String {
        guard let first = tokens.first else { return "" }
        var end = first.range.lowerBound
        for token in tokens {
            let digit = token.text.firstIndex(where: \.isNumber)
            let mask = token.text.range(of: PaymentCardNumbers.mask)?.lowerBound
            if let stop = [digit, mask].compactMap({ $0 }).min() {
                end = max(end, stop)
                break
            }
            end = token.range.upperBound
        }
        var label = String(first.source[first.range.lowerBound..<end])
        while let last = label.last, ":=,.;-–(".contains(last) || last.isWhitespace { label.removeLast() }
        return label.prefix(1).uppercased() + label.dropFirst()
    }

    /// A word of the text, apart from the next by spaces, with the line it is on. The mark of a code
    /// kept before is one word, whatever stands against it.
    private struct Token {
        let source: String
        let range: Range<String.Index>
        let line: Int
        let lineStart: String.Index
        let holdsTheMark: Bool
        /// Whether it is, or holds, a part of a card number the app masked: its dots or its last digits.
        let isOfAMaskedCardNumber: Bool
        var text: Substring { source[range] }

        var endsInSeparator: Bool { text.count > 1 && (text.hasSuffix(":") || text.hasSuffix("=")) }
        var endsASentence: Bool { text.last.map { ",.;!?".contains($0) } ?? false }

        /// Whether it starts a name of its own rather than being the value of the one before: it
        /// ends in „:”, or names a code and has no digit. „=” may end a code („Zm9vMTIz=”).
        var startsItsOwnName: Bool {
            if text.count > 1, text.hasSuffix(":") { return true }
            return !text.contains(where: \.isNumber) && CodeWords.namesACode(String(text))
        }

        /// Where the value is in this word: without the quotes or the pair of brackets around it
        /// and the punctuation after it. Nil when nothing is left.
        var valueRange: Range<String.Index>? { Self.valueRange(in: range, of: source) }

        private static func valueRange(in range: Range<String.Index>, of source: String) -> Range<String.Index>? {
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
            if lower < upper, source[lower] == "(", source[source.index(before: upper)] == ")" {
                let inside = source.index(after: lower)..<source.index(before: upper)
                if !source[inside].contains(where: { "()".contains($0) }) { (lower, upper) = (inside.lowerBound, inside.upperBound) }
            }
            return lower < upper ? lower..<upper : nil
        }

        static func split(_ text: String) -> [Token] {
            let mark = CodesInText.mark
            let cardNumbers = maskedCardNumbers(in: text)
            var tokens: [Token] = []
            var line = 0
            var lineStart = text.startIndex
            var index = text.startIndex
            while index < text.endIndex {
                if text[index].isNewline {
                    line += 1
                    lineStart = text.index(after: index)
                }
                guard !text[index].isWhitespace else {
                    index = text.index(after: index)
                    continue
                }
                var end = index
                var holdsTheMark = false
                while end < text.endIndex, !text[end].isWhitespace {
                    if text[end] == mark.first, text[end...].hasPrefix(mark) {
                        holdsTheMark = true
                        end = text.index(end, offsetBy: mark.count)
                    } else {
                        end = text.index(after: end)
                    }
                }
                tokens += parts(of: index..<end, in: text).map { part in
                    Token(source: text, range: part, line: line, lineStart: lineStart,
                          holdsTheMark: holdsTheMark && text[part].contains(mark),
                          isOfAMaskedCardNumber: cardNumbers.contains { $0.overlaps(part) })
                }
                index = end
            }
            return tokens
        }

        /// A word cut after its first „:” or „=” that has something after it, unless digits stand
        /// on both sides or the word is an address („https://exemplu.ro”).
        private static func parts(of range: Range<String.Index>, in text: String) -> [Range<String.Index>] {
            var index = range.lowerBound
            while index < range.upperBound {
                let next = text.index(after: index)
                if ":=".contains(text[index]), next < range.upperBound {
                    let between = index > range.lowerBound && text[text.index(before: index)].isNumber && text[next].isNumber
                    if !between {
                        let isWhole = valueRange(in: range, of: text).map { CodesInText.isAnAddress(String(text[$0])) } ?? false
                        return isWhole ? [range] : [range.lowerBound..<next, next..<range.upperBound]
                    }
                }
                index = next
            }
            return [range]
        }
    }
}
