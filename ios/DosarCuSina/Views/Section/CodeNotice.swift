import SwiftData
import SwiftUI

/// Under a saved note, or an ordinary row under Date importante, that holds a code
/// (`CodePlace.offer`, the one rule): it says so, keeps it as a „Cod secret” row of its section in
/// one undoable step (`AssetActions.keepCodes(from:shown:)`, with the toast's „Anulează”), or puts
/// the notice away on this phone until the record changes („Nu e un cod”, `CodeNoticeDismissals`).
/// Where no section can keep it (a household deadline's note, a firm's) it only says so. It blocks
/// nothing, shows only what is saved (each screen draws it under the stored text, never while it
/// is typed), never on an example or while its section is locked, and its words are
/// `CodeKeepingWording`'s.
struct CodeNotice: View {
    let place: CodePlace
    /// Where the step's toast shows; nil where nothing can be kept (a firm's note).
    var toast: Binding<DSToast?>?

    @Environment(\.modelContext) private var context
    @Environment(BiometricVaultManager.self) private var vault
    /// Moves when the notice is put away, so it is read again.
    @State private var putAway = 0

    var body: some View {
        let offer = isShown ? place.offer : nil
        Group {
            if let offer {
                notice(offer, shown: place.reading)
                    .transition(.opacity)
            }
        }
        .dsAnimation(value: offer)
    }

    /// Whether it may show at all: not on an example, not put away, not behind a lock.
    private var isShown: Bool {
        _ = putAway
        guard !place.isExample, !CodeNoticeDismissals.standard.isDismissed(place) else { return false }
        guard let section = place.section else { return true }
        let template = (try? TemplateStore(context: context).template(forKey: section.templateKey)) ?? nil
        return !vault.isLocked(section, template: template)
    }

    private func notice(_ offer: CodePlace.Offer, shown: CodePlace.Reading) -> some View {
        let words = CodeKeepingWording.notice(for: offer, inRow: place.isRow)
        let canKeep = place.section != nil
        return DSNotice(
            .info,
            systemImage: "key.fill",
            title: Text(verbatim: words.title),
            message: Text(verbatim: canKeep ? CodeKeepingWording.whatASecretRowIs : words.nowhere),
            actionTitle: canKeep ? Text(verbatim: words.keep) : nil,
            action: canKeep ? { keep(shown: shown, toast: words.kept) } : nil,
            secondaryTitle: Text(verbatim: words.notACode),
            secondaryAction: putItAway
        )
    }

    private func keep(shown: CodePlace.Reading, toast kept: LocalizedStringResource) {
        do {
            let receipt = try AssetActions(context: context).keepCodes(from: place, shown: shown)
            show(DSToast.undo(kept, receipt: receipt))
        } catch CodeKeepingError.changedSinceShown {
            // Changed meanwhile, here or on another phone: nothing changed, and the notice is
            // worked out again from what the place holds now.
        } catch CodeKeepingError.nothingToKeep {
            // The same: it holds no code any more.
        } catch {
            show(DSToast.failure(error))
        }
    }

    private func show(_ shown: DSToast) {
        if let toast { toast.wrappedValue = shown }
    }

    private func putItAway() {
        CodeNoticeDismissals.standard.dismiss(place)
        putAway += 1
    }
}

extension CodePlace {
    /// Whether the text is a row's value rather than a note.
    var isRow: Bool {
        if case .row = self { return true }
        return false
    }

    /// Whether it is on an example, where nothing of the person's is kept.
    var isExample: Bool {
        switch self {
        case .sectionNote(let asset), .row(let asset, _): asset.isExample
        case .deadlineNote(let obligation): obligation.isExample
        case .recordNote(let entry): entry.isExample
        case .firmNote(let provider): provider.isExample
        }
    }
}
