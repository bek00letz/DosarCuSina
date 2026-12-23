import Foundation

/// What a deadline's „Editează” keeps in a draft: the deadline as changed, and as the sheet
/// opened with it, so a draft put back later still lays only the person's changes (`ThreeWay`).
struct DeadlineEditDraft: FormDraftValue {
    var edit: DeadlineEdit
    var start: DeadlineEdit

    /// As kept: a deadline holds no code; its name with card numbers masked, as a save masks it.
    func kept() -> DraftKept<DeadlineEditDraft> {
        var value = self
        value.edit.title = PaymentCardNumbers.redact(edit.title)
        return DraftKept(value: value, leftOutCode: false)
    }
}
