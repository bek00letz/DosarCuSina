import Foundation

/// Pattern-based extraction for Romanian documents: dates, amounts, tax IDs,
/// invoice numbers, plates, VINs, phone numbers, policy details, odometer readings.
///
/// Every function is pure and works on ``CaptureText``. The analyzer decides which
/// ones to run for which kind of document.
public enum RomanianFieldExtractor {

    // MARK: - Dates

    struct DateMatch {
        let day: CalendarDay
        let line: Int
        let range: Range<String.Index>
    }

    /// The months' names as documents print them, folded, whole or short.
    static let monthNames: [(String, Int)] = [
        ("ianuarie", 1), ("februarie", 2), ("martie", 3), ("aprilie", 4), ("mai", 5), ("iunie", 6),
        ("iulie", 7), ("august", 8), ("septembrie", 9), ("octombrie", 10), ("noiembrie", 11), ("decembrie", 12),
        ("ian", 1), ("feb", 2), ("mar", 3), ("apr", 4), ("iun", 6), ("iul", 7), ("aug", 8),
        ("sept", 9), ("sep", 9), ("oct", 10), ("noi", 11), ("nov", 11), ("dec", 12),
        // English, as on bilingual passports ("12 IUN/JUN 31").
        ("jan", 1), ("may", 5), ("jun", 6), ("jul", 7),
    ]

    private static let romanMonths: [String: Int] = [
        "i": 1, "ii": 2, "iii": 3, "iv": 4, "v": 5, "vi": 6,
        "vii": 7, "viii": 8, "ix": 9, "x": 10, "xi": 11, "xii": 12,
    ]

    /// All dates on one folded line, in reading order. A two-digit year takes the century
    /// that puts the date inside `window` (see `DateWindow.resolve`), so "12.03.18" on an
    /// identity card is 2018 and a birth year "52" is 1952.
    static func dates(inLine line: String, index: Int, window: DateWindow = .aroundToday) -> [DateMatch] {
        var found: [DateMatch] = []

        for match in TextPattern.matches(#"(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)"#, in: line) {
            if let y = match[1].flatMap(Int.init), let m = match[2].flatMap(Int.init), let d = match[3].flatMap(Int.init),
               let day = CalendarDay(printedYear: y, month: m, day: d) {
                found.append(DateMatch(day: day, line: index, range: match.range))
            }
        }

        for match in TextPattern.matches(#"(?<![\d.])(\d{1,2})\s?[./-]\s?(\d{1,2})\s?[./-]\s?(\d{4}|\d{2})(?![\d])"#, in: line) {
            guard !found.contains(where: { $0.range.overlaps(match.range) }),
                  let d = match[1].flatMap(Int.init), let m = match[2].flatMap(Int.init),
                  let rawYear = match[3], let y = Int(rawYear) else { continue }
            let resolved = rawYear.count == 2 ? window.resolve(twoDigitYear: y, month: m, day: d) : CalendarDay(printedYear: y, month: m, day: d)
            if let day = resolved {
                found.append(DateMatch(day: day, line: index, range: match.range))
            }
        }

        // Identity cards print dates with spaces: "03 07 1983". Strict, so a phone number
        // or an amount never reads as one: two-digit day and month, a four-digit year.
        for match in TextPattern.matches(#"(?<![\d.,])(?<!\d )(0[1-9]|[12]\d|3[01]) (0[1-9]|1[0-2]) ((?:19|20)\d{2})(?! ?\d)"#, in: line) {
            guard !found.contains(where: { $0.range.overlaps(match.range) }),
                  let d = match[1].flatMap(Int.init), let m = match[2].flatMap(Int.init), let y = match[3].flatMap(Int.init),
                  let day = CalendarDay(printedYear: y, month: m, day: d) else { continue }
            found.append(DateMatch(day: day, line: index, range: match.range))
        }

        for match in TextPattern.matches(#"(?<!\d)(\d{1,2})[./-](x{0,1}i{1,3}|iv|v|vi{1,3}|ix|x|xi{1,2})[./-](\d{4})(?!\d)"#, in: line) {
            if let d = match[1].flatMap(Int.init), let m = match[2].flatMap({ romanMonths[$0.lowercased()] }),
               let y = match[3].flatMap(Int.init), let day = CalendarDay(printedYear: y, month: m, day: d) {
                found.append(DateMatch(day: day, line: index, range: match.range))
            }
        }

        let names = monthNames.map(\.0).joined(separator: "|")
        for match in TextPattern.matches(#"(?<!\d)(\d{1,2})\s+("# + names + #")\.?,?\s+(\d{4})(?!\d)"#, in: line) {
            if let d = match[1].flatMap(Int.init),
               let m = match[2].flatMap({ name in monthNames.first { $0.0 == name.lowercased() }?.1 }),
               let y = match[3].flatMap(Int.init), let day = CalendarDay(printedYear: y, month: m, day: d) {
                found.append(DateMatch(day: day, line: index, range: match.range))
            }
        }

        // Passports print the month in two languages and may shorten the year: "12 IUN/JUN 31".
        for match in TextPattern.matches(#"(?<!\d)(\d{1,2})\s+("# + names + #")\s*/\s*(?:"# + names + #")\.?\s+(\d{4}|\d{2})(?!\d)"#, in: line) {
            guard !found.contains(where: { $0.range.overlaps(match.range) }),
                  let d = match[1].flatMap(Int.init),
                  let m = match[2].flatMap({ name in monthNames.first { $0.0 == name.lowercased() }?.1 }),
                  let rawYear = match[3], let y = Int(rawYear),
                  let day = rawYear.count == 2 ? window.resolve(twoDigitYear: y, month: m, day: d) : CalendarDay(printedYear: y, month: m, day: d)
            else { continue }
            found.append(DateMatch(day: day, line: index, range: match.range))
        }

        return found.sorted { $0.range.lowerBound < $1.range.lowerBound }
    }

    static func allDates(in text: CaptureText, window: DateWindow = .aroundToday) -> [DateMatch] {
        text.folded.enumerated().flatMap { dates(inLine: $0.element, index: $0.offset, window: window) }
    }

    /// The first date after one of the labels: on the label's line (after the label), or on the next line.
    static func labelledDate(_ labels: [String], in text: CaptureText, window: DateWindow = .aroundToday) -> (day: CalendarDay, source: String)? {
        for index in text.lines(containing: labels) {
            let line = text.folded[index]
            let labelEnd = labels.compactMap { line.range(of: $0)?.upperBound }.min() ?? line.startIndex
            if let match = dates(inLine: line, index: index, window: window).first(where: { $0.range.lowerBound >= labelEnd }) {
                return (match.day, text.original[index])
            }
            if index + 1 < text.folded.count, let match = dates(inLine: text.folded[index + 1], index: index + 1, window: window).first {
                return (match.day, text.original[index] + " " + text.original[index + 1])
            }
        }
        return nil
    }

    /// A validity period on one line after one of `labels` ("valabilă de la 01.11.2026 până la
    /// 31.10.2027", "12.03.21-12.03.2031"), or on the line after it.
    static func validityPeriod(in text: CaptureText, labels: [String], window: DateWindow = .aroundToday) -> (start: CalendarDay, end: CalendarDay, source: String)? {
        for index in text.lines(containing: labels) {
            var found = dates(inLine: text.folded[index], index: index, window: window)
            if found.count < 2, index + 1 < text.folded.count {
                found += dates(inLine: text.folded[index + 1], index: index + 1, window: window)
            }
            if found.count >= 2, found[0].day < found[1].day {
                return (found[0].day, found[1].day, text.original[index])
            }
        }
        return nil
    }

    // MARK: - Money

    /// An amount printed on a document, read by the one number reader (`RomanianNumber`).
    /// Ten or more digits with no separators is an identifier (CNP, IBAN digits, account or
    /// meter number), never an amount on a household document.
    static func amount(_ raw: String) -> RomanianNumber.Reading? {
        let digits = raw.filter { !$0.isWhitespace }
        guard !(digits.allSatisfy(\.isNumber) && digits.count >= 10) else { return nil }
        return try? RomanianNumber.read(raw, as: .money, from: .document).get()
    }

    /// An amount: `1.234,56`, `1 234,56` (space groups only with decimals), `1,234.56`, `350`, `350,00`.
    /// Digits glued to letters are never an amount: a bonus-malus class ("B6"), an instalment
    /// ("R1"), a product code ("5W30"). Only a currency may touch it ("350lei", "RON350").
    static let amountPattern = #"(?<![\d.,])(?:(?<=lei|ron|eur)|(?<!\p{L}))(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d{1,3}(?: \d{3})+,\d{1,2}|\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:[.,]\d{1,2})?)(?!\d|[.,]\d)(?:(?=(?:lei|ron|eur|euro)(?!\p{L}))|(?!\p{L}))"#

    /// A currency written right after an amount.
    private static let currencyAfter = #"^\s*(?:lei|ron|eur|euro|usd|€|\$)(?!\p{L})"#

    struct AmountMatch {
        let amount: Decimal
        /// Read by the Romanian rule where another reading was possible ("3,750"): "Verifică".
        let isAmbiguous: Bool
        let range: Range<String.Index>
        /// Its currency is written right after it ("1234.56 LEI"): an amount the line states.
        var hasCurrency = false
    }

    /// The numbers on a folded line that aren't part of a date, with where each is printed, read
    /// by the one number reader as `kind`; one it can't read is left out.
    static func numbers(inLine line: String, as kind: NumberKind) -> [(reading: RomanianNumber.Reading, range: Range<String.Index>)] {
        let dateRanges = dates(inLine: line, index: 0).map(\.range)
        return TextPattern.matches(#"(?<![\d.,])(\d+(?:[.,]\d+)*)(?!\d)"#, in: line).compactMap { match in
            guard !dateRanges.contains(where: { $0.overlaps(match.range) }), let raw = match[1],
                  let reading = try? RomanianNumber.read(raw, as: kind, from: .document).get() else { return nil }
            return (reading, match.range)
        }
    }

    /// Amounts on a line, skipping anything that is part of a date.
    static func amounts(inLine line: String) -> [AmountMatch] {
        let dateRanges = dates(inLine: line, index: 0).map(\.range)
        return TextPattern.matches(amountPattern, in: line).compactMap { match in
            guard !dateRanges.contains(where: { $0.overlaps(match.range) }),
                  let raw = match[1], let reading = amount(raw) else { return nil }
            let currency = TextPattern.first(currencyAfter, in: String(line[match.range.upperBound...])) != nil
            return AmountMatch(amount: reading.value, isAmbiguous: reading.needsCheck, range: match.range, hasCurrency: currency)
        }
    }

    /// The amount a label states, from the text after it: the first amount followed by its
    /// currency ("Prima de asigurare 1234.56 LEI, Clasă Bonus-Malus: B6"), else the last.
    static func statedAmount(in matches: [AmountMatch]) -> AmountMatch? {
        matches.first(where: \.hasCurrency) ?? matches.last
    }

    /// Whether an amount on the line under a label is that label's value: nothing but a
    /// currency comes before it on its line. "Nr. rate 1 Valoare rate R1: 1234.56 Lei" is
    /// another label's value, never the one above it.
    static func standsAlone(_ match: AmountMatch, inLine line: String) -> Bool {
        let before = String(line[..<match.range.lowerBound])
            .replacingOccurrences(of: #"(?<!\p{L})(?:lei|ron|eur|euro|usd)(?!\p{L})"#, with: "", options: [.regularExpression, .caseInsensitive])
        return !before.contains(where: \.isLetter)
    }

    /// The currency named on a line, if any.
    static func currency(inLine line: String) -> String? {
        if TextPattern.first(#"\b(lei|ron)\b"#, in: line) != nil { return "RON" }
        if line.contains("€") || TextPattern.first(#"\beur(o)?\b"#, in: line) != nil { return "EUR" }
        if line.contains("$") || TextPattern.first(#"\busd\b"#, in: line) != nil { return "USD" }
        return nil
    }

    /// The currency used most in the document, defaulting to RON.
    static func dominantCurrency(in text: CaptureText) -> String {
        var counts: [String: Int] = [:]
        for line in text.folded {
            if let code = currency(inLine: line) { counts[code, default: 0] += 1 }
        }
        // Ties go to RON, then alphabetically, so the answer never depends on dictionary order.
        return counts.max { lhs, rhs in
            lhs.value != rhs.value ? lhs.value < rhs.value : (lhs.key != "RON" && (rhs.key == "RON" || lhs.key > rhs.key))
        }?.key ?? "RON"
    }

    /// A total that isn't labelled more strongly: the word alone, on a line that isn't VAT.
    static let plainTotalLabel = "total"
    /// Words that make a "total" line some other sum: VAT, a subtotal, a sum without VAT.
    static let notTheTotal = ["tva", "subtotal", "fara"]

    /// The amount to pay: a total labelled by one of `labels` first, strongest first (the kind's
    /// table, `CaptureKindProfile.labels(for: .total)`), then a plain "total" line that isn't VAT.
    /// `ambiguous` when the amount could have been read another way ("3,750"): the field gets "Verifică".
    static func total(in text: CaptureText, labels strongTotalLabels: [String] = CaptureKindProfile.commonLabels(for: .total))
        -> (money: Money, source: String, strong: Bool, ambiguous: Bool)? {
        if let stated = labelledAmount(in: text, labels: strongTotalLabels) {
            return (stated.money, stated.source, true, stated.ambiguous)
        }
        let fallbackCurrency = dominantCurrency(in: text)
        for index in text.lines(containing: [plainTotalLabel]).reversed() {
            let line = text.folded[index]
            guard !notTheTotal.contains(where: { CaptureText.containsWord($0, inFolded: line) }) else { continue }
            if let found = amount(near: index, after: [plainTotalLabel], in: text, currency: fallbackCurrency) {
                return (found.money, text.original[index], false, found.ambiguous)
            }
        }
        return nil
    }

    /// The amount one of `labels` states, the first wording found first: after it on its line,
    /// else alone under it (a policy's premium, the sum it insures for, an invoice's total).
    static func labelledAmount(in text: CaptureText, labels: [String]) -> (money: Money, source: String, ambiguous: Bool)? {
        let fallbackCurrency = dominantCurrency(in: text)
        for label in labels {
            for index in text.lines(containing: [label]) {
                if let found = amount(near: index, after: [label], in: text, currency: fallbackCurrency) {
                    return (found.money, text.original[index], found.ambiguous)
                }
            }
        }
        return nil
    }

    /// The amount after one of `labels` on line `index`, else the one standing alone on the
    /// line under it, never another label's on the next line.
    private static func amount(near index: Int, after labels: [String], in text: CaptureText, currency fallbackCurrency: String)
        -> (money: Money, ambiguous: Bool)? {
        let line = text.folded[index]
        let labelEnd = labels.compactMap { line.range(of: $0)?.upperBound }.min() ?? line.startIndex
        let onLine = amounts(inLine: line).filter { $0.range.lowerBound >= labelEnd }
        if let stated = statedAmount(in: onLine) {
            return (Money(stated.amount, currency: currency(inLine: line) ?? fallbackCurrency), stated.isAmbiguous)
        }
        if index + 1 < text.folded.count {
            let nextLine = text.folded[index + 1]
            if let next = amounts(inLine: nextLine).first, standsAlone(next, inLine: nextLine) {
                return (Money(next.amount, currency: currency(inLine: nextLine) ?? fallbackCurrency), next.isAmbiguous)
            }
        }
        return nil
    }

    // MARK: - Line items

    /// Lines that look like an invoice or receipt line: a description followed by an amount.
    static func lineItems(in text: CaptureText, currency: String, resolver: any CaptureComponentResolving) -> [CaptureLineItem] {
        var items: [CaptureLineItem] = []
        let nonItems = CaptureLexicon.nonItemWords.map { RomanianText.Keyword($0) }
        for (index, line) in text.folded.enumerated() {
            guard !nonItems.contains(where: { $0.isFound(inFolded: line) }) else { continue }
            // A line carrying a personal number is never a billed item.
            guard personalNumber(in: CaptureText(text.original[index])) == nil else { continue }
            let found = amounts(inLine: line)
            guard let amount = found.last, amount.amount > 0 else { continue }
            // The description ends where the quantity starts ("2 buc"), or else at the line amount,
            // so product codes like "5W30" stay part of it.
            var quantity: Decimal?
            var descriptionEnd = amount.range.lowerBound
            if let match = TextPattern.matches(#"(?<![\w.,])(\d+(?:[.,]\d+)?)\s*(buc|bucati|bucata|l|litri|ore|h|set|kit|x)\b"#, in: line).last,
               match.range.upperBound <= amount.range.lowerBound {
                quantity = match[1].flatMap { RomanianNumber.value($0, as: .meterIndex, from: .document) }
                descriptionEnd = match.range.lowerBound
            }
            let descriptionPart = String(line[..<descriptionEnd])
            guard descriptionPart.filter(\.isLetter).count >= 3 else { continue }
            let original = text.original[index]
            let cut = original.index(original.startIndex, offsetBy: min(descriptionPart.count, original.count))
            let description = String(original[..<cut])
                .trimmingCharacters(in: CharacterSet(charactersIn: " -:.*\t"))
            guard !description.isEmpty else { continue }
            items.append(CaptureLineItem(
                description: description,
                quantity: quantity,
                amount: Money(amount.amount, currency: currency),
                componentKey: resolver.componentKey(for: description)
            ))
        }
        return items
    }

    // MARK: - Identifiers

    /// Romanian company tax ID (CUI/CIF) with its control digit checked (key 753217532).
    public static func isValidCUI(_ digits: String) -> Bool {
        guard digits.count >= 2, digits.count <= 10, digits.allSatisfy(\.isNumber) else { return false }
        let values = digits.compactMap(\.wholeNumberValue)
        guard let control = values.last else { return false }
        let body = Array(values.dropLast())
        let padded = Array(repeating: 0, count: 9 - body.count) + body
        let key = [7, 5, 3, 2, 1, 7, 5, 3, 2]
        let sum = zip(padded, key).reduce(0) { $0 + $1.0 * $1.1 }
        var expected = (sum * 10) % 11
        if expected == 10 { expected = 0 }
        return expected == control
    }

    /// The first tax ID after one of `labels` (CUI, CIF, cod fiscal: the common row of
    /// `CaptureKindProfile`), on `lines` when given (an issuer's own block), and whether its
    /// control digit is valid.
    static func taxID(in text: CaptureText, labels: [String] = CaptureKindProfile.commonLabels(for: .providerTaxID), lines: Range<Int>? = nil)
        -> (value: String, valid: Bool, line: Int)? {
        guard !labels.isEmpty else { return nil }
        let pattern = printed(labels) + #"\s*[:.]?\s*(ro)?\s*(\d{2,10})\b"#
        for (index, line) in text.folded.enumerated() where lines?.contains(index) ?? true {
            if let match = TextPattern.first(pattern, in: line), let digits = match[2] {
                let value = (match[1] != nil ? "RO" : "") + digits
                return (value, isValidCUI(digits), index)
            }
        }
        return nil
    }

    /// Whether a line names a company by its legal form ("S.R.L.", "S.A.", "PFA"): a firm,
    /// never a person.
    static func namesACompany(_ line: String) -> Bool {
        TextPattern.first(companyPattern, in: RomanianText.fold(line)) != nil
    }

    /// A company's legal form (`CaptureLexicon.companyForms`), as a whole word.
    private static let companyPattern = #"\b"# + printed(CaptureLexicon.companyForms) + #"(?=\s|$|,)"#

    /// How many lines after the line that starts it the buyer's block goes on (its name, its address).
    static let buyerBlockLines = 2

    /// The lines of the buyer's block: each line that names one of `CaptureLexicon.buyerLabels`
    /// ("Client", "Cumpărător"), and the `buyerBlockLines` after it. Who a paper is for, never who
    /// issued it: the one answer the issuer's name and what capture learns both read.
    static func buyerBlock(in text: CaptureText) -> Set<Int> {
        var block = Set<Int>()
        for (index, line) in text.folded.enumerated() where CaptureLexicon.buyerLabels.contains(where: { line.contains($0) }) {
            block.formUnion(index...min(index + buyerBlockLines, text.folded.count - 1))
        }
        return block
    }

    /// The company that issued the document: a line with a company suffix that isn't in the buyer's block.
    static func issuerName(in text: CaptureText) -> (name: String, line: Int)? {
        let buyer = buyerBlock(in: text)
        for (index, line) in text.folded.enumerated() {
            guard TextPattern.first(companyPattern, in: line) != nil else { continue }
            if buyer.contains(index) { continue }
            var name = text.original[index]
            // The prefixes are folded; the name keeps its own letters ("Vânzător: …" loses its label).
            for prefix in CaptureLexicon.issuerPrefixes where RomanianText.fold(name).hasPrefix(prefix) {
                name = String(name.dropFirst(prefix.count))
            }
            name = name.trimmingCharacters(in: .whitespaces.union(CharacterSet(charactersIn: ":,")))
            if name.count >= 3 { return (name, index) }
        }
        return nil
    }

    /// Invoice series and number ("Factura seria ABC nr. 12345", "Nr. factură: XYZ-2026-0001")
    /// after one of `labels` (every invoice's row of `CaptureKindProfile.commonLabels`), read by
    /// the one rule for values printed in parts.
    static func invoiceNumber(in text: CaptureText, labels: [String] = CaptureKindProfile.commonLabels(for: .invoiceNumber))
        -> CompositeValue.Found? {
        CompositeLabels.read(.invoice, labels: CompositeLabels.table(for: labels), in: text)
    }

    private static let countyCodes = Set([
        "AB", "AR", "AG", "BC", "BH", "BN", "BT", "BV", "BR", "BZ", "CS", "CL", "CJ", "CT", "CV", "DB", "DJ",
        "GL", "GR", "GJ", "HR", "HD", "IL", "IS", "IF", "MM", "MH", "MS", "NT", "OT", "PH", "SM", "SJ", "SB",
        "SV", "TR", "TM", "TL", "VS", "VL", "VN", "B",
    ])

    /// A Romanian registration plate, normalized to `B 123 ABC` / `CJ 12 ABC`.
    static func licensePlate(in text: CaptureText) -> (value: String, source: String)? {
        for (index, line) in text.original.enumerated() {
            for match in TextPattern.matches(#"\b([A-Z]{1,2})[ -]?(\d{2,3})[ -]?([A-Z]{3})\b"#, in: line, caseInsensitive: false) {
                guard let county = match[1], let digits = match[2], let letters = match[3],
                      countyCodes.contains(county),
                      digits.count == 2 || county == "B",
                      !letters.hasPrefix("I"), !letters.hasPrefix("O") else { continue }
                return ("\(county) \(digits) \(letters)", text.original[index])
            }
        }
        return nil
    }

    /// A 17-character VIN. The position-9 check digit is optional in Europe, so a match is
    /// reported with whether it also passes the check (stronger evidence when it does).
    /// After one of `labels`, a VIN printed in groups is read joined.
    static func vin(in text: CaptureText, labels: [String] = CaptureKindProfile.commonLabels(for: .vin))
        -> (value: String, checksumValid: Bool, source: String)? {
        let pattern = #"(?<![A-Z0-9])([A-HJ-NPR-Z0-9]{17})(?![A-Z0-9])"#
        for (index, line) in text.original.enumerated() {
            var candidates = [line.uppercased()]
            // VINs are sometimes printed in groups ("WVW ZZZ AUZ ..."); join the part after a VIN label.
            let folded = text.folded[index]
            if let labelEnd = labels.compactMap({ folded.range(of: $0)?.upperBound }).min() {
                let offset = folded.distance(from: folded.startIndex, to: labelEnd)
                candidates.append(String(line.dropFirst(offset)).uppercased().filter { !$0.isWhitespace && $0 != ":" })
            }
            for candidate in candidates {
                if let match = TextPattern.first(pattern, in: candidate, caseInsensitive: false),
                   let value = match[1], value.contains(where: \.isLetter), value.contains(where: \.isNumber) {
                    return (value, vinChecksumValid(value), text.original[index])
                }
            }
        }
        return nil
    }

    static func vinChecksumValid(_ vin: String) -> Bool {
        let transliteration: [Character: Int] = [
            "A": 1, "B": 2, "C": 3, "D": 4, "E": 5, "F": 6, "G": 7, "H": 8,
            "J": 1, "K": 2, "L": 3, "M": 4, "N": 5, "P": 7, "R": 9,
            "S": 2, "T": 3, "U": 4, "V": 5, "W": 6, "X": 7, "Y": 8, "Z": 9,
        ]
        let weights = [8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2]
        let characters = Array(vin)
        guard characters.count == 17 else { return false }
        var sum = 0
        for (index, character) in characters.enumerated() {
            guard let value = character.wholeNumberValue ?? transliteration[character] else { return false }
            sum += value * weights[index]
        }
        let remainder = sum % 11
        let expected: Character = remainder == 10 ? "X" : Character(String(remainder))
        return characters[8] == expected
    }

    /// Romanian phone numbers: mobile, landline, toll-free and short codes like `*1234`.
    static func phones(inLine line: String) -> [String] {
        phoneMatches(inLine: line).map(\.phone)
    }

    /// The same numbers, with where each is printed.
    static func phoneMatches(inLine line: String) -> [(phone: String, range: Range<String.Index>)] {
        let pattern = #"(?<!\d)((?:\+40|0040|0)\s?(?:7\d{2}|800|801|[23]\d{1,2})[\s.-]?\d{3}[\s.-]?\d{3,4}|\*\d{3,4})(?!\d)"#
        return TextPattern.matches(pattern, in: line).compactMap { match in
            match[1].map { ($0.filter { $0.isNumber || $0 == "+" || $0 == "*" }, match.range) }
        }
    }

    /// A phone number on a line with one of `labels` (claims, assistance), or on the line after it.
    static func claimsPhone(in text: CaptureText, labels: [String]) -> (value: String, source: String)? {
        for index in text.lines(containing: labels) {
            if let phone = phones(inLine: text.folded[index]).first { return (phone, text.original[index]) }
            if index + 1 < text.folded.count, let phone = phones(inLine: text.folded[index + 1]).first {
                return (phone, text.original[index + 1])
            }
        }
        return nil
    }

    /// The insurance policy's series and number, as one value, wherever and however they
    /// are printed (`CompositeValue`), after one of `labels` (the policy table's row) or the
    /// green card's header, never after the policy it renews (`renewed`, its own row;
    /// `CompositeLabels.policy(_:besides:)`).
    static func policyNumber(in text: CaptureText,
                             labels: [String] = CaptureKindProfile.labels(for: .policyNumber, in: CaptureKindProfile.policyLabels),
                             renewed: [String] = CaptureKindProfile.labels(for: .renewedPolicy, in: CaptureKindProfile.policyLabels))
        -> CompositeValue.Found? {
        CompositeLabels.read(.policy, labels: CompositeLabels.policy(labels, besides: renewed), in: text)
    }

    /// The vehicle identity card's (CIV) series and number, as one value, after one of `labels`
    /// (the talon's row, `CaptureKindProfile.registrationLabels`).
    static func civNumber(in text: CaptureText,
                          labels: [String] = CaptureKindProfile.labels(for: .civNumber, in: CaptureKindProfile.registrationLabels))
        -> CompositeValue.Found? {
        CompositeLabels.read(.vehicleCard, labels: CompositeLabels.table(for: labels), in: text)
    }

    /// RCA bonus-malus class (B0–B8, M1–M8), on a line with one of `labels`.
    static func bonusMalus(in text: CaptureText, labels: [String]) -> String? {
        for index in text.lines(containing: labels) {
            if let match = TextPattern.first(#"\b(b[0-8]|m[1-8])\b"#, in: text.folded[index]), let value = match[1] {
                return value.uppercased()
            }
        }
        return nil
    }

    /// An odometer reading. Prefers a value after one of `labels` ("Km bord: 86.420") over a
    /// bare "86420 km". A label's words may be printed together ("kmbord").
    static func odometer(in text: CaptureText, labels: [String] = CaptureKindProfile.commonLabels(for: .odometer))
        -> (km: Decimal, source: String, labelled: Bool)? {
        let number = #"(\d{1,3}(?:[., ]\d{3})+|\d{3,7})(?!\d|[.,]\d)"#
        let label = alternatives(labels, spaces: #"\s*"#)
        for (index, line) in text.folded.enumerated() {
            if let match = TextPattern.first(label + #"\s*[:.]?\s*"# + number, in: line),
               let raw = match[1], let km = RomanianNumber.value(raw, as: .kilometres, from: .document) {
                return (km, text.original[index], true)
            }
        }
        for (index, line) in text.folded.enumerated() {
            if let match = TextPattern.first(number + #"\s*km\b"#, in: line),
               let raw = match[1], let km = RomanianNumber.value(raw, as: .kilometres, from: .document), km >= 100 {
                return (km, text.original[index], false)
            }
        }
        return nil
    }

    /// Warranty length in months after one of `labels` ("Termen de garanție: 24 luni", "garanție 2 ani").
    static func warrantyMonths(in text: CaptureText, labels: [String]) -> (months: Int, source: String)? {
        let label = alternatives(labels)
        for index in text.lines(containing: labels) {
            if let match = TextPattern.first(label + #"\w*[^\d\n]{0,25}(\d{1,3})\s*(luni|luna|ani|an)\b"#, in: text.folded[index]),
               let count = match[1].flatMap(Int.init), let unit = match[2] {
                let months = unit.hasPrefix("an") ? count * 12 : count
                if (1...240).contains(months) { return (months, text.original[index]) }
            }
        }
        return nil
    }

    /// The country part of a chip implanted in Romania (ISO 3166 numeric code).
    static let romanianChipPrefix = "642"

    /// A 15-digit ISO pet microchip number: on a line with one of `labels`, or one implanted in Romania.
    static func microchip(in text: CaptureText, labels: [String]) -> (value: String, source: String)? {
        for (index, line) in text.folded.enumerated() {
            let compact = line.replacingOccurrences(of: " ", with: "")
            if let match = TextPattern.first(#"(?<!\d)(\d{15})(?!\d)"#, in: compact), let value = match[1],
               labels.contains(where: { CaptureText.containsWord($0, inFolded: line) }) || value.hasPrefix(romanianChipPrefix) {
                return (value, text.original[index])
            }
        }
        return nil
    }

    /// A serial number after one of `labels` ("S/N", "Seria produs", "IMEI").
    static func serialNumber(in text: CaptureText, labels: [String]) -> (value: String, source: String)? {
        let label = alternatives(labels)
        for (index, line) in text.original.enumerated() {
            if let match = TextPattern.first(label + #"\s*[:.#]?\s*([A-Z0-9][A-Z0-9-]{4,24})"#, in: line),
               let value = match[1] {
                return (value.uppercased(), text.original[index])
            }
        }
        return nil
    }

    /// A table's wordings as one group of a pattern, in their order: each one as printed,
    /// with `spaces` between its words.
    static func alternatives(_ labels: [String], spaces: String = " ") -> String {
        let wordings = labels.map { label in
            label.split(separator: " ").map { NSRegularExpression.escapedPattern(for: String($0)) }.joined(separator: spaces)
        }
        return "(?:" + wordings.joined(separator: "|") + ")"
    }

    /// A table's wordings as one group of a pattern, in their order, matched as a label is
    /// printed: its words apart by any space, and in a word written with dots (an
    /// abbreviation, "c.u.i.", or a field's number, "d.1") each dot printed or left out, with a
    /// space or none after it ("C.U.I.", "CUI", "C. U. I.", "D.1", "D1", "D 1").
    static func printed(_ labels: [String]) -> String {
        let wordings = labels.map { label in
            label.split(separator: " ").map { word in
                let pieces = word.split(separator: ".").map { NSRegularExpression.escapedPattern(for: String($0)) }
                guard word.contains(".") else { return pieces.joined() }
                return pieces.joined(separator: #"\.?\s?"#) + #"\.?"#
            }.joined(separator: #"\s+"#)
        }
        return "(?:" + wordings.joined(separator: "|") + ")"
    }

    // MARK: - Numbered document fields

    /// A vehicle registration certificate's numbered fields, each at the start of its line
    /// after its number in `table` (the talon's, `CaptureKindProfile.registrationLabels`):
    /// `D.1` the make, `D.3` the model, `B` the first registration. The plate and the VIN are
    /// read as on any car's paper (`licensePlate`, `vin`).
    static func registrationFields(in text: CaptureText, labels table: [(CaptureFieldKey, [String])] = CaptureKindProfile.registrationLabels)
        -> [CaptureFieldKey: (CaptureValue, String)] {
        /// What starts a line with the field's number; nil when the table has none for it.
        func start(_ key: CaptureFieldKey) -> String? {
            let numbers = CaptureKindProfile.labels(for: key, in: table)
            return numbers.isEmpty ? nil : #"^\s*"# + printed(numbers)
        }
        let make = start(.make).map { $0 + #"\s+(.{2,30})$"# }
        let model = start(.model).map { $0 + #"\s+(.{1,40})$"# }
        let registered = start(.firstRegistrationDate).map { $0 + #"\s"# }
        var result: [CaptureFieldKey: (CaptureValue, String)] = [:]
        for (index, line) in text.original.enumerated() {
            let folded = text.folded[index]
            if let make, let match = TextPattern.first(make, in: line), let value = match[1] {
                result[.make] = (.text(value.trimmingCharacters(in: .whitespaces)), line)
            } else if let model, let match = TextPattern.first(model, in: line), let value = match[1] {
                result[.model] = (.text(value.trimmingCharacters(in: .whitespaces)), line)
            } else if let registered, TextPattern.first(registered, in: folded) != nil,
                      let day = dates(inLine: folded, index: index).first?.day {
                result[.firstRegistrationDate] = (.day(day), line)
            }
        }
        return result
    }
}
