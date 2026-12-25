import SwiftUI

extension View {
    /// Lets the rows inside a `ScrollView` answer their `.swipeActions`, from iOS 27; before it only
    /// a `List`'s rows do, so whatever a swipe offers is also in the row's menu and in VoiceOver's
    /// actions. Goes on the `ScrollView`.
    @ViewBuilder
    func dsSwipeActionsContainer() -> some View {
        if #available(iOS 27.0, *) {
            swipeActionsContainer()
        } else {
            self
        }
    }
}
