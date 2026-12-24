import Foundation
import Testing
@testable import DosarCuSina

/// The drafts of the forms that hold a paper (a visit, „Am rezolvat”): what they keep, and the
/// paper's pages beside them (`FormDrafts.keepPaper`), back in capture's store with „Continuă”.
@MainActor
@Suite("Drafts with a paper")
struct PaperDraftsTests {
    private let day = noon("2026-12-20")

    private func store() -> FormDrafts {
        FormDrafts(directory: URL.temporaryDirectory.appending(path: "paper-drafts-\(UUID().uuidString)", directoryHint: .isDirectory))
    }

    private func captured(_ documents: CaptureDocumentStore, seed: UInt8 = 1) async throws -> CapturedDocumentRef {
        try await documents.store(.init(pages: [CaptureDocumentStoreTests.page(width: 400, height: 600, seed: seed)], kind: .serviceInvoice)).ref
    }

    /// A paper's pages, as they wait in capture's store.
    private func processed(_ documents: CaptureDocumentStore) async throws -> ProcessedDocument {
        let id = try #require(try await captured(documents).pendingID)
        return try #require(await documents.processed(id: id))
    }

    private func reading(_ document: CapturedDocumentRef?, kind: CaptureDocumentKind = .serviceInvoice, text: String = "FACTURA") -> CaptureResult {
        CaptureResult(kind: kind, kindConfidence: 1, fields: [CaptureField(key: .invoiceNumber, value: .text("0001"), confidence: 1, tier: .deterministic)],
                      suggestions: [], reminder: nil, recognizedText: text, barcodes: [], document: document, notices: [])
    }

    /// Writes and reads a value as a draft's file does.
    private func throughFile<Value: FormDraftValue>(_ value: Value) throws -> Value {
        try MachineText.jsonDecoder().decode(Value.self, from: MachineText.jsonEncoder().encode(value))
    }

    // MARK: What each form keeps

    @Test("Every value a visit holds comes back, whichever it is")
    func visitKeepsEveryValue() throws {
        let ref = CapturedDocumentRef.kept(attachmentID: UUID())
        for value in VisitDiscardGuardTests.content + VisitDiscardGuardTests.notContent where value.name != "odometerEstimate" {
            var draft = VisitDraft(date: day)
            if value.name == "photoOnRequestKind" || value.name == "keepsPhotoOnRequest" { draft.document = ref }
            value.fill(&draft)
            // A photo kept only on request stays out until the person asks: its own test.
            if value.name == "photoOnRequestKind" { draft.keepsPhotoOnRequest = true }
            let back = try throughFile(VisitFormDraft(draft))
            var form = back.visitDraft()
            if let document = back.document { back.puttingPaper(document, in: &form) }
            #expect(VisitFormDraft(form) == VisitFormDraft(draft), "\(value.name)")
        }
    }

    @Test("Every value „Am rezolvat” holds comes back, its days as days")
    func completionKeepsEveryValue() throws {
        var draft = CompletionDraft()
        draft.date = CalendarDay("2026-12-20").startDate()
        draft.amount = Decimal(string: "120.50")
        draft.currency = "EUR"
        draft.note = "Plătit la ghișeu"
        draft.reading = 101_000
        draft.newExpiry = CalendarDay("2027-12-20").startDate()
        draft.keepsPhotoOnRequest = true
        draft.isAnotherBill = true
        draft.document = reading(.kept(attachmentID: UUID()))
        let held = Set(Mirror(reflecting: draft).children.compactMap(\.label))
        #expect(held == ["date", "amount", "currency", "note", "reading", "newExpiry", "document", "keepsPhotoOnRequest", "isAnotherBill"],
                "A value added to the sheet is added to its draft, and here")

        let value = CompletionFormDraft(draft)
        #expect(value.date == CalendarDay("2026-12-20") && value.newExpiry == CalendarDay("2027-12-20"))
        let back = try throughFile(value.kept().value)
        var form = back.completionDraft()
        form.document = back.paper
        #expect(CompletionFormDraft(form) == value)
    }

    @Test("Card numbers are masked in every word of a visit and a completion")
    func masksCardNumbers() {
        let card = "4111 1111 1111 1111"
        var visit = VisitDraft(date: day)
        visit.note = "Plătit cu \(card)"
        visit.parts = ["vehicle.oil": VisitDraft.Part(brand: card)]
        visit.extras = [VisitDraft.Extra(name: card)]
        visit.provider = .new(card)
        visit.documentTitle = card
        visit.documentText = card
        let kept = VisitFormDraft(visit).kept().value
        let words = [kept.note, kept.parts["vehicle.oil"]?.brand, kept.rows.first?.name, kept.providerName, kept.documentTitle, kept.documentText]
        #expect(words.allSatisfy { $0 != nil && !$0!.contains(card) })

        var done = CompletionDraft()
        done.note = "Plătit cu \(card)"
        #expect(!CompletionFormDraft(done).kept().value.note.contains(card))
    }

    @Test("A photo kept only on request stays out of the draft until the person asks for it")
    func photoOnRequestStaysOut() {
        let ref = CapturedDocumentRef.pending(id: UUID(), claim: UUID())
        var visit = VisitDraft(date: day)
        visit.document = ref
        visit.photoOnRequestKind = .fiscalReceipt
        visit.total = 90
        var kept = VisitFormDraft(visit).kept().value
        #expect(kept.document == nil && kept.photoLeftOut && kept.total == 90)
        visit.keepsPhotoOnRequest = true
        kept = VisitFormDraft(visit).kept().value
        #expect(kept.document == ref && !kept.photoLeftOut)

        var done = CompletionDraft()
        done.document = reading(ref, kind: .bankCard)
        #expect(CompletionFormDraft(done).keptPages == nil)
        var keptDone = CompletionFormDraft(done).kept().value
        #expect(keptDone.photoLeftOut && keptDone.paper != nil && keptDone.paper?.document == nil, "What was read stays")
        done.keepsPhotoOnRequest = true
        #expect(CompletionFormDraft(done).keptPages == ref)
        keptDone = CompletionFormDraft(done).kept().value
        #expect(!keptDone.photoLeftOut && keptDone.paper?.document == ref)
    }

    // MARK: The pages

    @Test("A paper's pages are kept whole beside the draft, and go with it")
    func pagesGoWithTheDraft() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let documents = CaptureDocumentStore()
        let paper = try await processed(documents)
        let key = FormDrafts.Key(.completion, UUID(), cycle: CalendarDay("2026-12-20"))
        try drafts.keepPaper(paper, for: key)
        #expect(drafts.keys().isEmpty, "Pages alone are no draft")
        try drafts.write(CompletionFormDraft(CompletionDraft()), leftOutCode: false, startedAt: day, for: key, now: day)

        let back = try #require(drafts.paper(for: key))
        #expect(back.document.id == paper.document.id && back.document.contentHash == paper.document.contentHash)
        #expect(back.pageData == paper.pageData && back.thumbnailData == paper.thumbnailData && back.framing == paper.framing)

        drafts.remove(key)
        #expect(drafts.paper(for: key) == nil)
    }

    @Test("Pages missing one are none")
    func pagesAreWhole() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let documents = CaptureDocumentStore()
        let paper = try await processed(documents)
        let key = FormDrafts.Key(.visit, UUID())
        try drafts.keepPaper(paper, for: key)
        let page = try #require(paper.document.pages.first?.name)
        try FileManager.default.removeItem(at: drafts.directory.appending(path: "visit-\(key.id).paper").appending(path: page))
        #expect(drafts.paper(for: key) == nil)
    }

    @Test("Pages whose draft was never written go; those written a moment ago wait for it")
    func sweepsPagesAlone() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let documents = CaptureDocumentStore()
        let paper = try await processed(documents)
        let alone = FormDrafts.Key(.visit, UUID())
        try drafts.keepPaper(paper, for: alone)
        drafts.sweep()
        #expect(drafts.paper(for: alone) != nil)
        drafts.sweep(now: Date().addingTimeInterval(FormDrafts.paperAloneFor + 60))
        #expect(drafts.paper(for: alone) == nil)
    }

    @Test("„Continuă” brings the paper back after the app was closed, and the form files it")
    func putsThePaperBack() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.visit, UUID())
        let before = CaptureDocumentStore()
        let ref = try await captured(before)
        let form = FormDraft(key, store: drafts, documents: before)
        form.keepPaper(ref)
        await form.paperWork?.value
        var visit = VisitDraft(date: day)
        visit.document = ref
        try drafts.write(VisitFormDraft(visit).kept().value, leftOutCode: false, startedAt: day, for: key)

        // The app opened again: capture's memory is empty.
        let after = CaptureDocumentStore()
        let again = FormDraft(key, store: drafts, documents: after)
        #expect(again.waiting != nil)
        again.keepPaper(nil)
        #expect(drafts.paper(for: key) != nil, "Until it is answered, its pages stay")
        let saved = try #require(drafts.read(key, as: VisitFormDraft.self).value)
        var taken: CapturedDocumentRef?
        again.putPaperBack(saved.value.document, leftOut: false, isInBinder: { _ in false }) { taken = $0 }
        #expect(again.isPuttingPaperBack, "Saving waits for it")
        await again.paperWork?.value
        #expect(!again.isPuttingPaperBack && !again.saysPaperLeftOut)
        let id = try #require(taken?.pendingID)
        #expect(await after.processed(id: id)?.pageData.count == 1)
    }

    @Test("A paper that can't come back is said, and one the binder keeps comes back while it is there")
    func saysWhenThePaperIsGone() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let form = FormDraft(FormDrafts.Key(.visit, UUID()), store: drafts, documents: CaptureDocumentStore())
        form.putPaperBack(.pending(id: UUID(), claim: UUID()), leftOut: false, isInBinder: { _ in false }) { _ in Issue.record("There is none") }
        await form.paperWork?.value
        #expect(form.saysPaperLeftOut && !form.isPuttingPaperBack)

        let inBinder = UUID()
        var taken: CapturedDocumentRef?
        let kept = FormDraft(FormDrafts.Key(.visit, UUID()), store: drafts, documents: CaptureDocumentStore())
        kept.putPaperBack(.kept(attachmentID: inBinder), leftOut: false, isInBinder: { $0 == inBinder }) { taken = $0 }
        #expect(taken == .kept(attachmentID: inBinder) && !kept.saysPaperLeftOut)
        kept.putPaperBack(.kept(attachmentID: UUID()), leftOut: false, isInBinder: { $0 == inBinder }) { _ in Issue.record("It was deleted") }
        #expect(kept.saysPaperLeftOut)

        let leftOut = FormDraft(FormDrafts.Key(.visit, UUID()), store: drafts, documents: CaptureDocumentStore())
        leftOut.putPaperBack(nil, leftOut: true, isInBinder: { _ in false }) { _ in Issue.record("It was never kept") }
        #expect(leftOut.saysPaperLeftOut)
    }

    @Test("The newest paper is the one kept; saving takes it away, even one still being written")
    func newestPaperStays() async throws {
        let drafts = store()
        defer { drafts.removeAll() }
        let key = FormDrafts.Key(.visit, UUID())
        let documents = CaptureDocumentStore()
        let first = try await captured(documents, seed: 1)
        let second = try await captured(documents, seed: 2)
        let form = FormDraft(key, store: drafts, documents: documents)
        form.keepPaper(first)
        form.keepPaper(second)
        await form.paperWork?.value
        #expect(drafts.paper(for: key)?.document.id == second.pendingID)
        form.keepPaper(nil)
        await form.paperWork?.value
        #expect(drafts.paper(for: key) == nil, "Taken out of the form, it leaves the draft too")

        form.keepPaper(first)
        form.finish()
        await form.paperWork?.value
        #expect(drafts.paper(for: key) == nil)
    }

    @Test("A session shows a kept reading again without reading, and stops what it was reading")
    func sessionResumes() async throws {
        let documents = CaptureDocumentStore()
        let ref = try await captured(documents)
        let session = CaptureSession(store: documents, reader: { _, _, _ in
            Issue.record("Nothing is read again")
            throw CancellationError()
        })
        let result = reading(ref)
        session.resume(result)
        #expect(session.result == result)
        session.resume(nil)
        #expect(session.phase == .idle)
        try await waitUntil("the pages of the reading it no longer shows to go") { await documents.pendingCount == 0 }
    }
}
