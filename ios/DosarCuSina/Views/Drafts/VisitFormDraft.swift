import Foundation

/// What the visit form (`AddVisitFlow`) keeps in a draft: everything it holds (`VisitDraft`), its
/// paper by reference (the pages wait beside the draft, `FormDrafts.keepPaper`). The counter's
/// greyed estimate is worked out again by the form.
///
/// A visit opened from a document that waits in De verificat (`UnsavedCapture`) has its paper
/// there: the draft only says so (`paperWaits`), and „Continuă” takes the one the item was just
/// read into. A paper the person picked in the form instead is the draft's own, as anywhere.
///
/// A value added later is read with a default (`KeyedDecodingContainer.kept`), so a draft kept
/// before an update still opens.
struct VisitFormDraft: FormDraftValue {
    struct Part: Codable, Equatable {
        var cost: Decimal?
        var brand: String
    }

    struct Row: Codable, Equatable {
        var name: String
        var cost: Decimal?
    }

    var date: Date
    var ticked: [String]
    var parts: [String: Part]
    var rows: [Row]
    var odometer: Double?
    /// The counter was read off the paper, not typed.
    var odometerFromPaper: Bool
    var total: Decimal?
    var currency: String
    var note: String
    /// Who did it: someone in Oameni, else a name typed or read.
    var providerID: UUID?
    var providerName: String?
    var rating: Int?
    var document: CapturedDocumentRef?
    var documentTitle: String?
    var documentText: String?
    var providerTaxID: String?
    var reference: String?
    var isAnotherInvoice: Bool
    var photoOnRequestKind: CaptureDocumentKind?
    var keepsPhotoOnRequest: Bool
    /// The paper's photo is kept only on request and the person hasn't asked: not in the draft either.
    var photoLeftOut: Bool
    /// The paper is the one waiting in De verificat: it is read again with its item, never kept twice.
    var paperWaits: Bool

    init(_ draft: VisitDraft) {
        date = draft.date
        ticked = draft.ticked
        parts = draft.parts.mapValues { Part(cost: $0.cost, brand: $0.brand) }
        rows = draft.extras.map { Row(name: $0.name, cost: $0.cost) }
        odometer = draft.odometer
        odometerFromPaper = draft.odometerSource == .document
        total = draft.total
        currency = draft.currency
        note = draft.note
        switch draft.provider {
        case .none: break
        case .existing(let id): providerID = id
        case .new(let name): providerName = name
        }
        rating = draft.rating
        document = draft.document
        documentTitle = draft.documentTitle
        documentText = draft.documentText
        providerTaxID = draft.providerTaxID
        reference = draft.reference
        isAnotherInvoice = draft.isAnotherInvoice
        photoOnRequestKind = draft.photoOnRequestKind
        keepsPhotoOnRequest = draft.keepsPhotoOnRequest
        photoLeftOut = false
        paperWaits = false
    }

    private enum CodingKeys: String, CodingKey {
        case date, ticked, parts, rows, odometer, odometerFromPaper, total, currency, note, providerID, providerName, rating,
             document, documentTitle, documentText, providerTaxID, reference, isAnotherInvoice, photoOnRequestKind, keepsPhotoOnRequest, photoLeftOut, paperWaits
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        date = try c.decode(Date.self, forKey: .date)
        ticked = c.kept(.ticked, else: [])
        parts = c.kept(.parts, else: [:])
        rows = c.kept(.rows, else: [])
        odometer = c.kept(.odometer)
        odometerFromPaper = c.kept(.odometerFromPaper, else: false)
        total = c.kept(.total)
        currency = c.kept(.currency, else: Money.defaultCurrency)
        note = c.kept(.note, else: "")
        providerID = c.kept(.providerID)
        providerName = c.kept(.providerName)
        rating = c.kept(.rating)
        document = c.kept(.document)
        documentTitle = c.kept(.documentTitle)
        documentText = c.kept(.documentText)
        providerTaxID = c.kept(.providerTaxID)
        reference = c.kept(.reference)
        isAnotherInvoice = c.kept(.isAnotherInvoice, else: false)
        photoOnRequestKind = c.kept(.photoOnRequestKind)
        keepsPhotoOnRequest = c.kept(.keepsPhotoOnRequest, else: false)
        photoLeftOut = c.kept(.photoLeftOut, else: false)
        paperWaits = c.kept(.paperWaits, else: false)
    }

    /// As kept: a visit holds no code; its words with card numbers masked, as a save masks them,
    /// and a photo kept only on request left out until the person asks for it.
    /// - Parameter waitingPaper: the paper waiting in De verificat, when the form opened from there.
    func kept(waitingPaper: CapturedDocumentRef? = nil) -> DraftKept<VisitFormDraft> {
        var value = self
        value.note = PaymentCardNumbers.redact(note)
        value.parts = parts.mapValues { Part(cost: $0.cost, brand: PaymentCardNumbers.redact($0.brand)) }
        value.rows = rows.map { Row(name: PaymentCardNumbers.redact($0.name), cost: $0.cost) }
        value.providerName = providerName.map { PaymentCardNumbers.redact($0) }
        value.reference = reference.map { PaymentCardNumbers.redact($0) }
        value.documentTitle = documentTitle.map { PaymentCardNumbers.redact($0) }
        value.documentText = documentText.map { PaymentCardNumbers.redact($0) }
        value.document = keptPages(waitingPaper: waitingPaper)
        value.paperWaits = isWaiting(waitingPaper)
        value.photoLeftOut = document != nil && value.document == nil && !value.paperWaits
        return DraftKept(value: value, leftOutCode: false)
    }

    /// The paper whose pages the draft keeps: none for one waiting in De verificat, nor for a photo
    /// kept only on request until the person asks for it.
    func keptPages(waitingPaper: CapturedDocumentRef?) -> CapturedDocumentRef? {
        isWaiting(waitingPaper) || (photoOnRequestKind != nil && !keepsPhotoOnRequest) ? nil : document
    }

    /// Whether the form's paper is `waitingPaper`, whichever capture's claim on it the form holds.
    private func isWaiting(_ waitingPaper: CapturedDocumentRef?) -> Bool {
        guard let document, let waitingPaper else { return false }
        return document == waitingPaper || (document.pendingID != nil && document.pendingID == waitingPaper.pendingID)
    }

    /// The form's own draft again: with the paper that waits in De verificat, as `waiting` has just
    /// read it, else without one, which `FormDraft.putPaperBack` brings.
    func visitDraft(waiting: CaptureResult? = nil) -> VisitDraft {
        var draft = VisitDraft(date: date)
        draft.ticked = ticked
        draft.parts = parts.mapValues { VisitDraft.Part(cost: $0.cost, brand: $0.brand) }
        draft.extras = rows.map { VisitDraft.Extra(name: $0.name, cost: $0.cost) }
        draft.odometer = odometer
        draft.odometerSource = odometerFromPaper ? .document : .person
        draft.total = total
        draft.currency = currency
        draft.note = note
        if let providerID {
            draft.provider = .existing(providerID)
        } else if let providerName {
            draft.provider = .new(providerName)
        }
        draft.rating = rating
        draft.documentTitle = documentTitle
        draft.documentText = documentText
        draft.providerTaxID = providerTaxID
        draft.reference = reference
        draft.isAnotherInvoice = isAnotherInvoice
        if paperWaits, let waiting, let paper = waiting.document {
            draft.document = paper
            draft.photoOnRequestKind = waiting.photoIsOnRequest ? waiting.kind : nil
            draft.keepsPhotoOnRequest = keepsPhotoOnRequest
        }
        return draft
    }

    /// Whether the draft had a paper that isn't in it, nor in `waiting`: the form says to add it again.
    func lacksPaper(waiting: CaptureResult?) -> Bool {
        photoLeftOut || (paperWaits && waiting?.document == nil)
    }

    /// The paper back in the form, with what the form asks about its photo.
    func puttingPaper(_ ref: CapturedDocumentRef, in draft: inout VisitDraft) {
        draft.document = ref
        draft.photoOnRequestKind = photoOnRequestKind
        draft.keepsPhotoOnRequest = keepsPhotoOnRequest
    }
}
