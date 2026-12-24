import Foundation

/// What a new deadline's form (`DeadlineForm`) keeps in a draft: which deadline was chosen and
/// everything typed for it.
struct DeadlineFormDraft: FormDraftValue {
    enum Choice: Codable, Equatable {
        case blueprint(String)
        case own
    }

    var choice: Choice?
    var ownTitle: String
    var importance: DeadlineChoice.Importance?
    var repeats: DeadlineChoice.Repeat?
    var repeatRule: RecurrenceRule
    var reminderMinute: Int?
    var due: CalendarDay?

    /// As kept: a deadline holds no code; its name with card numbers masked, as a save masks it.
    func kept() -> DraftKept<DeadlineFormDraft> {
        var value = self
        value.ownTitle = PaymentCardNumbers.redact(ownTitle)
        return DraftKept(value: value, leftOutCode: false)
    }
}
