import Foundation
import SwiftData

/// What a capture's review (`CaptureReviewView`) keeps in a draft: only what the person changed.
/// The document waits in De verificat (`UnsavedCapture`) and is read again when it is opened, so
/// their changes are laid over that reading, as over any reading again (`CaptureReview.carryingEdits`).
///
/// A value added later is read with a default (`KeyedDecodingContainer.kept`), so a draft kept
/// before an update still opens.
struct CaptureReviewDraft: FormDraftValue {
    /// A value as the person left it: typed, chosen, added, or cleared.
    struct Edit: Codable, Equatable {
        var key: CaptureFieldKey
        var value: CaptureValue?
    }

    /// The place the person chose, even the one suggested.
    enum Place: Codable, Equatable {
        case none
        case section(UUID)
        case newSection(category: String)

        init(_ destination: CaptureReview.Destination) {
            self = switch destination {
            case .none: .none
            case .asset(let id): .section(id)
            case .newAsset(let key): .newSection(category: key)
            }
        }

        var destination: CaptureReview.Destination {
            switch self {
            case .none: .none
            case .section(let id): .asset(id)
            case .newSection(let key): .newAsset(templateKey: key)
            }
        }
    }

    var kind: CaptureDocumentKind?
    var edits: [Edit]
    /// Values taken out of the review altogether (the last line of „Ce s-a făcut”).
    var removed: [CaptureFieldKey]
    var title: String?
    var place: Place?
    var newSectionName: String?
    var remindsToPay: Bool?
    /// The photo of a document from another app that is kept only on request: they asked for it.
    var keepsPhotoOnRequest: Bool
    var turnsOnDirectDebit: Bool
    var isAnotherBill: Bool
    var pageChoices: [Int: PageChoice]

    init(_ review: CaptureReview) {
        let proposed = review.suggested
        kind = review.kindEdited || review.kind != proposed.kind ? review.kind : nil
        edits = review.fields.filter { $0.isEdited || $0.value != proposed.fields[$0.key] }.map { Edit(key: $0.key, value: $0.value) }
        let present = Set(review.fields.map(\.key))
        removed = proposed.fields.keys.filter { !present.contains($0) }.sorted { $0.rawValue < $1.rawValue }
        title = review.title == proposed.title ? nil : review.title
        place = review.placeConfirmed ? Place(review.destination) : nil
        newSectionName = review.newAssetName == proposed.newAssetName ? nil : review.newAssetName
        remindsToPay = review.remindsToPay == proposed.remindsToPay ? nil : review.remindsToPay
        keepsPhotoOnRequest = review.keepsPhotoOnRequest
        turnsOnDirectDebit = review.turnsOnDirectDebit
        isAnotherBill = review.isAnotherBill
        pageChoices = review.pageChoices
    }

    private enum CodingKeys: String, CodingKey {
        case kind, edits, removed, title, place, newSectionName, remindsToPay, keepsPhotoOnRequest, turnsOnDirectDebit, isAnotherBill, pageChoices
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = c.kept(.kind)
        edits = c.kept(.edits, else: [])
        removed = c.kept(.removed, else: [])
        title = c.kept(.title)
        place = c.kept(.place)
        newSectionName = c.kept(.newSectionName)
        remindsToPay = c.kept(.remindsToPay)
        keepsPhotoOnRequest = c.kept(.keepsPhotoOnRequest, else: false)
        turnsOnDirectDebit = c.kept(.turnsOnDirectDebit, else: false)
        isAnotherBill = c.kept(.isAnotherBill, else: false)
        pageChoices = c.kept(.pageChoices, else: [:])
    }

    /// As kept: a review holds no code; its words with card numbers masked, as a save masks them:
    /// strictly when the review says `shownKind` is a bank card (`CaptureCardMask`).
    func kept(as shownKind: CaptureDocumentKind) -> DraftKept<CaptureReviewDraft> {
        let strict = shownKind == .bankCard
        var value = self
        value.edits = edits.map { Edit(key: $0.key, value: $0.value?.withoutCardNumbers(key: $0.key, strict: strict)) }
        value.title = title.map { PaymentCardNumbers.redact($0, strict: strict) }
        value.newSectionName = newSectionName.map { PaymentCardNumbers.redact($0, strict: strict) }
        return DraftKept(value: value, leftOutCode: false)
    }

    /// The person's changes over `fresh`, the page as it is read now: their kind first (the page is
    /// read again as it), then their values, title and place. A section or a category gone since is left out.
    @MainActor
    func applied(to fresh: CaptureReview, assets: [Asset], context: ModelContext, engine: CaptureEngine = .standard()) -> CaptureReview {
        var review = fresh
        if let kind, kind != review.kind { review = review.choosingKind(kind, assets: assets, context: context, engine: engine) }
        for edit in edits where review.kind.allows(edit.key) {
            review.addField(edit.key)
            if let index = review.fields.firstIndex(where: { $0.key == edit.key }) { review.fields[index].confirm(edit.value) }
        }
        review.fields.removeAll { removed.contains($0.key) }
        if let title { review.title = title }
        if let destination = place?.destination, Self.isThere(destination, among: assets, in: context) { review.choosePlace(destination) }
        if let newSectionName { review.newAssetName = newSectionName }
        if let remindsToPay { review.remindsToPay = remindsToPay }
        review.keepsPhotoOnRequest = keepsPhotoOnRequest
        review.turnsOnDirectDebit = turnsOnDirectDebit
        review.isAnotherBill = isAnotherBill
        review.pageChoices = pageChoices
        return review
    }

    @MainActor
    private static func isThere(_ destination: CaptureReview.Destination, among assets: [Asset], in context: ModelContext) -> Bool {
        switch destination {
        case .none: true
        case .asset(let id): assets.contains { $0.id == id }
        case .newAsset(let key): (try? TemplateStore(context: context).template(forKey: key)) != nil
        }
    }
}
