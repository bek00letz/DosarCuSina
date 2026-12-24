import Foundation
import SwiftData

/// Where a capture was started, and what follows from it for every reading: the review it makes,
/// whether that review gives way to the visit form, and whether the page may go to the person's AI
/// provider. The review on screen and the question before sending come from the same review, so the
/// place that decides whether to ask is always the place the person is shown.
struct CaptureStart: Hashable, Sendable {
    /// The section the person started from (its page's "Adaugă un document", a person's documents).
    var sectionID: UUID?
    /// The person started from a household member's documents (`AddPersonalDocumentFlow`), and
    /// how what is read is filed there; nil when they started anywhere else.
    var personsDocuments: HolderDocumentFiling?

    init(sectionID: UUID? = nil, personsDocuments: HolderDocumentFiling? = nil) {
        self.sectionID = sectionID
        self.personsDocuments = personsDocuments
    }

    /// Where a capture left unsaved was started (`UnsavedCapture`), as it goes on from De verificat:
    /// a section that is gone since is left out, so its reading suggests the place.
    @MainActor
    init(_ capture: InboxItem.Capture?, in context: ModelContext) {
        self.init(personsDocuments: capture?.personsDocuments.flatMap(HolderDocumentFiling.init(rawValue:)))
        guard let id = capture?.sectionID,
              let count = try? context.fetchCount(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id })), count > 0 else { return }
        sectionID = id
    }

    /// The review of `result`: headed for the section the capture started from, else for the
    /// place its reading suggests.
    @MainActor
    func review(of result: CaptureResult, assets: [Asset], context: ModelContext) -> CaptureReview {
        var review = CaptureReview(result: result, assets: assets, context: context)
        if let sectionID { review.destination = .asset(sectionID) }
        // From their page's „Adaugă un document”, capture decides instead.
        review.filesAsPersonalDocument = personsDocuments == .personalDocument
        // Started from a document read only on the phone (a bank card's own page, "Adaugă poza actului").
        review.staysOnPhone = assets.first { $0.id == sectionID }.map { PhoneOnlyReading.holdsOne($0.values) } ?? false
        return review
    }

    /// The section whose visit form opens in place of `review`: an invoice for a category whose
    /// visits keep one (`CaptureKindProfile.opensVisit`), unless the binder already has the paper.
    @MainActor
    static func visitSection(for review: CaptureReview, assets: [Asset]) -> UUID? {
        guard review.duplicateAttachmentID == nil, case .asset(let id) = review.destination,
              let section = assets.first(where: { $0.id == id }), let behavior = review.behaviors[section.templateKey],
              review.kind.profile.opensVisit(into: behavior.visit) else { return nil }
        return id
    }

    /// What `result` may do about the AI provider, from the binder and its locks as they are now.
    /// A binder that isn't open (`context` nil) or can't be read counts as a protected place
    /// (locks fail closed).
    @MainActor
    func sending(_ result: CaptureResult, in context: ModelContext?) -> CaptureSession.Destination {
        guard let context, let templates = try? TemplateStore(context: context).templatesByKey(),
              let assets = try? context.fetch(FetchDescriptor<Asset>(sortBy: [SortDescriptor(\.name)])) else {
            return CaptureSession.Destination(isProtected: true)
        }
        let review = review(of: result, assets: assets, context: context)
        return CaptureSession.Destination(
            isProtected: personsDocuments != nil || review.headsForProtectedPlace(assets: assets, templates: templates, in: context),
            staysOnPhone: review.staysOnPhone,
            showsReview: Self.visitSection(for: review, assets: assets) == nil
        )
    }
}

extension CaptureReview {
    /// Whether saving this review puts the document behind Face ID, or takes it from there: a
    /// locked section or one under it, a new section of a locked category, the locked category
    /// its document, subscription or person's document is kept in (`CaptureFiler.filedTemplateKey`),
    /// or a paper the binder already keeps in a locked section. While the place isn't chosen yet,
    /// the categories its reading suggests. A section that can't be found counts as locked.
    @MainActor
    func headsForProtectedPlace(assets: [Asset], templates: [String: CategoryTemplate], in context: ModelContext) -> Bool {
        if keptDocumentIsLocked(templates: templates, in: context) { return true }
        guard let keys = placeCategories(assets: assets, templates: templates) else { return true }
        return keys.contains { CategoryTemplate.isSensitive(key: $0, among: templates, in: context.container) }
    }

    /// The categories whose lock covers this document once it is saved where the review stands:
    /// its section's and those it is under, or a new section's, with the one the document is kept
    /// in (`CaptureFiler.filedTemplateKey`); while the place isn't chosen yet, those its reading
    /// suggests. Nil when its section can't be found.
    @MainActor
    func placeCategories(assets: [Asset], templates: [String: CategoryTemplate]) -> Set<String>? {
        func filed(under key: String) -> Set<String> {
            [key, CaptureFiler.filedTemplateKey(for: self, destinationTemplateKey: key, templates: templates)]
        }
        switch destination {
        case .none:
            return Set(Self.suggestedTemplateKeys(suggestions) + [kind.profile.templateKey].compactMap { $0 })
        case .newAsset(let key):
            return filed(under: key)
        case .asset(let id):
            guard let section = assets.first(where: { $0.id == id }) else { return nil }
            var keys = filed(under: section.templateKey)
            var seen: Set<UUID> = []
            var current: Asset? = section
            while let node = current, seen.insert(node.id).inserted {
                keys.insert(node.templateKey)
                current = node.parent
            }
            return keys
        }
    }

    /// The same paper is already in the binder, in a locked section (`Attachment.isSensitive`).
    @MainActor
    private func keptDocumentIsLocked(templates: [String: CategoryTemplate], in context: ModelContext) -> Bool {
        guard let id = duplicateAttachmentID else { return false }
        guard let kept = try? context.fetch(FetchDescriptor<Attachment>(predicate: #Predicate { $0.id == id })).first else { return true }
        return kept.isSensitive(among: templates) { BinderLocks.read(in: context) }
    }
}
