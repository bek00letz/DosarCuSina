import Foundation

/// Who issued a paper, as capture knows it again on the next one: its CUI when the page prints
/// one whose control digit holds, else the name the page names it by (`name(in:kind:)`). Read
/// the same way when a lesson is learned and when it is used (`read(in:kind:)`), so a lesson
/// from one bill meets the next bill of the same issuer.
public struct IssuerKey: RawRepresentable, Hashable, Codable, Sendable, Comparable {
    public let rawValue: String

    public init(rawValue: String) { self.rawValue = rawValue }

    /// The issuer by its CUI (`ProviderTaxID`).
    static func byTaxID(_ text: String) -> IssuerKey? {
        ProviderTaxID.normalized(text).map { IssuerKey(rawValue: "cui:" + $0) }
    }

    /// The issuer by its name, compared the one way (`RomanianText.compact`).
    static func byName(_ text: String) -> IssuerKey? {
        let compact = RomanianText.compact(text)
        return compact.isEmpty ? nil : IssuerKey(rawValue: "name:" + compact)
    }

    /// The CUI it stands for, digits only; nil for an issuer known by its name.
    var taxID: String? {
        rawValue.hasPrefix("cui:") ? String(rawValue.dropFirst(4)) : nil
    }

    /// The issuer a page of `kind` names: its CUI, checked; else its name. Nil when the page
    /// names none.
    static func read(in text: CaptureText, kind: CaptureDocumentKind) -> IssuerKey? {
        if let found = RomanianFieldExtractor.taxID(in: text), found.valid, let key = byTaxID(found.value) { return key }
        return name(in: text, kind: kind).flatMap(byName)
    }

    /// The issuer's name as a page of `kind` names it. On a subscription's paper (a bill, a
    /// contract) a provider the phone knows (`UtilityProviders`) is its issuer wherever the page
    /// names it, as its readers take it. On any other paper that word may be anything (a
    /// product on a receipt): the issuer is the company printed as one, by the known provider's
    /// name when that company is one.
    static func name(in text: CaptureText, kind: CaptureDocumentKind) -> String? {
        if kind.profile.filing == .subscription, let known = UtilityProviders.named(in: text) { return known.name }
        guard let issuer = RomanianFieldExtractor.issuerName(in: text)?.name else { return nil }
        return UtilityProviders.named(inFolded: RomanianText.fold(issuer))?.name ?? issuer
    }

    public static func < (lhs: IssuerKey, rhs: IssuerKey) -> Bool { lhs.rawValue < rhs.rawValue }
}

/// One thing learned from what the person saved: this issuer prints this value of this kind of
/// paper under this label, beside it, under it in its column or after it on its line. It is a
/// reader's evidence like any other: told to the readers as the kind's learned rows
/// (`LessonBook.teaching`), read by `LabelledLayout`, the one layout reader, where the issuer
/// prints the value, never by code of its own; `ReadingArbiter` still decides between what every
/// reader read, and a label outside the kind's table only fills what the table misses
/// (`ReadingArbiter.admitsLearned`).
public struct CaptureLesson: Hashable, Codable, Sendable {
    public let issuer: IssuerKey
    public let kind: CaptureDocumentKind
    public let field: CaptureFieldKey
    /// The label as printed: a few words, no digits (`CaptureLessonLearner.accepts`).
    public let label: String

    public init(issuer: IssuerKey, kind: CaptureDocumentKind, field: CaptureFieldKey, label: String) {
        self.issuer = issuer
        self.kind = kind
        self.field = field
        self.label = label
    }

    /// The label as the readers compare it, folded like every row of a label table.
    var folded: String { RomanianText.fold(label) }

    /// The lesson's own id: the same issuer, kind, field and label give the same id on every
    /// device, so two devices that learn the same lesson keep one record (`RecordsMeet`).
    public var id: UUID {
        NameBasedID.make("issuer-lesson", [issuer.rawValue, kind.rawValue, field.rawValue, folded])
    }

    /// Whether the two give one label of one issuer's paper to two different values. Learned from
    /// two papers, the newer stands (`LessonBook.outranked`); found on one paper, neither is learned.
    func contradicts(_ other: CaptureLesson) -> Bool {
        issuer == other.issuer && kind == other.kind && field != other.field && folded == other.folded
    }
}

/// Every lesson the binder keeps, as one capture's readers are told them, the oldest first. A
/// value, so it goes with the reading (`CaptureReadingSource.lessons`) and a page read again as
/// another kind is read with the same lessons.
public struct LessonBook: Hashable, Codable, Sendable {
    /// In the order they were learned: of two that contradict each other, the later stands.
    public let lessons: [CaptureLesson]

    public init(_ lessons: [CaptureLesson]) {
        self.lessons = lessons
    }

    public static let empty = LessonBook([])

    /// How far to the right of a learned label its value may sit on its row, in line heights:
    /// anywhere, as long as nothing stands between them ("Total de plată …… 123,45 lei").
    static let rowReach = Double.infinity

    /// What a value read at a learned label is worth: more than a guess of the kind's readers and
    /// a label of the kind's own read on rows joined across a column, less than a value a check
    /// proves. A lesson under a label outside the kind's table never stands against a value the
    /// kind's readers read at one of the kind's own labels (`ReadingArbiter.admitsLearned`): it
    /// fills what the table misses.
    static let readingConfidence = 0.85

    public var isEmpty: Bool { lessons.isEmpty }

    /// What keeps lessons, in the order they were learned (`learnedAt`), the order that says which
    /// of two that contradict each other stands (`outranked`). Two learned at the same moment go by
    /// their ids, so every phone puts the same ones in the same order.
    static func inOrder<Row>(_ rows: [Row], learnedAt: (Row) -> Date, id: (Row) -> UUID) -> [Row] {
        rows.sorted { one, other in
            let first = learnedAt(one), second = learnedAt(other)
            return first != second ? first < second : id(one).uuidString < id(other).uuidString
        }
    }

    /// The lessons a newer one contradicts (`CaptureLesson.contradicts`), of `lessons` in the order
    /// they were learned: one label given to two values of one issuer's paper, by two papers, two
    /// devices or a backup. The value learned last is what the issuer prints there now; the others
    /// don't stand.
    static func outranked(_ lessons: [CaptureLesson]) -> Set<CaptureLesson> {
        Set(byLabel(lessons).values.flatMap { group in group.filter { $0.field != group.last?.field } })
    }

    /// The lessons of one paper that contradict each other: a label it prints two values under says
    /// neither, whichever was found first.
    static func disputed(_ lessons: [CaptureLesson]) -> Set<CaptureLesson> {
        Set(byLabel(lessons).values.filter { Set($0.map(\.field)).count > 1 }.joined())
    }

    /// `lessons` by the label they are about: one issuer's, on one kind of paper, in their order.
    private static func byLabel(_ lessons: [CaptureLesson]) -> [[String]: [CaptureLesson]] {
        Dictionary(grouping: lessons) { [$0.issuer.rawValue, $0.kind.rawValue, $0.folded] }
    }

    /// The lessons that stand for an issuer's papers of a kind: every one no newer one contradicts.
    func standing(for issuer: IssuerKey, kind: CaptureDocumentKind) -> [CaptureLesson] {
        let mine = lessons.filter { $0.issuer == issuer && $0.kind == kind }
        let out = Self.outranked(mine)
        return mine.filter { !out.contains($0) }
    }

    /// `profile` with what was learned of `issuer`'s papers of its kind told to its readers, for
    /// one read (`CaptureKindProfile.learnedLabels`, read before the kind's own by position), each
    /// field's longer wordings first, as a label table orders them. The profile as it is for an issuer
    /// nothing was learned of, or a kind that learns nothing (`learnsIssuerLabels`).
    func teaching(_ profile: CaptureKindProfile, issuer: IssuerKey?) -> CaptureKindProfile {
        guard let issuer, profile.learnsIssuerLabels else { return profile }
        let mine = standing(for: issuer, kind: profile.kind)
        guard !mine.isEmpty else { return profile }
        var taught = profile
        taught.learnedLabels = Dictionary(grouping: mine, by: \.field)
            .sorted { $0.key.rawValue < $1.key.rawValue }
            .map { entry in
                (entry.key, Set(entry.value.map(\.folded)).sorted { $0.count != $1.count ? $0.count > $1.count : $0 < $1 })
            }
        return taught
    }
}

extension CaptureKindProfile {
    /// Whether capture learns its issuers' labels from what the person saves: every kind but a
    /// personal document or a talon (`DocumentKind.identity`), whose issuer is the state and whose
    /// values are the holder's.
    var learnsIssuerLabels: Bool { documentKind != .identity }
}
