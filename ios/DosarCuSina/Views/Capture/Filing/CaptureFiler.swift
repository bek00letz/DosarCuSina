import Foundation
import SwiftData

/// The one filer for every captured document, whichever way it came in: the review's
/// "Salvează", "Am rezolvat" with a photo of the new document, and a visit with its
/// invoice (`Intent`). Each is one unit of work, and each writes the same way:
/// - the values read, onto the section: `AssetActions.create` or `AssetActions.update`;
/// - the deadline: one rule (`renew`) for a new document's date, through `ObligationActions`
///   (close the cycle that was due and move to the new date, write the field a document's
///   expiry drives, or create it from the template's blueprint);
/// - who issued it: `ProviderActions`, an existing firm by name before a new one;
/// - a bill or a contract: its ongoing contract, a subscription found by
///   `SubscriptionMatcher` or made under its home; a bill is logged in its history
///   (`HistoryActions`) with its own due date to pay by;
/// - the document itself: `AttachmentActions.fileCaptured`, new pages or a kept copy
///   that moves here, linked to all of the above.
///
/// What takes time happens before the unit opens: Face ID for a locked section the
/// filing writes into or moves a document out of, and the pages from capture's store.
/// Side effects (reminders, widgets) follow every save through `SideEffectsCoordinator`.
///
/// A review the person saved also teaches the phone's own reader what its issuer prints where
/// (`CaptureLessonLearner`), worked out away from the main thread before the unit opens and kept
/// in it with the category of the section it was filed in (`IssuerLessons.record`): the paper and
/// its lessons are kept together, and "Anulează" takes both back.
@MainActor
struct CaptureFiler {
    let context: ModelContext
    var store: CaptureDocumentStore = .shared()
    var calendar: Calendar = .dosar
    var now: () -> Date = { Date() }
    /// Opens locked sections before the filing writes into one.
    var vault: BiometricVaultManager = .shared
    /// The person's answer when a counter reading in this filing is lower than an earlier one
    /// (`LowerReadingQuestion`); nil until they have been asked.
    var lowerReading: LowerReadingAnswer?

    /// What the person is filing.
    enum Intent {
        /// The review's "Salvează".
        case review(CaptureReview)
        /// "Am rezolvat" with what the person has in hand.
        case completion(Completion)
        /// A visit (a service, a repair, a check-up) with its invoice.
        case visit(Visit)
    }

    /// "Am rezolvat": the date, what it cost, and optionally the new document (the new
    /// policy, the ITP report), whose date sets the next deadline and whose values
    /// update the section, as a review would. What the sheet asks is the deadline's kind's
    /// (`CompletionShape`); the sheet builds this through `CompletionDraft`.
    struct Completion {
        var obligation: Obligation
        var date: Date
        var cost: Money?
        var document: CaptureResult?
        /// The day the renewed document expires, as the person left it: it wins over the one
        /// read off the document. Nil: the document's, if any.
        var nextDue: CalendarDay?
        /// A note on the completion ("Ce a spus medicul"), kept on its entry in Istoric.
        var note: String?
        /// The counter the person read (a car's kilometres), on the deadline's counter
        /// (`ObligationActions.counter`).
        var metricReading: Double?
        /// The person asked to keep the photo of a document kept only on request (a bank card).
        var keepsPhotoOnRequest = false
        /// A photo of a bill that only looked like one already filed, by its day and total:
        /// the person said it is another bill ("E altă factură").
        var isAnotherBill = false
        /// The cycle the person saw when "Am rezolvat" opened: closed meanwhile (a reminder, the
        /// widget, another device), nothing is filed (`ObligationActionError.cycleClosed`). Nil
        /// closes the cycle open now.
        var cycle: CalendarDay?
    }

    /// A visit from the visit form, with the paper it was read from: only what its kind asks
    /// (`VisitDraft.filing`, `VisitShape`), so a doctor's visit carries no counter and no parts.
    struct Visit {
        enum ProviderChoice {
            case none
            case existing(Provider)
            /// Typed or read off the invoice (with the CUI read, if any): an existing firm with
            /// this name is used before a new one.
            case named(String, trade: ProviderTrade, taxID: String? = nil)
        }
        var asset: Asset
        var kind: HistoryKind
        /// The record's title in Istoric (`VisitForm.entryTitle`); nil names it by what was done.
        var title: String? = nil
        var occurredAt: Date
        var checklist: [HistoryActions.ChecklistItem]
        var extraItems: [LineItemDraft] = []
        var totalCost: Money?
        var odometer: Double?
        /// Read off the invoice or typed; an estimate never reaches the filer.
        var odometerSource: ReadingSource = .person
        var provider: ProviderChoice = .none
        var rating: Int?
        /// What it was for, or what was fixed, as the kind asks it (`VisitShape.note`).
        var note: String? = nil
        var document: CapturedDocumentRef?
        var documentTitle: String?
        var documentText: String?
        /// The invoice's number as read, by which another photo of it is known (`PaperIdentity`).
        var reference: String?
        /// The person said it is another invoice, when it only looked like one already filed
        /// by its day and total ("E altă factură").
        var isAnotherInvoice = false
        /// The paper it keeps: an invoice (`VisitShape.Paper.isInvoice`), another photo of which is
        /// known by its number, day and total; a doctor's or a vet's paper, known only as the same document.
        var paper: VisitShape.Paper = .invoice
        /// The invoice's photo is kept: false only when it is kept on request
        /// (`CaptureResult.photoIsOnRequest`: it shows a whole card number) and the person hasn't asked.
        var keepsPhoto = true

        /// Who issued the invoice, as named here.
        @MainActor var issuer: String? {
            switch provider {
            case .none: nil
            case .existing(let provider): provider.name
            case .named(let name, _, _): name
            }
        }

        /// The visit this invoice was filed with before, on this section, by the one rule
        /// (`PaperIdentity`): the same document's own visit (`keptDocumentID`), else, with an
        /// invoice, the visit, repair or purchase another photo of it logged (its number, else
        /// its day, total and firm), unless the person said it is another invoice. A visit
        /// typed without an invoice is never taken for one already filed. A photo kept on
        /// another section moves here with none of its old links (`AttachmentActions.fileCaptured`).
        @MainActor
        func filedBefore(keptDocumentID: UUID?, calendar: Calendar) -> (entry: HistoryEntry, paper: FiledPaper)? {
            let visits = PaperIdentity.visits(of: asset)
            // The same document's visit, on this section only.
            let keptEntry = keptDocumentID.flatMap { kept in
                visits.first { ($0.attachments ?? []).contains { $0.id == kept && !$0.isDeleted } }
            }
            let invoice = document == nil || isAnotherInvoice || !paper.isInvoice ? nil
                : PaperIdentity(number: reference, day: CalendarDay(occurredAt, calendar: calendar), total: totalCost, issuer: issuer)
            return PaperIdentity.filed(keptDocumentEntry: keptEntry, paper: invoice, among: visits, calendar: calendar)
        }

        /// This visit as it updates `earlier`, the visit its invoice was filed with: what the
        /// form leaves empty (the number, the total, the kilometres, the firm, the rating) stays
        /// as it was, as for a bill filed again.
        @MainActor
        func updating(_ earlier: HistoryEntry?) -> Visit {
            guard let earlier else { return self }
            var visit = self
            if (visit.reference ?? "").trimmingCharacters(in: .whitespaces).isEmpty { visit.reference = earlier.reference }
            if visit.totalCost == nil { visit.totalCost = earlier.totalCost }
            if visit.odometer == nil, let kept = earlier.metricReading {
                visit.odometer = kept
                visit.odometerSource = .document
            }
            if case .none = visit.provider, let firm = earlier.providers?.first(where: { !$0.isDeleted }) { visit.provider = .existing(firm) }
            if visit.rating == nil { visit.rating = earlier.rating }
            return visit
        }
    }

    struct Outcome {
        var asset: Asset?
        var obligation: Obligation?
        var attachment: Attachment?
        /// A completion written for the cycle the document closed.
        var completion: HistoryEntry?
        /// A bill, logged in its subscription's history.
        var bill: HistoryEntry?
        /// The visit logged.
        var visit: HistoryEntry?
        /// A bill's meter index, as a reading on its subscription.
        var reading: MeasurementLog?
        /// The deadline's next date, when the filing moved one.
        var nextDue: CalendarDay?
        /// Takes the whole filing back: what it made goes, what it changed or moved
        /// (a kept document, the section's values, the deadline) goes back as it was.
        var receipt: UndoReceipt?
    }

    enum FilingError: LocalizedError, Equatable {
        case missingSection
        case missingName
        /// The section is locked and wasn't opened.
        case locked

        var errorDescription: String? {
            switch self {
            case .missingSection: return String(localized: "Secțiunea aleasă nu mai există. Alege alta.")
            case .missingName: return String(localized: "Scrie un nume pentru secțiunea nouă.")
            case .locked: return String(localized: "Secțiunea e protejată. Deschide-o cu Face ID sau cu codul, apoi salvează.")
            }
        }
    }

    /// The next deadline printed on a captured document: the day its kind's deadline
    /// follows, else any expiry, next dose, warranty end or due date it carries.
    static func nextDay(in result: CaptureResult) -> CalendarDay? {
        let keys: [CaptureFieldKey] = (result.kind.profile.deadlineField.map { [$0] } ?? []) + [.expiryDate, .nextDoseDate, .warrantyUntil, .dueDate]
        return keys.lazy.compactMap { result.field($0)?.value.day }.first
    }

    // MARK: Plan

    /// Template values the review would write to `template`, from the fields read.
    static func values(from review: CaptureReview, for template: TemplateDefinition) -> FieldValues {
        values(from: review, for: template, deadline: review.deadlineBlueprint(in: template))
    }

    /// The same, for the deadline `deadline` the document sets in `template`: a policy's
    /// facts go where that deadline keeps them.
    static func values(from review: CaptureReview, for template: TemplateDefinition, deadline: ObligationBlueprint?) -> FieldValues {
        var values = FieldValues()
        for field in review.fields {
            guard let value = field.value,
                  let key = CaptureMapping.fieldKey(for: field.key, kind: review.kind, in: template, deadline: deadline),
                  let definition = template.field(key),
                  let converted = CaptureMapping.fieldValue(value, for: definition) else { continue }
            if values[key] == nil { values[key] = converted }
        }
        // A contract's minimum period ends where the review says (its printed end, or the
        // person's corrected start and length), so the deadline and the field agree.
        if review.kind.profile.deadlineField == .minimumPeriodEnd, let end = review.minimumPeriodEnd, template.field(SubscriptionFields.minimumUntil) != nil {
            values[SubscriptionFields.minimumUntil] = .date(end)
        }
        // A bill's amount is the subscription's last bill (`updateSubscription` keeps the newest).
        if review.kind.profile.isBill, let total = review.total, template.field(SubscriptionFields.lastBill) != nil {
            values[SubscriptionFields.lastBill] = .money(total)
        }
        // Direct debit only when the person confirmed what the bill says; never from the reading alone.
        if review.turnsOnDirectDebit, template.field(SubscriptionFields.directDebit) != nil {
            values[SubscriptionFields.directDebit] = .bool(true)
        }
        if let type = review.kind.profile.documentType, template.field(DocumentType.typeFieldKey) != nil {
            values[DocumentType.typeFieldKey] = .text(type)
            // The layout that was read says which variant this is (the electronic card or the older one).
            if let variant = review.value(.documentVariant)?.text,
               DocumentType.variants(of: type).contains(where: { $0.key == variant }),
               template.field(DocumentType.variantFieldKey) != nil {
                values[DocumentType.variantFieldKey] = .text(variant)
            }
        }
        return values
    }

    /// What saving `review` will do, as the review shows it (`CaptureFilingPlan`).
    func plan(for review: CaptureReview) throws -> CaptureFilingPlan {
        CaptureFilingPlan.make(for: review, templates: try TemplateStore(context: context).templatesByKey(),
                               assets: try context.fetch(FetchDescriptor<Asset>()), today: CalendarDay(now(), calendar: calendar), calendar: calendar)
    }

    /// Whether saving would create or move a deadline, so the reminder permission is worth asking first.
    func touchesReminders(_ review: CaptureReview) -> Bool {
        (try? plan(for: review))?.schedulesReminder ?? false
    }

    // MARK: Save

    /// The review's "Salvează": the section, the deadline, who issued it and the
    /// document are all kept, or none of them is (see `UnitOfWork`).
    func save(_ review: CaptureReview) async throws -> Outcome {
        try await file(.review(review))
    }

    /// Files what the person confirmed, as one unit of work.
    func file(_ intent: Intent) async throws -> Outcome {
        let ref = documentRef(of: intent)
        let documents = AttachmentActions(context: context, calendar: calendar)
        // What takes time comes first: opening a locked section, then the pages.
        try await openLockedSections(for: intent, keptDocument: ref?.keptAttachmentID.flatMap(documents.attachment(id:)))
        var document: CapturedDocument?
        if let ref { document = try await documents.resolve(ref, from: store) }
        // A page the person turned, or the whole photo they chose, is drawn now too.
        var pictures: PictureChange?
        if case .review(let review) = intent, let document {
            pictures = await documents.pictureChange(for: document, choices: review.pageChoices)
        }
        // Every question the person must answer is asked before anything is written.
        try askFirst(for: intent, document: document)
        // What the paper teaches takes time too: worked out now, away from the main thread.
        let household = try HouseholdValues.words(in: context)
        let lessons = await Self.lessons(taughtBy: intent, household: household)
        // From here nothing waits: one step, everything or nothing.
        let filing = try UnitOfWork.performUndoable(in: context, now: now()) {
            let outcome: Outcome
            switch intent {
            case .review(let review): outcome = try fileReview(review, document: document, pictures: pictures)
            case .completion(let completion): outcome = try fileCompletion(completion, document: document)
            case .visit(let visit): outcome = try fileVisit(visit, document: document)
            }
            if let lessons { try IssuerLessons(context: context, now: now).record(lessons, learnedIn: outcome.asset?.templateKey) }
            return outcome
        }
        var outcome = filing.value
        outcome.receipt = filing.receipt
        // Kept: this capture's hold on its pages ends (they're in the binder now).
        if let ref { await store.release(ref) }
        return outcome
    }

    /// What filing `intent` teaches the phone's own reader: only a review's, whose every value the
    /// person saw before saving, compared with what the phone read of the same page, with
    /// `household` the words of what the binder keeps that names the household
    /// (`HouseholdValues`). Worked out away from the main thread: reading the page again takes
    /// time, and the screen keeps answering meanwhile.
    static func lessons(taughtBy intent: Intent, household: Set<String>) async -> CaptureLessonLearner.Outcome? {
        guard case .review(let review) = intent, let source = review.result.source else { return nil }
        let saved = CaptureLessonLearner.Saved(kind: review.kind, values: review.valuesByKey, household: household)
        return await Task.detached(priority: .userInitiated) { CaptureLessonLearner.lessons(from: source, saved: saved) }.value
    }

    /// The document an intent files, if any.
    private func documentRef(of intent: Intent) -> CapturedDocumentRef? {
        switch intent {
        case .review(let review): review.document
        case .completion(let completion): completion.document?.document
        case .visit(let visit): visit.document
        }
    }

    // MARK: Intents

    private func fileReview(_ review: CaptureReview, document: CapturedDocument?, pictures: PictureChange?) throws -> Outcome {
        let templates = try TemplateStore(context: context).templatesByKey()
        var outcome = Outcome()
        let today = CalendarDay(now(), calendar: calendar)
        let obligations = ObligationActions(context: context, calendar: calendar, now: now)
        // What the review showed is what happens: one plan, worked out before anything changes.
        let plan = CaptureFilingPlan.make(for: review, templates: templates, assets: try context.fetch(FetchDescriptor<Asset>()),
                                          today: today, calendar: calendar)

        // 1. The section.
        switch review.destination {
        case .none:
            break
        case .asset(let id):
            var descriptor = FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id })
            descriptor.fetchLimit = 1
            guard let asset = try context.fetch(descriptor).first else { throw FilingError.missingSection }
            // What was read never lands in an example without the person keeping it as theirs
            // (asked before the unit opened, `askFirst`).
            switch try Self.route(for: review, into: asset, templates: templates) {
            case .personalDocument(let documentsKey):
                // A person: the document becomes one of their documents, named after them.
                // Named after its holder as printed, else after the person it goes to.
                let namesHolder = review.kind.isPersonalDocument && CaptureMapping.holderName(review.valuesByKey) != nil
                let name = namesHolder ? review.title : DocumentNaming.name(document: review.title, holder: asset.name)
                outcome.asset = try createSection(review, templateKey: documentsKey, name: name, parent: asset, plan: plan, templates: templates)
            case .subscriptionUnderHome:
                // A home: the bill or contract goes to its subscription there, or a new one.
                try fillHomeAddress(asset, from: review, templates: templates)
                outcome.asset = try subscription(for: review, under: asset, plan: plan, templates: templates)
            case .subscription(let template):
                try fillHomeAddress(asset.parent, from: review, templates: templates)
                try updateSubscription(asset, from: review, template: template)
                outcome.asset = asset
            case .values:
                try writeValues(of: review, to: asset, templates: templates)
                // A home's policy names where the home is.
                try fillHomeAddress(asset, from: review, templates: templates)
                outcome.asset = asset
            }
        case .newAsset(let templateKey):
            let name = review.newAssetName.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !name.isEmpty else { throw FilingError.missingName }
            if let documentsKey = try Self.personalDocumentsKey(for: review, destinationTemplateKey: templateKey, templates: templates) {
                // A new person, named after the holder, with the document filed under them,
                // in one save: a failure leaves neither behind.
                guard let memberTemplate = templates[templateKey] else { throw FilingError.missingSection }
                outcome.asset = try createSection(review, templateKey: documentsKey, name: review.title,
                                                  newParent: AssetActions.NewParent(name: name, template: memberTemplate), plan: plan, templates: templates)
            } else if Self.filesUnderSubscription(review, destinationTemplateKey: templateKey, templates: templates) {
                // A new home with the bill's or contract's subscription under it, in one save.
                guard let homeTemplate = templates[templateKey], let subscriptions = templates.key(withRole: .subscription) else { throw FilingError.missingSection }
                let home = AssetActions.NewParent(name: name, template: homeTemplate, values: Self.homeValues(from: review, for: homeTemplate.definition))
                outcome.asset = try createSection(review, templateKey: subscriptions, name: Self.subscriptionName(review),
                                                  newParent: home, plan: plan, templates: templates)
            } else {
                let section = try createSection(review, templateKey: templateKey, name: name, parent: nil, plan: plan, templates: templates)
                // A new home from its policy starts with the address the policy names.
                try fillHomeAddress(section, from: review, templates: templates)
                outcome.asset = section
            }
        }

        // The policy's bonus-malus class, on the person it insures (never on the car).
        try keepBonusMalus(plan.bonusMalus, on: outcome.asset, deadline: plan.blueprint)
        // The citizenship a personal document prints, among its holder's citizenships.
        try keepCitizenship(of: outcome.asset, templates: templates)

        // 2. The deadline, as the plan says: the section's own moves (or its cycle closes),
        // or a new one is made. A new section already made it with its other deadlines.
        if let asset = outcome.asset, let blueprint = plan.blueprint {
            if let deadline = plan.deadline {
                if let existing = CaptureFilingPlan.existingDeadline(blueprint, in: asset, takesUpPaused: review.kind.profile.isBill) {
                    // A bill reminder paused while the bank paid: this bill asks for one again.
                    if existing.status == .paused { try obligations.resume(existing) }
                    outcome.completion = try renew(existing, to: deadline.day, done: false, on: nil, cost: review.total)
                } else {
                    _ = try obligations.create(from: deadline.blueprint, for: asset, firstDue: deadline.day)
                }
            }
            outcome.obligation = asset.activeObligations.first { $0.blueprintKey == blueprint.key }
            if let deadline = plan.deadline, review.kind.profile.isBill, let bill = outcome.obligation, bill.dueDay == deadline.day {
                // This bill's amount and number on its reminder.
                try obligations.setDetails(bill, estimatedCost: review.total, reference: review.value(.invoiceNumber)?.text)
            }
        }
        outcome.nextDue = outcome.obligation?.dueDay

        // A bill, in its subscription's history (`logBill`): one entry, the one it logged
        // before when it is filed again.
        let readingFiledBefore = plan.readingFiledBefore.flatMap { try? reading(id: $0) }
        outcome.bill = try logBill(review, in: outcome.asset, plan: plan, templates: templates, today: today)

        // 3. Who issued it.
        let provider = try self.provider(plan.provider, asset: outcome.asset)

        // 4. The document, linked to all of it: the new pages, or the copy already
        // kept when the same photo was filed before (it moves here, never lost). A bank
        // card's photo only when the person asked: it shows the card's whole number.
        if let document, plan.keepsPhoto {
            let title = review.title.trimmingCharacters(in: .whitespacesAndNewlines)
            let filed = try AttachmentActions(context: context, calendar: calendar).fileCaptured(
                document,
                pictures: pictures,
                title: title.isEmpty ? nil : title,
                kind: review.kind.profile.documentKind,
                extractedText: review.result.recognizedText.isEmpty ? nil : review.result.recognizedText,
                documentDate: review.documentDay,
                validUntil: review.validUntil,
                asset: outcome.asset,
                obligation: outcome.obligation,
                // A bill's document is the bill's own entry, not the cycle its reminder closed.
                historyEntry: outcome.bill ?? outcome.completion,
                provider: provider
            )
            outcome.attachment = filed
        }

        // 5. A bill's newer copy and its meter index, as the plan says.
        try finishBill(plan: plan, outcome: &outcome, readingFiledBefore: readingFiledBefore, templates: templates)
        return outcome
    }

    // MARK: A bill

    /// A bill, in its subscription's history: what it came to and when, for the trend and for
    /// knowing when the next one is due. The one step for the review and for "Am rezolvat"
    /// with a photo of the bill. A bill logs one entry (`PaperIdentity`, as the plan found
    /// it): filed again, from the same document or another photo of it, the entry it logged
    /// before takes what was read now (what wasn't read stays) and moves with the bill, and it
    /// goes when the bill no longer goes to a subscription, as its meter reading does. Nil
    /// for anything that isn't a bill.
    private func logBill(_ review: CaptureReview, in asset: Asset?, plan: CaptureFilingPlan, templates: [String: CategoryTemplate],
                         today: CalendarDay) throws -> HistoryEntry? {
        guard review.kind.profile.isBill else { return nil }
        let billFiledBefore = plan.filedBill.flatMap { try? entry(id: $0.entryID) }
        guard let asset, templates.plays(.subscription, asset.templateKey) else {
            if let billFiledBefore { try HistoryActions(context: context, now: now).delete(billFiledBefore) }
            return nil
        }
        return try HistoryActions(context: context, now: now).record(
            on: asset,
            kind: .payment,
            title: review.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? CaptureMapping.defaultTitle(for: review.kind, fields: review.valuesByKey) : review.title,
            occurredAt: review.value(.issueDate) == nil && billFiledBefore != nil
                ? billFiledBefore?.occurredAt : Self.billDay(review, today: today).noonDate(in: calendar),
            totalCost: review.total ?? billFiledBefore?.totalCost,
            reference: review.value(.invoiceNumber)?.text ?? billFiledBefore?.reference,
            replacing: billFiledBefore
        )
    }

    /// What a bill's filing does once its document is kept: another photo or PDF of a bill
    /// already in the binder is the bill's newer copy, with the one kept before archived
    /// beside it, never thrown away; and its meter index is a reading on its subscription,
    /// from the document, linked to it (`recordMeterReading`). `readingFiledBefore` is fetched
    /// before the bill's entry is written.
    private func finishBill(plan: CaptureFilingPlan, outcome: inout Outcome, readingFiledBefore: MeasurementLog?,
                            templates: [String: CategoryTemplate]) throws {
        if let bill = outcome.bill, let filed = outcome.attachment, let match = plan.filedBill?.match, match != .sameDocument {
            try AttachmentActions(context: context, calendar: calendar).keepAsNewerCopy(filed, of: bill)
        }
        let subscription = outcome.asset.flatMap { templates.plays(.subscription, $0.templateKey) ? $0 : nil }
        outcome.reading = try recordMeterReading(subscription == nil ? nil : plan.meter?.reading, on: subscription,
                                                 document: outcome.attachment, earlier: readingFiledBefore, templates: templates)
    }

    private func entry(id: UUID) throws -> HistoryEntry? {
        var descriptor = FetchDescriptor<HistoryEntry>(predicate: #Predicate { $0.id == id })
        descriptor.fetchLimit = 1
        return try context.fetch(descriptor).first
    }

    private func reading(id: UUID) throws -> MeasurementLog? {
        var descriptor = FetchDescriptor<MeasurementLog>(predicate: #Predicate { $0.id == id })
        descriptor.fetchLimit = 1
        return try context.fetch(descriptor).first
    }

    /// "Am rezolvat": the same steps as the review, for the deadline the person closed. A
    /// photo of a bill on its subscription (the bill being paid) files as a bill, as the
    /// review files one (`billPlan`): its values fill what the subscription still lacks, it is
    /// logged in Istoric once (`PaperIdentity`: the bill already there takes what was read,
    /// and a new photo becomes its newer copy), and its meter index is a reading. The
    /// deadline's cycle closes as for any document; the bill never makes a second reminder.
    private func fileCompletion(_ completion: Completion, document: CapturedDocument?) throws -> Outcome {
        let obligation = completion.obligation
        let today = CalendarDay(now(), calendar: calendar)
        var outcome = Outcome(asset: obligation.asset, obligation: obligation)
        // Whether it may go into an example was asked before the unit opened (`askFirst`).
        let review = completionReview(completion)
        let templates = try TemplateStore(context: context).templatesByKey()
        // One plan, worked out before anything changes, as the sheet showed it.
        let bill = try review.flatMap { try billPlan(for: $0, templates: templates) }
        let readingFiledBefore = bill?.readingFiledBefore.flatMap { try? reading(id: $0) }

        // 1. The values read, onto the section: a new RCA policy brings its number, insurer and
        // claims phone, into the fields of the deadline being closed (a CASCO's into CASCO's);
        // a bill fills what its subscription still lacks.
        if let review, let asset = obligation.asset {
            if bill != nil, case .subscription(let template) = try Self.route(for: review, into: asset, templates: templates) {
                try updateSubscription(asset, from: review, template: template)
            } else {
                let closing = closingBlueprint(of: obligation, templates: templates)
                try writeValues(of: review, to: asset, templates: templates, deadline: closing, closing: true)
                try keepBonusMalus(bonusMalusChoice(for: review, deadline: closing), on: asset, deadline: closing)
                try keepCitizenship(of: asset, templates: templates)
            }
        }

        // 2. The deadline: the cycle closes, and the new document's date sets the next one.
        outcome.completion = try renew(obligation, to: Self.newDay(of: completion, today: today), done: true, on: completion.date,
                                       cost: completion.cost, note: completion.note, metricReading: completion.metricReading,
                                       cycle: completion.cycle)
        if obligation.status == .active { outcome.nextDue = obligation.dueDay }

        // A bill, in its subscription's history, once.
        if let review, let bill { outcome.bill = try logBill(review, in: obligation.asset, plan: bill, templates: templates, today: today) }

        // 3. Who issued it, and 4. the document (a bank card's photo only on request).
        if let review, let document, review.keepsPhoto {
            let provider = try self.provider(Self.provider(of: review), asset: obligation.asset)
            let filed = try AttachmentActions(context: context, calendar: calendar).fileCaptured(
                document,
                title: CaptureMapping.defaultTitle(for: review.kind, fields: review.valuesByKey),
                kind: review.kind.profile.documentKind,
                extractedText: review.result.recognizedText.isEmpty ? nil : review.result.recognizedText,
                documentDate: review.documentDay ?? CalendarDay(completion.date, calendar: calendar),
                validUntil: review.validUntil,
                asset: obligation.asset,
                obligation: obligation,
                // A bill's document is the bill's own entry, as from the review.
                historyEntry: outcome.bill ?? outcome.completion,
                provider: provider
            )
            outcome.attachment = filed
        }

        // 5. A bill's newer copy and its meter index.
        if let bill { try finishBill(plan: bill, outcome: &outcome, readingFiledBefore: readingFiledBefore, templates: templates) }
        return outcome
    }

    /// The day "Am rezolvat" moves the deadline to: the one the person left (the sheet refuses
    /// one that has passed, `CompletionDraft.newDayProblem`, and so does
    /// `ObligationActions.complete`), else the next date read off the paper (`paperDay`); nil
    /// when neither. The sheet says the paper's next date by this same rule.
    static func newDay(of completion: Completion, today: CalendarDay) -> CalendarDay? {
        if let typed = completion.nextDue { return typed }
        return completion.document.flatMap { paperDay(in: $0, closing: completion.obligation, today: today) }
    }

    /// The next date a paper brought to "Am rezolvat" gives its deadline: only one after today
    /// (`ObligationActions.continues`) and after the cycle being closed. A paper dated on that
    /// cycle's own day (a bill's due day, as it is paid) is the cycle itself, not a new one.
    static func paperDay(in document: CaptureResult, closing obligation: Obligation, today: CalendarDay) -> CalendarDay? {
        // A month-only deadline goes on from the month's last day (`DuePrecision.stored`).
        guard let printed = nextDay(in: document) else { return nil }
        let precision = obligation.duePrecision
        let day = precision.stored(printed)
        guard day > obligation.dueDay, ObligationActions.continues(on: DueDate(day, precision: precision), after: today) else { return nil }
        return day
    }

    /// What filing "Am rezolvat"'s photo as a bill does (its entry in Istoric, its meter
    /// index), as the sheet shows it before saving: the review's own plan, for the bill on the
    /// subscription whose deadline is closed. Nil when the photo isn't a bill, or the deadline
    /// isn't a subscription's.
    func billPlan(for completion: Completion) throws -> CaptureFilingPlan? {
        guard let review = completionReview(completion) else { return nil }
        return try billPlan(for: review, templates: try TemplateStore(context: context).templatesByKey())
    }

    /// The plan for a completion's review, which files into the deadline's own section: only
    /// a bill, and only when that section is its subscription.
    private func billPlan(for review: CaptureReview, templates: [String: CategoryTemplate]) throws -> CaptureFilingPlan? {
        let assets = try context.fetch(FetchDescriptor<Asset>())
        guard review.kind.profile.isBill, case .asset(let id) = review.destination, let section = assets.first(where: { $0.id == id }),
              case .subscription = try Self.route(for: review, into: section, templates: templates) else { return nil }
        return CaptureFilingPlan.make(for: review, templates: templates, assets: assets, today: CalendarDay(now(), calendar: calendar), calendar: calendar)
    }

    /// A visit with its invoice: the provider, the entry and the document, together. The
    /// same invoice filed again (the same document, or another photo of it: `PaperIdentity`)
    /// updates the visit it was filed with, and a new photo becomes its newer copy.
    private func fileVisit(_ visit: Visit, document: CapturedDocument?) throws -> Outcome {
        let filed = visit.filedBefore(keptDocumentID: document?.keptAttachment?.id, calendar: calendar)
        let visit = visit.updating(filed?.entry)
        let provider: Provider? = switch visit.provider {
        case .none: nil
        case .existing(let provider): provider
        case .named(let name, let trade, let taxID):
            try ProviderActions(context: context, now: now).findOrCreate(name: name, taxID: taxID, trade: trade, linkedTo: visit.asset)
        }
        if let provider, case .existing = visit.provider { try ProviderActions(context: context, now: now).link(provider, to: visit.asset) }
        let entry = try HistoryActions(context: context, now: now).recordVisit(
            on: visit.asset,
            kind: visit.kind,
            title: visit.title,
            occurredAt: visit.occurredAt,
            checklist: visit.checklist,
            extraItems: visit.extraItems,
            totalCost: visit.totalCost,
            odometer: visit.odometer,
            provider: provider,
            note: visit.note,
            reference: visit.reference,
            rating: visit.rating,
            calendar: calendar,
            odometerSource: visit.odometerSource,
            lowerReading: lowerReading,
            replacing: filed?.entry
        ).value
        var outcome = Outcome(asset: visit.asset, visit: entry)
        // The invoice's photo, unless it shows a whole card number and the person didn't ask to keep it.
        if let document, visit.keepsPhoto {
            let documents = AttachmentActions(context: context, calendar: calendar)
            let kept = try documents.fileCaptured(
                document,
                title: visit.documentTitle,
                kind: visit.paper.documentKind,
                extractedText: visit.documentText,
                documentDate: CalendarDay(visit.occurredAt, calendar: calendar),
                asset: visit.asset,
                historyEntry: entry,
                provider: provider
            )
            outcome.attachment = kept
            // Another photo or PDF of an invoice already filed: the visit's newer copy, with
            // the one kept before archived beside it, never thrown away.
            if let match = filed?.paper.match, match != .sameDocument { try documents.keepAsNewerCopy(kept, of: entry) }
        }
        return outcome
    }

    // MARK: Shared steps

    /// Records a bill's meter index on its subscription through the one reading path
    /// (`HouseholdMutations.recordReading`: from a document, a lower index asks first), and
    /// links it to the document. A bill records one index, and it follows the bill as filed
    /// now: filed again, it keeps the reading it recorded when nothing changed, and replaces
    /// it when the person corrected the index or moved the bill (to no subscription, or with
    /// the index cleared, it goes). The same index on the same day is the same reading too,
    /// so it is never kept twice. `earlier` is the reading the bill recorded before, by this
    /// document or by another photo of the same bill (`CaptureFilingPlan.readingFiledBefore`).
    /// Nil `reading`: the filing keeps no index.
    private func recordMeterReading(_ reading: SubscriptionMeter.Reading?, on subscription: Asset?, document: Attachment?,
                                    earlier: MeasurementLog?, templates: [String: CategoryTemplate]) throws -> MeasurementLog? {
        // Planned before the earlier reading goes, as the filing asked about it (`askAboutMeter`):
        // the new one takes its place, and a new counter it started.
        let planned = reading.flatMap { reading in
            subscription.map { reading.planned(on: $0, replacing: earlier?.id, calendar: calendar) }
        }
        // Only a reading a bill recorded on a subscription is the bill's to replace.
        if let earlier, !earlier.isDeleted, let owner = earlier.asset, templates.plays(.subscription, owner.templateKey) {
            if let reading, owner.id == subscription?.id, reading.isRecorded(by: earlier, calendar: calendar) {
                document?.measurement = earlier
                return earlier
            }
            document?.measurement = nil
            HouseholdMutations.removeReading(earlier, from: owner, in: context)
            HouseholdMutations.syncHeroMetric(of: owner, in: context)
        }
        guard let reading, let subscription, let planned else { return nil }
        if let same = (subscription.measurements ?? []).first(where: { !$0.isDeleted && reading.isRecorded(by: $0, calendar: calendar) }) {
            document?.measurement = same
            return same
        }
        let log = try HouseholdMutations.recordReading(planned, answer: lowerReading, in: context)
        document?.measurement = log
        return log
    }

    // MARK: Asking first

    /// Every question the filing raises, asked before its unit of work opens, never from
    /// inside it (`StepQuestion`): a unit taken back after it wrote leaves the records it
    /// touched unreadable until they are fetched again. First whether what was read may go
    /// into an example, then a counter lower than before: the kilometres an invoice or a
    /// report prints, a visit's odometer, a bill's meter index. Each reading is planned by
    /// the action that records it, so the answer the person gives is the one it finds.
    private func askFirst(for intent: Intent, document: CapturedDocument?) throws {
        switch intent {
        case .review(let review):
            try askFirst(for: review)
        case .completion(let completion):
            let actions = ObligationActions(context: context, calendar: calendar, now: now)
            // The cycle the person saw, closed meanwhile from a reminder, the widget or another
            // device: nothing is filed against the next one.
            try actions.requireOpen(completion.obligation, cycle: completion.cycle)
            // A new end typed before today goes nowhere (the sheet already says so under it).
            let precision = completion.obligation.duePrecision
            if let typed = completion.nextDue,
               !ObligationActions.continues(on: DueDate(typed, precision: precision), after: CalendarDay(now(), calendar: calendar)) {
                throw ObligationActionError.newDayHasPassed(precision)
            }
            // The counter the person read, as completing records it.
            let typed = actions.plannedReading(completion.metricReading, completing: completion.obligation, on: completion.date)
            try HouseholdMutations.askAboutReading(typed, answer: lowerReading)
            guard let review = completionReview(completion), let asset = completion.obligation.asset else { return }
            try ExampleOwnership.requireReal(asset)
            let templates = try TemplateStore(context: context).templatesByKey()
            if let bill = try billPlan(for: review, templates: templates) {
                // A photo of the bill: its index, as the review asks about it.
                try askAboutMeter(bill, review: review, assets: try context.fetch(FetchDescriptor<Asset>()), templates: templates)
                return
            }
            let closing = closingBlueprint(of: completion.obligation, templates: templates)
            try HouseholdMutations.askAboutReading(try valuesReading(of: review, onto: asset, templates: templates, deadline: closing, closing: true),
                                                   answer: lowerReading)
        case .visit(let visit):
            try ExampleOwnership.requireReal(visit.asset)
            let earlier = visit.filedBefore(keptDocumentID: document?.keptAttachment?.id, calendar: calendar)?.entry
            let visit = visit.updating(earlier)
            let reading = HistoryActions(context: context, now: now).plannedReading(
                visit.odometer, on: visit.asset, at: visit.occurredAt, source: visit.odometerSource, replacing: earlier
            )
            try HouseholdMutations.askAboutReading(reading, answer: lowerReading)
        }
    }

    /// The review's questions: an existing section it writes into may be an example, its
    /// values may bring a lower counter, and a bill's index may be lower than its
    /// subscription's last one. The reading this bill recorded before (by this document or
    /// another photo of it) doesn't count: filing replaces it. A new section holds nothing
    /// yet, so it asks nothing.
    private func askFirst(for review: CaptureReview) throws {
        let templates = try TemplateStore(context: context).templatesByKey()
        let assets = try context.fetch(FetchDescriptor<Asset>())
        if case .asset(let id) = review.destination, let asset = assets.first(where: { $0.id == id }) {
            try ExampleOwnership.requireReal(asset)
            if case .values = try Self.route(for: review, into: asset, templates: templates) {
                try HouseholdMutations.askAboutReading(try valuesReading(of: review, onto: asset, templates: templates), answer: lowerReading)
            }
        }
        let plan = CaptureFilingPlan.make(for: review, templates: templates, assets: assets,
                                          today: CalendarDay(now(), calendar: calendar), calendar: calendar)
        try askAboutMeter(plan, review: review, assets: assets, templates: templates)
    }

    /// A bill's index lower than its subscription's last one, asked as the reading the plan
    /// records (`CaptureFilingPlan.meter`). The reading this bill recorded before (by this
    /// document or another photo of it) doesn't count: filing replaces it.
    private func askAboutMeter(_ plan: CaptureFilingPlan, review: CaptureReview, assets: [Asset],
                               templates: [String: CategoryTemplate]) throws {
        guard case .record(let reading, _)? = plan.meter,
              let section = review.existingSection(assets: assets, templates: templates),
              templates.plays(.subscription, section.templateKey) else { return }
        try HouseholdMutations.askAboutReading(reading.planned(on: section, replacing: plan.readingFiledBefore, calendar: calendar),
                                               answer: lowerReading)
    }

    /// The reading writing a review's values onto `asset` records (the kilometres an invoice
    /// prints, dated by the document), as `writeValues` will ask `AssetActions` to save them.
    private func valuesReading(of review: CaptureReview, onto asset: Asset, templates: [String: CategoryTemplate],
                               deadline: ObligationBlueprint? = nil, closing: Bool = false) throws -> PlannedReading? {
        guard let merged = mergedValues(of: review, onto: asset, templates: templates, deadline: deadline, closing: closing) else { return nil }
        return try AssetActions(context: context, calendar: calendar, now: now).plannedReading(
            updating: asset, to: merged, source: .document, date: review.documentDay?.noonDate(in: calendar)
        )
    }

    /// "Am rezolvat"'s new document as a review of the section it renews; nil without one.
    private func completionReview(_ completion: Completion) -> CaptureReview? {
        completion.document.map { result in
            var review = CaptureReview(result: result, assets: [], context: context)
            review.destination = completion.obligation.asset.map { .asset($0.id) } ?? .none
            review.keepsPhotoOnRequest = completion.keepsPhotoOnRequest
            review.isAnotherBill = completion.isAnotherBill
            return review
        }
    }

    /// The blueprint of the deadline "Am rezolvat" closes, whose fields its document fills.
    private func closingBlueprint(of obligation: Obligation, templates: [String: CategoryTemplate]) -> ObligationBlueprint? {
        guard let asset = obligation.asset else { return nil }
        return obligation.blueprintKey.flatMap { key in templates[asset.templateKey]?.blueprints.first { $0.key == key } }
    }

    /// Where a policy's bonus-malus class goes, worked out from the household as it is now, for
    /// the deadline the policy files into (`deadline`: only one that keeps a policyholder).
    private func bonusMalusChoice(for review: CaptureReview?, deadline: ObligationBlueprint?) -> CaptureFilingPlan.BonusMalus? {
        review.flatMap { CaptureFilingPlan.bonusMalus(for: $0, people: Policyholders.people(in: context), deadline: deadline) }
    }

    /// A policy's bonus-malus class, kept on the person it insures, and that person named
    /// in the policy's facts on the section (`BlueprintFactRole.policyholder`), so the
    /// policy's page reads the class from them and it is never kept twice. Nothing is kept
    /// when the household doesn't know who the policy insures.
    private func keepBonusMalus(_ choice: CaptureFilingPlan.BonusMalus?, on asset: Asset?, deadline: ObligationBlueprint?) throws {
        guard case .keep(let classKey, let memberID, let memberName) = choice else { return }
        let actions = AssetActions(context: context, calendar: calendar, now: now)
        var descriptor = FetchDescriptor<Asset>(predicate: #Predicate { $0.id == memberID })
        descriptor.fetchLimit = 1
        if let member = try context.fetch(descriptor).first, member.values[MemberFields.bonusMalus]?.textValue != classKey {
            var values = member.values
            values[MemberFields.bonusMalus] = .text(classKey)
            try actions.update(member, name: member.name, values: values, notes: member.notes)
        }
        if let asset, let field = deadline?.facts?.policyholder, asset.values[field]?.textValue != memberName {
            var values = asset.values
            values[field] = .text(memberName)
            try actions.update(asset, name: asset.name, values: values, notes: asset.notes)
        }
    }

    /// The citizenship a personal document prints (`DocumentFields.nationality`: a passport's
    /// or residence permit's zone, an identity card's line), added to the citizenships of the
    /// person it is filed under (`MemberFields.citizenship`), with every other one their
    /// documents print when none was kept yet. A person can have several: a second country's
    /// passport adds its citizenship and takes none away. Only the person's page takes one away.
    private func keepCitizenship(of document: Asset?, templates: [String: CategoryTemplate]) throws {
        guard let document, templates.plays(.personalDocument, document.templateKey),
              let holder = document.parent, templates.plays(.holder, holder.templateKey),
              let printed = Citizenship.printed(on: document.values) else { return }
        let documents = (holder.children ?? []).filter { templates.plays(.personalDocument, $0.templateKey) }.map(\.values)
        let known = Citizenship.of(person: holder.values, documents: documents)
        guard let values = Citizenship.keeping(known + [printed], in: holder.values) else { return }
        try AssetActions(context: context, calendar: calendar, now: now).update(holder, name: holder.name, values: values, notes: holder.notes)
    }

    /// What a captured document's values change on a section that already exists: what
    /// was read replaces what was there, except a value that only differs in how it's written.
    /// `deadline` is the deadline the values belong to, when the caller knows it better than
    /// the document does ("Am rezolvat" on a CASCO); `closing`, that the document closes it
    /// ("Am rezolvat"), so a policy is the newer one (`newPolicy`).
    private func writeValues(of review: CaptureReview, to asset: Asset, templates: [String: CategoryTemplate], deadline: ObligationBlueprint? = nil,
                             closing: Bool = false) throws {
        guard let merged = mergedValues(of: review, onto: asset, templates: templates, deadline: deadline, closing: closing) else { return }
        if merged != asset.values {
            // A reading on the document (the kilometres on an invoice) is dated by the document.
            try AssetActions(context: context, calendar: calendar, now: now).update(
                asset, name: asset.name, values: merged, notes: asset.notes,
                readingSource: .document, readingDate: review.documentDay?.noonDate(in: calendar), lowerReading: lowerReading
            )
        }
    }

    /// The section's values once a review's are written onto them (`merging`), a policy's
    /// leaving none of an earlier policy's own facts (`newPolicy`); nil when its category isn't
    /// known. `closing`: the document closes its deadline ("Am rezolvat").
    private func mergedValues(of review: CaptureReview, onto asset: Asset, templates: [String: CategoryTemplate],
                              deadline: ObligationBlueprint?, closing: Bool) -> FieldValues? {
        guard let template = templates[asset.templateKey] else { return nil }
        let blueprint = deadline ?? review.deadlineBlueprint(in: template.definition)
        let read = Self.values(from: review, for: template.definition, deadline: blueprint)
        let merged = Self.merging(read, into: asset.values)
        guard review.kind.profile.readsCover, let blueprint, let facts = blueprint.facts else { return merged }
        // Without two numbers to compare, a policy is the newer one when it renews the deadline:
        // "Am rezolvat" closes it, or the review's day comes after the deadline's.
        let renews = closing || {
            guard let day = review.reminderDay,
                  let existing = CaptureFilingPlan.existingDeadline(blueprint, in: asset, takesUpPaused: false) else { return false }
            return day > existing.dueDay
        }()
        return Self.newPolicy(read, onto: merged, kept: asset.values, facts: facts, renews: renews)
    }

    /// What a policy filed into a deadline's facts (`facts`) does to the facts the section kept
    /// from the policy before it: when it is another policy, each fact that describes one policy
    /// (`BlueprintFactRole.belongsToThePolicy`: its number, its sum) and that it doesn't print
    /// (`read`) goes, so the earlier policy's never passes for this one's; who issued it, its
    /// claims line and who it insures stay. It is another policy when it prints another number
    /// than the one kept, compared as values are; without two numbers to compare, when it renews
    /// the deadline (`renews`). The same policy filed again changes nothing it doesn't print, and a
    /// number that reads as the kept one but for characters recognition reads for one another
    /// (`CaptureText.readAlike`) is the same policy misread: the number kept, and every value the
    /// person typed for it (the sum), stay.
    static func newPolicy(_ read: FieldValues, onto merged: FieldValues, kept: FieldValues, facts: BlueprintFacts, renews: Bool) -> FieldValues {
        let isAnother: Bool
        if let field = facts.field(for: .policyNumber), let printed = read[field]?.textValue, let earlier = kept[field]?.textValue {
            guard !CaptureText.readAlike(printed, earlier) else {
                var values = merged
                values[field] = kept[field]
                return values
            }
            isAnother = true
        } else {
            isAnother = renews
        }
        guard isAnother else { return merged }
        var values = merged
        for (role, field) in facts.fields where role.belongsToThePolicy && read[field] == nil {
            values[field] = nil
        }
        return values
    }

    /// What a reading brings to values already kept: what was read replaces what was there,
    /// except a value that only differs in how it's written ("B 123 ABC" read off a policy
    /// doesn't rewrite the "B-123-ABC" the person typed). The one rule for filing onto a
    /// section and for reading a filed document again (`DocumentReading`).
    static func merging(_ read: FieldValues, into current: FieldValues) -> FieldValues {
        var merged = current
        for (key, value) in read where merged[key] != value {
            if let old = merged[key]?.textValue, let new = value.textValue,
               RomanianText.compact(old) == RomanianText.compact(new) { continue }
            merged[key] = value
        }
        return merged
    }

    /// The one rule for what a new document's date does to the deadline it renews,
    /// for the review and for "Am rezolvat":
    /// - "Am rezolvat" (`done`): the cycle closes (a completion in Istoric, with what the person
    ///   said of it: a note, the counter read, asked before the unit opened, `askFirst`) and the
    ///   deadline goes on from the new day, repeating or not (a new kit's expiry, a renewed
    ///   contract's end: `ObligationActions.complete(continuingOn:)`); with no new day a
    ///   repeating one goes to its next cycle and a one-off closes;
    /// - the review: a repeating deadline closes the cycle that was due and goes on from the
    ///   document's date; a one-off moves to it; an older date never moves a deadline back;
    /// - a deadline whose date comes from a field (a contract's end) has the field take the new
    ///   date too, so the section and the deadline agree.
    /// `cycle` is the one the person saw ("Am rezolvat"), nil for the review. Returns the
    /// completion written.
    private func renew(_ obligation: Obligation, to day: CalendarDay?, done: Bool, on date: Date?, cost: Money?,
                       note: String? = nil, metricReading: Double? = nil, cycle: CalendarDay? = nil) throws -> HistoryEntry? {
        let actions = ObligationActions(context: context, calendar: calendar, now: now)
        let due = obligation.dueDay
        guard done || (day.map { $0 > due } ?? false) else { return nil }
        let field = fieldDrivingDueDate(of: obligation)
        var entry: HistoryEntry?
        if done || obligation.recurrence.repeats {
            let today = CalendarDay(now(), calendar: calendar)
            let precision = obligation.duePrecision
            let continuing = day.flatMap { ObligationActions.continues(on: DueDate($0, precision: precision), after: today) ? $0 : nil }
            entry = try actions.complete(obligation, on: date, cost: cost, metricReading: metricReading, note: note,
                                         lowerReading: lowerReading, cycle: cycle, continuingOn: continuing).value
            // The review's paper dated before today (an old report read now) still sets the
            // next day, late as it is.
            if continuing == nil, obligation.status == .active, let day, obligation.dueDay != day {
                try actions.reschedule(obligation, to: day)
            }
        } else if field == nil, let day {
            try actions.reschedule(obligation, to: day)
        }
        if let day, let field, let asset = obligation.asset, asset.values[field] != .date(day) {
            // The field the deadline follows takes the day too (`AssetActions.update` moves it).
            var values = asset.values
            values[field] = .date(day)
            try AssetActions(context: context, calendar: calendar, now: now).update(asset, name: asset.name, values: values, notes: asset.notes)
        }
        return entry
    }

    /// The asset field a one-off obligation takes its date from (a document's expiry).
    private func fieldDrivingDueDate(of obligation: Obligation) -> String? {
        guard let key = obligation.blueprintKey, let asset = obligation.asset,
              let template = try? TemplateStore(context: context).template(forKey: asset.templateKey),
              let blueprint = template.blueprints.first(where: { $0.key == key }),
              !blueprint.recurrence.repeats,
              case .field(let field, _) = blueprint.firstDue else { return nil }
        return field
    }

    /// Asks for Face ID or the passcode before the filing writes into a locked section
    /// that already exists, or moves a document out of one. A new section reveals
    /// nothing, so it doesn't ask. Nothing is written when the person doesn't open it.
    private func openLockedSections(for intent: Intent, keptDocument: Attachment?) async throws {
        let templates = try TemplateStore(context: context).templatesByKey()
        var keys: [String] = []
        func add(_ asset: Asset?) {
            var current = asset
            while let node = current { keys.append(node.templateKey); current = node.parent }
        }
        switch intent {
        case .review(let review):
            switch review.destination {
            case .none: break
            case .asset(let id):
                add(try context.fetch(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id })).first)
            case .newAsset:
                break
            }
        case .completion(let completion):
            // A document's values, or a new expiry typed into the section's field.
            if completion.document != nil || completion.nextDue != nil { add(completion.obligation.asset) }
        case .visit(let visit):
            add(visit.asset)
        }
        add(keptDocument?.asset)
        // The person whose bonus-malus class the policy brings, for the deadline it files into.
        let review: CaptureReview?
        let deadline: ObligationBlueprint?
        switch intent {
        case .review(let filed):
            review = filed
            var destinationKey: String?
            switch filed.destination {
            case .none: destinationKey = nil
            case .asset(let id): destinationKey = try context.fetch(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id })).first?.templateKey
            case .newAsset(let key): destinationKey = key
            }
            deadline = destinationKey
                .flatMap { templates[Self.filedTemplateKey(for: filed, destinationTemplateKey: $0, templates: templates)] }
                .flatMap { filed.deadlineBlueprint(in: $0.definition) }
        case .completion(let completion):
            review = completion.document.map { CaptureReview(result: $0, assets: [], context: context) }
            deadline = closingBlueprint(of: completion.obligation, templates: templates)
        case .visit:
            review = nil
            deadline = nil
        }
        if case .keep(_, let memberID, _) = bonusMalusChoice(for: review, deadline: deadline) {
            add(try context.fetch(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == memberID })).first)
        }
        guard keys.contains(where: { CategoryTemplate.isSensitive(key: $0, among: templates, in: context.container) }), !vault.isSessionUnlocked else { return }
        let result = await vault.unlock(reason: String(localized: "Deschide secțiunea protejată ca să salvez documentul."))
        guard result == .success else { throw FilingError.locked }
    }

    /// Where a review filed into a section that exists writes: decided once, for filing and
    /// for asking first.
    enum ExistingRoute {
        /// A person: a new document of theirs, in this category.
        case personalDocument(templateKey: String)
        /// A home: its subscription for the bill or contract, or a new one.
        case subscriptionUnderHome
        /// The subscription itself.
        case subscription(CategoryTemplate)
        /// The values onto the section itself.
        case values
    }

    static func route(for review: CaptureReview, into asset: Asset, templates: [String: CategoryTemplate]) throws -> ExistingRoute {
        if let key = try personalDocumentsKey(for: review, destinationTemplateKey: asset.templateKey, templates: templates) {
            return .personalDocument(templateKey: key)
        }
        if filesUnderSubscription(review, destinationTemplateKey: asset.templateKey, templates: templates) { return .subscriptionUnderHome }
        if templates.plays(.subscription, asset.templateKey), review.kind.profile.filing == .subscription, let template = templates[asset.templateKey] {
            return .subscription(template)
        }
        return .values
    }

    /// The category a document becomes when it is filed under a person (a category whose
    /// part is `holder`): a personal document, or a capture started from their documents
    /// (`filesAsPersonalDocument`) whatever its kind, becomes one of their personal
    /// documents. Nil otherwise.
    static func holderDocumentTemplateKey(for review: CaptureReview, destinationTemplateKey: String, templates: [String: CategoryTemplate]) -> String? {
        guard filesAsPersonalDocument(review, destinationTemplateKey: destinationTemplateKey, templates: templates) else { return nil }
        return templates.key(withRole: .personalDocument)
    }

    /// Whether the review files a personal document of the person it goes to: an identity
    /// document, or anything started from their documents.
    static func filesAsPersonalDocument(_ review: CaptureReview, destinationTemplateKey: String, templates: [String: CategoryTemplate]) -> Bool {
        templates.plays(.holder, destinationTemplateKey) && (review.kind.isPersonalDocument || review.filesAsPersonalDocument)
    }

    /// The category a personal document is filed in, for a review that files one; the
    /// filing can't go on without it.
    private static func personalDocumentsKey(for review: CaptureReview, destinationTemplateKey: String, templates: [String: CategoryTemplate]) throws -> String? {
        guard filesAsPersonalDocument(review, destinationTemplateKey: destinationTemplateKey, templates: templates) else { return nil }
        guard let key = templates.key(withRole: .personalDocument) else { throw FilingError.missingSection }
        return key
    }

    /// The category the document's values land in, when it is filed under `destinationTemplateKey`.
    static func filedTemplateKey(for review: CaptureReview, destinationTemplateKey: String, templates: [String: CategoryTemplate]) -> String {
        if filesUnderSubscription(review, destinationTemplateKey: destinationTemplateKey, templates: templates),
           let subscriptions = templates.key(withRole: .subscription) {
            return subscriptions
        }
        return holderDocumentTemplateKey(for: review, destinationTemplateKey: destinationTemplateKey, templates: templates) ?? destinationTemplateKey
    }

    // MARK: Subscriptions

    /// A bill or a contract filed under a home goes to the home's subscription for it.
    static func filesUnderSubscription(_ review: CaptureReview, destinationTemplateKey: String, templates: [String: CategoryTemplate]) -> Bool {
        review.kind.profile.filing == .subscription && templates.plays(.home, destinationTemplateKey)
    }

    /// What a new subscription made from the review is called.
    static func subscriptionName(_ review: CaptureReview) -> String {
        let name = review.newAssetName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !name.isEmpty, case .newAsset(let key) = review.destination, review.behaviors.plays(.subscription, key) { return name }
        return SubscriptionNaming.name(provider: review.value(.provider)?.text, service: review.value(.serviceKind)?.text)
    }

    /// What a paper tells the home it is about: the address it names for it (a bill's or a
    /// contract's supply address, a policy's insured home, `CaptureMapping.homeAddressKeys`),
    /// for the home's own address. Nothing for a paper that names none.
    static func homeValues(from review: CaptureReview, for home: TemplateDefinition) -> FieldValues {
        var values = FieldValues()
        guard let address = CaptureMapping.homeAddressKeys.lazy.compactMap({ review.value($0) }).first,
              let definition = home.field(HomeFields.address), let value = CaptureMapping.fieldValue(address, for: definition) else { return values }
        values[definition.key] = value
        return values
    }

    /// A home without an address takes the one its paper names for it, so the next bill or
    /// policy finds it. An address the person wrote is never changed.
    private func fillHomeAddress(_ home: Asset?, from review: CaptureReview, templates: [String: CategoryTemplate]) throws {
        guard let home, templates.plays(.home, home.templateKey), let template = templates[home.templateKey] else { return }
        var merged = home.values
        for (key, value) in Self.homeValues(from: review, for: template.definition)
        where (merged[key]?.textValue ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            merged[key] = value
        }
        guard merged != home.values else { return }
        try AssetActions(context: context, calendar: calendar, now: now).update(home, name: home.name, values: merged, notes: home.notes)
    }

    /// The day a bill is logged on: the day it was issued, else today.
    static func billDay(_ review: CaptureReview, today: CalendarDay) -> CalendarDay {
        review.value(.issueDate)?.day ?? today
    }

    /// The home's subscription the bill or contract belongs to, updated with what was
    /// read, or a new one under the home.
    private func subscription(for review: CaptureReview, under home: Asset, plan: CaptureFilingPlan,
                              templates: [String: CategoryTemplate]) throws -> Asset {
        guard let key = templates.key(withRole: .subscription), let template = templates[key] else { throw FilingError.missingSection }
        let children = (home.children ?? []).filter { templates.plays(.subscription, $0.templateKey) }
        let decision = SubscriptionMatcher.match(
            review.subscriptionReading,
            subscriptions: children.map { SubscriptionMatcher.Subscription(id: $0.id, parentID: home.id, values: $0.values) },
            homes: [], within: home.id
        )
        if case .existing(let id) = decision, let existing = children.first(where: { $0.id == id }) {
            try updateSubscription(existing, from: review, template: template)
            return existing
        }
        return try createSection(review, templateKey: key, name: Self.subscriptionName(review), parent: home, plan: plan, templates: templates)
    }

    /// What a bill or a contract adds to a subscription that already exists. A bill fills
    /// what is still empty and, when it is the newest, sets the last bill; it never
    /// rewrites what the person keeps there. A contract (or an addendum) also brings its
    /// terms: the number, the start, the minimum period and the price.
    private func updateSubscription(_ subscription: Asset, from review: CaptureReview, template: CategoryTemplate) throws {
        let read = Self.values(from: review, for: template.definition)
        let terms: Set<String> = review.kind.profile.deadlineField == .minimumPeriodEnd
            ? [SubscriptionFields.contractNumber, SubscriptionFields.startDate, SubscriptionFields.minimumMonths,
               SubscriptionFields.minimumUntil, SubscriptionFields.price]
            : []
        var merged = subscription.values
        for (key, value) in read where key != SubscriptionFields.lastBill {
            if merged[key] == nil || (terms.contains(key) && merged[key] != value) { merged[key] = value }
        }
        // The person confirmed the bill's direct debit: it turns on, and the bill reminder
        // already made pauses with it (`BillReminders`, through `AssetActions.update`).
        if let directDebit = read[SubscriptionFields.directDebit] { merged[SubscriptionFields.directDebit] = directDebit }
        if let lastBill = read[SubscriptionFields.lastBill] {
            let issued = Self.billDay(review, today: CalendarDay(now(), calendar: calendar))
            let newest = (subscription.history ?? []).filter { $0.kind == .payment && !$0.isCompletion }
                .map { CalendarDay($0.occurredAt, calendar: calendar) }.max()
            if newest.map({ issued >= $0 }) ?? true { merged[SubscriptionFields.lastBill] = lastBill }
        }
        guard merged != subscription.values else { return }
        try AssetActions(context: context, calendar: calendar, now: now).update(subscription, name: subscription.name, values: merged, notes: subscription.notes)
    }

    /// The loose "Factură <provider>" payment obligation bills used to create, not tied to
    /// any subscription. Kept, not called, as a way back until filing bills under their
    /// subscription is proven; obligations it made before stay as they are.
    @available(*, deprecated, message: "Bills remind through their subscription's \"subscription.bill\" deadline.")
    private func looseBillReminder(_ review: CaptureReview, asset: Asset?, today: CalendarDay) throws -> Obligation? {
        guard review.kind.profile.isBill, review.remindsToPay, let day = review.reminderDay, day >= today else { return nil }
        let provider = review.value(.provider)?.text
        return try ObligationActions(context: context, calendar: calendar, now: now).create(
            title: provider.map { String(localized: "Factură \($0)") } ?? String(localized: "Factură de plătit"),
            kind: .payment,
            dueDay: day,
            for: asset,
            estimatedCost: review.total,
            reference: review.value(.invoiceNumber)?.text
        )
    }

    /// A new section with the values read and the deadlines its template plans. The
    /// document's own deadline is the plan's: on its day, or not made when the plan says so.
    private func createSection(_ review: CaptureReview, templateKey: String, name: String, parent: Asset? = nil,
                               newParent: AssetActions.NewParent? = nil, plan: CaptureFilingPlan,
                               templates: [String: CategoryTemplate]) throws -> Asset {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let template = templates[templateKey] else { throw FilingError.missingSection }
        let actions = AssetActions(context: context, calendar: calendar, now: now)
        let values = Self.values(from: review, for: template.definition)
        let today = CalendarDay(now(), calendar: calendar)
        let planned = actions.plannedObligations(for: template, values: values).map { planned -> PlannedObligation in
            var planned = planned
            if planned.blueprint.key == plan.blueprint?.key {
                // The document's own deadline: its day, or none when it isn't wanted or has passed.
                planned.firstDue = plan.deadline?.day
                planned.isSelected = plan.deadline != nil
            } else if planned.blueprint.isFieldDriven, let day = planned.firstDue {
                // Another date the document fills follows the same rule (`isWorthScheduling`).
                planned.isSelected = planned.isSelected && planned.blueprint.isWorthScheduling(on: day, today: today, values: values)
            }
            // Dates the person still has to give (the current ITP) are left for the section page.
            planned.isSelected = planned.isSelected && planned.firstDue != nil
            return planned
        }
        return try actions.create(name: name.isEmpty ? CaptureMapping.kindTitle(review.kind) : name, template: template, values: values, obligations: planned, parent: parent, newParent: newParent)
    }

    /// Who issued a document a review files, as its plan names them.
    static func provider(of review: CaptureReview) -> CaptureFilingPlan.Provider? {
        guard let trade = review.kind.profile.trade, let name = review.value(.provider)?.text else { return nil }
        return CaptureFilingPlan.Provider(name: name, taxID: review.value(.providerTaxID)?.text, trade: trade, phone: review.value(.providerPhone)?.text)
    }

    /// The firm in Agendă, by its CUI, else by its name, else a new one, linked to the section.
    private func provider(_ provider: CaptureFilingPlan.Provider?, asset: Asset?) throws -> Provider? {
        guard let provider else { return nil }
        return try ProviderActions(context: context, now: now).findOrCreate(
            name: provider.name, taxID: provider.taxID, trade: provider.trade, phone: provider.phone, linkedTo: asset
        )
    }
}
