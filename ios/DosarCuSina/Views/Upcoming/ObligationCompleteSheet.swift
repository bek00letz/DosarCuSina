import SwiftData
import SwiftUI

/// "Am rezolvat": what closing this deadline asks, as its blueprint states
/// (`Obligation.completion`, a `CompletionShape`): when, what it cost or was paid, the paper by
/// its name (the service's invoice, the bill, the ITP report, the new policy, the pet's health
/// booklet), a renewed document's or contract's new end, a note, the counter. A chore never
/// opens it: its "Gata" is one tap. Saving files through `CaptureFiler` (`CompletionDraft`
/// keeps only what the kind asks): the paper's date becomes the next deadline, a bill is filed
/// as a bill.
///
/// A shaped screen: it holds no words of its own. Every word comes from the deadline's shape
/// (its paper's, its note's, its new end's) or the words every kind shares
/// (`CompletionWording`); the architecture check refuses a text literal here
/// (`text-in-shaped-screen`).
struct ObligationCompleteSheet: View {
    let obligation: Obligation
    /// The cycle the person saw when they asked: the sheet files only against it, and says so
    /// when it was closed meanwhile (a reminder, the widget, another device).
    let cycle: CalendarDay
    let onClose: (DSToast?) -> Void

    @Environment(\.modelContext) private var context
    @State private var draft = CompletionDraft()
    /// What was filled in and not saved, with its paper, kept on the phone until it is (`FormDraft`).
    @State private var kept: FormDraft
    /// The reading a draft gave back: what it filled in is in the draft already.
    @State private var readingPutBack: UUID?
    @State private var source: CaptureSource?
    @State private var isChoosingSource = false
    /// Reading the paper, on the phone alone (`CaptureSession.Destination.onThePhone`). It ends
    /// with the sheet: a reading still running stops.
    @State private var session = CaptureSession()
    @State private var errorMessage: String?
    @State private var isSaving = false
    @State private var exampleQuestion: ExampleSectionQuestion?
    @State private var readingQuestion: LowerReadingQuestion?

    init(obligation: Obligation, cycle: CalendarDay, onClose: @escaping (DSToast?) -> Void) {
        self.obligation = obligation
        self.cycle = cycle
        self.onClose = onClose
        _kept = State(initialValue: FormDraft(FormDrafts.Key(.completion, obligation.id, cycle: cycle)))
    }

    private var shape: CompletionShape { obligation.completion(template: template?.definition) }
    /// How exactly its day is known: a month-only one's new end is picked as a month.
    private var precision: DuePrecision { obligation.duePrecision(template: template?.definition) }
    private var isReading: Bool { session.phase == .reading }
    private var document: CaptureResult? { session.result }

    private var template: CategoryTemplate? {
        obligation.asset.flatMap { try? TemplateStore(context: context).template(forKey: $0.templateKey) }
    }

    /// The counter the sheet asks for, where the kind asks one and the section has one.
    private var counter: ObligationActions.Counter? {
        shape.counter.flatMap { ObligationActions.counter(completing: obligation, template: template?.definition, asks: $0) }
    }

    /// The draft with the paper as read.
    private var filled: CompletionDraft {
        var filled = draft
        filled.document = document
        return filled
    }

    /// The cycle the sheet opened for was closed meanwhile, here on this phone (a reminder's
    /// button, the widget): saving would file nothing. One closed on another device is found
    /// when saving (`ObligationActions.requireOpen`).
    private var isClosedMeanwhile: Bool {
        // While this sheet's own save runs, the deadline moving is its own doing.
        !isSaving && (obligation.status != .active || obligation.dueDay != cycle)
    }

    /// What is wrong with the new end typed, under its field (`CompletionDraft.newDayProblem`).
    private var newDayProblem: String? { draft.newDayProblem(shape: shape, precision: precision) }
    /// A completion that goes on from a new day waits for it (`CompletionDraft.lacksNewDay`).
    private var lacksNewDay: Bool { draft.lacksNewDay(shape: shape) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: DS.Space.xl) {
                    FormDraftNotice(kept)
                    detailsCard
                    if shape.paper != nil { paperSection }
                    // A reading whose photo isn't here (a draft left it out) has none to keep.
                    if let document, document.document != nil, document.photoIsOnRequest {
                        KeepPhotoChoice(keepsPhoto: $draft.keepsPhotoOnRequest, kind: document.kind)
                    }
                }
                .padding(DS.Space.m)
                .dsReadableWidth()
            }
            .background(DS.Palette.background)
            .dsPinnedAction {
                DSPrimaryButton(verbatim: CompletionWording.save, systemImage: "checkmark") { save() }
                    .disabled(isSaving || isReading || kept.isPuttingPaperBack || (shape.asksDate && draft.date == nil) || newDayProblem != nil || lacksNewDay || isClosedMeanwhile)
            } note: {
                if isClosedMeanwhile {
                    DSNotice(.warning, title: LocalizedStringKey(CompletionWording.notSaved), message: LocalizedStringKey(CompletionWording.closedMeanwhile))
                } else if let errorMessage {
                    DSNotice(.error, title: LocalizedStringKey(CompletionWording.notSaved), message: LocalizedStringKey(errorMessage))
                } else if lacksNewDay, let newEnd = shape.newEnd {
                    // Why it can't be pressed yet.
                    Text(verbatim: newEnd.needed(precision))
                        .dsFont(.footnote)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .navigationTitle(Text(verbatim: CompletionWording.title(obligation.title)))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { DSCancelButton() }
            }
            .dsDiscardGuard(hasChanges: filled.hasChanges)
            .formDraft(kept, value: CompletionFormDraft(filled), hasChanges: filled.hasChanges, kept: { $0.kept() }, apply: putBack)
            .formDraftPaper(kept, CompletionFormDraft(filled).keptPages)
            .examplePrompt($exampleQuestion) { save() }
            .readingPrompt($readingQuestion) { save(lowerReading: $0) }
            .onChange(of: document?.id) { _, _ in took(document) }
            .confirmationDialog(Text(verbatim: shape.paper?.headerWords ?? ""), isPresented: $isChoosingSource, titleVisibility: .visible) {
                if CaptureSource.isCameraAvailable, let paper = shape.paper { Button(paper.actionWords) { source = .camera } }
                Button(CompletionWording.photos) { source = .photos }
                Button(CompletionWording.files) { source = .files }
                Button(CompletionWording.cancel, role: .cancel) {}
            }
            .captureSourcePicker($source) { payload in
                read(payload)
            } onError: { _ in
                errorMessage = CompletionWording.photoDidNotOpen
            }
        }
    }

    // MARK: Details

    /// When, what it cost, the counter, the new end and the note: each only when the kind asks it.
    @ViewBuilder private var detailsCard: some View {
        if shape.asksDate || shape.cost != nil || counter != nil || shape.asksNewExpiry || shape.asksNote || shape.replacesDocument {
            DSCard {
                VStack(alignment: .leading, spacing: DS.Space.m) {
                    if shape.asksDate {
                        DSDateField(LocalizedStringKey(CompletionWording.when), date: $draft.date, in: Date.distantPast...Date.now, isRequired: true)
                    }
                    if let cost = shape.cost {
                        DSMoneyField(cost.title, amount: $draft.amount, currencyCode: $draft.currency, footnote: lastCostNote)
                    }
                    if let counter {
                        DSMetricField(LocalizedStringKey(counter.title), value: $draft.reading, unit: counter.unit)
                    }
                    if let newEnd = shape.newEnd {
                        // A day that isn't after today goes nowhere: the field says so, and saving waits.
                        DSExpiryDateField(LocalizedStringKey(newEnd.label(precision)), date: $draft.newExpiry, precision: precision,
                                          urgencyRule: obligation.reminders.reading(precision).urgencyRule,
                                          footnote: LocalizedStringKey(CompletionWording.newEndFootnote)) { _ in
                            newDayProblem.map { DSValidation.invalid(LocalizedStringResource(stringLiteral: $0)) } ?? .valid
                        }
                    }
                    if let note = shape.note {
                        DSTextField(LocalizedStringKey(CompletionWording.note), text: $draft.note, kind: .longText, prompt: LocalizedStringKey(note.prompt))
                    }
                    if let replacement = shape.replacement {
                        // What saving does to the document it renews, and where its new one goes.
                        Text(verbatim: replacement.inSheet)
                            .dsFont(.footnote)
                            .foregroundStyle(DS.Palette.secondaryLabel)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
        }
    }

    private var lastCostNote: LocalizedStringKey? {
        guard let cost = obligation.history.first?.totalCost else { return nil }
        return LocalizedStringKey(CompletionWording.lastCost(cost.formattedCompact()))
    }

    // MARK: Paper

    @ViewBuilder private var paperSection: some View {
        if let paper = shape.paper {
            VStack(alignment: .leading, spacing: DS.Space.s) {
                DSSectionHeader(paper.header, subtitle: paper.purpose)
                if document != nil, let bill = billPlan {
                    // A photo of the bill: filed as a bill, as the review says it.
                    billNotices(bill)
                    DSLinkButton(verbatim: CompletionWording.anotherPhoto) { isChoosingSource = true }
                } else if let document {
                    let read = CaptureFiler.nextDay(in: document)
                    // Only a date after today and after this cycle becomes the next deadline
                    // (`CaptureFiler.newDay`); an older one is no new date.
                    let next = CaptureFiler.paperDay(in: document, closing: obligation, today: CalendarDay(Date()))
                    // A photo kept only on request (a bank card, a page with a card's number) isn't promised here.
                    // A paper that carries no date (an invoice, a receipt) says only that it was read.
                    let message: String? = if let next, shape.newEnd == nil {
                        CompletionWording.nextDeadline(DueWording.date(DueDate(precision.stored(next), precision: precision), today: CalendarDay(Date())))
                    } else if read != nil, let newEnd = shape.newEnd {
                        newEnd.filledFromPhoto(precision)
                    } else if !paper.readsADate {
                        nil
                    } else if document.photoIsOnRequest {
                        paper.noDateWords
                    } else {
                        paper.noDateKeptWords
                    }
                    DSNotice(.success, title: LocalizedStringKey(paper.readWords), message: message.map { LocalizedStringKey($0) })
                    DSLinkButton(verbatim: CompletionWording.anotherPhoto) { isChoosingSource = true }
                } else {
                    DSActionCard(paper.actionTitle, subtitle: paper.exampleTitle, systemImage: "doc.viewfinder") {
                        isChoosingSource = true
                    }
                    .disabled(isReading)
                    if isReading { DSDelayedProgress(label: LocalizedStringKey(paper.readingWords)) }
                    if session.phase == .failed {
                        DSNotice(.warning, title: LocalizedStringKey(paper.unreadWords), message: LocalizedStringKey(CompletionWording.unreadMessage))
                    }
                }
            }
        }
    }

    /// What saving does with a photo of the bill on its subscription (`CaptureFiler.billPlan`):
    /// the bill in Istoric, once, and its meter index. Nil for any other document.
    private var billPlan: CaptureFilingPlan? {
        guard document != nil else { return nil }
        return try? CaptureFiler(context: context).billPlan(for: completion())
    }

    /// The bill already in the binder, or where it goes, and its index: the review's own words.
    @ViewBuilder private func billNotices(_ bill: CaptureFilingPlan) -> some View {
        if let filed = bill.filedBill {
            DSFiledPaperNotice(filed: filed, paper: .bill, onOpen: {
                onClose(nil)
                AppNavigator.shared.open(.historyEntry(filed.entryID))
            }, onAnother: { draft.isAnotherBill = true })
        } else {
            DSNotice(.success, title: LocalizedStringKey(CompletionWording.billRead),
                     message: LocalizedStringKey(CompletionWording.billLogged(in: obligation.asset?.name ?? "")))
        }
        if let meter = bill.meter {
            Label { Text(verbatim: meter.sentence).dsFont(.footnote) } icon: {
                Image(systemName: "gauge.with.dots.needle.33percent").foregroundStyle(DS.Palette.secondaryLabel)
            }
            .labelStyle(DSLeadingIconLabelStyle())
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    // MARK: Saving

    /// What saving files, from the sheet as it stands: only what the kind asks.
    private func completion() -> CaptureFiler.Completion {
        filled.completion(of: obligation, shape: shape, counter: counter, cycle: cycle)
    }

    /// A paper just read: a new photo asks again whether it is another bill, and what it says
    /// fills what the person hasn't typed (its total, a renewed document's expiry).
    private func took(_ document: CaptureResult?) {
        if let document, document.id == readingPutBack { return }
        draft.isAnotherBill = false
        guard let document else { return }
        if shape.cost != nil, draft.amount == nil, let total = document.field(.total)?.value.money {
            draft.amount = total.amount
            draft.currency = total.currency
        }
        if shape.asksNewExpiry, draft.newExpiry == nil, let next = CaptureFiler.nextDay(in: document) {
            // A month-only deadline's end is its month's last day, whatever day the paper prints.
            draft.newExpiry = precision.stored(next).startDate()
        }
    }

    /// „Continuă”: what was filled in, and what was read off its paper, with its pages when the
    /// draft kept them.
    private func putBack(_ back: CompletionFormDraft) {
        draft = back.completionDraft()
        readingPutBack = back.paper?.id
        // A paper read, or still being read, was for what the draft replaces.
        session.resume(back.paper?.keptInDraft(document: nil))
        let files = AttachmentActions(context: context)
        kept.putPaperBack(back.paper?.document, leftOut: back.photoLeftOut, isInBinder: { files.attachment(id: $0) != nil }) { ref in
            session.resume(back.paper?.keptInDraft(document: ref))
        }
    }

    private func read(_ payload: CaptureRequest.Payload) {
        session.read(payload)
    }

    private func save(lowerReading: LowerReadingAnswer? = nil) {
        // One filing at a time: a second tap before the button shows it is busy files nothing.
        guard !isSaving, !shape.asksDate || draft.date != nil, newDayProblem == nil, !lacksNewDay, !isClosedMeanwhile else { return }
        isSaving = true
        errorMessage = nil
        let title = obligation.title
        let completion = completion()
        let replacement = shape.replacement
        // The page that offers the new one: the replaced document's own, or the deadline's for
        // one of the holder's documents (a health file's health card).
        let offerRoute: AppRoute? = replacement.flatMap { replacement in
            replacement.replacesItsSection ? obligation.asset.map { AppRoute.asset($0.id) } : AppRoute.obligation(obligation.id)
        }
        Task {
            do {
                var filer = CaptureFiler(context: context)
                filer.lowerReading = lowerReading
                let outcome = try await filer.file(.completion(completion))
                let message = outcome.nextDue.map {
                    CompletionWording.done(title, next: DueDate($0, precision: precision), today: CalendarDay(Date()))
                } ?? CompletionWording.done(title)
                var toast: DSToast = outcome.receipt.map { .undo(message, receipt: $0) } ?? DSToast(title: message, actionTitle: nil)
                if let replacement, let offerRoute {
                    // A document renewed: the page that offers the new one (and deleting the old one).
                    toast.offer = DSToast.Offer(title: Text(verbatim: replacement.open)) { _ in
                        AppNavigator.shared.open(offerRoute)
                    }
                    toast.duration = DSToast.offerDuration
                }
                kept.finish()
                session.close()
                onClose(toast)
            } catch let question as ExampleSectionQuestion {
                isSaving = false
                exampleQuestion = question
            } catch let question as LowerReadingQuestion {
                isSaving = false
                readingQuestion = question
            } catch {
                isSaving = false
                errorMessage = SaveFailure.message(for: error, formKept: true)
            }
        }
    }
}
