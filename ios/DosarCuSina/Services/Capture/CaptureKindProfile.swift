import Foundation

/// What one kind of captured document means to the binder, written once for every kind:
/// where it is filed, the deadline it sets and the field that dates it, how it is kept,
/// who issued it, which fields it carries and what it is called.
///
/// Routing (`CaptureRouter`), the field rules (`CaptureFieldRules`), the questions both
/// language models are asked (`ModelQuestions`), the review, its reminder preview and the
/// filer all read this registry, so they can't disagree. Template and blueprint keys are the built-in
/// catalog's own (`BuiltInTemplates`, `BuiltInBlueprints`); a contract test checks that
/// each one resolves. How early a deadline reminds comes only from its blueprint.
struct CaptureKindProfile: Sendable {
    /// How a document of this kind lands in the binder.
    enum Filing: Sendable, Equatable {
        /// It makes a section of its own: an identity document, a car, a product.
        case newSection
        /// It goes into the section it is about: the car its policy covers, the pet.
        case intoSection
        /// It belongs to an ongoing contract: a subscription found by its codes or made under its home.
        case subscription
        /// It is only kept, with no section suggested.
        case keepOnly
    }

    /// How the document's title is made.
    enum TitleRule: Sendable {
        /// The kind's name.
        case name
        /// A shorter name than the kind's own, for the paper itself: "Fișă veterinar".
        case fixed(LocalizedStringResource)
        /// The kind's name and the year it starts: "Poliță RCA 2026".
        case nameAndYear
        /// The kind's short word and the firm: "Factură ENGIE Romania S.A.".
        case wordAndProvider(LocalizedStringResource)
        /// The product bought, else the kind's name.
        case product
    }

    /// What the day a document's deadline follows means, said once per kind by the review
    /// (`CaptureReminderPreview`): an ITP report's expiry is the day its inspection stops being
    /// valid, a bill's due date the day to pay it by.
    enum DayMeaning: Sendable, CaseIterable {
        /// „Expiră pe 12 august 2031.”: an identity document, a policy.
        case expires
        /// „ITP-ul e valabil până pe …”: an inspection report.
        case inspectionValidUntil
        /// „De plătit până pe …”: a bill.
        case payBy
        /// „Perioada minimă se termină pe …”: a contract.
        case minimumPeriodEnds
        /// „Garanția se termină pe …”: a receipt, a warranty certificate.
        case warrantyEnds
        /// „Următoarea doză e pe …”: a vet's record.
        case nextDose
    }

    /// The paper's noun as the review's sentences use it: what is written on it or in it
    /// („Pe factură scrie”, „În contract scrie”, „Nu am găsit date pe cartea de identitate”),
    /// the paper itself („Scanează factura”, a section's empty Acte), and which pronoun it takes,
    /// so „O păstrez” never follows a contract (`CompletionShape.Paper.Gender`, the one list of
    /// genders).
    struct Noun: Sendable {
        /// Whether what a paper says is written on it, like a bill or a card, or in it, like a
        /// contract, a policy or a booklet.
        enum Surface: Sendable, CaseIterable {
            /// „Pe factură scrie”, „pe card”.
            case on
            /// „În contract scrie”, „în poliță”, „în pașaport”.
            case inside
        }

        let surface: Surface
        /// After its preposition: „factură”, „contract”, „cartea de identitate”.
        let afterPreposition: LocalizedStringResource
        /// The paper itself, with its article: „factura”, „contractul”, „raportul ITP”.
        let definite: LocalizedStringResource
        /// „O pun” for a bill or a policy, „îl pun” for a contract or a report.
        let gender: CompletionShape.Paper.Gender

        init(_ surface: Surface, _ afterPreposition: LocalizedStringResource, the definite: LocalizedStringResource,
             _ gender: CompletionShape.Paper.Gender) {
            self.surface = surface
            self.afterPreposition = afterPreposition
            self.definite = definite
            self.gender = gender
        }
    }

    let kind: CaptureDocumentKind
    /// The built-in category a document of this kind is filed in, when it has one. For a
    /// policy, the category follows its cover (`deadline(cover:hasVehicle:)`).
    let templateKey: String?
    let filing: Filing
    /// The deadline the document sets, as a blueprint of `templateKey`. Nil when it sets none,
    /// or when it follows the cover (`readsCover`).
    let blueprintKey: String?
    /// A policy: what it covers decides its category and its deadline.
    let readsCover: Bool
    /// The cover a policy of this kind has when its page names none.
    let defaultCover: String?
    /// The field whose day the deadline follows: an expiry, a due date, the next dose.
    let deadlineField: CaptureFieldKey?
    /// What that day means, as the review says it ("Expiră pe", "De plătit până pe"); nil
    /// exactly when there is no such field (`ReviewCopyRulesTests`).
    let dayMeaning: DayMeaning?
    /// The fields that date the document itself, first found wins.
    let documentDateFields: [CaptureFieldKey]
    /// How the filed document is kept.
    let documentKind: DocumentKind
    /// `document.type` for a personal document.
    let documentType: String?
    /// The trade of the firm or person who issued it, when they are worth keeping in Agendă.
    let trade: ProviderTrade?
    /// The fields a document of this kind usually carries (a personal document's are what
    /// its `IdentityTemplates` read). Apple's on-device model is asked for exactly these,
    /// and the AI provider for these first (`ModelQuestions`).
    let expectedKeys: [CaptureFieldKey]
    /// The fields every document of this kind prints, so a reading without one missed it: a
    /// personal document's, from its templates (`IdentityTemplates.alwaysPrintedKeys`); none
    /// for any other kind, whose papers differ by who issued them.
    var alwaysPrintedKeys: [CaptureFieldKey] = []
    /// It lists what was done or bought, line by line ("Ce s-a făcut").
    let carriesLineItems: Bool
    /// An invoice with parts and jobs: it opens the visit form, not the plain review.
    let opensVisitFlow: Bool
    /// It is also something that happened, worth a line in the section's history.
    let logsHistory: Bool
    /// The values that can find the section it belongs to: a plate, a microchip.
    let identifierKeys: [CaptureFieldKey]
    /// What the kind is called, in a few words, for the review's header.
    let name: LocalizedStringResource
    /// How the review names the paper inside a sentence, and the pronoun its noun takes
    /// („Unde o pun” for a bill, „Unde îl pun” for a contract).
    let noun: Noun
    let titleRule: TitleRule
    /// What the language models are told this kind is.
    let modelDescription: String
    /// A bill to pay: its deadline is made only when the person asks for it ("Amintește-mi
    /// să o plătesc"), its total is its subscription's last bill, it finds its subscription
    /// as a bill, and a payment barcode on it says what it is.
    var isBill = false
    /// What a new section made from it is called.
    var sectionName: SectionNameRule = .title
    /// Its photo is kept only when the person asks ("Păstrează și poza cardului"): a bank
    /// card's photo shows its whole number, which the binder never keeps otherwise.
    var photoIsOptIn = false
    /// The printed labels of this kind's own values, as data, folded. A bill's are read as a
    /// layout (`BillReader` through `LabelledLayout`: longer wordings win, and a value is
    /// never another label); every other kind's by the shared readers the analyzer runs
    /// for it, told this table (`labels(for:)`): a policy's expiry, period, claims line and
    /// class, an ITP report's next inspection, a vet's vaccine, booster and microchip, a
    /// receipt's date, warranty and serial number, a talon's CIV and numbered fields. A new
    /// wording is a new row, read without code. What every document prints the same way (its issue date, its total, a VIN, the
    /// odometer, an invoice's number, the tax ID) is `commonLabels`. A value printed in parts
    /// (a policy's, an invoice's, the CIV's number) is a row like any other, read as one value
    /// with the other fields' labels that start the same way (`CompositeLabels.table(for:)`).
    var labels: [(CaptureFieldKey, [String])] = []
    /// What capture learned an issuer prints under its labels, for one read of that issuer's
    /// paper (`LessonBook.teaching`). Read where the issuer prints each value, through
    /// `LabelledLayout` over the page's lines with their positions, beside the kind's own readers
    /// (`CaptureAnalyzer`): a label outside the kind's table only fills what they miss
    /// (`ReadingArbiter.admitsLearned`). Never told to the kind's line readers, so a lesson is
    /// read one way.
    /// Empty in the registry.
    var learnedLabels: [(CaptureFieldKey, [String])] = []
    /// A payment barcode on it is its payment code (a bill, a service invoice, any other paper).
    var readsPaymentCode = false
    /// An identity document (passport, identity card, driving licence): it belongs in a
    /// sensitive category by default, and a reading without its essentials is weak
    /// (`ReadingArbiter.weaknesses`).
    var isIdentityDocument = false
    /// The fields that, read by the phone's own tiers with good confidence, make the
    /// on-device model unnecessary (`isComplete`), and without which an identity document's
    /// reading is weak (`ReadingArbiter.weaknesses`). Empty means the model always helps.
    var essentialKeys: [CaptureFieldKey] = []
    /// Its machine-readable zone is printed on its back (an identity card): read from the
    /// front alone, the review offers to add the back, and the zone's values are said to be
    /// "Pe spatele actului".
    var hasMachineReadableBack = false
    /// Its number is shaped like a card's, which other digits can be too: the number names
    /// this kind only beside the kind's own cues (`CardNumberCues`, read by
    /// `DocumentClassifier`). A bank card's.
    var cardNumberCues: CardNumberCues? = nil
    /// How it says its meter's index was taken, estimated or read (`MeterReadingCues`, read by
    /// `BillReader`). A utility bill's.
    var meterReadingCues: MeterReadingCues? = nil

    /// Whether a document of this kind, going to a section whose category logs `visit`, opens the
    /// visit form rather than the review: an invoice with parts and jobs (`opensVisitFlow`), for a
    /// category whose visits ask for a paper (`VisitShape.paper`). The form is the section's kind's
    /// (a doctor's invoice files a doctor's visit, with its own fields); a category with no visits,
    /// or none that keep a paper, gets the paper filed as a document by the review.
    func opensVisit(into visit: VisitKind) -> Bool {
        opensVisitFlow && visit.shape?.paper != nil
    }

    /// How a new section made from a document is named.
    enum SectionNameRule: Sendable {
        /// The document's title.
        case title
        /// The holder, for a new person.
        case holder
        /// The car: make and model, else the plate, else "Mașina".
        case vehicle
        /// The ongoing contract: the firm and the service.
        case subscription
        /// The pet's name, else "Animalul".
        case pet
        /// A fixed name: "Sănătate".
        case fixed(LocalizedStringResource)
    }

    /// The name of a new section made from a document of this kind.
    func newSectionName(fields: [CaptureFieldKey: CaptureValue], holder: String?, title: String) -> String {
        switch sectionName {
        case .title: return title
        case .holder: return holder ?? title
        case .vehicle:
            let makeModel = [fields[.make]?.text, fields[.model]?.text].compactMap { $0 }.joined(separator: " ")
            if !makeModel.isEmpty { return makeModel }
            return fields[.licensePlate]?.text ?? String(localized: "Mașina")
        case .subscription: return SubscriptionNaming.name(provider: fields[.provider]?.text, service: fields[.serviceKind]?.text)
        case .pet: return fields[.petName]?.text ?? String(localized: "Animalul")
        case .fixed(let name): return String(localized: name)
        }
    }

    // MARK: Labels

    /// The wordings this kind prints `key` under: every row of its own table for `key`,
    /// else the one every document shares (`commonLabels`). Empty when none has one.
    func labels(for key: CaptureFieldKey) -> [String] {
        let own = Self.labels(for: key, in: labels)
        return own.isEmpty ? Self.commonLabels(for: key) : own
    }

    /// Every wording the kind's own table and the shared one give a field other than `key`: a
    /// label the kind reads as another value, never one an issuer's lesson may give `key`.
    func wordings(otherThan key: CaptureFieldKey) -> Set<String> {
        Set((labels + Self.commonLabels).filter { $0.0 != key }.flatMap { $0.1 })
    }

    /// Every wording the kind's own table and the shared one give `key`.
    func wordings(of key: CaptureFieldKey) -> Set<String> {
        Set((labels + Self.commonLabels).filter { $0.0 == key }.flatMap { $0.1 })
    }

    /// The wordings every document prints `key` under, whatever its kind.
    static func commonLabels(for key: CaptureFieldKey) -> [String] {
        labels(for: key, in: commonLabels)
    }

    /// The addresses a policy is read with (`ContractReader.address(_:in:labels:)`): its own row
    /// for the home it insures, and where its holder lives or a firm is based, never read as it.
    var insuredAddressLabels: [(ContractReader.AddressLabel, [String])] {
        [(.place, labels(for: .insuredAddress)), (.other, CaptureLexicon.holderAddressLabels)]
    }

    /// Every wording of `table`'s rows for `key`, for a reader told one table of its kind
    /// (a policy's number and holder, a contract's codes).
    static func labels(for key: CaptureFieldKey, in table: [(CaptureFieldKey, [String])]) -> [String] {
        table.filter { $0.0 == key }.flatMap { $0.1 }
    }

    // MARK: Lookup

    static func of(_ kind: CaptureDocumentKind) -> CaptureKindProfile {
        // Every kind has exactly one entry (`CaptureKindProfileTests`).
        all.first { $0.kind == kind } ?? other
    }

    // MARK: Deadlines

    /// Where a policy's details go and which deadline it sets, by its cover.
    static let coverDeadlines: [String: (templateKey: String, blueprintKey: String)] = [
        InsuranceCover.rca: (BuiltInTemplates.Key.vehicle, BuiltInBlueprints.vehicleRCA),
        InsuranceCover.casco: (BuiltInTemplates.Key.vehicle, BuiltInBlueprints.vehicleCASCO),
        InsuranceCover.pad: (BuiltInTemplates.Key.home, BuiltInBlueprints.homePAD),
        InsuranceCover.home: (BuiltInTemplates.Key.home, BuiltInBlueprints.homeInsurance),
    ]

    /// The covers a policy of this kind can have: an RCA policy is RCA; any other policy is
    /// CASCO, PAD or a home's optional one (an RCA is a kind of its own).
    var covers: [String] {
        guard readsCover else { return [] }
        return defaultCover.map { [$0] } ?? InsuranceCover.all.filter { $0 != InsuranceCover.rca }
    }

    /// The cover of a policy: as read or chosen (one this kind can have), else this kind's
    /// own (RCA), else CASCO for a policy that names a car, else a home's optional policy.
    /// Nil for a kind that isn't a policy.
    func cover(read: String?, hasVehicle: Bool) -> String? {
        guard readsCover else { return nil }
        if let read = InsuranceCover.key(for: read), covers.contains(read) { return read }
        if let defaultCover { return defaultCover }
        return hasVehicle ? InsuranceCover.casco : InsuranceCover.home
    }

    /// The category and the deadline a document of this kind sets, its cover taken into account.
    func deadline(cover: String?) -> (templateKey: String, blueprintKey: String)? {
        if readsCover { return cover.flatMap { Self.coverDeadlines[$0] } }
        guard let templateKey, let blueprintKey else { return nil }
        return (templateKey, blueprintKey)
    }

    /// The papers a section of a category keeps in its Acte, as capture files them: the kinds
    /// filed into the category (by their own category, a policy by its covers), never a bill or a
    /// visit's invoice (they open from Istoric) nor a personal document (a section of its own).
    /// In the registry's order, each noun once: a car's talon, policy and ITP report.
    static func papersKept(inCategory templateKey: String) -> [Noun] {
        var named = Set<String>()
        return all.filter { profile in
            guard !profile.isBill, !profile.opensVisitFlow, profile.documentType == nil else { return false }
            return profile.templateKey == templateKey || profile.covers.contains { coverDeadlines[$0]?.templateKey == templateKey }
        }
        .map(\.noun)
        .filter { named.insert(String(localized: $0.definite)).inserted }
    }

    /// Whether a photo of some kind of document sets this deadline of this category (an ITP
    /// report the car's ITP, a policy the deadline of its cover): what "Adaugă o secțiune" says
    /// a deadline left for later can come from (`AddSectionForm.laterNote(for:)`).
    static func photoSetsDeadline(_ blueprintKey: String, inCategory templateKey: String) -> Bool {
        if coverDeadlines.values.contains(where: { $0.templateKey == templateKey && $0.blueprintKey == blueprintKey }) { return true }
        return all.contains { $0.templateKey == templateKey && $0.blueprintKey == blueprintKey }
    }

    /// The category it is filed in, its cover taken into account.
    func filedTemplateKey(cover: String?) -> String? {
        deadline(cover: cover)?.templateKey ?? templateKey
    }

    // MARK: Words

    /// What the document is, in a few words: "Poliță RCA". A personal document takes its
    /// type's own name ("Carte de identitate"), the one the binder uses everywhere.
    var title: String { documentType.flatMap(DocumentType.label(for:)) ?? String(localized: name) }

    /// A name a person recognises, for the document and a new section: "Poliță RCA 2026",
    /// "Factură ENGIE Romania S.A.", the product's name.
    func defaultTitle(fields: [CaptureFieldKey: CaptureValue]) -> String {
        switch titleRule {
        case .name:
            return title
        case .fixed(let name):
            return String(localized: name)
        case .nameAndYear:
            guard let year = fields[.startDate]?.day?.year ?? fields[.issueDate]?.day?.year else { return title }
            return "\(title) \(String(year))"
        case .wordAndProvider(let word):
            let word = String(localized: word)
            return fields[.provider]?.text.map { "\(word) \($0)" } ?? word
        case .product:
            return fields[.productName]?.text ?? title
        }
    }

    // MARK: Registry

    /// The dates a document is usually dated by, first found wins.
    private static let issuedOn: [CaptureFieldKey] = [.issueDate, .startDate, .purchaseDate]

    static let all: [CaptureKindProfile] = [
        identity(.passport, type: DocumentType.passport, name: "Pașaport", noun: Noun(.inside, "pașaport", the: "pașaportul", .masculine),
                 model: "passport data page", isIdentityDocument: true),
        identity(.identityCard, type: DocumentType.idCard, name: "Carte de identitate", noun: Noun(.on, "cartea de identitate", the: "cartea de identitate", .feminine),
                 model: "identity card", isIdentityDocument: true, hasMachineReadableBack: true),
        identity(.residencePermit, type: DocumentType.residencePermit, name: "Permis de ședere", noun: Noun(.on, "permisul de ședere", the: "permisul de ședere", .masculine),
                 model: "residence permit (permis de ședere) of a non-EU citizen; its nationality is the holder's citizenship", isIdentityDocument: true,
                 hasMachineReadableBack: true),
        identity(.drivingLicence, type: DocumentType.drivingLicence, name: "Permis de conducere", noun: Noun(.on, "permisul de conducere", the: "permisul de conducere", .masculine),
                 model: "EU driving licence", isIdentityDocument: true),
        identity(.criminalRecord, type: DocumentType.criminalRecord, name: "Cazier", noun: Noun(.inside, "cazier", the: "cazierul", .masculine),
                 model: "Romanian criminal record certificate (certificat de cazier judiciar, fiscal or auto)"),
        identity(.healthInsuranceCard, type: DocumentType.euHealthCard, name: "Card european de sănătate", noun: Noun(.on, "cardul de sănătate", the: "cardul de sănătate", .masculine),
                 model: "European health insurance card"),
        identity(.bankCard, type: DocumentType.bankCard, name: "Card bancar", noun: Noun(.on, "cardul bancar", the: "cardul bancar", .masculine),
                 model: "bank card (debit or credit); never copy its full number, only its last four digits", photoIsOptIn: true,
                 cardNumberCues: bankCardCues),
        identity(.greenCard, type: DocumentType.greenCard, name: "Carte verde", noun: Noun(.on, "cartea verde", the: "cartea verde", .feminine),
                 model: "green card (international motor insurance card, carte verde), not the RCA policy itself"),
        identity(.electronicSignature, type: DocumentType.eSignature, name: "Semnătură electronică", noun: Noun(.inside, "certificat", the: "semnătura electronică", .feminine),
                 model: "qualified electronic signature certificate (certificat calificat de semnătură electronică)"),
        CaptureKindProfile(
            kind: .vehicleRegistration, templateKey: BuiltInTemplates.Key.vehicle, filing: .newSection, blueprintKey: nil,
            readsCover: false, defaultCover: nil, deadlineField: nil, dayMeaning: nil, documentDateFields: issuedOn,
            documentKind: .identity, documentType: nil, trade: nil,
            expectedKeys: [.licensePlate, .vin, .civNumber, .make, .model, .firstRegistrationDate],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: false, identifierKeys: [.licensePlate, .vin],
            name: "Talon (certificat de înmatriculare)", noun: Noun(.inside, "talon", the: "talonul", .masculine), titleRule: .fixed("Certificat de înmatriculare"),
            modelDescription: "vehicle registration certificate", sectionName: .vehicle,
            labels: registrationLabels
        ),
        CaptureKindProfile(
            kind: .rcaPolicy, templateKey: BuiltInTemplates.Key.vehicle, filing: .intoSection, blueprintKey: nil,
            readsCover: true, defaultCover: InsuranceCover.rca, deadlineField: .expiryDate, dayMeaning: .expires, documentDateFields: issuedOn,
            documentKind: .policy, documentType: nil, trade: .insurer,
            expectedKeys: [.provider, .providerTaxID, .policyNumber, .coverageType, .startDate, .expiryDate, .total, .claimsPhone, .licensePlate, .vin, .bonusMalusClass,
                           .policyholder],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: true, identifierKeys: [.licensePlate, .vin],
            name: "Poliță RCA", noun: Noun(.inside, "poliță", the: "polița", .feminine), titleRule: .nameAndYear,
            modelDescription: "compulsory motor insurance (RCA) policy", sectionName: .vehicle,
            labels: policyLabels
        ),
        CaptureKindProfile(
            kind: .insurancePolicy, templateKey: nil, filing: .intoSection, blueprintKey: nil,
            readsCover: true, defaultCover: nil, deadlineField: .expiryDate, dayMeaning: .expires, documentDateFields: issuedOn,
            documentKind: .policy, documentType: nil, trade: .insurer,
            expectedKeys: [.provider, .providerTaxID, .policyNumber, .coverageType, .startDate, .expiryDate, .total, .insuredSum, .claimsPhone,
                           .licensePlate, .insuredAddress, .policyholder],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: false, identifierKeys: [.licensePlate, .vin],
            name: "Poliță de asigurare", noun: Noun(.inside, "poliță", the: "polița", .feminine), titleRule: .name, modelDescription: "insurance policy (CASCO, home or other)",
            labels: policyLabels
        ),
        CaptureKindProfile(
            kind: .utilityInvoice, templateKey: BuiltInTemplates.Key.subscription, filing: .subscription, blueprintKey: SubscriptionFields.billBlueprint,
            readsCover: false, defaultCover: nil, deadlineField: .dueDate, dayMeaning: .payBy, documentDateFields: issuedOn,
            documentKind: .invoice, documentType: nil, trade: nil,
            expectedKeys: [.provider, .serviceKind, .invoiceNumber, .issueDate, .dueDate, .total, .clientCode, .contractNumber, .account, .podCode, .clcCode,
                           .placeCode, .phoneNumber, .meterIndex, .meterReading, .supplyAddress, .directDebit],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: true, identifierKeys: subscriptionCodes,
            name: "Factură de utilități", noun: Noun(.on, "factură", the: "factura", .feminine), titleRule: .wordAndProvider("Factură"),
            modelDescription: "utility, internet, TV or phone bill", isBill: true, sectionName: .subscription,
            labels: billLabels, readsPaymentCode: true, meterReadingCues: billReadingCues
        ),
        CaptureKindProfile(
            kind: .contract, templateKey: BuiltInTemplates.Key.subscription, filing: .subscription, blueprintKey: SubscriptionFields.minimumEndsBlueprint,
            readsCover: false, defaultCover: nil, deadlineField: .minimumPeriodEnd, dayMeaning: .minimumPeriodEnds, documentDateFields: issuedOn,
            documentKind: .contract, documentType: nil, trade: nil,
            expectedKeys: [.provider, .serviceKind, .contractNumber, .clientCode, .account, .startDate, .minimumMonths, .minimumPeriodEnd, .monthlyPrice,
                           .phoneNumber, .podCode, .clcCode, .placeCode, .supplyAddress],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: false, identifierKeys: subscriptionCodes,
            name: "Contract sau act adițional", noun: Noun(.inside, "contract", the: "contractul", .masculine), titleRule: .wordAndProvider("Contract"),
            modelDescription: "contract, addendum or contract summary (fișă de sinteză) for a utility, internet, TV, a phone plan or another subscription",
            sectionName: .subscription,
            labels: contractLabels
        ),
        CaptureKindProfile(
            kind: .serviceInvoice, templateKey: BuiltInTemplates.Key.vehicle, filing: .intoSection, blueprintKey: nil,
            readsCover: false, defaultCover: nil, deadlineField: nil, dayMeaning: nil, documentDateFields: issuedOn,
            documentKind: .invoice, documentType: nil, trade: .mechanic,
            expectedKeys: [.provider, .providerTaxID, .invoiceNumber, .issueDate, .total, .licensePlate, .vin, .odometer, .lineItems],
            carriesLineItems: true, opensVisitFlow: true, logsHistory: true, identifierKeys: [.licensePlate, .vin],
            name: "Factură de service", noun: Noun(.on, "factură", the: "factura", .feminine), titleRule: .wordAndProvider("Factură"),
            modelDescription: "car service invoice", sectionName: .vehicle,
            readsPaymentCode: true
        ),
        CaptureKindProfile(
            kind: .fiscalReceipt, templateKey: BuiltInTemplates.Key.purchase, filing: .newSection, blueprintKey: BuiltInBlueprints.warrantyEnds,
            readsCover: false, defaultCover: nil, deadlineField: .warrantyUntil, dayMeaning: .warrantyEnds, documentDateFields: issuedOn,
            documentKind: .receipt, documentType: nil, trade: nil,
            expectedKeys: [.retailer, .purchaseDate, .purchasePrice, .productName, .serialNumber, .warrantyMonths, .warrantyUntil, .lineItems],
            carriesLineItems: true, opensVisitFlow: false, logsHistory: false, identifierKeys: [.serialNumber],
            name: "Bon fiscal", noun: Noun(.on, "bon", the: "bonul", .masculine), titleRule: .product, modelDescription: "fiscal receipt",
            labels: purchaseLabels
        ),
        CaptureKindProfile(
            kind: .warrantyCertificate, templateKey: BuiltInTemplates.Key.purchase, filing: .newSection, blueprintKey: BuiltInBlueprints.warrantyEnds,
            readsCover: false, defaultCover: nil, deadlineField: .warrantyUntil, dayMeaning: .warrantyEnds, documentDateFields: issuedOn,
            documentKind: .warranty, documentType: nil, trade: nil,
            expectedKeys: [.retailer, .productName, .serialNumber, .purchaseDate, .warrantyMonths, .warrantyUntil],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: false, identifierKeys: [.serialNumber],
            name: "Certificat de garanție", noun: Noun(.inside, "certificat", the: "certificatul de garanție", .masculine), titleRule: .product, modelDescription: "warranty certificate",
            labels: purchaseLabels
        ),
        CaptureKindProfile(
            kind: .itpReport, templateKey: BuiltInTemplates.Key.vehicle, filing: .intoSection, blueprintKey: BuiltInBlueprints.vehicleITP,
            readsCover: false, defaultCover: nil, deadlineField: .expiryDate, dayMeaning: .inspectionValidUntil, documentDateFields: issuedOn,
            documentKind: .report, documentType: nil, trade: .inspectionStation,
            expectedKeys: [.provider, .licensePlate, .vin, .issueDate, .expiryDate, .odometer],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: true, identifierKeys: [.licensePlate, .vin],
            name: "Raport ITP", noun: Noun(.inside, "raport", the: "raportul ITP", .masculine), titleRule: .name,
            modelDescription: "periodic technical inspection (ITP) report", sectionName: .vehicle,
            labels: inspectionLabels
        ),
        CaptureKindProfile(
            kind: .veterinaryRecord, templateKey: BuiltInTemplates.Key.pet, filing: .intoSection, blueprintKey: BuiltInBlueprints.petVaccine,
            readsCover: false, defaultCover: nil, deadlineField: .nextDoseDate, dayMeaning: .nextDose, documentDateFields: issuedOn,
            documentKind: .report, documentType: nil, trade: .vet,
            expectedKeys: [.provider, .petName, .microchip, .vaccineName, .issueDate, .nextDoseDate],
            carriesLineItems: true, opensVisitFlow: true, logsHistory: true, identifierKeys: [.microchip, .petName],
            name: "Fișă de la veterinar", noun: Noun(.inside, "fișă", the: "fișa", .feminine), titleRule: .fixed("Fișă veterinar"),
            modelDescription: "veterinary record", sectionName: .pet,
            labels: veterinaryLabels
        ),
        CaptureKindProfile(
            kind: .medicalResult, templateKey: BuiltInTemplates.Key.health, filing: .intoSection, blueprintKey: nil,
            readsCover: false, defaultCover: nil, deadlineField: nil, dayMeaning: nil, documentDateFields: issuedOn,
            documentKind: .report, documentType: nil, trade: .doctor,
            expectedKeys: [.provider, .issueDate],
            carriesLineItems: false, opensVisitFlow: false, logsHistory: true, identifierKeys: [],
            name: "Buletin de analize", noun: Noun(.on, "buletinul de analize", the: "buletinul de analize", .masculine), titleRule: .fixed("Buletin de analize"),
            modelDescription: "medical test result", sectionName: .fixed("Sănătate")
        ),
        other,
    ]

    static let other = CaptureKindProfile(
        kind: .other, templateKey: nil, filing: .keepOnly, blueprintKey: nil,
        readsCover: false, defaultCover: nil, deadlineField: nil, dayMeaning: nil, documentDateFields: issuedOn,
        documentKind: .other, documentType: nil, trade: nil,
        expectedKeys: [.provider, .documentNumber, .invoiceNumber, .issueDate, .dueDate, .expiryDate, .total],
        carriesLineItems: true, opensVisitFlow: false, logsHistory: false, identifierKeys: [],
        name: "Alt document", noun: Noun(.on, "document", the: "documentul", .masculine), titleRule: .fixed("Document"), modelDescription: "household document",
        readsPaymentCode: true
    )

    /// A bill's own labels, folded: when it was issued, when to pay it, the meter's index and
    /// how to pay it. The codes it shares with its contract (client code, POD, CLC, contract
    /// number) are `ContractReader`'s. The previous index is a label too, so it is never
    /// read as the new one.
    static let billLabels: [(CaptureFieldKey, [String])] = [
        (.issueDate, ["data emiterii", "data emitere", "data facturii", "data factura", "data facturarii", "data facturare",
                      "emisa la", "emisa pe", "emisa in data de", "data:"]),
        (.dueDate, ["data scadentei", "data scadenta", "scadenta", "scadentei", "scadent la", "scadent pe", "scadent",
                    "data limita de plata", "data limita plata", "termen limita de plata", "termen limita plata", "termen de plata",
                    "termen plata", "de platit pana la", "de achitat pana la", "plateste pana la", "platiti pana la", "achitati pana la"]),
        (.meterIndex, ["index nou autocitit", "index autocitit nou", "index nou citit", "index nou estimat", "index estimat nou", "index nou", "index curent",
                       "index actual", "index citit", "index autocitit", "index estimat", "index citit de distribuitor", "1.8.0"]),
        (.previousMeterIndex, ["index vechi", "index anterior", "index precedent"]),
        // How the index was taken, in a column or a row of its own; its words are `billReadingCues`'.
        (.meterReading, ["tip citire", "tip index", "mod citire", "mod de citire", "modalitate citire", "modalitate de citire",
                         "sursa index", "sursa citirii", "tip factura"]),
        (.paymentCode, ["cod de plata", "codul de plata", "cod plata", "cod pentru plata", "cod bare client", "cod de bare", "cod bare",
                        "cod de inregistrare", "cod inregistrare", "cod de incasare", "cod incasare"]),
    ]

    /// What every document prints the same way, whatever its kind, folded: the day it was
    /// issued (a bill's own wordings are its table's; these are read when they find none),
    /// the amount it states, strongest first (`RomanianFieldExtractor.total`), a VIN printed
    /// in groups after its label, the odometer on a car's papers, an invoice's series and
    /// number (read as one value, `CompositeLabels.table(for:)`), and the issuer's tax ID,
    /// whose dots may be printed or left out ("C.U.I.", "CUI", `RomanianFieldExtractor.taxID`).
    static let commonLabels: [(CaptureFieldKey, [String])] = [
        (.issueDate, ["data emiterii", "data facturii", "data eliberarii", "emisa la", "data:"]),
        (.total, ["total de plata", "total plata", "suma de plata", "rest de plata", "total general",
                  "total factura", "valoare totala", "prima de asigurare", "prima totala", "total cu tva", "de plata"]),
        (.vin, ["vin", "serie sasiu", "seria sasiu", "nr. identificare", "numar de identificare"]),
        (.odometer, ["kilometraj", "km bord", "km la bord", "odometru", "rulaj", "km parcursi"]),
        (.invoiceNumber, ["nr. factura", "nr factura", "numar factura", "numarul facturii", "factura nr", "factura fiscala nr",
                          "factura seria", "seria si numarul facturii", "serie si numar factura", "seria si numarul",
                          "invoice no", "invoice number", "seria", "serie"]),
        (.providerTaxID, ["c.u.i.", "c.i.f.", "cod fiscal", "cod unic de inregistrare", "cod de identificare fiscala"]),
    ]

    /// A vehicle registration certificate's (talon) own labels, folded: the vehicle identity
    /// card's (CIV) series and number (read as one value, `CompositeLabels.table(for:)`), and
    /// the fields it numbers as the EU model does, at the start of their line, their dots
    /// printed or left out (`RomanianFieldExtractor.registrationFields`): D.1 the make, D.3 the
    /// model, B the first registration.
    static let registrationLabels: [(CaptureFieldKey, [String])] = [
        (.civNumber, ["serie civ", "seria civ", "nr. civ", "numar civ", "c.i.v.", "cartea de identitate a vehiculului"]),
        (.make, ["d.1"]),
        (.model, ["d.3"]),
        (.firstRegistrationDate, ["b."]),
    ]

    /// A policy's own labels, RCA or any other: its period of cover (both days on the line),
    /// its end when no period is printed, the line with the claims phone, the class, its
    /// series and number (read as one value, `CompositeLabels.policy(_:besides:)`, with the green
    /// card's header an RCA may print), the policy it renews (so that number is never read as
    /// this one's), who it insures with their CNP (`PolicyholderReader`), the sum it insures for
    /// and where the home it insures is (`ContractReader.address(_:in:labels:)`).
    static let policyLabels: [(CaptureFieldKey, [String])] = [
        (.validityPeriod, ["valabil", "perioada", "valabilitate", "validity", "de la", "asigurare"]),
        (.expiryDate, ["pana la", "expira", "data expirarii", "valabila pana"]),
        (.claimsPhone, ["daune", "dauna", "avizare", "asistenta", "call center", "callcenter", "nonstop", "24/7", "suport clienti"]),
        (.bonusMalusClass, ["bonus", "malus", "clasa"]),
        (.policyNumber, ["seria si numarul politei", "seria si numarul", "seria si nr", "serie si numar", "seria/numarul", "serie/numar",
                         "seria / numarul", "serie / numar", "nr. polita", "nr polita", "numar polita", "numarul politei", "polita nr",
                         "polita seria", "polita rca seria", "serie polita", "seria", "serie"]),
        (.renewedPolicy, ["reinnoieste pad seria", "reinnoieste polita seria", "reinnoieste polita nr", "reinnoieste polita", "reinnoieste pad",
                          "polita anterioara seria", "polita anterioara", "polita reinnoita", "in continuarea politei"]),
        (.policyholder, ["nume/denumire proprietar", "nume / denumire proprietar", "denumire proprietar", "nume proprietar",
                         "proprietar/utilizator", "proprietar / utilizator", "proprietarul vehiculului", "proprietar", "nume asigurat",
                         "asiguratul", "asigurat", "contractant"]),
        (.policyholderPersonalNumber, ["c.u.i. / c.n.p. proprietar", "c.u.i./c.n.p. proprietar", "cui / cnp proprietar", "cui/cnp proprietar",
                                       "c.n.p. proprietar", "cnp proprietar", "c.n.p./c.u.i.", "cnp/cui", "cui/cnp", "cnp asigurat",
                                       "c.n.p. asigurat"]),
        (.insuredSum, ["suma asigurata", "sume asigurate", "valoarea asigurata", "valoare asigurata", "suma asigurarii"]),
        (.insuredAddress, ["adresa locuintei asigurate", "adresa locuinta asigurata", "adresa bunului asigurat", "adresa bunurilor asigurate",
                           "adresa imobilului asigurat", "adresa riscului", "locul asigurarii", "locuinta asigurata"]),
    ]

    /// A contract's own labels, and the codes a bill shares with its contract (client code,
    /// contract number, billing account, POD, CLC, a place code, the phone number of a plan),
    /// matched as whole words and read as one layout by `ContractReader`. Longer wordings win,
    /// so "contract de abonament nr" is a number, never a price. A consumption point printed
    /// under the generic "cod loc de consum" is a place code, which the paper's service then
    /// names (`SubscriptionCode.keeping`: a gas bill's is its CLC). The headings of the EU
    /// contract summary („Fișa de sinteză”, the same for every provider) are rows too: its
    /// date, its services, its price and its duration.
    static let contractLabels: [(CaptureFieldKey, [String])] = [
        (.contractNumber, ["numar contract", "nr. contract", "nr contract", "contract nr", "contractul nr", "numarul contractului",
                           "contract de furnizare nr", "contract de abonament nr", "contract de prestari servicii nr",
                           "act aditional nr", "nr. contractului", "contract numarul"]),
        (.startDate, ["data intrarii in vigoare", "intra in vigoare la", "intra in vigoare", "data inceperii", "data incheierii",
                      "incheiat la data de", "incheiat astazi", "data semnarii", "data activarii", "incepand cu data de", "data de inceput",
                      "data instalarii", "data activarii serviciului", "din data de", "din data"]),
        (.minimumMonths, ["perioada minima", "perioada contractuala", "durata minima", "durata contractului", "perioada initiala",
                          "perioada determinata", "durata minima a contractului", "perioada minima contractuala",
                          "durata, reinnoirea si incetarea contractului"]),
        (.minimumPeriodEnd, ["perioada minima se incheie", "sfarsitul perioadei minime", "data de sfarsit a perioadei minime",
                             "perioada minima expira", "finalul perioadei minime"]),
        (.monthlyPrice, ["abonament lunar", "abonamentul lunar", "pret lunar", "pretul lunar", "tarif lunar", "cost lunar",
                         "valoare lunara", "pretul abonamentului", "tarif abonament", "pret abonament",
                         "taxa de abonament", "taxa lunara de abonament", "taxa abonament", "abonament/luna"]),
        (.clientCode, ["cod client", "cod abonat", "numar client", "nr. client", "client nr", "client id",
                       "cod incasare", "cod de incasare", "cod partener", "numar partener",
                       "cod client apa", "cod apa", "apa canal cod client", "apa canal cod", "apa nova cod client", "apa nova cod"]),
        (.account, ["cont client", "cont facturare", "cont de facturare", "numar cont client", "cont de client", "billing account"]),
        (.podCode, ["pod", "cod pod", "codul pod", "punct de delimitare", "punct de delimitare pod", "cod punct de delimitare",
                    "punctul de delimitare", "loc consum"]),
        (.clcCode, ["clc", "cod clc", "cod loc consum (clc)", "cod loc de consum (clc)", "loc consum gaze",
                    "pod gaz", "cod pod gaz", "pod gaze", "cod pod gaze"]),
        (.placeCode, ["cod loc de consum", "cod loc consum", "cod punct de consum", "cod punct consum", "cod locul de consum",
                      "id loc consum", "nr. loc consum", "numar loc consum", "numar loc de consum"]),
        (.phoneNumber, ["numar de telefon", "nr. de telefon", "numar telefon", "nr. telefon", "nr telefon", "msisdn", "numarul de telefon"]),
    ]

    /// An ITP report's own label: the day the next inspection is due.
    static let inspectionLabels: [(CaptureFieldKey, [String])] = [
        (.expiryDate, ["valabila pana la", "valabil pana la", "urmatoarea inspectie", "data urmatoarei inspectii", "valabilitate"]),
    ]

    /// What tells a bank card's number from other digits of its shape: its network's name or
    /// a cardholder's caption anywhere on the page; near the number, a caption only a card
    /// prints over its expiry (`IdentityTemplates.cardExpiryCaptions`) or an expiry written as
    /// month and two-digit year ("08/28", as cards print it; a vaccine's "03/2027" isn't one);
    /// or the number itself printed in a card's grouping ("4111 1111 1111 1111").
    static let bankCardCues = CardNumberCues(
        weight: 5,
        bareWeight: 2,
        pageWords: PaymentCardNetwork.words.flatMap { $0.names } + ["cardholder", "card holder", "contactless", "member since", "client din"],
        nearbyWords: IdentityTemplates.cardExpiryCaptions,
        nearLines: 2,
        expiryPattern: #"(?<![\d/.])(?:0[1-9]|1[0-2]) ?/ ?\d{2}(?![\d/.])"#,
        groupingIsACue: true
    )

    /// How a bill says its index was taken, folded: on the index's own label or beside its
    /// number ("Index estimat", "12.345 (E)"), in a reading-type row's value ("Tip citire:
    /// citire reală"), or by being a regularisation, whose index is a real reading that corrects
    /// the estimates before it. "Citit" alone is too common a column heading to say anything,
    /// so it counts only as a row's whole value.
    static let billReadingCues = MeterReadingCues(
        estimatedWords: ["estimat", "estimata", "estimate", "estimare", "estimativ", "citire estimata", "index estimat"],
        readWords: ["citire reala", "index real", "real", "reala", "citit de distribuitor", "citita de distribuitor", "citire distribuitor",
                    "citire de catre distribuitor", "autocitit", "autocitita", "autocitire", "regularizare"],
        estimatedMarks: ["e"],
        readMarks: ["r", "c", "a", "citit", "citita"],
        regularisationWords: ["factura de regularizare", "factura fiscala de regularizare", "factura regularizare", "regularizare consum"],
        regularisationHeadings: ["regularizare"]
    )

    /// A vet's record: the microchip's line, the vaccine's line and the booster's day.
    static let veterinaryLabels: [(CaptureFieldKey, [String])] = [
        (.microchip, ["microcip", "cip", "transponder"]),
        (.vaccineName, ["vaccin", "antirabic"]),
        (.nextDoseDate, ["rapel", "revaccinare", "urmatorul vaccin", "urmatoarea vaccinare", "valabil pana la"]),
    ]

    /// A receipt's or a warranty certificate's: the day of the sale, the warranty's length
    /// and the product's serial number.
    static let purchaseLabels: [(CaptureFieldKey, [String])] = [
        (.purchaseDate, ["data vanzarii", "data cumpararii", "data achizitiei", "data livrarii", "data:"]),
        (.warrantyMonths, ["garanti"]),
        (.serialNumber, ["s/n", "sn", "serial", "seria produs", "serie produs", "imei"]),
    ]

    /// What an identity document is judged by: its holder, its number and its expiry.
    static let identityEssentials: [CaptureFieldKey] = [.surname, .documentNumber, .expiryDate]

    /// The codes that find a bill's or a contract's subscription, most specific first.
    static let subscriptionCodes: [CaptureFieldKey] = [.podCode, .clcCode, .placeCode, .phoneNumber, .contractNumber, .account, .clientCode]

    /// A personal document of its holder (an identity document, a cazier, a health card, a
    /// bank card, a green card, an electronic signature), read with its templates and
    /// renewed by its expiry. Its read text is
    /// kept like an identity document's: never searched.
    private static func identity(_ kind: CaptureDocumentKind, type: String, name: LocalizedStringResource, noun: Noun, model: String,
                                 photoIsOptIn: Bool = false, isIdentityDocument: Bool = false,
                                 hasMachineReadableBack: Bool = false, cardNumberCues: CardNumberCues? = nil) -> CaptureKindProfile {
        var expected = IdentityTemplates.orderedFieldKeys(for: kind)
        // The day the deadline follows is always asked for, even where it is worked out
        // from another (a cazier judiciar's, six months from its issue).
        if !expected.contains(.expiryDate) { expected.append(.expiryDate) }
        var profile = CaptureKindProfile(
            kind: kind, templateKey: BuiltInTemplates.Key.documents, filing: .newSection, blueprintKey: BuiltInBlueprints.documentRenew,
            readsCover: false, defaultCover: nil, deadlineField: .expiryDate, dayMeaning: .expires, documentDateFields: issuedOn,
            documentKind: .identity, documentType: type, trade: nil,
            expectedKeys: expected,
            carriesLineItems: false, opensVisitFlow: false, logsHistory: false, identifierKeys: [.documentNumber],
            name: name, noun: noun, titleRule: .name, modelDescription: model, sectionName: .holder
        )
        profile.alwaysPrintedKeys = IdentityTemplates.alwaysPrintedKeys(for: kind)
        profile.photoIsOptIn = photoIsOptIn
        profile.isIdentityDocument = isIdentityDocument
        // An identity document is read well when its holder, its number and its expiry are.
        profile.essentialKeys = isIdentityDocument ? identityEssentials : []
        profile.hasMachineReadableBack = hasMachineReadableBack
        profile.cardNumberCues = cardNumberCues
        return profile
    }
}

extension CaptureFieldKey {
    /// A policy's period of cover ("Valabilă de la 01.11.2026 până la 31.10.2027"): a label
    /// of its table, whose line gives the start and the end. Never a field of its own.
    static let validityPeriod: CaptureFieldKey = "validityPeriod"
    /// The policy a policy renews ("reînnoiește PAD Seria: … Nr: …"): a label of its table, so
    /// the number after it is never read as this policy's. Never a field of its own.
    static let renewedPolicy: CaptureFieldKey = "renewedPolicy"
}

extension CaptureDocumentKind {
    /// What this kind means to the binder.
    var profile: CaptureKindProfile { CaptureKindProfile.of(self) }
}
