import Foundation

/// How an item from another app reads in De verificat, so two PDFs shared one after the
/// other can be told apart. The one place that decides a row's words; pure, so tested.
///
/// - **Title:** what it is, once the phone has read it ("Factură ENGIE Romania S.A.",
///   "Poliță RCA 2026", "Carte de identitate"); before that, the file's own name without
///   its extension and the noise apps add ("IMG_2041", "WhatsApp Image … at …", "(1)");
///   else the app it came from when its name says so ("Poză din WhatsApp"); else what it
///   is made of ("Un PDF", "O poză", "Poze", "Un text").
/// - **Line under it:** the file's name when the title is the reading, the pages ("3
///   pagini") and when it arrived.
/// - **A document captured in the app and not saved** (`InboxItem.capture`) starts with
///   „Nesalvat” („Nesalvat · Factură ENGIE Romania S.A.”), says when it was started instead of
///   when it arrived, and is given up with „Renunță”, where a shared one has „Șterge”.
/// - **Nothing that may not be shown:** every name goes through `SearchPrivacy.outsideText`
///   (no CNP, no card number, no sealed value). While a section lock is closed, an item
///   read as belonging to a locked category is only "Document protejat", with no name, no
///   picture and no file name, and an item not read yet names nothing either.
enum InboxWording {
    /// What one row shows.
    struct Row: Equatable {
        /// What it is, as the toast names it once it is taken out („Am scos „…” din De verificat.”).
        var name: String
        /// Captured in the app and not saved, and not hidden by a lock: the title says so.
        var saysUnsaved = false
        var detail: String
        var symbol: String
        /// The first page's picture may be drawn.
        var showsThumbnail: Bool
        /// It belongs to a locked category: opening it asks to unlock first.
        var isProtected: Bool

        /// „Factură ENGIE Romania S.A.”, or „Nesalvat · Factură ENGIE Romania S.A.”.
        var title: String {
            saysUnsaved
                ? String(localized: "Nesalvat · \(name)", comment: "De verificat: the title of a document captured in the app and not saved; what it is follows.")
                : name
        }
    }

    /// The row for an item.
    /// - Parameters:
    ///   - lockedCategories: the keys of the categories behind Face ID (`CategoryTemplate.isSensitive`).
    ///   - isSessionUnlocked: the unlock session is open, so locked categories show.
    static func row(
        for item: InboxItem,
        preview: InboxPreview?,
        lockedCategories: Set<String>,
        isSessionUnlocked: Bool,
        now: Date = Date(),
        calendar: Calendar = .dosar
    ) -> Row {
        let isUnsaved = item.capture != nil
        let received = !isUnsaved ? received(item.receivedAt, now: now, calendar: calendar) : started(item.receivedAt, now: now, calendar: calendar)
        let pageCount = preview?.pageCount ?? (item.payload == .images ? item.files.count : 1)
        let pages = pageCount > 1 ? String(localized: "\(pageCount) pagini", locale: .dosarDefault, comment: "How many pages a document shared from another app has: „3 pagini”. Only shown for two or more.") : nil
        let isClosed = !isSessionUnlocked && !lockedCategories.isEmpty

        if isClosed, belongsToLocked(item, preview: preview, lockedCategories: lockedCategories) {
            return Row(name: LockedWording.document,
                       detail: joined([pages, received]), symbol: "lock.fill", showsThumbnail: false, isProtected: true)
        }
        if item.isPractice {
            return Row(name: String(localized: "Factură de probă"), detail: joined([pages, received]), symbol: symbol(item), showsThumbnail: preview?.hasThumbnail == true, isProtected: false)
        }
        // Not read yet while a lock is closed: it might be a locked category's, so it names nothing.
        if isClosed, preview == nil {
            return Row(name: madeOf(item, sender: nil), saysUnsaved: isUnsaved, detail: joined([pages, received]), symbol: symbol(item), showsThumbnail: false, isProtected: false)
        }

        let name = cleanedName(item.originalName)
        let sender = sender(of: item.originalName)
        if let reading = preview?.title {
            let origin = name ?? sender.map { String(localized: "Din \($0)", comment: "De verificat: the app a file came from, e.g. „Din WhatsApp”.") }
            let shownOrigin = origin.flatMap { RomanianText.fold($0) == RomanianText.fold(reading) ? nil : $0 }
            return Row(name: reading, saysUnsaved: isUnsaved, detail: joined([shownOrigin, pages, received]), symbol: symbol(item), showsThumbnail: preview?.hasThumbnail == true, isProtected: false)
        }
        return Row(name: name ?? madeOf(item, sender: sender), saysUnsaved: isUnsaved, detail: joined([pages, received]), symbol: symbol(item),
                   showsThumbnail: preview?.hasThumbnail == true, isProtected: false)
    }

    /// Whether an item is of a locked category: the one it reads as, or for a capture of the app's
    /// own any it is headed for (a place that isn't known counts as locked).
    private static func belongsToLocked(_ item: InboxItem, preview: InboxPreview?, lockedCategories: Set<String>) -> Bool {
        if let key = preview?.categoryKey, lockedCategories.contains(key) { return true }
        guard let capture = item.capture else { return false }
        return capture.headedFor.map { !lockedCategories.isDisjoint(with: $0) } ?? true
    }

    /// The line under „De verificat”: what waits there.
    static func subtitle(for items: [InboxItem]) -> String {
        items.contains { $0.capture != nil }
            ? String(localized: "Ce ai trimis din alte aplicații și ce ai început aici, dar n-ai salvat.", comment: "Under „De verificat”, when a document captured in the app and not saved waits there too.")
            : String(localized: "Ce ai trimis din alte aplicații.")
    }

    /// What Face ID says before opening an item of a locked category.
    static func unlockReason(for item: InboxItem) -> String {
        item.capture == nil
            ? String(localized: "Deschide ce ai trimis", comment: "Face ID reason: open something shared that belongs to a locked section.")
            : String(localized: "Deschide ce ai început", comment: "Face ID reason: open a document captured in the app and not saved, which belongs to a locked section.")
    }

    /// What takes an item out of De verificat, in its menu, its swipe and VoiceOver's actions:
    /// „Renunță” gives up what was started here, „Șterge” removes what another app sent.
    static func removal(of item: InboxItem) -> String {
        item.capture == nil
            ? String(localized: "Șterge")
            : String(localized: "Renunță", comment: "Takes a document captured in the app and not saved out of De verificat.")
    }

    // MARK: Names

    /// A file's name as a person would say it: no extension, no copy marks, no runs of
    /// underscores, nothing that may not be shown. Nil when what is left is only what a
    /// camera or an app made up ("IMG_2041", "WhatsApp Image 2026-11-02 at 10.15.32",
    /// "document (1)", "Scan 2 nov. 2026").
    static func cleanedName(_ name: String?) -> String? {
        guard var text = name?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
        let ext = (text as NSString).pathExtension
        if !ext.isEmpty, ext.count <= 5, ext.allSatisfy({ $0.isLetter || $0.isNumber }) {
            text = (text as NSString).deletingPathExtension
        }
        // "factura_engie__oct" reads "factura engie oct"; a copy's "(1)" or " copy" goes.
        text = text.replacingOccurrences(of: "[_]+", with: " ", options: .regularExpression)
        text = text.replacingOccurrences(of: "\\s*\\(\\d+\\)$", with: "", options: .regularExpression)
        text = text.replacingOccurrences(of: "(?i)[ -](copy|copie)( \\d+)?$", with: "", options: .regularExpression)
        text = text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard let shown = SearchPrivacy.outsideText(text), !isNoise(shown) else { return nil }
        return shown
    }

    /// The app a file came from, when its name says so. Only WhatsApp names its files in a
    /// way that can't be mistaken ("WhatsApp Image …", "IMG-20261102-WA0001").
    static func sender(of name: String?) -> String? {
        guard let name else { return nil }
        let folded = RomanianText.fold(name)
        if folded.hasPrefix("whatsapp ") || name.range(of: "-WA[0-9]{4}", options: .regularExpression) != nil { return "WhatsApp" }
        return nil
    }

    /// Words cameras, scanners and apps name files with, which say nothing about the paper.
    static let noiseWords: Set<String> = [
        "img", "image", "imagine", "photo", "poza", "foto", "pic", "picture", "pxl", "dsc", "dscn", "dcim", "mvimg", "pano",
        "screenshot", "screen", "shot", "captura", "ecran", "scan", "scanned", "scanat", "scanare", "document", "documente",
        "doc", "file", "fisier", "attachment", "atasament", "untitled", "fara", "titlu", "whatsapp", "wa", "at", "la", "de",
        "pdf", "jpg", "jpeg", "heic", "png", "new", "nou", "copy", "copie",
    ]

    /// Only made-up words, numbers, dates and times: nothing a person chose.
    static func isNoise(_ text: String) -> Bool {
        let words = RomanianText.fold(text)
            .split { !($0.isLetter || $0.isNumber) }
            .map(String.init)
            // Dates, times, counters and the camera's own "IMG-20261102-WA0001" pieces.
            .filter { word in !word.allSatisfy(\.isNumber) && word.range(of: "^(wa|img|pxl|dsc|vid)?[0-9]+$", options: .regularExpression) == nil }
        // A long run of letters and digits with no vowel pattern (a hash, a UUID) is noise too.
        let meaningful = words.filter { !noiseWords.contains($0) && !looksGenerated($0) }
        return meaningful.isEmpty
    }

    private static let monthWords: Set<String> = [
        "ian", "feb", "mar", "apr", "mai", "iun", "iul", "aug", "sep", "sept", "oct", "noi", "nov", "dec",
        "jan", "jun", "jul",
    ]

    private static func looksGenerated(_ word: String) -> Bool {
        if monthWords.contains(word) { return true }
        // Mostly digits mixed with letters, long: "3f2a9c1e", "a1b2c3d4e5".
        let digits = word.filter(\.isNumber).count
        return word.count >= 8 && digits * 3 >= word.count
    }

    // MARK: Parts

    /// What it is made of, when nothing better is known: "Un PDF", "O poză", "Poze", "Un text",
    /// or with the app it came from: "Un PDF din WhatsApp".
    static func madeOf(_ item: InboxItem, sender: String?) -> String {
        let what = switch item.payload {
        // Not a count: no number is shown (the line under it says "3 pagini"), so one photo
        // and several are two strings of their own, as the String Catalog asks.
        case .images where item.files.count > 1: String(localized: "Poze", comment: "De verificat: several photos shared together, read as the pages of one document.")
        case .images: String(localized: "O poză", comment: "De verificat: one photo shared from another app.")
        case .pdf: String(localized: "Un PDF")
        case .text: String(localized: "Un text")
        }
        guard let sender else { return what }
        return String(localized: "\(what) din \(sender)", comment: "De verificat: what was shared and the app it came from, e.g. „Un PDF din WhatsApp”, „Poze din WhatsApp”.")
    }

    static func symbol(_ item: InboxItem) -> String {
        switch item.payload {
        case .images: return "photo"
        case .pdf: return "doc.richtext"
        case .text: return "text.alignleft"
        }
    }

    static func received(_ date: Date, now: Date = Date(), calendar: Calendar = .dosar) -> String {
        let time = DosarFormat.time(date, calendar: calendar)
        if calendar.isDate(date, inSameDayAs: now) { return String(localized: "Primit azi la \(time)") }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return String(localized: "Primit ieri la \(time)")
        }
        let day = DosarFormat.dayMonth(date, calendar: calendar)
        return String(localized: "Primit pe \(day)")
    }

    /// When a document captured in the app and not saved was started.
    static func started(_ date: Date, now: Date = Date(), calendar: Calendar = .dosar) -> String {
        let time = DosarFormat.time(date, calendar: calendar)
        if calendar.isDate(date, inSameDayAs: now) {
            return String(localized: "Început azi la \(time)", comment: "De verificat: when a document captured in the app and not saved was started.")
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return String(localized: "Început ieri la \(time)", comment: "De verificat: when a document captured in the app and not saved was started.")
        }
        let day = DosarFormat.dayMonth(date, calendar: calendar)
        return String(localized: "Început pe \(day)", comment: "De verificat: the day a document captured in the app and not saved was started.")
    }

    private static func joined(_ parts: [String?]) -> String {
        parts.compactMap { $0 }.joined(separator: " · ")
    }
}
