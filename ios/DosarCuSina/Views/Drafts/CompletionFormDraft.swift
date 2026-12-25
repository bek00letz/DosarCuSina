import Foundation

/// What „Am rezolvat” (`ObligationCompleteSheet`) keeps in a draft: what was filled in
/// (`CompletionDraft`), its days as days, and what was read off its paper. The pages wait beside
/// the draft (`FormDrafts.keepPaper`).
///
/// A value added later is read with a default (`KeyedDecodingContainer.kept`), and a reading this
/// build can't read is left out alone, so a draft kept before an update still opens.
struct CompletionFormDraft: FormDraftValue {
    var date: CalendarDay?
    var amount: Decimal?
    var currency: String
    var note: String
    var reading: Double?
    var newExpiry: CalendarDay?
    var paper: CaptureResult?
    var keepsPhotoOnRequest: Bool
    var isAnotherBill: Bool
    /// The paper's photo is kept only on request and the person hasn't asked: not in the draft either.
    var photoLeftOut: Bool

    init(_ draft: CompletionDraft, calendar: Calendar = .dosar) {
        date = draft.date.map { CalendarDay($0, calendar: calendar) }
        amount = draft.amount
        currency = draft.currency
        note = draft.note
        reading = draft.reading
        newExpiry = draft.newExpiry.map { CalendarDay($0, calendar: calendar) }
        paper = draft.document
        keepsPhotoOnRequest = draft.keepsPhotoOnRequest
        isAnotherBill = draft.isAnotherBill
        photoLeftOut = false
    }

    private enum CodingKeys: String, CodingKey {
        case date, amount, currency, note, reading, newExpiry, paper, keepsPhotoOnRequest, isAnotherBill, photoLeftOut
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        date = c.kept(.date)
        amount = c.kept(.amount)
        currency = try c.decode(String.self, forKey: .currency)
        note = c.kept(.note, else: "")
        reading = c.kept(.reading)
        newExpiry = c.kept(.newExpiry)
        let paper: CaptureResult? = c.kept(.paper)
        self.paper = paper
        keepsPhotoOnRequest = c.kept(.keepsPhotoOnRequest, else: false)
        isAnotherBill = c.kept(.isAnotherBill, else: false)
        // A reading that is there and can't be read lost its paper: the form says to add it again.
        let unreadable = paper == nil && c.contains(.paper)
        photoLeftOut = c.kept(.photoLeftOut, else: false) || unreadable
    }

    /// The paper whose pages the draft keeps: none when its photo is kept only on request and the
    /// person hasn't asked.
    var keptPages: CapturedDocumentRef? {
        guard let paper, !paper.photoIsOnRequest || keepsPhotoOnRequest else { return nil }
        return paper.document
    }

    /// As kept: a completion holds no code; its note with card numbers masked, as a save masks it
    /// (what was read is masked as it is read), and the reading without what only reading the
    /// page again as another kind needs.
    func kept() -> DraftKept<CompletionFormDraft> {
        var value = self
        value.note = PaymentCardNumbers.redact(note)
        value.photoLeftOut = paper != nil && keptPages == nil
        value.paper = paper?.keptInDraft(document: keptPages)
        return DraftKept(value: value, leftOutCode: false)
    }

    /// The sheet's own draft again; the paper comes back through its session.
    func completionDraft(calendar: Calendar = .dosar) -> CompletionDraft {
        var draft = CompletionDraft()
        draft.date = date?.startDate(in: calendar)
        draft.amount = amount
        draft.currency = currency
        draft.note = note
        draft.reading = reading
        draft.newExpiry = newExpiry?.startDate(in: calendar)
        draft.keepsPhotoOnRequest = keepsPhotoOnRequest
        draft.isAnotherBill = isAnotherBill
        return draft
    }
}

extension CaptureResult {
    /// The same reading about `document`, as a draft keeps it and gives it back: without `source`,
    /// which only `CaptureEngine.reinterpret` and learning from a review read.
    func keptInDraft(document: CapturedDocumentRef?) -> CaptureResult {
        CaptureResult(id: id, kind: kind, kindConfidence: kindConfidence, fields: fields, suggestions: suggestions, reminder: reminder,
                      recognizedText: recognizedText, barcodes: barcodes, document: document, notices: notices, kindEvidence: kindEvidence,
                      kindAlternatives: kindAlternatives, fieldAlternatives: fieldAlternatives, readWithCloudModel: readWithCloudModel,
                      source: nil, showedCardNumber: showsCardNumber)
    }
}
