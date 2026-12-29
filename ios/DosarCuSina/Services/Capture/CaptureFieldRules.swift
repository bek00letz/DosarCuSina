import Foundation

/// Which fields belong on which kind of document, applied after every tier
/// (patterns, on-device model, Gemini), so no tier can put a field where it
/// doesn't belong: an ID card has no line items or totals, and an invoice never
/// carries a personal number, birth date or sex.
extension CaptureDocumentKind {

    /// Fields that identify a person. Only personal documents may carry them.
    static let personalKeys: Set<CaptureFieldKey> = [.personalNumber, .birthDate, .sex, .nationality]

    /// Whether a field may appear on this kind of document (`CaptureKindProfile.allows`).
    func allows(_ key: CaptureFieldKey) -> Bool { profile.allows(key) }

    /// Fields only bills and contracts carry: where the service is supplied, whether the bank
    /// pays it and how the meter's index was taken. A policy or a receipt has none of them,
    /// whatever a model reads into it.
    static let subscriptionKeys: Set<CaptureFieldKey> = [.supplyAddress, .directDebit, .meterReading]

    /// Fields only a policy carries: who it insures and their bonus-malus class, the sum it
    /// insures for and where the home it insures is.
    static let policyKeys: Set<CaptureFieldKey> = [.policyholder, .policyholderPersonalNumber, .bonusMalusClass, .insuredSum, .insuredAddress]

    /// Fields only personal documents carry: what a cazier says, a bank card's network and
    /// last four digits.
    static let personalDocumentKeys: Set<CaptureFieldKey> = [.recordResult, .cardNetwork, .cardLastFour]

    /// The longest description a line item can have; anything longer is prose
    /// (terms, consent clauses), not something done or bought.
    static let lineItemMaxLength = 90

    /// Keeps only lines that look like lines: a short description with letters, and
    /// an amount above zero or a part the catalog knows.
    static func realLineItems(_ items: [CaptureLineItem]) -> [CaptureLineItem] {
        items.filter { item in
            let description = item.description.trimmingCharacters(in: .whitespacesAndNewlines)
            guard description.count <= lineItemMaxLength, description.contains(where: \.isLetter) else { return false }
            return (item.amount?.amount ?? 0) > 0 || item.componentKey != nil
        }
    }

    /// The fields a document of this kind usually carries, from its profile (identity
    /// documents' come from their templates in `IdentityTemplates`). Both language models
    /// are asked for these (`ModelQuestions`), and every one is kept (`allows`).
    var expectedKeys: [CaptureFieldKey] { profile.expectedKeys }

    /// Fields that, found by the pattern tiers with good confidence, make the on-device
    /// model unnecessary: the profile's (`CaptureKindProfile.essentialKeys`).
    var essentialKeys: [CaptureFieldKey] { profile.essentialKeys }

    /// The fields every document of this kind prints that a reading doesn't have, in the
    /// kind's order: what was missed (`CaptureKindProfile.alwaysPrintedKeys`). A value only
    /// guessed at, one the review would ask to check (`CaptureField.needsCheck`: placed by the
    /// numbers' order, or failing its format), counts as missed too: a better look may read it
    /// where it is printed. A reading that misses one is looked at a second time
    /// (`CaptureEngine.looksAgain`), and the reading that misses fewer is kept
    /// (`CaptureEngine.readingScore`). Empty for a kind nothing says all of whose papers print
    /// a field (an invoice, a bank card).
    func missingExpectedFields(_ fields: [CaptureField]) -> [CaptureFieldKey] {
        profile.alwaysPrintedKeys.missing(from: fields)
    }

    /// Whether a reading of this kind has none of the fields every such document prints:
    /// nothing of what makes it this document was read (`missingExpectedFields` lists them all).
    func lacksExpectedFields(_ fields: [CaptureField]) -> Bool {
        let printed = profile.alwaysPrintedKeys
        return !printed.isEmpty && missingExpectedFields(fields).count == printed.count
    }

    /// Whether the patterns already read everything that matters on this document.
    func isComplete(_ fields: [CaptureField], minimumConfidence: Double = 0.6) -> Bool {
        let keys = essentialKeys
        guard !keys.isEmpty else { return false }
        return keys.allSatisfy { key in fields.contains { $0.key == key && $0.confidence >= minimumConfidence } }
    }
}

extension CaptureKindProfile {
    /// Whether a field may be kept on a document of this kind, decided from the profile
    /// alone, so what a kind is asked and what it keeps can't disagree:
    /// - every field it is asked for (`expectedKeys`) is kept;
    /// - a personal document keeps only what its templates read, what its machine-readable
    ///   zone gives when its templates have one, its holder and its variant: a bank card has
    ///   no CNP, a cazier no total, an identity card no line items;
    /// - any other kind keeps what belongs to no other family: never a person's own data
    ///   or a personal document's; lines only when it lists what was done or bought; who and
    ///   what a policy insures only on a policy; the supply address and direct debit only on a
    ///   subscription's paper; and one number of its own (`numberKey`: a policy's is its
    ///   policy number, never a second "Serie și număr" beside it).
    func allows(_ key: CaptureFieldKey) -> Bool {
        if expectedKeys.contains(key) { return true }
        if documentType != nil { return personalDocumentFields.contains(key) }
        if key == .lineItems { return carriesLineItems }
        if CaptureDocumentKind.policyKeys.contains(key) { return readsCover }
        if key == .documentNumber { return numberKey == .documentNumber }
        if CaptureDocumentKind.subscriptionKeys.contains(key) { return filing == .subscription }
        return !CaptureDocumentKind.personalKeys.contains(key) && !CaptureDocumentKind.personalDocumentKeys.contains(key)
    }

    /// A subscription's paper keeps only the codes its service has, after every reader
    /// (`SubscriptionCode.keeping`): an internet contract carries no POD. Any other kind, or a
    /// paper whose service isn't known, keeps what it read.
    func keepingServiceCodes(_ fields: [CaptureField]) -> [CaptureField] {
        guard filing == .subscription else { return fields }
        return SubscriptionCode.keeping(fields, service: fields.first { $0.key == .serviceKind }?.value.text)
    }

    /// What a personal document keeps besides what it is asked: what its templates read, its
    /// machine-readable zone's values when its templates read one, its holder and variant.
    private var personalDocumentFields: Set<CaptureFieldKey> {
        var keys = IdentityTemplates.fieldKeys(for: kind).union([.holderName, .documentVariant])
        if IdentityTemplates.all.contains(where: { $0.kind == kind && !$0.machineReadableFormats.isEmpty }) {
            keys.formUnion(CaptureAnalyzer.machineReadableKeys)
        }
        return keys
    }
}

extension CaptureFieldKey {
    /// `text` as this field keeps it, or nil when it isn't one: the field's own check, the same
    /// for whoever read it (a label learned of an issuer, `LabelledLayout.field`; a model's
    /// answer, `ModelAnswerMapper`). The person's own number is a mobile one, written the way the
    /// phone reads it („0700 000 000”); an address names a place and is no paragraph; direct debit
    /// is a statement that the bill is paid so, never an offer of it. A field with no check of
    /// its own keeps the text as it is.
    func checked(_ text: String) -> String? {
        switch self {
        case .phoneNumber:
            ContractReader.isMobileNumber(text) ? ContractReader.displayPhone(text) : nil
        case .supplyAddress:
            text.count <= ContractReader.addressMaxLength && PostalAddress(text) != nil ? text : nil
        case .directDebit:
            ContractReader.statesDirectDebit(text) ? text : nil
        default:
            text
        }
    }
}

extension Array where Element == CaptureFieldKey {
    /// These keys, but those a reading has a value of that stands without a check: the one
    /// test of what a reading missed (`CaptureDocumentKind.missingExpectedFields`,
    /// `CaptureEngine.readingScore`).
    func missing(from fields: [CaptureField]) -> [CaptureFieldKey] {
        let read = Set(fields.filter { !$0.needsCheck }.map(\.key))
        return filter { !read.contains($0) }
    }
}
