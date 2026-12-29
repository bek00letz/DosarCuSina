import Foundation

/// The names the binder already has, offered beside a holder's name a new document was read with
/// in doubt („Nume de familie: EXEMPIU”, when a licence saved before is „Exemplu Ana”'s). Only
/// offered, one tap, never filled in, and only when it is reasonably certain:
///
/// - the reading is marked to be checked (`CaptureField.needsCheck`) and is a letter or two away
///   from the name (`isNear`), by its length;
/// - the same person's other name agrees (the given names, read well or as near), or, for a
///   surname alone, someone's document has it: a family shares it;
/// - a CNP read off the page that is someone else's rules that person out, and one that is theirs
///   leaves only them;
/// - exactly one name fits. Two that do say neither.
///
/// Pure: `CaptureReview.knownNames` says which names it may see (never a locked section's).
enum KnownNames {
    /// Someone the binder names.
    struct Person: Hashable, Sendable {
        /// Their name as kept: „Exemplu Ana”.
        let name: String
        /// Whether a document is named after them, which writes the surname first (`DocumentNaming`).
        /// A name the person typed may be in either order.
        let isSurnameFirst: Bool
        /// The CNPs their documents keep.
        var personalNumbers: Set<String> = []
    }

    /// A name as it was read.
    struct Reading: Hashable, Sendable {
        let text: String
        /// Marked „Verifică”: only then is another offered.
        let isDoubtful: Bool
    }

    /// The names to offer for the holder's parts read in doubt, by field: `readings` are the
    /// document's surname, given names, or its holder's whole name when it prints only that.
    static func offers(for readings: [CaptureFieldKey: Reading], personalNumber: String?, among people: [Person]) -> [CaptureFieldKey: String] {
        guard readings.values.contains(where: \.isDoubtful) else { return [:] }
        let number = personalNumber.flatMap { RomanianFieldExtractor.isValidCNP($0) ? $0 : nil }
        let owners = people.filter { person in number.map { person.personalNumbers.contains($0) } ?? false }
        let others = people.filter { number == nil || $0.personalNumbers.isEmpty }
        let isCertain = !owners.isEmpty
        let candidates = isCertain ? owners : others

        var found: [CaptureFieldKey: [String]] = [:]
        if let whole = readings[.holderName], whole.isDoubtful {
            found[.holderName] = candidates.flatMap(splits).flatMap { ["\($0.first) \($0.second)", "\($0.second) \($0.first)"] }
                .filter { fits(whole, $0, isCertain: isCertain) }
        }
        if let surname = readings[.surname], let given = readings[.givenNames] {
            let matches = candidates.flatMap(surnamesAndGivenNames).filter { name in
                fits(surname, name.surname, isCertain: isCertain) && fits(given, name.given, isCertain: isCertain)
            }
            if surname.isDoubtful { found[.surname] = matches.map(\.surname) }
            if given.isDoubtful { found[.givenNames] = matches.map(\.given) }
        }
        // A new member of the family: the surname is known, whoever the document is for.
        if let surname = readings[.surname], surname.isDoubtful, found[.surname]?.isEmpty ?? true {
            found[.surname] = people.filter(\.isSurnameFirst).flatMap(splits).map(\.first).filter { fits(surname, $0, isCertain: false) }
        }
        // A reading the binder has as it is counts among the names that fit: with another near it,
        // which one it is can't be told, and alone there is nothing to offer.
        return found.reduce(into: [:]) { offers, entry in
            guard let reading = readings[entry.key], let name = onlyOne(of: entry.value), !same(reading.text, name) else { return }
            offers[entry.key] = written(name, as: reading.text)
        }
    }

    // MARK: Comparing

    /// Whether `known` is what `reading` says: the same when it was read well (a document may
    /// print more given names than the binder keeps), the same or near when it wasn't.
    private static func fits(_ reading: Reading, _ known: String, isCertain: Bool) -> Bool {
        if same(reading.text, known) { return true }
        if reading.isDoubtful { return isNear(reading.text, known, isCertain: isCertain) }
        return Set(CaptureMapping.nameWords(known)).isSubset(of: CaptureMapping.nameWords(reading.text))
    }

    private static func same(_ a: String, _ b: String) -> Bool { RomanianText.compact(a) == RomanianText.compact(b) }

    /// Whether two different names are a misread letter or two apart: one letter from four on,
    /// two from eight; a short one never („Ana” and „Ina” are two people). `isCertain` (the CNP says
    /// whose document it is) allows a third of the letters.
    static func isNear(_ read: String, _ known: String, isCertain: Bool) -> Bool {
        let a = Array(RomanianText.compact(read)), b = Array(RomanianText.compact(known))
        let length = min(a.count, b.count)
        let allowed = max(length < 4 ? 0 : length < 8 ? 1 : 2, isCertain ? length / 3 : 0)
        guard abs(a.count - b.count) <= allowed else { return false }
        let apart = lettersApart(a, b)
        return apart > 0 && apart <= allowed
    }

    /// How many letters must be changed, added or taken out to turn one into the other.
    private static func lettersApart(_ a: [Character], _ b: [Character]) -> Int {
        var row = Array(0...b.count)
        for (i, letter) in a.enumerated() {
            var diagonal = row[0]
            row[0] = i + 1
            for (j, other) in b.enumerated() {
                let changed = diagonal + (letter == other ? 0 : 1)
                diagonal = row[j + 1]
                row[j + 1] = min(changed, row[j] + 1, row[j + 1] + 1)
            }
        }
        return row[b.count]
    }

    // MARK: Names

    /// Every way a name's words split in two, in their order.
    private static func splits(of person: Person) -> [(first: String, second: String)] {
        let words = person.name.split(whereSeparator: \.isWhitespace)
        return words.indices.dropFirst().map { cut in
            (words[..<cut].joined(separator: " "), words[cut...].joined(separator: " "))
        }
    }

    /// Every surname and given names a person's name may stand for.
    private static func surnamesAndGivenNames(of person: Person) -> [(surname: String, given: String)] {
        splits(of: person).flatMap { split -> [(surname: String, given: String)] in
            let surnameFirst = (surname: split.first, given: split.second)
            return person.isSurnameFirst ? [surnameFirst] : [surnameFirst, (surname: split.second, given: split.first)]
        }
    }

    /// The one name among `names`, however often it is written; the one written with its diacritics
    /// when only that differs. Nil when they are two names.
    private static func onlyOne(of names: [String]) -> String? {
        guard Set(names.map(RomanianText.compact)).count == 1 else { return nil }
        return names.min { a, b in
            let marks = (a.unicodeScalars.count { !$0.isASCII }, b.unicodeScalars.count { !$0.isASCII })
            return marks.0 != marks.1 ? marks.0 > marks.1 : a < b
        }
    }

    /// A name in capitals beside one read in capitals, as the document prints it.
    private static func written(_ name: String, as reading: String) -> String {
        reading.contains(where: \.isLowercase) ? name : name.uppercased(with: .dosarDefault)
    }
}

extension CaptureReview {
    /// The names the binder has for the parts of the holder's name read in doubt (`KnownNames`),
    /// from the people and the personal documents in `assets` that `isOpen`: a locked section's
    /// name is never shown from somewhere else.
    @MainActor
    func knownNames(among assets: [Asset], isOpen: (Asset) -> Bool) -> [CaptureFieldKey: String] {
        guard kind.isPersonalDocument else { return [:] }
        let keys: Set<CaptureFieldKey> = [.surname, .givenNames, .holderName]
        var readings: [CaptureFieldKey: KnownNames.Reading] = [:]
        for field in visibleFields where keys.contains(field.key) {
            guard let text = field.value?.text, !text.isEmpty else { continue }
            readings[field.key] = KnownNames.Reading(text: text, isDoubtful: field.needsCheck)
        }
        guard readings.values.contains(where: \.isDoubtful) else { return [:] }

        let kept = assets.filter { !$0.isExample && !$0.isDeleted && isOpen($0) }
        let documents = kept.filter { behaviors.plays(.personalDocument, $0.templateKey) }
        func numbers(_ documents: [Asset]) -> Set<String> {
            Set(documents.compactMap { $0.values[DocumentFields.personalNumber]?.textValue })
        }
        let members = kept.filter { behaviors.plays(.holder, $0.templateKey) }.map { member in
            KnownNames.Person(name: member.name, isSurnameFirst: false, personalNumbers: numbers(documents.filter { $0.parent?.id == member.id }))
        }
        let holders = documents.compactMap { document in
            DocumentNaming.holder(in: document.name).map {
                KnownNames.Person(name: $0, isSurnameFirst: true, personalNumbers: numbers([document]))
            }
        }
        return KnownNames.offers(for: readings, personalNumber: value(.personalNumber)?.text, among: members + holders)
    }

    /// The person took the name the binder has for `key`: theirs from now on, with what was read
    /// offered in its place, and the document heads for that person unless its place was chosen.
    @MainActor
    mutating func useKnownName(_ name: String, for key: CaptureFieldKey, assets: [Asset]) {
        guard let index = fields.firstIndex(where: { $0.key == key }) else { return }
        fields[index].replace(with: .text(name))
        suggestAgain(assets: assets)
    }
}
