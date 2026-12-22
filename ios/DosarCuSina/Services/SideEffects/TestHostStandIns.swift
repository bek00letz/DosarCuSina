import Foundation

/// What the shared coordinator (`SideEffectsCoordinator.shared(for:)`) reaches in a test run's
/// host instead of the phone's notification center, share notice and Spotlight: nothing outside
/// the app. The tests save into binders of their own, and every save reaches the shared
/// coordinator; none of them may wait on, or write to, the simulator's own services. Tests that
/// check reminders, notices or Spotlight make a coordinator with stand-ins of their own.
enum TestHostStandIns {
    /// Never allowed, never asks, shows nothing.
    struct Notifications: NotificationCenterClient {
        func authorization() async -> ReminderAuthorization { .denied }
        func requestAuthorization() async -> Bool { false }
        func pending() async -> [PendingReminder] { [] }
        func add(_ reminder: PlannedReminder) async throws {}
        func remove(identifiers: [String]) async {}
        func delivered() async -> [DeliveredReminder] { [] }
        func removeDelivered(identifiers: [String]) async {}
        func setBadgeCount(_ count: Int) async {}
        func registerCategories() async {}
    }

    /// Never allowed, so nothing is posted.
    struct InboxNotices: InboxNoticeCenter {
        func isAllowed() async -> Bool { false }
        func post(_ content: InboxNotice.Content) async -> Bool { false }
        func announced() async -> [UUID]? { nil }
        func withdraw() async {}
    }

    /// An index kept in memory: it answers at once and keeps only the last batch's token, so
    /// the ledger beside it stays in step and a pass writes only what changed.
    actor Spotlight: SpotlightIndexClient {
        private var state: Data?

        func lastState() async throws -> Data? { state }

        func apply(upserts: [SpotlightEntry], removals: [String], state: Data) async throws {
            self.state = state
        }

        func deleteAll() async throws {
            state = nil
        }
    }

    /// Asks iOS for nothing: the test host's indexer answers at once.
    struct BackgroundTime: BackgroundTimeAsking {
        func begin(timeIsUp: @escaping @MainActor @Sendable () -> Void) -> BackgroundTimeToken? { nil }
        func end(_ token: BackgroundTimeToken) {}
    }

    /// The test host's ledger, in its temporary folder, never the phone's own.
    static var spotlightLedger: SpotlightLedgerStore {
        SpotlightLedgerStore(url: URL.temporaryDirectory.appending(path: "TestHostSpotlight/ledger.json"))
    }
}
