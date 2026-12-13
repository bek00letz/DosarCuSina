import CoreGraphics
import Foundation

/// An image going into the pipeline.
public struct CaptureImage: Sendable {
    public let image: CGImage
    /// The original bytes from the camera or Photos, used to recognize the same photo twice.
    public let sourceData: Data?
    /// True for pages from the document scanner, which are already flattened.
    public let isPerspectiveCorrected: Bool

    public init(image: CGImage, sourceData: Data? = nil, isPerspectiveCorrected: Bool = false) {
        self.image = image
        self.sourceData = sourceData
        self.isPerspectiveCorrected = isPerspectiveCorrected
    }
}

/// One thing to capture: photos or scanned pages, a PDF, or text pasted from an email or SMS.
public struct CaptureRequest: Sendable {
    public enum Payload: Sendable {
        case images([CaptureImage])
        case pdf(Data)
        case text(String)
    }

    public var payload: Payload
    public var options: CaptureOptions

    public init(_ payload: Payload, options: CaptureOptions = CaptureOptions()) {
        self.payload = payload
        self.options = options
    }
}

public struct CaptureOptions: Sendable {
    /// Use Apple's on-device model when available. Private and offline, so on by default.
    public var useOnDeviceModel: Bool = true
    /// Send the first page to the AI provider the person set up, with their own key. Only when they ask for it on this capture.
    public var useCloudModel: Bool = false
    /// Keep the pages in the document store.
    public var storeDocument: Bool = true
    /// The asset the document belongs to, when the capture started from an asset.
    public var ownerID: String?
    /// "Today", for deciding the century of two-digit years. Injectable for tests.
    public var referenceDate: Date = Date()
    /// What capture learned from what the person saved (`CaptureLessons.book`): the phone's
    /// readers are told it for a page of an issuer it was learned of.
    public var lessons: LessonBook = .empty

    public init(useOnDeviceModel: Bool = true, useCloudModel: Bool = false, storeDocument: Bool = true, ownerID: String? = nil, referenceDate: Date = Date(),
                lessons: LessonBook = .empty) {
        self.useOnDeviceModel = useOnDeviceModel
        self.useCloudModel = useCloudModel
        self.storeDocument = storeDocument
        self.ownerID = ownerID
        self.referenceDate = referenceDate
        self.lessons = lessons
    }
}

/// The single way into the binder. Every input (camera, Photos, PDF, Share Extension,
/// pasted text) goes through the same tiers:
///
/// 1. **Deterministic**: the MRZ with check digits, barcodes and QR codes, known invoice formats, tax ID checksums.
/// 2. **Heuristic**: Romanian dates, amounts, labels and identifiers in the recognized text.
/// 3. **On-device model**: Apple's language model fills what patterns can't, when the device has it.
/// 4. **Cloud model**: the AI provider the person set up with their own key, when they ask (or
///    automatically after a weak reading, when they chose so): a full second opinion that
///    `ReadingArbiter` ranks against the phone's reading by evidence.
///
/// The result is a draft. Nothing is saved to the person's data until they confirm it;
/// only the document's pages are kept, so they're never lost.
public final class CaptureEngine: Sendable {

    /// Only the first pages of long PDFs are read; enough for any policy, invoice or contract.
    public static let maxPDFPages = 25
    /// How large a PDF page is drawn to be read like a photo, on its long edge, in pixels.
    static let pdfReadingLongEdge: CGFloat = 2000

    let analyzer: CaptureAnalyzer
    let recognizer: any CaptureRecognizing
    let normalizer: (any CapturePagePreparing)?
    let onDeviceModel: (any CaptureSemanticExtracting)?
    let cloudModel: (any CaptureSemanticExtracting)?
    let store: CaptureDocumentStore?

    public init(
        analyzer: CaptureAnalyzer,
        recognizer: any CaptureRecognizing,
        normalizer: (any CapturePagePreparing)? = DocumentImageNormalizer(),
        onDeviceModel: (any CaptureSemanticExtracting)?,
        cloudModel: (any CaptureSemanticExtracting)?,
        store: CaptureDocumentStore?
    ) {
        self.analyzer = analyzer
        self.recognizer = recognizer
        self.normalizer = normalizer
        self.onDeviceModel = onDeviceModel
        self.cloudModel = cloudModel
        self.store = store
    }

    /// The engine as the app uses it, for what the share extension hands the inbox too.
    public static func standard(componentResolver: any CaptureComponentResolving = CatalogComponentResolver()) -> CaptureEngine {
        CaptureEngine(
            analyzer: .standard(componentResolver: componentResolver),
            recognizer: VisionCaptureRecognizer(),
            onDeviceModel: OnDeviceModelExtractor(resolver: componentResolver),
            cloudModel: CloudCaptureExtractor(resolver: componentResolver),
            store: CaptureDocumentStore.shared()
        )
    }

    // MARK: - Capture

    public func capture(_ request: CaptureRequest) async throws -> CaptureResult {
        var notices: [CaptureNotice] = []
        let options = request.options
        // The phone's readers, told what was learned of the issuer each page names.
        let analyzer = self.analyzer.learning(options.lessons)

        // 1. Pages and text.
        /// The pages as taken: what is kept. Each is shown as its framing says.
        var pages: [CGImage] = []
        /// The pages as read: found, flattened, turned upright and enlarged.
        var readImages: [CGImage] = []
        /// How each page is shown and shared: the same cut-out and turn it was read with.
        var framings: [PageFraming] = []
        /// Lines with their positions, page by page: recognized, or a digital PDF's own (`PDFTextLines`). Empty for pasted text.
        var recognized: [[RecognizedLine]] = []
        var text = ""
        var barcodes: [CaptureBarcode] = []
        var pdfData: Data?
        var pdfThumbnail: CGImage?
        var sourceData: Data?

        switch request.payload {
        case .images(let images):
            for item in images {
                // The document scanner's pages are flat already: read and shown as they come.
                var prepared = PreparedPage(image: item.image)
                if let normalizer, !item.isPerspectiveCorrected {
                    prepared = await normalizer.prepare(item.image)
                }
                pages.append(item.image)
                readImages.append(prepared.image)
                framings.append(prepared.framing)
                let read = try await recognizer.recognize(prepared.image)
                recognized.append(read.items)
                text += (text.isEmpty ? "" : "\n") + read.text
                barcodes += read.barcodes
            }
            if images.count == 1 { sourceData = images[0].sourceData }

        case .pdf(let data):
            pdfData = data
            let extracted = PDFExtractorService.extractText(from: data)
            text = extracted.text
            if extracted.pageCount > Self.maxPDFPages {
                notices.append(.pagesTruncated(readPages: Self.maxPDFPages, totalPages: extracted.pageCount))
            }
            let rendered = PDFPageRendering.render(data, maxPages: text.count < 40 ? Self.maxPDFPages : 1, longEdge: Self.pdfReadingLongEdge)
            pdfThumbnail = rendered.first
            // A scanned PDF has no text layer; read its pages like photos.
            if text.count < 40 {
                text = ""
                for page in rendered {
                    let read = try await recognizer.recognize(page)
                    recognized.append(read.items)
                    text += (text.isEmpty ? "" : "\n") + read.text
                    barcodes += read.barcodes
                }
            } else {
                // A digital PDF's lines with where they sit, so a form's labels find their values
                // as on a photo (`PDFTextLines`). Its plain text stays the reading when the
                // lines can't be had.
                var lines = PDFTextLines.pages(of: data, maxPages: Self.maxPDFPages)
                // A page whose text covers only a little of what its pictures show (a scan with a
                // scanner app's footer) is read like a photo, by what the page shows
                // (`PDFTextCoverage`).
                let scanned = PDFTextCoverage.scannedPages(of: data, lines: lines)
                for index in scanned.sorted() {
                    guard let page = index == 0 ? rendered.first : PDFPageRendering.render(data, page: index, longEdge: Self.pdfReadingLongEdge)
                    else { continue }
                    let read = try await recognizer.recognize(page)
                    lines[index] = read.items
                    barcodes += read.barcodes
                }
                if lines.contains(where: { !$0.isEmpty }) {
                    recognized = lines
                    text = lines.map { $0.map(\.text).joined(separator: "\n") }.joined(separator: "\n")
                }
                // Digital PDFs still carry payment QR codes as images.
                if !scanned.contains(0), let first = rendered.first, let read = try? await recognizer.recognize(first) {
                    barcodes += read.barcodes
                }
            }

        case .text(let pasted):
            text = pasted
        }

        CaptureLog.engine.info("Recognized \(text.count) characters and \(barcodes.count) codes")

        // 2. Deterministic and heuristic tiers.
        var analysis = recognized.isEmpty
            ? analyzer.analyze(text: text, barcodes: barcodes, referenceDate: options.referenceDate)
            : analyzer.analyze(pages: recognized, barcodes: barcodes, referenceDate: options.referenceDate)

        // One second look at photos that read poorly or missed a field every such document
        // prints (`looksAgain`), page by page: another view of the page when one reads better
        // (a quarter turn, or the photo uncorrected), else a closer look at the same view
        // (`CaptureRecognizing.lookCloser`); the reading that `readingScore` puts first is kept.
        if !readImages.isEmpty, Self.looksAgain(analysis) {
            var retried = recognized
            var retriedImages = readImages
            var retriedFramings = framings
            var retriedBarcodes: [CaptureBarcode] = []
            var changed = false
            for index in readImages.indices {
                let prepared = PreparedPage(image: readImages[index], framing: framings[index])
                if let normalizer, let variant = await normalizer.retryVariant(of: prepared, original: pages[index]),
                   let read = try? await recognizer.recognize(variant.image) {
                    retried[index] = read.items
                    retriedImages[index] = variant.image
                    retriedFramings[index] = variant.framing
                    retriedBarcodes += read.barcodes
                    changed = true
                } else if let closer = try? await recognizer.lookCloser(at: readImages[index], after: recognized[index]),
                          closer != recognized[index] {
                    retried[index] = closer
                    changed = true
                }
            }
            if changed {
                let second = analyzer.analyze(pages: retried, barcodes: barcodes + retriedBarcodes, referenceDate: options.referenceDate)
                let scores = Self.readingScores(analysis, second)
                CaptureLog.engine.info("Looked again: \(scores.first.description, privacy: .public) → \(scores.second.description, privacy: .public)")
                if scores.second > scores.first {
                    analysis = second
                    recognized = retried
                    readImages = retriedImages
                    // The way up that read better is the way the page is shown.
                    framings = retriedFramings
                    barcodes += retriedBarcodes
                    text = retried.map { $0.map(\.text).joined(separator: "\n") }.joined(separator: "\n")
                }
            }
        }
        notices += analysis.notices
        // Still poor after the retry: say so calmly, once.
        if Self.readsPoorly(analysis), !notices.contains(.littleTextRecognized) {
            notices.append(.littleTextRecognized)
        }
        let today = CalendarDay(options.referenceDate)
        var reading = ReadingArbiter.KindReading(kind: analysis.kind, confidence: analysis.kindConfidence, evidence: analysis.kindEvidence)
        var kindAlternatives: [CaptureAlternative<CaptureDocumentKind>] = []
        var readWithCloudModel = false
        /// What the phone read so far, as the models are told it.
        let known = CaptureConsistency.plausible(analysis.fields, kind: reading.kind, today: today)
        /// The on-device model's answers, kept apart so the phone's reading can be redone for another kind.
        var modelFields: [CaptureField] = []
        var aiFields: [CaptureField]?
        let firstPage = readImages.first ?? pdfThumbnail

        // 3. On-device model, unless the patterns already read everything that matters.
        let alreadyComplete = reading.confidence >= 0.8 && reading.kind.isComplete(known)
        if alreadyComplete { CaptureLog.engine.info("Skipping the on-device model: patterns found the essentials") }
        try Task.checkCancellation()
        if options.useOnDeviceModel, !alreadyComplete, let model = onDeviceModel, !text.isEmpty {
            switch model.availability() {
            case .available:
                do {
                    let extraction = try await model.extract(SemanticInput(text: text, firstPage: firstPage, kind: reading.kind, knownFields: known, today: today,
                                                                           kindIsOpen: ReadingArbiter.kindIsOpen(reading)))
                    modelFields = extraction.fields
                    reading = ReadingArbiter.kind(reading, onDeviceModel: extraction.kind)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    CaptureLog.engine.error("On-device model failed: \((error as NSError).domain, privacy: .public) \((error as NSError).code)")
                    notices.append(.onDeviceModelFailed)
                }
            case .unavailable(let reason):
                notices.append(.onDeviceModelUnavailable(reason: reason))
            }
        }

        // 4. The person's AI provider: a second opinion on the whole page, on request.
        // `ReadingArbiter` ranks it against the phone's reading by evidence. Closing the
        // capture before this point means nothing is sent. A page that may be a bank card
        // (`PhoneOnlyReading`, on what the phone read of these very pages) is never sent,
        // whoever asked: the tap, the automatic reading, or a reading again with added pages.
        // A card number counts as the result's rule will count it: leaving out what the phone's
        // readers read for a field that keeps it whole (a pet's microchip).
        try Task.checkCancellation()
        let phoneRead = (analysis.fields + modelFields).map { (key: $0.key, value: $0.value) }
        let staysOnPhone = PhoneOnlyReading.mayBeOne(kinds: [analysis.kind, reading.kind], text: text,
                                                     mask: CaptureCardMask(kind: reading.kind, read: phoneRead))
        if options.useCloudModel, staysOnPhone {
            CaptureLog.engine.info("Not sending to the AI provider: read only on the phone")
            notices.append(.readOnPhoneOnly)
        } else if options.useCloudModel, let model = cloudModel {
            switch model.availability() {
            case .available:
                do {
                    let phone = FieldMerger.merge(known, with: CaptureConsistency.plausible(modelFields, kind: reading.kind, today: today))
                    let extraction = try await model.extract(SemanticInput(text: text, firstPage: firstPage, kind: reading.kind, knownFields: phone, today: today))
                    readWithCloudModel = true
                    let decided = ReadingArbiter.kind(reading, secondOpinion: extraction.kind)
                    if decided.reading.kind != reading.kind { CaptureLog.engine.info("Second opinion changed the kind") }
                    reading = decided.reading
                    kindAlternatives = decided.alternatives
                    aiFields = extraction.fields
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    let reason = AIProviderError(transport: error).code
                    CaptureLog.engine.error("Cloud model failed: \(reason, privacy: .public)")
                    notices.append(.cloudModelFailed(reason: reason))
                }
            case .unavailable(let reason):
                notices.append(.cloudModelFailed(reason: reason))
            }
        }
        var isSinglePhoto = false
        if case .images(let images) = request.payload, images.count == 1 { isSinglePhoto = true }
        let source = CaptureReadingSource(
            text: text, pages: recognized, barcodes: barcodes, referenceDate: options.referenceDate,
            modelFields: modelFields, aiFields: aiFields, isSinglePhoto: isSinglePhoto, lessons: options.lessons
        )

        // The kind decided: its fields, from every reader, read as that kind.
        let settled = settle(source, as: reading.kind, analysis: reading.kind == analysis.kind ? analysis : nil)
        notices += settled.notices
        CaptureLog.engine.info("Read \(settled.fields.count) fields, kind confidence \(reading.confidence), \(settled.alternatives.count) alternatives")
        let routing = CaptureRouter.route(kind: reading.kind, kindConfidence: reading.confidence, fields: settled.fields)

        // 5. Keep the pages, unless the capture was closed meanwhile.
        try Task.checkCancellation()
        var document: CapturedDocumentRef?
        if options.storeDocument, let store, !pages.isEmpty || pdfData != nil {
            let stored = try await store.store(CaptureDocumentStore.StoreRequest(
                pages: pages,
                framing: DocumentFraming(pages: framings),
                originalPDF: pdfData,
                thumbnailSource: pdfThumbnail,
                sourceData: sourceData,
                kind: reading.kind,
                ownerID: options.ownerID,
                capturedAt: options.referenceDate
            ))
            if Task.isCancelled {
                await store.release(stored.ref)
                throw CancellationError()
            }
            document = stored.ref
        }

        // No card number goes further than this, whatever the kind.
        return CaptureResult(
            kind: reading.kind,
            kindConfidence: reading.confidence,
            fields: settled.fields,
            suggestions: routing.suggestions,
            reminder: routing.reminder,
            // For people: laid out like the document when positions are known, as read otherwise.
            recognizedText: recognized.isEmpty ? text : analysis.readableText,
            barcodes: barcodes,
            document: document,
            notices: notices,
            kindEvidence: reading.evidence,
            kindAlternatives: kindAlternatives,
            fieldAlternatives: settled.alternatives,
            readWithCloudModel: readWithCloudModel,
            source: source
        ).withoutCardNumbers()
    }

    // MARK: - Reading as another kind

    /// The same pages read as `kind`: when the person corrects the kind in the review.
    /// The stored text is read again with that kind's patterns and labels, merged with
    /// the models' answers through `ReadingArbiter`, and only the fields `kind` carries
    /// are kept. Nothing is read from the pictures again and nothing is sent anywhere.
    /// The review keeps what the person changed (`CaptureReview.carryingEdits`).
    public func reinterpret(_ result: CaptureResult, as kind: CaptureDocumentKind) -> CaptureResult {
        let settled: Settled
        if let source = result.source {
            settled = settle(source, as: kind, analysis: nil)
        } else {
            // A result made by hand has no text to read again: what it has, as this kind allows.
            settled = Settled(fields: kind.profile.keepingServiceCodes(CompositeValue.reconcile(result.fields, kind: kind).filter { kind.allows($0.key) }),
                              alternatives: result.fieldAlternatives.filter { kind.allows($0.key) }, notices: [])
        }
        let structural = result.notices.filter { $0 != .valueFailedCheck && $0 != .identityBackMissing }
        let routing = CaptureRouter.route(kind: kind, kindConfidence: 1, fields: settled.fields)
        return CaptureResult(
            kind: kind,
            kindConfidence: 1,
            fields: settled.fields,
            suggestions: routing.suggestions,
            reminder: routing.reminder,
            recognizedText: result.recognizedText,
            barcodes: result.barcodes,
            document: result.document,
            notices: structural + settled.notices,
            kindEvidence: result.kindEvidence,
            kindAlternatives: result.kindAlternatives.filter { $0.value != kind },
            fieldAlternatives: settled.alternatives,
            readWithCloudModel: result.readWithCloudModel,
            source: result.source,
            showedCardNumber: result.showedCardNumber
        ).withoutCardNumbers()
    }

    struct Settled {
        var fields: [CaptureField]
        var alternatives: [CaptureFieldAlternative]
        var notices: [CaptureNotice]
    }

    /// Every reader's fields for a document of `kind`: the phone's patterns and labels
    /// read as that kind (`analysis` when the text was already read so), Apple's model,
    /// then the AI's second opinion, ranked by `ReadingArbiter`. Each reader's dates are
    /// checked against their windows before merging, so an impossible date never pushes
    /// out a possible one; then dates are checked against each other, and only fields
    /// that belong on this kind of document are kept, whichever reader found them.
    func settle(_ source: CaptureReadingSource, as kind: CaptureDocumentKind, analysis: CaptureAnalyzer.Analysis?) -> Settled {
        let today = CalendarDay(source.referenceDate)
        // Read again with the lessons it was first read with.
        let analyzer = self.analyzer.learning(source.lessons)
        let analysis = analysis ?? (source.pages.isEmpty
            ? analyzer.analyze(text: source.text, barcodes: source.barcodes, referenceDate: source.referenceDate, as: kind)
            : analyzer.analyze(pages: source.pages, barcodes: source.barcodes, referenceDate: source.referenceDate, as: kind))
        /// Set when a value falls outside its window or breaks a rule with another.
        var failedCheck = false
        func plausible(_ fields: [CaptureField]) -> [CaptureField] {
            // Each reader's own number written the one way, its stray "document number" folded in.
            let reconciled = CompositeValue.reconcile(fields, kind: kind)
            let kept = CaptureConsistency.plausible(reconciled, kind: kind, today: today)
            if kept != reconciled { failedCheck = true }
            return kept
        }
        var fields = FieldMerger.merge(plausible(analysis.fields), with: plausible(source.modelFields))
        var alternatives: [CaptureFieldAlternative] = []
        if let ai = source.aiFields {
            let merged = ReadingArbiter.secondOpinion(phone: fields, ai: plausible(ai))
            fields = merged.fields
            alternatives = merged.alternatives
        }
        let resolved = CaptureConsistency.resolve(fields, kind: kind, today: today)
        if !resolved.dropped.isEmpty || resolved.fields.contains(where: { field in
            fields.contains { $0.key == field.key && $0.value == field.value && $0.confidence > field.confidence }
        }) { failedCheck = true }
        fields = kind.profile.keepingServiceCodes(Self.derived(resolved.fields).filter { kind.allows($0.key) }).compactMap { field in
            // Lines that aren't lines (prose, zero amounts) go, whichever reader read them.
            guard case .lineItems(let items) = field.value else { return field }
            let real = CaptureDocumentKind.realLineItems(items)
            guard !real.isEmpty else { return nil }
            return CaptureField(key: field.key, value: .lineItems(real), confidence: field.confidence, sourceText: field.sourceText, tier: field.tier)
        }
        // An alternative stays only beside a value it differs from.
        alternatives = alternatives.filter { alternative in
            fields.contains { $0.key == alternative.key && $0.value != alternative.alternative.value }
        }
        var notices: [CaptureNotice] = failedCheck ? [.valueFailedCheck] : []
        // A card read from its front alone: the back carries the zone that confirms it.
        if kind.profile.hasMachineReadableBack, !analysis.hasMachineReadableZone, source.isSinglePhoto {
            notices.append(.identityBackMissing)
        }
        return Settled(fields: fields, alternatives: alternatives, notices: notices)
    }

    /// Whether a reading is too poor to trust: little text, or none of the fields every
    /// document of its kind prints (`CaptureDocumentKind.lacksExpectedFields`).
    static func readsPoorly(_ analysis: CaptureAnalyzer.Analysis) -> Bool {
        if analysis.notices.contains(.littleTextRecognized) { return true }
        return analysis.kind.lacksExpectedFields(analysis.fields)
    }

    /// Whether a photo's reading is worth a second look: it reads poorly, or it misses a field
    /// every document of its kind prints (`CaptureDocumentKind.missingExpectedFields`). At most
    /// one second look per capture.
    static func looksAgain(_ analysis: CaptureAnalyzer.Analysis) -> Bool {
        readsPoorly(analysis) || !analysis.kind.missingExpectedFields(analysis.fields).isEmpty
    }

    /// How good a reading is, for keeping the better of two, the one rule: fewer of the
    /// fields its kind always prints missing, then more values proven by a check, then more
    /// values, then more text (up to a line's worth). Two readings are scored against the same
    /// fields, those either one's kind always prints, so a reading isn't better for being read
    /// as a kind that names none.
    struct ReadingScore: Comparable, CustomStringConvertible {
        let missing: Int
        let checked: Int
        let fields: Int
        let letters: Int

        static func < (lhs: ReadingScore, rhs: ReadingScore) -> Bool {
            (-lhs.missing, lhs.checked, lhs.fields, lhs.letters) < (-rhs.missing, rhs.checked, rhs.fields, rhs.letters)
        }

        var description: String { "\(missing) missing, \(checked) checked, \(fields) fields, \(letters) letters" }
    }

    /// Two readings of the same pages, scored against the fields either one's kind always prints.
    static func readingScores(_ first: CaptureAnalyzer.Analysis, _ second: CaptureAnalyzer.Analysis) -> (first: ReadingScore, second: ReadingScore) {
        var expected = first.kind.profile.alwaysPrintedKeys
        expected += second.kind.profile.alwaysPrintedKeys.filter { !expected.contains($0) }
        return (readingScore(first, expecting: expected), readingScore(second, expecting: expected))
    }

    /// A reading scored against `expected`, the fields it should have.
    static func readingScore(_ analysis: CaptureAnalyzer.Analysis, expecting expected: [CaptureFieldKey]) -> ReadingScore {
        ReadingScore(
            missing: expected.missing(from: analysis.fields).count,
            checked: analysis.fields.filter { $0.tier == .deterministic }.count,
            fields: analysis.fields.count,
            letters: min(analysis.text.joinedOriginal.filter { $0.isLetter || $0.isNumber }.count, 99)
        )
    }

    /// Values computed from other fields after all tiers have run.
    static func derived(_ fields: [CaptureField]) -> [CaptureField] {
        var result = fields
        let lookup = Dictionary(fields.map { ($0.key, $0) }, uniquingKeysWith: { first, _ in first })
        if lookup[.warrantyUntil] == nil,
           let purchase = lookup[.purchaseDate], let start = purchase.value.day,
           let months = lookup[.warrantyMonths], case .number(let count) = months.value,
           let until = start.printed(addingMonths: NSDecimalNumber(decimal: count).intValue) {
            result.append(CaptureField(
                key: .warrantyUntil, value: .day(until),
                confidence: min(purchase.confidence, months.confidence),
                sourceText: nil, tier: max(purchase.tier, months.tier)
            ))
        }
        // A contract's minimum period ends its length after it starts.
        if lookup[.minimumPeriodEnd] == nil,
           let start = lookup[.startDate], let day = start.value.day,
           let months = lookup[.minimumMonths], case .number(let count) = months.value,
           let end = day.printed(addingMonths: NSDecimalNumber(decimal: count).intValue) {
            result.append(CaptureField(
                key: .minimumPeriodEnd, value: .day(end),
                confidence: min(start.confidence, months.confidence),
                sourceText: nil, tier: max(start.tier, months.tier)
            ))
        }
        if lookup[.purchasePrice] == nil, let total = lookup[.total], case .money = total.value,
           result.contains(where: { $0.key == .purchaseDate }) {
            result.append(CaptureField(key: .purchasePrice, value: total.value, confidence: total.confidence, sourceText: total.sourceText, tier: total.tier))
        }
        return result
    }
}
