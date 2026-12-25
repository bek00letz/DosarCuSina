import SwiftUI

/// The top of a form that keeps drafts (`FormDraft`): the draft found when it opened, with
/// „Continuă” and „Renunță”, or after „Continuă” that a code must be typed or a photo added again.
/// Nothing otherwise, so a form without a draft looks as it always did.
struct FormDraftNotice: View {
    @Bindable var draft: FormDraft

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(_ draft: FormDraft) {
        self.draft = draft
    }

    var body: some View {
        Group {
            if let waiting = draft.waiting {
                DSNotice(
                    .info,
                    title: Text(verbatim: FormDraftWording.found(startedAt: waiting.startedAt)),
                    actionTitle: Text(verbatim: FormDraftWording.continueTitle),
                    action: { withAnimation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion)) { draft.continueDraft() } },
                    secondaryTitle: Text(verbatim: FormDraftWording.dropTitle),
                    secondary: { withAnimation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion)) { draft.dropWaiting() } }
                )
                .confirmationDialog(Text(verbatim: FormDraftWording.replaceQuestion), isPresented: $draft.asksToReplace, titleVisibility: .visible) {
                    Button(role: .destructive) {
                        withAnimation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion)) { draft.replaceTyped() }
                    } label: { Text(verbatim: FormDraftWording.replace) }
                    // An ordinary answer, never the cancel role: closing the question without an
                    // answer changes nothing, and a popover leaves a cancel button out.
                    Button {
                        withAnimation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion)) { draft.keepTyped() }
                    } label: { Text(verbatim: FormDraftWording.keepTyped) }
                }
                .transition(.opacity)
            } else if draft.saysCodeLeftOut {
                DSNotice(.info, title: Text(verbatim: FormDraftWording.codeLeftOut))
                    .transition(.opacity)
            } else if draft.saysPaperLeftOut {
                DSNotice(.info, title: Text(verbatim: FormDraftWording.paperLeftOut))
                    .transition(.opacity)
            }
        }
    }
}

/// What the drafts say, on every form alike.
enum FormDraftWording {
    /// „Ai început asta pe 21 decembrie, la 14:30, și nu ai salvat.”
    static func found(startedAt: Date, calendar: Calendar = .dosar) -> String {
        let day = DosarFormat.dayMonth(startedAt, calendar: calendar)
        let time = DosarFormat.time(startedAt, calendar: calendar)
        return String(localized: "Ai început asta pe \(day), la \(time), și nu ai salvat.",
                      comment: "Top of a form: a draft of it was kept and not saved. The arguments are the day („21 decembrie”) and the time („14:30”) it was started.")
    }

    static var continueTitle: String {
        // The word every „go on” button says; its entry carries no comment of its own.
        String(localized: "Continuă")
    }

    static var dropTitle: String {
        String(localized: "Renunță", comment: "Takes away a kept draft; the form stays as it opened.")
    }

    static var replaceQuestion: String {
        String(localized: "Înlocuiești ce ai scris acum cu ciorna?", comment: "Asked when a kept draft would replace what the person typed since the form opened.")
    }

    static var replace: String {
        String(localized: "Înlocuiește", comment: "The kept draft replaces what was typed.")
    }

    static var keepTyped: String {
        String(localized: "Păstrează ce am scris", comment: "Keeps what was typed; the kept draft goes.")
    }

    static var paperLeftOut: String {
        String(localized: "Poza nu e în ciornă. Dacă vrei să o păstrezi, adaug-o din nou.", comment: "After a draft is put back: the photo of its paper wasn't kept and must be added again.")
    }

    static var codeLeftOut: String {
        String(localized: "Codul trebuie scris din nou: codurile nu se păstrează în ciornă.", comment: "After a draft is put back: a code typed in it wasn't kept and must be typed again.")
    }
}
