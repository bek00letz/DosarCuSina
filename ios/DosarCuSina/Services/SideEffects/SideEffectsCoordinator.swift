import Foundation
import SwiftData
import Observation
import UIKit

/// Something else that is rebuilt from the database after every save: the Spotlight
/// index (`SpotlightIndexer`, registered by `SideEffectsCoordinator.shared(for:)`).
/// Register it with `SideEffectsCoordinator.register(_:)`. It gets what may leave the
/// app (`ObligationSnapshot.fetchForOutside`), never examples.
@MainActor
public protocol SideEffectIndexer: AnyObject {
    /// Reads what it needs from `context` and returns: it never waits for a service outside the
    /// app, which may never answer, so the pass that called it, and every pass after it, goes on.
    func reconcile(obligations: [ObligationSnapshot], context: ModelContext) async
}

/// The one path from saved data to everything outside the database: pending
/// reminders, the app badge, the widget snapshot and Spotlight. Views and actions never
/// schedule anything themselves; they save, and this runs after the save.
///
/// It also follows the notice the share extension leaves (`InboxNotice`, the one
/// notification posted outside it): each pass withdraws it once none of the items it
/// announced still waits in the share inbox.
///
/// Settings' „Notificări” (`AppPreferences.notificationsOn`), read once per pass, is the one
/// switch for all of it on this device: off, the pass plans no reminder, removes the pending
/// ones and the shown ones, clears the badge and withdraws the share's notice; on, the next
/// pass brings them back. The widget and Spotlight follow the binder either way.
///
/// Triggers: every `ModelContext.didSave` (debounced), preference changes, the
/// day, the time zone or the clock changing (`timeChanges`), the share inbox changing
/// (`ShareInbox.didChangeNotification`),
/// `reconcileNow()` when the app becomes active, every action from
/// outside the app (`IntentEngine`) and the background refresh.
///
/// There is one per database (`shared(for:)`), and its passes run one after
/// another, so two reconcilers never work on the notification center at once. It starts where
/// the store opens (`PersistenceController.followEveryContainer`), so it follows in a launch in
/// the background too, and lets go of a container the store no longer runs on (`ContainerHolder`).
@MainActor
@Observable
public final class SideEffectsCoordinator: ContainerHolder {
    /// Shown in Settings.
    public private(set) var reminderAuthorization: ReminderAuthorization = .notDetermined
    public private(set) var lastReconciledAt: Date?
    /// What the last pass did, or why it couldn't run.
    public private(set) var lastOutcome: NotificationReconciler.Outcome?
    public private(set) var lastFailure: String?

    /// Nil once the container was retired.
    @ObservationIgnored private var container: ModelContainer?
    @ObservationIgnored private let reconciler: NotificationReconciler
    @ObservationIgnored private let widgetWriter: WidgetSnapshotWriter
    @ObservationIgnored private let inboxNotices: any InboxNoticeCenter
    @ObservationIgnored private let waitingInboxItems: @MainActor () -> Set<UUID>?
    @ObservationIgnored private let preferences: AppPreferences
    /// The calendar a pass counts days in, read as the pass starts: by default the app's
    /// (`Calendar.dosar`), in the phone's time zone as it is then, so a pass after a move to
    /// another time zone plans reminders, the badge and the widget there.
    @ObservationIgnored private let calendar: () -> Calendar
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var indexers: [any SideEffectIndexer] = []
    @ObservationIgnored private var observers: [Task<Void, Never>] = []
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private var pendingAllowsPrompt = false
    @ObservationIgnored private var inFlight: Task<Void, Never>?

    @ObservationIgnored private static var instance: SideEffectsCoordinator?

    /// The coordinator for this database: the app's own when it is running, so
    /// intents, notification buttons, widget taps and the background refresh all
    /// go through the same one.
    /// It indexes Spotlight with the app's one indexer (`SpotlightIndexer.shared`), whichever
    /// coordinator is running, so two never write to the index at once.
    ///
    /// In a test run's host (`BuildInfo.isTestHost`) it reaches nothing of the phone's: no
    /// notification, badge, widget reload, share notice or Spotlight, whatever the tests save
    /// (`TestHostStandIns`). Tests that check those make a coordinator with their own stand-ins.
    public static func shared(for container: ModelContainer) -> SideEffectsCoordinator {
        if let instance, instance.container === container { return instance }
        instance?.stop()
        let coordinator = made(for: container)
        instance = coordinator
        return coordinator
    }

    /// The coordinator `shared(for:)` makes: the phone's services, or in a test run's host the
    /// stand-ins, decided here once.
    static func made(for container: ModelContainer, inTestHost: Bool = BuildInfo.isTestHost) -> SideEffectsCoordinator {
        guard inTestHost else {
            let coordinator = SideEffectsCoordinator(container: container)
            coordinator.register(SpotlightIndexer.shared)
            return coordinator
        }
        let coordinator = SideEffectsCoordinator(
            container: container,
            notificationClient: TestHostStandIns.Notifications(),
            widgetWriter: WidgetSnapshotWriter(directory: nil),
            inboxNotices: TestHostStandIns.InboxNotices(),
            waitingInboxItems: { nil }
        )
        coordinator.register(SpotlightIndexer.shared)
        return coordinator
    }

    /// The running coordinator, if the app has made one.
    public static var running: SideEffectsCoordinator? { instance }

    /// Delay that folds bursts of saves (an import, a batch edit) into one pass.
    public static let debounce: Duration = .milliseconds(300)

    public init(
        container: ModelContainer,
        notificationClient: any NotificationCenterClient = SystemNotificationCenterClient(),
        widgetWriter: WidgetSnapshotWriter = WidgetSnapshotWriter(),
        inboxNotices: any InboxNoticeCenter = SystemInboxNoticeCenter(),
        waitingInboxItems: @escaping @MainActor () -> Set<UUID>? = { ShareInbox.shared()?.waitingItems().map { Set($0.map(\.id)) } },
        preferences: AppPreferences = .shared,
        calendar: @escaping () -> Calendar = { .dosar },
        now: @escaping () -> Date = { Date() }
    ) {
        self.container = container
        self.reconciler = NotificationReconciler(client: notificationClient)
        self.widgetWriter = widgetWriter
        self.inboxNotices = inboxNotices
        self.waitingInboxItems = waitingInboxItems
        self.preferences = preferences
        self.calendar = calendar
        self.now = now
        ContainerRetirement.add(self)
    }

    public func containerRetired(_ container: ModelContainer) {
        guard self.container === container else { return }
        stop()
        self.container = nil
        if Self.instance === self { Self.instance = nil }
    }

    /// Starts listening for saves and other triggers, registers notification actions,
    /// and runs a first pass (without asking for permission).
    public func start() {
        guard observers.isEmpty else { return }
        // Saves never ask by themselves: the question comes only after the
        // in-app explanation or from Settings, via `askForPermission()`.
        observers.append(listen(to: ModelContext.didSave, allowPrompt: false))
        observers.append(listen(to: AppPreferences.didChangeNotification, allowPrompt: false))
        // The day, the time zone or the clock changed: the badge, the widget's "Azi" and the
        // reminders are worked out again in the phone's time as it is now.
        for change in Self.timeChanges {
            observers.append(listen(to: change, allowPrompt: false))
        }
        observers.append(listen(to: ShareInbox.didChangeNotification, allowPrompt: false))
        // What came from the person's other devices: their reminders, badge, widgets and Spotlight too.
        observers.append(listen(to: SyncedChanges.didArrive, allowPrompt: false))
        // A section locked or opened on this device: what may show outside follows it.
        observers.append(listen(to: SectionLocks.didChange, allowPrompt: false))
        let client = reconciler.client
        Task { await client.registerCategories() }
        setNeedsReconcile(allowPermissionPrompt: false)
    }

    /// Whether this is the coordinator of `container`.
    public func isFollowing(_ container: ModelContainer) -> Bool { self.container === container }

    /// Stops listening: the store opened again under another container (sync turned on or off),
    /// whose own coordinator follows it from now on.
    public func stop() {
        for observer in observers { observer.cancel() }
        observers = []
        pending?.cancel()
        pending = nil
    }

    public func register(_ indexer: any SideEffectIndexer) {
        indexers.append(indexer)
        setNeedsReconcile(allowPermissionPrompt: false)
    }

    /// Schedules a pass after a short delay; repeated calls fold into one.
    /// `allowPermissionPrompt` is the ask in context (`PermissionPrompt.inContext`): only when
    /// there is something to remind about. The person's own request is `askForPermission()`.
    public func setNeedsReconcile(allowPermissionPrompt: Bool) {
        pendingAllowsPrompt = pendingAllowsPrompt || allowPermissionPrompt
        pending?.cancel()
        pending = Task { [weak self] in
            try? await Task.sleep(for: Self.debounce)
            guard !Task.isCancelled, let self else { return }
            let allowPrompt = self.pendingAllowsPrompt
            self.pendingAllowsPrompt = false
            await self.reconcileNow(allowPermissionPrompt: allowPrompt)
        }
    }

    /// The person asked for notifications (Settings' "Pornește notificările", the explanation's
    /// "Continuă"): the one way in for that request. While they haven't decided, the system
    /// asks, whatever there is to remind about (`PermissionPrompt.personAsked`), even with an
    /// empty binder or only examples, and even when the binder can't be read; then the pass
    /// schedules what there is. It returns once the pass has run, with the person's answer;
    /// screens read the permission again then, never after a guessed pause. Already allowed
    /// or refused, nothing is asked (a refusal changes only in the phone's Settings).
    /// A pass already waiting folds into this one.
    @discardableResult
    public func askForPermission() async -> ReminderAuthorization {
        pending?.cancel()
        pending = nil
        pendingAllowsPrompt = false
        await pass(prompt: .personAsked)
        return reminderAuthorization
    }

    /// Rebuilds reminders, badge, widget snapshot and indexes from the database now.
    /// A pass asked for while another runs waits for it, then runs on what is saved.
    /// `allowPermissionPrompt` is the ask in context, as in `setNeedsReconcile`.
    public func reconcileNow(allowPermissionPrompt: Bool = false) async {
        await pass(prompt: allowPermissionPrompt ? .inContext : .never)
    }

    private func pass(prompt: PermissionPrompt) async {
        let previous = inFlight
        let pass = Task { [weak self] in
            await previous?.value
            await self?.runPass(prompt: prompt)
        }
        inFlight = pass
        await pass.value
    }

    private func runPass(prompt: PermissionPrompt) async {
        // While this device's choices can't be read, nothing outside the app is touched: the
        // reminders, the badge, the widget, the share's notice and the indexes stay as the last
        // pass left them. Reading them runs a pass (`AppPreferences.didChangeNotification`).
        guard !preferences.isUnread else { return }
        let notifies = preferences.notificationsOn
        // The share's notice has done its job once nothing it announced still waits, or once
        // notifications are off. Outside the database, so a store that can't be read doesn't keep it up.
        if let waiting = waitingInboxItems() {
            await InboxNotice.follow(waiting: waiting, notificationsOn: notifies, center: inboxNotices)
        }
        guard let container else { return await settlePermissionWithoutPlan(prompt) }
        let context = PersistenceController.context(in: container)
        // One calendar for the whole pass, in the time zone the phone is in now.
        let calendar = self.calendar()
        let outside: [ObligationSnapshot]
        do {
            // Example records are for exploring the app; they never notify, badge or reach widgets.
            outside = try ObligationSnapshot.fetchForOutside(in: context, calendar: calendar)
        } catch {
            lastFailure = String(describing: error)
            return await settlePermissionWithoutPlan(prompt)
        }
        let date = now()
        // Off: nothing planned, no badge, and no cycle left open, so every shown reminder goes too.
        // On: the reminders carry the badge of the day they fire, and the next days' changes of
        // it are planned too, so it moves while the app stays closed (`BadgePlanner`).
        let plan: [PlannedReminder] = notifies ? BadgePlanner.plan(
            ReminderPlanner.plan(outside, now: date, calendar: calendar, defaultMinuteOfDay: preferences.reminderMinuteOfDay),
            obligations: outside, now: date, calendar: calendar
        ) : []
        let badge = notifies ? AttentionModel.digest(outside, now: date, calendar: calendar).needsActionCount : 0
        let openCycles: [UUID: CalendarDay] = notifies ? Dictionary(
            outside.filter { $0.status == .active }.map { ($0.id, $0.dueDay) },
            uniquingKeysWith: { first, _ in first }
        ) : [:]

        // A shown reminder that names a deadline locked since says no more than one planned now.
        let locked = Set(outside.compactMap { $0.isSensitive ? $0.id : nil })

        widgetWriter.write(WidgetFeed.make(from: outside, now: date, calendar: calendar))
        let outcome = await reconciler.apply(plan, badgeCount: badge, openCycles: openCycles, locked: locked, prompt: prompt)
        reminderAuthorization = outcome.authorization
        lastOutcome = outcome
        lastFailure = nil
        for indexer in indexers {
            await indexer.reconcile(obligations: outside, context: context)
        }
        lastReconciledAt = date
    }

    /// A pass that can't read the binder still answers the person's request for notifications
    /// (by the same rule, with nothing planned) and keeps the permission Settings shows current.
    private func settlePermissionWithoutPlan(_ prompt: PermissionPrompt) async {
        reminderAuthorization = await reconciler.authorization(asking: prompt, somethingToRemind: false)
    }

    /// What the system says when the phone's time moves under the app: midnight passed, the
    /// time zone changed (a flight, the person's setting), or the clock was set (by hand, by the
    /// network, summer time). Each runs the usual pass, so the badge, the widget and the
    /// reminders count days where the phone is now, not where it was when the app last opened.
    static let timeChanges: [Notification.Name] = [
        .NSCalendarDayChanged,
        .NSSystemTimeZoneDidChange,
        UIApplication.significantTimeChangeNotification,
    ]

    private func listen(to name: Notification.Name, allowPrompt: Bool) -> Task<Void, Never> {
        Task { [weak self] in
            for await _ in NotificationCenter.default.notifications(named: name).map({ _ in () }) {
                // The phone's time zone is read afresh from now on (`Calendar.dosar` reads it each time).
                if name == .NSSystemTimeZoneDidChange { NSTimeZone.resetSystemTimeZone() }
                self?.setNeedsReconcile(allowPermissionPrompt: allowPrompt)
            }
        }
    }
}
