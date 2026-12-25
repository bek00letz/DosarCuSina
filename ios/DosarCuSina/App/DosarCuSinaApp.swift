import CoreSpotlight
import SwiftUI
import SwiftData
import UserNotifications

@main
struct DosarCuSinaApp: App {
    @State private var persistence = PersistenceController.shared
    @State private var navigator = AppNavigator.shared
    @State private var preferences = AppPreferences.shared
    @State private var vault = BiometricVaultManager.shared
    @State private var sideEffects: SideEffectsCoordinator?
    @Environment(\.scenePhase) private var scenePhase

    /// Kept for the app's lifetime; the notification center holds its delegate weakly.
    private static let notificationResponder = NotificationResponder()

    init() {
        UNUserNotificationCenter.current().delegate = Self.notificationResponder
        BackgroundRefresh.register()
        // Backups an earlier run left in the temporary folder: one made to share when the app was
        // closed with the share sheet open, a working copy of one being brought in.
        BackupFiles.removeLeftovers()
        // Reminders, the badge, widgets, Spotlight and what comes from the person's other devices
        // follow the binder from where the store opens, and again whenever it opens under another
        // container: in a launch in the background too (woken by iCloud or the background
        // refresh), where no screen ever draws.
        PersistenceController.shared.followEveryContainer(Self.follow)
    }

    /// Starts everything that follows `container` outside a screen.
    private static func follow(_ container: ModelContainer) {
        // The same coordinator notification buttons, widgets, Siri and the background refresh use.
        SideEffectsCoordinator.shared(for: container).start()
        // What comes from the person's other devices, when the binder syncs.
        SyncedChanges.shared(for: container).start()
    }

    var body: some Scene {
        WindowGroup {
            Group {
                #if DEBUG
                if CloudKitSchemaSetup.isRequested {
                    // A launch that only writes the data layout to iCloud's development environment.
                    CloudKitSchemaSetupView()
                } else {
                    binder
                }
                #else
                binder
                #endif
            }
            .environment(navigator)
            .environment(preferences)
            .environment(vault)
            // The binder speaks Romanian, writes dates and money the Romanian way and counts
            // days in the Gregorian calendar, whatever the phone's region and calendar.
            .dosarLocaleAndCalendar()
            .onOpenURL { url in
                navigator.open(url)
            }
            // A result tapped in the iPhone's search opens like a link, after unlocking.
            .onContinueUserActivity(CSSearchableItemActionType) { activity in
                guard let identifier = activity.userInfo?[CSSearchableItemActivityIdentifier] as? String else { return }
                navigator.open(spotlightIdentifier: identifier)
            }
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active:
                sideEffects?.setNeedsReconcile(allowPermissionPrompt: false)
                // Signed into iCloud (or into another account) in the phone's settings meanwhile.
                persistence.accountMayHaveChanged()
            case .background:
                BackgroundRefresh.schedule()
                // A change to whether the binder syncs (the examples went, the iCloud account came
                // back) applies once the screen is away, so nothing on it, such as an "Anulează",
                // is cut short.
                persistence.applySyncChoice()
            default:
                break
            }
        }
    }

    /// The binder, as the store's state allows.
    @ViewBuilder private var binder: some View {
        switch persistence.state {
        case .ready(let container):
            AppShell()
                .modelContainer(container)
                .environment(\.sideEffects, sideEffects)
                // Again whenever the store opens under another container (sync turned on or off).
                .task(id: ObjectIdentifier(container)) { start(with: container) }
        case .waitingForUnlock:
            StoreWaitingView()
        case .failed(let failure):
            StoreRecoveryView(failure: failure, retry: persistence.retry) {
                // An empty binder keeps nothing of the old one, its unsaved forms and documents included.
                FormDrafts.standard.removeAll()
                IntakeInbox.shared.removeCaptures()
                persistence.startFresh()
            }
        }
    }

    /// Installs built-in categories, looks for data to repair and starts the side-effects
    /// pipeline, once per container.
    private func start(with container: ModelContainer) {
        guard sideEffects?.isFollowing(container) != true else { return }
        // Built-in categories, the repair list and the household's own deadlines, each saved
        // through UnitOfWork.
        LaunchData.prepare(in: container.mainContext, today: CalendarDay(Date()))
        #if DEBUG
        // The App Store's screenshots: their made-up binder, at the screen they show.
        ScreenshotStage.prepare(in: container.mainContext, navigator: navigator)
        #endif
        // Capture recognizes documents already in the binder by their fingerprint.
        Task {
            await CaptureDocumentStore.shared().setDuplicateLookup { fingerprint in
                await MainActor.run { AttachmentActions(context: container.mainContext).attachmentID(withFingerprint: fingerprint) }
            }
        }
        DocumentFileProtection.apply(toStoreAt: PersistenceController.defaultStoreURL)
        // Copies of documents a share left behind when the app was closed with the share sheet open.
        DocumentShareFiles.removeLeftovers()
        // Pictures an earlier run kept for an undo it can no longer offer.
        UndoFiles.removeLeftovers()
        // Unsaved forms past their seven days, or whose record is gone.
        FormDrafts.standard.tidy(in: container.mainContext)
        // Copies a share ended mid-copy left in the inbox, which no share owns any more.
        ShareInbox.shared()?.removeAbandonedStaging()
        // Started where the store opened (`follow`); the screens show its permission and outcome.
        sideEffects = SideEffectsCoordinator.shared(for: container)
    }
}
