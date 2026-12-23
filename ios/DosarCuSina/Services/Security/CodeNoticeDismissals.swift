import Foundation

/// The notices about a code in a note that the person put away („Nu e un cod”), kept on this
/// phone only, never in the binder or a backup: each as the record's id with its change time
/// (`ChangeTimed.updatedAt`, a row's by its section's and its own id), never anything of the text.
/// A change to the record brings the notice back while the text still holds a code; the notice and
/// the suggestion of notes saved before (`CodesInNotesStep`) both leave a dismissed one out.
struct CodeNoticeDismissals {
    let defaults: UserDefaults
    private static let key = "codeNotices.dismissed"
    /// How many it remembers, the newest kept: enough for every note a household keeps.
    static let mostKept = 500

    static var standard: CodeNoticeDismissals { CodeNoticeDismissals(defaults: .standard) }

    @MainActor
    func isDismissed(_ place: CodePlace) -> Bool {
        kept.contains(Self.mark(place))
    }

    @MainActor
    func dismiss(_ place: CodePlace) {
        let mark = Self.mark(place)
        var marks = kept.filter { $0 != mark }
        marks.append(mark)
        defaults.set(Array(marks.suffix(Self.mostKept)), forKey: Self.key)
    }

    private var kept: [String] { defaults.stringArray(forKey: Self.key) ?? [] }

    /// The record's id, a row's id beside it, and its change time to the second.
    @MainActor
    private static func mark(_ place: CodePlace) -> String {
        let changed: Date
        var ids = [place.recordID.uuidString]
        switch place {
        case .sectionNote(let asset): changed = asset.updatedAt
        case .row(let asset, let row):
            changed = asset.updatedAt
            ids.append(row.uuidString)
        case .deadlineNote(let obligation): changed = obligation.updatedAt
        case .recordNote(let entry): changed = entry.updatedAt
        case .firmNote(let provider): changed = provider.updatedAt
        }
        return (ids + [String(Int(changed.timeIntervalSince1970))]).joined(separator: ":")
    }
}
