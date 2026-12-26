import Foundation
import SwiftData

/// The repair list: data an earlier version saved wrongly, found by an ordered registry of
/// steps and changed only with the owner's OK.
///
/// - Every step is idempotent and has a stored id (`DataRepairStepID`); its findings carry
///   ids built from it, so a dismissal is remembered and an applied repair isn't found again.
/// - `detect` runs after the built-in categories are installed at launch and after every
///   import. Steps that only change how a value is stored, never what it says
///   (`runsByItself`), run then; every other step only lists what it would change.
/// - `apply` changes what the owner approved, one finding, or all of one kind, in one
///   `UnitOfWork`, and works hero values out from the readings again.
/// - Both are the app's own steps (`ChangeOrigin.app`), the owner's OK included: what a repair
///   changes keeps its change time, so a copy changed by the person on another phone still
///   comes in with "Adaugă", and the list finds the repair again after that import.
@MainActor
struct DataRepairs {
    let context: ModelContext
    var calendar: Calendar = .dosar
    var ledger: DataRepairLedger = .standard

    /// The registry, in the order the steps run. A new repair is a new step at the end; a step
    /// whose findings are suggestions rather than corrections says so (`isSuggestion`).
    static let steps: [any DataRepairStep] = [
        ChoiceKeysStep(),
        FirstVersionDeadlinesStep(),
        StaleDocumentLinksStep(),
        VisitsWithoutInvoiceStep(),
        DuplicateProvidersStep(),
        DoubleCompletionsStep(),
        CounterOutliersStep(),
        EstimatedVisitReadingsStep(),
        HeroFromReadingsStep(),
        CascoInRCAFieldsStep(),
        HomePolicyWithoutDeadlineStep(),
        TravelCutoffStep(),
        HomePolicySetsStep(),
        UnitKeysStep(),
        PolicyNumberPartsStep(),
        BillNumbersStep(),
        SameBillTwiceStep(),
        CardNumbersStep(),
        SameVisitTwiceStep(),
        DayYearsStep(),
        EstimatedBillReadingsStep(),
        SectionsIntoTheirHomeStep(),
        OwnCategoryBoxesStep(),
        OwnCategoryVisitsStep(),
        ServiceNotesStep(),
        RenewalRepeatsStep(),
        SubscriptionCodesStep(),
        CitizenshipsStep(),
        PersonalLessonLabelsStep(),
        LabourPartsStep(),
        LostRecordsStep(),
        DecimalDoublesStep(),
        KitAndExtinguisherStep(),
        CodesInNotesStep(),
        LessonCategoriesStep(),
    ]

    static func step(_ id: DataRepairStepID) -> any DataRepairStep {
        steps.first { type(of: $0).id == id }!
    }

    /// Whether a finding is a suggestion (its step's `isSuggestion`): the one rule that keeps
    /// suggestions out of the repair list and its prompt.
    static func isSuggestion(_ finding: DataRepairFinding) -> Bool {
        step(finding.step).isSuggestion
    }

    /// Runs the steps that change nothing anyone sees, then lists what waits for the owner,
    /// leaving out what they chose to leave as it is.
    func detect() throws -> [DataRepairFinding] {
        try UnitOfWork.perform(in: context, origin: .app) {
            for step in Self.steps where step.runsByItself { try step.runByItself(in: context) }
        }
        var scan = DataRepairScan(context: context, calendar: calendar)
        var found: [DataRepairFinding] = []
        for step in Self.steps where !step.runsByItself {
            found += try step.findings(&scan)
        }
        let dismissed = ledger.dismissed
        return found.filter { !dismissed.contains($0.id) }
    }

    /// What one step finds now, leaving out what the owner chose to leave as it is. Changes nothing.
    func detect(_ id: DataRepairStepID) throws -> [DataRepairFinding] {
        var scan = DataRepairScan(context: context, calendar: calendar)
        let dismissed = ledger.dismissed
        return try Self.step(id).findings(&scan).filter { !dismissed.contains($0.id) }
    }

    /// Makes the approved changes, in one step: all of them, or none.
    func apply(_ findings: [DataRepairFinding]) throws {
        // A finding that only says what to do changes nothing.
        let findings = findings.filter(\.isFixable)
        guard !findings.isEmpty else { return }
        let byStep = Dictionary(grouping: findings, by: \.step)
        try UnitOfWork.perform(in: context, origin: .app) {
            for step in Self.steps {
                guard let mine = byStep[type(of: step).id], !mine.isEmpty else { continue }
                try step.apply(mine, in: context, calendar: calendar)
            }
            try UnitOfWork.save(context)
        }
    }

    /// "Lasă așa": remembered, so the finding isn't offered again.
    func dismiss(_ findings: [DataRepairFinding]) {
        ledger.dismiss(findings.map(\.id))
    }
}

/// The stored ids of the registry's steps. Never renamed: dismissals are kept by them.
enum DataRepairStepID: String, CaseIterable, Sendable, Hashable {
    case choiceKeys = "choice-keys"
    case firstVersionDeadlines = "first-version-deadlines"
    case staleDocumentLinks = "stale-document-links"
    case visitsWithoutInvoice = "visits-without-invoice"
    case duplicateProviders = "duplicate-providers"
    case doubleCompletions = "double-completions"
    case counterOutliers = "counter-outliers"
    case estimatedVisitReadings = "estimated-visit-readings"
    case heroFromReadings = "hero-from-readings"
    case cascoInRCAFields = "casco-in-rca-fields"
    case homePolicyWithoutDeadline = "home-policy-without-deadline"
    case travelCutoff = "travel-cutoff"
    case homePolicySets = "home-policy-sets"
    case unitKeys = "unit-keys"
    case policyNumberParts = "policy-number-parts"
    case billNumbers = "bill-numbers"
    case sameBillTwice = "same-bill-twice"
    case cardNumbers = "card-numbers"
    case sameVisitTwice = "same-visit-twice"
    case dayYears = "day-years"
    case estimatedBillReadings = "estimated-bill-readings"
    case sectionsIntoTheirHome = "sections-into-their-home"
    case ownCategoryBoxes = "own-category-boxes"
    case ownCategoryVisits = "own-category-visits"
    case serviceNotes = "service-notes"
    case renewalRepeats = "renewal-repeats"
    case subscriptionCodes = "subscription-codes"
    case citizenships = "citizenships"
    case personalLessonLabels = "personal-lesson-labels"
    case labourParts = "labour-parts"
    case lostRecords = "lost-records"
    case decimalDoubles = "decimal-doubles"
    case kitAndExtinguisher = "kit-and-extinguisher"
    case codesInNotes = "codes-in-notes"
    case lessonCategories = "lesson-categories"
}

/// One thing a repair would change, in plain words, with what applying it needs.
struct DataRepairFinding: Identifiable, Hashable, Sendable {
    /// `<step>:<record>:<value>`: the same finding keeps its id; a new value makes a new one.
    let id: String
    let step: DataRepairStepID
    /// What looks wrong and what the repair does, as a question: "Kilometrajul la VW Golf
    /// pare greșit: 457 km. Corectez la 45.724?"
    let message: String
    let subject: Subject
    /// The repair can make the change. When false the finding only says what the person
    /// can do (read a policy again), and "Am înțeles" puts it away.
    var isFixable = true

    enum Subject: Hashable, Sendable {
        case blueprint(obligationID: UUID, blueprintKey: String)
        case staleLinks(CaptureRepairs.StaleDocumentLinks)
        case visitInvoice(CaptureRepairs.VisitWithoutInvoice)
        case duplicateProviders(CaptureRepairs.DuplicateProviders)
        case doubleCompletion(LikelyDoubleCompletions.Candidate)
        /// A wrong reading: corrected to `to`, or removed when nil.
        case reading(logID: UUID, value: Double, to: Double?)
        /// A visit's estimated reading: the reading goes, the visit stays.
        case estimatedVisitReading(entryID: UUID, value: Double)
        /// The hero value worked out from the readings again.
        case hero(assetID: UUID, from: Double?, to: Double)
        /// A car's RCA fields hold the facts of a CASCO policy filed on it: they move to CASCO's.
        case cascoInRCA(assetID: UUID, policyNumber: String)
        /// A home policy filed without its deadline: the deadline is made on the policy's end.
        case homePolicyDeadline(assetID: UUID, attachmentID: UUID, blueprintKey: String, day: CalendarDay)
        /// A deadline gets its document type's travel margin and the leads counted from it.
        case travelCutoff(obligationID: UUID, marginDays: Int)
        /// A home's policy facts, kept where PAD's are, move to its optional policy's.
        case homePolicySet(assetID: UUID, policyNumber: String)
        /// A policy number kept with only its series: completed to `to`, when the filed policy gives it.
        case policyNumberParts(assetID: UUID, field: String, to: String?)
        /// The same bill logged more than once in a subscription's history: `merge` join `keep`.
        case sameBill(keep: UUID, merge: [UUID])
        /// A record whose words hold a whole card number: kept as its last four digits.
        case cardNumbers(RecordRef)
        /// The same visit, repair or purchase logged more than once in a section's history: `merge` join `keep`.
        case sameVisit(keep: UUID, merge: [UUID])
        /// A day kept with a year that can't be: set to `to`, the day it means, when that is known.
        case dayYear(DayYearsStep.Place, from: CalendarDay, to: CalendarDay?)
        /// A bill's index its kept text says was estimated: the reading is marked as an estimate.
        case readingEstimate(logID: UUID)
        /// A section on its own (a plant) filed under the household's only home; both nil for the
        /// note that, with several homes, says to move them with "Mută la…".
        case intoHome(assetID: UUID?, homeID: UUID?)
        /// A service deadline's note that is only its rule, as an earlier version copied it: it goes.
        case serviceNote(obligationID: UUID)
        /// A deadline that closes when its document is replaced, kept repeating: it stops repeating.
        case stopsRepeating(obligationID: UUID)
        /// A subscription's code kept under another code's field (`SubscriptionCode` raw values):
        /// it moves to the one its papers name.
        case subscriptionCode(assetID: UUID, from: String, to: String)
        /// Citizenships a person's documents print that their kept list leaves out: they join it.
        case citizenships(personID: UUID, add: [String])
        /// A lesson capture learned whose label holds a value of the household's: it is forgotten.
        case issuerLesson(id: UUID)
        /// A visit's labour line kept as a part of one's own: it becomes the visit's labour.
        case labourPart(itemID: UUID)
        /// A record whose section was deleted on another device: it is kept in „Recuperate”.
        case lostRecord(LostRecordsStep.Lost)
        /// A car's kit deadline that also stood for its extinguisher: the extinguisher gets its own.
        case kitAndExtinguisher(kitID: UUID)
        /// A section whose notes or ordinary rows hold codes: they are kept as its „Cod secret” rows.
        /// `read`: what its places read when offered, in memory only (`CodesInNotesStep.read`).
        case codesInNotes(sectionID: UUID, read: Int)
        /// A note with a code on something no section holds (a deadline of the whole household, a
        /// firm): only said, since there is nowhere to keep it.
        case codeWithoutSection(recordID: UUID)
    }
}

/// A step of the registry.
@MainActor
protocol DataRepairStep {
    static var id: DataRepairStepID { get }
    /// What a group of these findings is called in the list: "Kilometraj și contoare".
    var title: String { get }
    /// Its findings are suggestions, not corrections: nothing was saved wrongly, the app can now
    /// do better with what is there (a plant that can stand in the home). A suggestion is never in
    /// the repair list and never announced by its prompt; it waits as one calm note in Urmează's
    /// "Din timp" (`AttentionModel.suggestionNote`), which opens `SuggestionsScreen`.
    var isSuggestion: Bool { get }
    /// What applying one of its findings says on its button: "Corectează", or a suggestion's own
    /// verb ("Mută").
    var applyTitle: String { get }
    /// Said under its group of findings, when there is something they leave as it was.
    var footnote: String? { get }
    /// Changes only how something is stored, never what it says: runs without asking.
    var runsByItself: Bool { get }
    func runByItself(in context: ModelContext) throws
    func findings(_ scan: inout DataRepairScan) throws -> [DataRepairFinding]
    /// Applies approved findings without saving. Checks each one again first, so a finding
    /// that no longer holds changes nothing.
    func apply(_ findings: [DataRepairFinding], in context: ModelContext, calendar: Calendar) throws
}

extension DataRepairStep {
    var isSuggestion: Bool { false }
    var applyTitle: String { String(localized: "Corectează", comment: "Applies one repair from the repair list.") }
    var footnote: String? { nil }
    var runsByItself: Bool { false }
    func runByItself(in context: ModelContext) throws {}
    func findings(_ scan: inout DataRepairScan) throws -> [DataRepairFinding] { [] }
    func apply(_ findings: [DataRepairFinding], in context: ModelContext, calendar: Calendar) throws {}
}

/// What one detection pass knows so far, so a later step doesn't offer a second repair for
/// what an earlier one already covers (a reading corrected doesn't also fix its hero value).
struct DataRepairScan {
    let context: ModelContext
    let calendar: Calendar
    var flaggedReadings = Set<UUID>()
    var flaggedAssets = Set<UUID>()
}

/// What the owner chose to leave as it is, and what the calm prompt already announced.
/// Kept on this phone: a repair is about this phone's data.
struct DataRepairLedger {
    let defaults: UserDefaults
    private static let dismissedKey = "dataRepairs.dismissed"
    private static let announcedKey = "dataRepairs.announced"

    static var standard: DataRepairLedger { DataRepairLedger(defaults: .standard) }

    var dismissed: Set<String> { Set(defaults.stringArray(forKey: Self.dismissedKey) ?? []) }
    var announced: Set<String> { Set(defaults.stringArray(forKey: Self.announcedKey) ?? []) }

    func dismiss(_ ids: [String]) {
        defaults.set(Array(dismissed.union(ids)).sorted(), forKey: Self.dismissedKey)
    }

    /// The findings the prompt hasn't announced yet; marks them announced.
    func unannounced(_ findings: [DataRepairFinding]) -> [DataRepairFinding] {
        let known = announced
        let new = findings.filter { !known.contains($0.id) }
        guard !new.isEmpty else { return [] }
        // Only what is still pending is kept, so the list never grows without end.
        defaults.set(Array(known.intersection(findings.map(\.id)).union(new.map(\.id))).sorted(), forKey: Self.announcedKey)
        return new
    }

    func markAnnounced(_ findings: [DataRepairFinding]) {
        defaults.set(Array(announced.union(findings.map(\.id))).sorted(), forKey: Self.announcedKey)
    }
}
