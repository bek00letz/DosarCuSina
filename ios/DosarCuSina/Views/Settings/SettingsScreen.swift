import SwiftUI
import SwiftData
import UserNotifications

/// Where the earlier Settings list (`SettingsListScreen`) opens: the section a link asks for,
/// kept at the top while the list lays itself out (rows measuring themselves, a status read
/// late), until the person scrolls. Waits for the list, never for a guessed pause. Pure, so it is
/// tested. The pages' Settings lands with `SettingsPage.path(for:)` instead.
struct SettingsLanding: Equatable {
    /// The section to keep at the top; nil once the person has scrolled, or with no link.
    private(set) var section: SettingsSection?

    init(_ section: SettingsSection?) {
        self.section = section
    }

    /// The section to scroll to now that the list measures `height`; nil before it has any rows.
    func section(whenLaidOut height: CGFloat) -> SettingsSection? {
        height > 0 ? section : nil
    }

    /// The person moved the list: it stays where they put it.
    mutating func personScrolled() {
        section = nil
    }
}

/// The earlier Settings: every section stacked in one long list. Switched off
/// (`SettingsScreen.usesPages`) and kept as the way back until the owner has used the short list
/// of pages; it shows the same sections, so nothing in it drifts.
struct SettingsListScreen: View {
    let initialSection: SettingsSection?

    @Environment(\.dismiss) private var dismiss
    /// The section a link asked for, shown from the start.
    @State private var landing: SettingsLanding
    /// The repair list, open right away when a link or the repair prompt asks for it.
    @State private var showsRepairs: Bool
    /// Confirms a step taken here (a category of one's own changed or deleted, the examples
    /// removed), with its undo.
    @State private var toast: DSToast?

    init(initialSection: SettingsSection?) {
        self.initialSection = initialSection
        _showsRepairs = State(initialValue: initialSection == .repairs)
        _landing = State(initialValue: SettingsLanding(initialSection))
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    NotificationSettings().id(SettingsSection.notifications)
                    LockSettings().id(SettingsSection.privacy)
                    SpotlightSettings()
                    SectionVisibilitySettings().id(SettingsSection.categories)
                    CustomCategorySettings(toast: $toast)
                    ExampleSettings(toast: $toast).id(SettingsSection.examples)
                    ICloudSyncSettings()
                    BackupSettings().id(SettingsSection.backup)
                    DataRepairSettings(isShowingList: $showsRepairs).id(SettingsSection.repairs)
                    StorageSettings()
                    AISettings()
                    LearnedIssuersSettings(toast: $toast)
                    AboutSettings().id(SettingsSection.about)
                }
                // The sheet opens already at the section, with no visible scroll: as soon as the list
                // has rows, and again whenever they change height, until the person scrolls.
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                    land(proxy, height: height)
                }
                .onScrollGeometryChange(for: CGFloat.self) { $0.contentSize.height } action: { _, height in
                    land(proxy, height: height)
                }
                .onScrollPhaseChange { _, phase in
                    if phase == .tracking || phase == .interacting { landing.personScrolled() }
                }
            }
            .navigationDestination(isPresented: $showsRepairs) { DataRepairsScreen() }
            .dsToast($toast)
            .navigationTitle(Text("Setări", comment: "Toolbar button that opens settings."))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button { dismiss() } label: { Text("Închide", comment: "Closes Settings.") }
                }
            }
        }
    }

    private func land(_ proxy: ScrollViewProxy, height: CGFloat) {
        guard let section = landing.section(whenLaidOut: height) else { return }
        proxy.scrollTo(section, anchor: .top)
    }
}

// MARK: - Notificări

/// iOS's permission first: undecided, „Pornește notificările” asks it; refused, how to turn it
/// on in the phone's Settings; allowed, the app's own switch „Notificări”, this device's choice
/// (`AppPreferences.notificationsOn`): off stops every reminder, the badge and the share's
/// notice at once, on brings them back.
struct NotificationSettings: View {
    @Environment(\.sideEffects) private var sideEffects
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @Environment(AppPreferences.self) private var preferences

    var body: some View {
        @Bindable var preferences = preferences
        Section {
            switch sideEffects?.reminderAuthorization ?? .notDetermined {
            case .authorized:
                Toggle(isOn: $preferences.notificationsOn) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Notificări", comment: "Setting: whether this phone gets the app's reminders, badge and notices.")
                        Text(verbatim: NotificationSwitchWording.footnote(isOn: preferences.notificationsOn))
                            .dsFont(.footnote)
                    }
                }
                // Waits while this device's choices can't be read (`AppPreferences.isUnread`).
                .disabled(preferences.isUnread)
                .frame(minHeight: 44)
            case .denied:
                VStack(alignment: .leading, spacing: DS.Space.xs) {
                    Label {
                        Text("Notificările sunt oprite", comment: "Notification status.")
                    } icon: {
                        Image(systemName: "exclamationmark.circle.fill").foregroundStyle(DSStatus.overdue.color)
                    }
                    Text("Fără ele nu îți pot aminti de ITP, RCA sau acte. Le pornești din Configurări, la Notificări.", comment: "Explains why notifications matter.")
                        .dsFont(.footnote)
                }
                Button {
                    if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                } label: {
                    Text("Deschide Configurări", comment: "Opens the system notification settings.")
                        .frame(minHeight: 44)
                }
            case .notDetermined:
                Text("Nu ai ales încă dacă primești amintiri.", comment: "Notification status.")
                Button {
                    Task {
                        await sideEffects?.askForPermission()
                        await ReminderPermission.shared.refresh()
                    }
                } label: {
                    Text("Pornește notificările", comment: "Asks for notification permission.")
                        .frame(minHeight: 44)
                }
            }
            DatePicker(selection: reminderTime, displayedComponents: .hourAndMinute) {
                Text("Ora amintirilor", comment: "Setting: default reminder time.")
            }
            .frame(minHeight: 44)
            // While the app's switch is off there is nothing to time.
            .disabled(preferences.isUnread || sideEffects?.reminderAuthorization == .authorized && !preferences.notificationsOn)
        } header: {
            Text("Notificări", comment: "Settings section.")
        } footer: {
            VStack(alignment: .leading, spacing: DS.Space.xs) {
                Text("Amintirile vin la ora asta, dacă un termen nu are ora lui.", comment: "Footer of the reminder time setting.")
                if let note = ReminderWording.springForward(preferences.reminderMinuteOfDay) {
                    Text(verbatim: note)
                }
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { sideEffects?.setNeedsReconcile(allowPermissionPrompt: false) }
        }
    }

    private var reminderTime: Binding<Date> {
        Binding {
            ReminderClock.moment(minuteOfDay: preferences.reminderMinuteOfDay)
        } set: { date in
            preferences.reminderMinuteOfDay = ReminderClock.minuteOfDay(of: date)
        }
    }
}

// MARK: - Face ID

/// The app lock and the section locks are independent: either can be on alone.
/// Turning a lock off asks for Face ID first, every time, even with the app open behind its
/// lock (`BiometricVaultManager.confirmLowering`), so nobody else holding the phone can switch
/// it off. Turning the app lock on asks too, so the person knows Face ID opens it; a section's
/// lock goes on at once. When this device's locks couldn't be read, every section stays locked and
/// the list says so, with one way to keep them (`LocksNotReadNotice`).
struct LockSettings: View {
    @Environment(\.modelContext) private var context
    @Environment(BiometricVaultManager.self) private var vault
    @Environment(AppPreferences.self) private var preferences
    @Query(sort: [SortDescriptor(\CategoryTemplate.homeOrder)]) private var templates: [CategoryTemplate]
    @Query private var assets: [Asset]
    @State private var error: UserFacingError?
    @State private var isConfirming = false

    private static var reason: String {
        String(localized: "Confirmă că ești tu.", comment: "Face ID reason when changing a lock.")
    }

    var body: some View {
        let used = Set(assets.map(\.templateKey))
        let shown = CategoryTemplate.oncePerKey(templates).filter { used.contains($0.key) || $0.behavior.box == .wholeCategory || $0.isSensitive }
        let waiting = SectionLocks.of(context.container).needsChoosingAgain
        if waiting {
            LocksNotReadNotice(biometryName: vault.biometryName, isConfirming: isConfirming, keep: keepLocksAsTheyAre)
        }
        if !vault.phoneHasLock {
            NoPhoneLockNotice()
        }
        Section {
            Toggle(isOn: Binding(get: { preferences.appLockEnabled }, set: setAppLock)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Blochează aplicația", comment: "Setting: lock the whole app.")
                    Text("Ceri \(vault.biometryName) la fiecare deschidere.", comment: "Explains the app lock.")
                        .dsFont(.footnote)
                }
            }
            .frame(minHeight: 44)
            .disabled(preferences.isUnread)
        } header: {
            Text(verbatim: vault.biometryName)
        }
        Section {
            ForEach(shown) { template in
                Toggle(isOn: Binding(get: { template.isSensitive }, set: { setLock(template, $0) })) {
                    Label { Text(verbatim: template.name) } icon: { Image(systemName: template.symbol).foregroundStyle(template.tintColor) }
                }
                .frame(minHeight: 44)
                // Every section stays locked until the locks are kept again (`LocksNotReadNotice`).
                .disabled(waiting)
            }
        } header: {
            // On the header, the one view of the section that stays: a modifier on the Section
            // would reach every row (`presentation-on-section`).
            Text("Categorii protejate", comment: "Settings section: the locks, one per category.")
                .userErrorAlert($error)
        } footer: {
            Text("Secțiunile unei categorii protejate se deschid doar cu \(vault.biometryName), chiar dacă aplicația nu e blocată, și nu apar în căutarea iPhone-ului. Ce protejezi aici se protejează și pe celelalte dispozitive ale tale; ce deschizi se deschide doar aici.", comment: "Footer of the category locks: locking travels to the person's other devices, opening stays on this one.")
        }
    }

    private func setAppLock(_ isOn: Bool) {
        Task {
            do {
                if isOn {
                    // Asked before it goes on, so the app doesn't lock itself at once behind a
                    // Face ID that doesn't work here.
                    guard await vault.unlock(reason: Self.reason) == .success else { return }
                    try preferences.setAppLock(true)
                } else {
                    guard let lowering = await vault.confirmLowering(reason: Self.reason) else { return }
                    try preferences.setAppLock(false, lowering: lowering)
                }
            } catch {
                self.error = UserFacingError(error)
            }
        }
    }

    private func setLock(_ template: CategoryTemplate, _ isOn: Bool) {
        Task {
            do {
                if isOn {
                    try TemplateStore(context: context).setSensitive(template, true)
                } else {
                    guard let lowering = await vault.confirmLowering(reason: Self.reason) else { return }
                    try TemplateStore(context: context).setSensitive(template, false, lowering: lowering)
                }
            } catch {
                self.error = UserFacingError(error)
            }
        }
    }

    private func keepLocksAsTheyAre() {
        guard !isConfirming else { return }
        isConfirming = true
        Task {
            defer { isConfirming = false }
            guard let lowering = await vault.confirmLowering(reason: Self.reason) else { return }
            do {
                try TemplateStore(context: context).keepLocksAsTheyAre(lowering: lowering)
            } catch {
                self.error = UserFacingError(error)
            }
        }
    }
}

/// Says plainly that this device's locks couldn't be read and stay on meanwhile: every section asks
/// for Face ID, and the switches under it wait, until the person keeps the locks ("Păstrează
/// protecțiile", after Face ID); then each one can be turned off again, with Face ID.
private struct LocksNotReadNotice: View {
    let biometryName: String
    let isConfirming: Bool
    let keep: () -> Void

    var body: some View {
        Section {
            HStack(alignment: .firstTextBaseline, spacing: DS.Space.s) {
                Image(systemName: "lock.trianglebadge.exclamationmark.fill")
                    .foregroundStyle(DSStatus.overdue.color)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: DS.Space.xxs) {
                    Text("Nu am putut citi ce categorii ai protejat", comment: "Settings notice: this device's category locks couldn't be read.")
                        .dsFont(.body)
                    Text("Până alegi din nou, toate secțiunile cer \(biometryName). Păstrează protecțiile, apoi oprește-le pe cele pe care nu le vrei.", comment: "Settings notice: what happens while the section locks couldn't be read, and what to do.")
                        .dsFont(.footnote)
                        .foregroundStyle(DS.Palette.secondaryLabel)
                }
            }
            .padding(.vertical, DS.Space.xxs)
            .accessibilityElement(children: .combine)
            Button(action: keep) {
                HStack {
                    Text("Păstrează protecțiile", comment: "Keeps every section locked after the section locks couldn't be read, so each can then be turned off with Face ID.")
                    Spacer()
                    if isConfirming { DSDelayedProgress(label: nil) }
                }
                .frame(minHeight: DS.Control.minimumHitTarget)
            }
            .disabled(isConfirming)
        }
    }
}

/// Says plainly that the locks are the phone's own: on a phone with no passcode nothing asks and
/// every section opens, until a passcode is set (`BiometricVaultManager.phoneHasLock`).
private struct NoPhoneLockNotice: View {
    var body: some View {
        Section {
            HStack(alignment: .firstTextBaseline, spacing: DS.Space.s) {
                Image(systemName: "lock.open.fill")
                    .foregroundStyle(DS.Palette.secondaryLabel)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: DS.Space.xxs) {
                    Text("Telefonul nu are cod", comment: "Settings notice: the phone has no passcode, so the locks below don't lock.")
                        .dsFont(.body)
                    Text("Protecțiile de aici folosesc codul telefonului. Până pui unul în Configurări, totul se deschide fără să întreb.", comment: "Settings notice: the locks are the phone's own; with no passcode everything opens without asking, until one is set in the iPhone's Settings.")
                        .dsFont(.footnote)
                        .foregroundStyle(DS.Palette.secondaryLabel)
                }
            }
            .padding(.vertical, DS.Space.xxs)
            .accessibilityElement(children: .combine)
        }
    }
}

// MARK: - Căutarea iPhone-ului

/// Whether sections, deadlines and documents appear in Spotlight. Off deletes the app's
/// whole index; the coordinator does it after the preference changes (`SpotlightIndexer`).
struct SpotlightSettings: View {
    @Environment(AppPreferences.self) private var preferences
    @Environment(BiometricVaultManager.self) private var vault

    var body: some View {
        @Bindable var preferences = preferences
        Section {
            Toggle(isOn: $preferences.showsInSpotlight) {
                Text("Arată în căutarea iPhone-ului", comment: "Setting: show sections, deadlines and documents in Spotlight.")
            }
            .frame(minHeight: 44)
            .disabled(preferences.isUnread)
        } footer: {
            Text("Numele secțiunilor, termenele și titlurile actelor apar când cauți pe iPhone. Ce e protejat cu \(vault.biometryName), codurile, numerele de pe acte și exemplele nu apar niciodată. Cât timp toată aplicația e blocată, nu apare nimic.", comment: "Footer of the Spotlight setting: what appears, what never does, and that nothing appears while the whole app is locked.")
        }
    }
}

// MARK: - iCloud

/// "Sincronizează cu iCloud": on by default; off stops syncing and keeps everything on the phone.
/// Under the switch, how sync is going in plain words and what to do when it isn't
/// (`SyncWording.status`): no iCloud account, another account, iCloud full, sync that didn't start.
/// A copy kept before switching accounts is offered until it is brought in or deleted.
/// Shown only where the build syncs (`PersistenceController.SyncState`).
struct ICloudSyncSettings: View {
    @Environment(AppPreferences.self) private var preferences
    @Environment(AppNavigator.self) private var navigator
    @Environment(\.scenePhase) private var scenePhase
    private let persistence = PersistenceController.shared
    @State private var isConfirmingSwitch = false
    @State private var isSwitching = false
    @State private var keptCopies: [URL] = []
    @State private var error: UserFacingError?

    var body: some View {
        if persistence.sync != .notInThisBuild {
            Section {
                syncToggle
                if let status = SyncWording.status(sync: persistence.sync, health: persistence.health, isStopping: persistence.isStoppingSync) {
                    SyncStatusRow(status: status)
                    switch status.action {
                    case .retry?:
                        Button(action: persistence.retrySync) {
                            Text("Încearcă din nou", comment: "Tries to start iCloud sync again after it stopped by itself.")
                                .frame(minHeight: DS.Control.minimumHitTarget)
                        }
                    case .syncWithThisAccount?:
                        Button {
                            isConfirmingSwitch = true
                        } label: {
                            HStack {
                                Text("Sincronizează cu contul acesta", comment: "Starts syncing the binder with the iCloud account the phone is signed into now.")
                                Spacer()
                                if isSwitching { DSDelayedProgress(label: nil) }
                            }
                            .frame(minHeight: DS.Control.minimumHitTarget)
                        }
                        .disabled(isSwitching)
                        .confirmationDialog(Text("Treci pe contul acesta?", comment: "Confirmation title before syncing with another iCloud account."), isPresented: $isConfirmingSwitch, titleVisibility: .visible) {
                            Button(action: switchAccount) { Text("Păstrează o copie și treci", comment: "Keeps a copy of the binder, then syncs with the iCloud account on the phone.") }
                            Button(role: .cancel) {} label: { Text("Rămâi pe telefon", comment: "Cancels switching iCloud accounts; the binder stays on the phone.") }
                        } message: {
                            Text("Pe telefon apare dosarul din contul acesta. Dosarul de acum rămâne într-o copie, pe care o poți adăuga apoi de aici.", comment: "Confirmation message before syncing with another iCloud account.")
                        }
                    case nil:
                        EmptyView()
                    }
                }
                ForEach(keptCopies, id: \.self) { copy in
                    KeptCopyRow(copy: copy, bringBack: { navigator.open(copy) }) {
                        KeptCopies.remove(copy)
                        keptCopies = KeptCopies.everyKept()
                    }
                }
            } footer: {
                Text(SyncWording.footer(for: persistence.sync))
            }
        }
    }

    /// The switch, the one row that is always there, holds what is for the whole section: a
    /// modifier on the Section would reach every row (`presentation-on-section`). A dialog hangs
    /// on the row that asks it.
    private var syncToggle: some View {
        Toggle(isOn: Binding(get: { preferences.syncsWithICloud }, set: set)) {
            Text("Sincronizează cu iCloud", comment: "Setting: sync the binder with the person's own iCloud.")
        }
        .frame(minHeight: DS.Control.minimumHitTarget)
        .disabled(preferences.isUnread)
        .onAppear { keptCopies = KeptCopies.everyKept() }
        .onChange(of: scenePhase) { _, phase in if phase == .active { keptCopies = KeptCopies.everyKept() } }
        .userErrorAlert($error)
    }

    private func set(_ isOn: Bool) {
        preferences.syncsWithICloud = isOn
        persistence.applySyncChoice()
    }

    private func switchAccount() {
        guard !isSwitching else { return }
        isSwitching = true
        Task {
            defer { isSwitching = false }
            do {
                try await persistence.syncWithThisAccount()
                keptCopies = KeptCopies.everyKept()
            } catch {
                self.error = UserFacingError(error, doing: String(localized: "Nu am trecut pe contul acesta", comment: "Title of an error while switching iCloud accounts."))
            }
        }
    }
}

/// How sync is going, in one line and what it means.
private struct SyncStatusRow: View {
    let status: SyncWording.Status

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: DS.Space.s) {
            symbol
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: DS.Space.xxs) {
                Text(verbatim: status.title)
                    .dsFont(.body)
                if let detail = status.detail {
                    Text(verbatim: detail)
                        .dsFont(.footnote)
                        .foregroundStyle(DS.Palette.secondaryLabel)
                }
            }
        }
        .padding(.vertical, DS.Space.xxs)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private var symbol: some View {
        switch status.tone {
        case .fine: Image(systemName: "checkmark.icloud.fill").foregroundStyle(DSStatus.done.color)
        case .working: Image(systemName: "arrow.triangle.2.circlepath.icloud").foregroundStyle(DS.Palette.secondaryLabel)
        case .attention: Image(systemName: "exclamationmark.icloud.fill").foregroundStyle(DSStatus.overdue.color)
        }
    }
}

/// A copy of the binder kept before switching iCloud accounts or replacing it with a backup
/// (`KeptCopies.Reason`), said by why it was kept: brought in through the backup
/// screen ("Adaugă" keeps what is here), or deleted after asking. Each action is a row of its
/// own, so each has the whole row as its target; the question hangs on the row that asks it.
private struct KeptCopyRow: View {
    let copy: URL
    let bringBack: () -> Void
    /// Deletes the copy, once the person said so.
    let delete: () -> Void
    @State private var isConfirmingDelete = false

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: DS.Space.xxs) {
                switch KeptCopies.reason(of: copy) {
                case .accountChange:
                    Text("Copia dosarului de dinainte de schimbarea contului", comment: "A copy of the binder kept before switching iCloud accounts.")
                case .replacingAll:
                    Text("Copia dosarului de dinainte de „Înlocuiește tot”", comment: "A copy of the binder kept before it was replaced with a backup.")
                }
                // Two copies are told apart by when each was kept.
                if let kept = KeptCopies.keptAt(copy) {
                    Text("Păstrată pe \(DosarFormat.longDay(kept)), la \(DosarFormat.time(kept))",
                         comment: "When a copy of the binder was kept before switching iCloud accounts: its day and time.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        } icon: {
            Image(systemName: "doc.on.doc")
        }
        .frame(minHeight: DS.Control.minimumHitTarget)
        Button(action: bringBack) {
            Text("Adaugă copia în dosar", comment: "Brings a copy kept before switching iCloud accounts into the binder.")
                .frame(minHeight: DS.Control.minimumHitTarget)
        }
        Button(role: .destructive) {
            isConfirmingDelete = true
        } label: {
            Text("Șterge copia", comment: "Deletes a copy kept before switching iCloud accounts.")
                .frame(minHeight: DS.Control.minimumHitTarget)
        }
        .confirmationDialog(Text("Ștergi copia?", comment: "Confirmation title before deleting a copy kept before switching iCloud accounts."), isPresented: $isConfirmingDelete, titleVisibility: .visible) {
            Button(role: .destructive, action: delete) {
                Text("Șterge copia", comment: "Deletes a copy kept before switching iCloud accounts.")
            }
            Button(role: .cancel) {} label: { Text("Păstrează", comment: "Cancel a delete.") }
        } message: {
            Text("Copia se șterge de pe telefon și nu mai poate fi adăugată înapoi.", comment: "Confirmation message before deleting a kept copy.")
        }
    }
}

// MARK: - Secțiuni

struct SectionVisibilitySettings: View {
    @Environment(\.modelContext) private var context
    @Query(sort: [SortDescriptor(\CategoryTemplate.homeOrder)]) private var templates: [CategoryTemplate]
    @Query private var assets: [Asset]
    @State private var layout = BinderLayoutStore.shared
    @State private var error: UserFacingError?

    var body: some View {
        Section {
            ForEach(CategoryTemplate.oncePerKey(templates).filter { $0.behavior.box != .insideOther }) { template in
                Toggle(isOn: Binding(get: { template.isOnHome }, set: { setOnHome(template, $0) })) {
                    Label { Text(verbatim: template.name) } icon: { Image(systemName: template.symbol).foregroundStyle(template.tintColor) }
                }
                .frame(minHeight: 44)
                // One box for all of them, or one each: offered as on the binder (`BoxGrouping.offer`).
                if template.isOnHome, template.groupingOffer(sections: assets.filter { $0.templateKey == template.key }.count) != nil {
                    Toggle(isOn: Binding(get: { template.groupsSections }, set: { setGrouping(template, $0 ? .grouped : .separate) })) {
                        Text("„\(template.name)” într-o singură cutie", comment: "Setting: show all of a category's sections (Mașini) in one box on the binder.")
                    }
                    .frame(minHeight: 44)
                    .padding(.leading, DS.Space.xl)
                }
            }
            Button {
                layout.reset()
            } label: {
                Text("Pune casetele în ordinea de la început", comment: "Resets the order of the home boxes.")
                    .frame(minHeight: 44)
            }
            .disabled(layout.saved.isEmpty)
        } header: {
            // On the header, the one view of the section that stays: a modifier on the Section
            // would reach every row (`presentation-on-section`).
            Text("Pe ecranul Dosar", comment: "Settings section: which categories show on home.")
                .userErrorAlert($error)
        } footer: {
            Text("Ce ascunzi de aici nu se șterge; îl găsești în Caută.", comment: "Footer of the home visibility settings.")
        }
    }

    private func setOnHome(_ template: CategoryTemplate, _ isOn: Bool) {
        do {
            try TemplateStore(context: context).setOnHome(template, isOn)
        } catch {
            self.error = UserFacingError(error)
        }
    }

    private func setGrouping(_ template: CategoryTemplate, _ grouping: BoxGrouping) {
        do {
            try layout.setGrouping(template, grouping, assets: assets, context: context)
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

// MARK: - Categoriile tale

/// The person's own categories, each opening its name, symbol and switches
/// (`CategoryEditSheet`). Built-in categories behave as they always do, so they aren't here.
struct CustomCategorySettings: View {
    @Binding var toast: DSToast?
    @Query(sort: [SortDescriptor(\CategoryTemplate.homeOrder)]) private var templates: [CategoryTemplate]
    @State private var editing: CategoryTemplate?

    var body: some View {
        let custom = CategoryTemplate.oncePerKey(templates).filter(\.isCustom)
        if !custom.isEmpty {
            Section {
                ForEach(custom) { template in
                    Button {
                        editing = template
                    } label: {
                        DSListRow(
                            title: Text(verbatim: template.name),
                            subtitle: Text(verbatim: CustomCategoryForm.summary(of: CategorySwitches(reading: template))),
                            systemImage: template.symbol,
                            tint: template.tintColor,
                            showsChevron: true
                        ) { EmptyView() }
                    }
                    .buttonStyle(.dsPressable)
                    .accessibilityHint(Text("Schimbă ce ține minte categoria.", comment: "VoiceOver hint of a category of one's own in Settings."))
                }
            } header: {
                // On the header, the one view of the section that stays: a modifier on the
                // Section would reach every row (`presentation-on-section`).
                Text("Categoriile tale", comment: "Settings section: the person's own categories.")
                    .dsSheet(item: $editing) { template in
                        CategoryEditSheet(template: template) { done in toast = done }
                    }
            } footer: {
                Text("Alege ce ține minte fiecare. Categoriile incluse în aplicație rămân cum sunt.", comment: "Footer of the person's own categories in Settings.")
            }
        }
    }
}

// MARK: - Exemple

struct ExampleSettings: View {
    /// Settings' toast: removing the examples can be taken back from it.
    @Binding var toast: DSToast?
    @Environment(\.modelContext) private var context
    @Query(filter: #Predicate<Asset> { $0.isExample }) private var examples: [Asset]
    @State private var isLoading = false
    @State private var error: UserFacingError?
    @State private var doneCount = 0
    private let persistence = PersistenceController.shared

    var body: some View {
        Section {
            if examples.isEmpty {
                Button(action: load) {
                    HStack {
                        Label { Text("Încarcă exemple", comment: "Loads example data.") } icon: { Image(systemName: "sparkles") }
                        Spacer()
                        if isLoading { DSDelayedProgress(label: nil) }
                    }
                    .frame(minHeight: 44)
                }
                .disabled(isLoading || !persistence.examplesMayLoad)
            } else {
                // The same step as the binder's, taken back from its toast, so it asks nothing first.
                Button(role: .destructive, action: remove) {
                    Label { Text("Șterge exemplele", comment: "Removes example data.") } icon: { Image(systemName: "trash") }
                        .frame(minHeight: 44)
                }
            }
        } header: {
            // On the header, the one view of the section that stays: a modifier on the Section
            // would reach every row (`presentation-on-section`).
            Text("Exemple", comment: "Settings section.")
                .sensoryFeedback(.success, trigger: doneCount)
                .userErrorAlert($error)
        } footer: {
            if persistence.binderMayBeArriving {
                Text("Exemplele așteaptă dosarul tău din iCloud. Dacă e gol, le poți încărca după.", comment: "Footer of the examples setting while the person's binder may still be coming down from iCloud.")
            } else {
                Text("Exemplele arată cum arată un dosar plin. Sunt marcate „Exemplu”, nu trimit amintiri și pleacă dintr-o atingere. Ce ai adăugat tu rămâne.", comment: "Footer of the examples setting.")
            }
        }
    }

    private func load() {
        guard !isLoading else { return }
        isLoading = true
        Task {
            defer { isLoading = false }
            do {
                try await ExampleDataService.loadExamples(from: context)
                doneCount += 1
            } catch {
                self.error = UserFacingError(error)
            }
        }
    }

    private func remove() {
        do {
            // The toast brings its own haptic, and "Anulează" brings every example back.
            toast = try ExampleRemoval.remove(in: context)
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

// MARK: - Spațiu ocupat

struct StorageSettings: View {
    @Environment(\.modelContext) private var context
    @State private var report: StorageReport?
    @State private var isConfirmingCompaction = false
    @State private var freedBytes: Int?
    @State private var error: UserFacingError?

    var body: some View {
        Section {
            if let report {
                LabeledContent {
                    Text(verbatim: ByteCountFormatStyle(style: .file, locale: .dosarDefault).format(Int64(report.total.bytes)))
                        .monospacedDigit()
                } label: {
                    Text("Documente", comment: "Storage row: all documents.")
                    Text(verbatim: StorageWording.documents(report.total.documents)).dsFont(.footnote)
                }
                .frame(minHeight: 44)
                if report.archived.documents > 0 {
                    LabeledContent {
                        Text(verbatim: ByteCountFormatStyle(style: .file, locale: .dosarDefault).format(Int64(report.archived.bytes)))
                            .monospacedDigit()
                    } label: {
                        Text("Din care arhivate", comment: "Storage row: archived documents.")
                    }
                    .frame(minHeight: 44)
                }
                if !report.compactionCandidates.isEmpty {
                    Button {
                        isConfirmingCompaction = true
                    } label: {
                        Text("Micșorează pozele mai vechi de un an", comment: "Shrinks old scanned pages.")
                            .frame(minHeight: 44)
                    }
                    .confirmationDialog(Text("Micșorezi pozele vechi?", comment: "Confirmation title."), isPresented: $isConfirmingCompaction, titleVisibility: .visible) {
                        Button(action: compact) { Text("Micșorează", comment: "Confirms shrinking old scans.") }
                        Button(role: .cancel) {} label: { Text("Nu acum", comment: "Cancels an optional action.") }
                    } message: {
                        Text("Paginile scanate de peste un an devin mai mici. Se citesc la fel de bine.", comment: "Explains shrinking old scans.")
                    }
                }
                if let freedBytes {
                    Text("Am eliberat \(ByteCountFormatStyle(style: .file, locale: .dosarDefault).format(Int64(freedBytes))).", comment: "After shrinking old scans.")
                        .dsFont(.footnote)
                }
            } else {
                DSDelayedProgress()
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
        } header: {
            // On the header, the one view of the section that stays: a modifier on the Section
            // would reach every row, so the report would be read and an error shown once per row
            // (`presentation-on-section`).
            Text("Spațiu ocupat", comment: "Settings section.")
                .task { refresh() }
                .userErrorAlert($error)
        } footer: {
            Text("PDF-urile rămân neatinse. Pozele vechi se păstrează, doar puțin mai mici.", comment: "Footer of the storage section.")
        }
    }

    private func refresh() {
        report = try? DocumentStorage(context: context).report()
    }

    private func compact() {
        do {
            freedBytes = try DocumentStorage(context: context).compact()
            refresh()
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

enum StorageWording {
    static func documents(_ count: Int) -> String {
        String(localized: "\(count) documente", locale: .dosarDefault, comment: "A number of documents, with Romanian plural forms.")
    }
}

// MARK: - Despre

/// What Despre promises, built from what the app really does.
enum AboutWording {
    /// No account, no tracking, and the internet only for the AI service the person
    /// chose. The services are named from `AIProvider`, so a new one is never left out.
    static var privacy: String {
        String(
            localized: "Fără cont, fără reclame, fără urmărire. Copia de siguranță o faci tu, când vrei. Internetul îl folosesc doar dacă pui cheia ta de la un serviciu AI (\(AIProvider.everyServiceInASentence)). Atunci actele citite cu el ajung la acel serviciu.",
            comment: "About: privacy explanation. The argument lists the AI services, such as „Google Gemini, OpenAI, Anthropic Claude sau unul compatibil”."
        )
    }
}

struct AboutSettings: View {
    @State private var isShowingGallery = false
    @Environment(\.scenePhase) private var scenePhase
    /// The share log, read as the section shows so its row is there from the first frame, again
    /// when the app comes back (the share extension writes it while the app doesn't run), and
    /// whenever the app empties it or puts it back.
    @State private var shareProblems = ShareProblems.read()
    /// „Probleme la primire” is open: its row stays while it is, even once the list is emptied.
    @State private var isShowingShareProblems = false

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: DS.Space.xs) {
                Text("Datele tale stau pe telefonul tău", comment: "About: privacy headline.")
                    .dsFont(.headline)
                Text(verbatim: AboutWording.privacy)
                    .dsFont(.footnote)
            }
            .padding(.vertical, DS.Space.xs)
            // The pages App Store Connect links to too, from `PublicPages` (`shared/public-pages.json`).
            Link(destination: PublicPages.privacyPolicy) {
                Text("Politica de confidențialitate", comment: "About: opens the privacy policy on the app's website.")
                    .frame(minHeight: DS.Control.minimumHitTarget)
            }
            Link(destination: PublicPages.help) {
                Text("Ajutor", comment: "About: opens the help page on the app's website: common questions, asking for help, reporting a problem.")
                    .frame(minHeight: DS.Control.minimumHitTarget)
            }
            // With this build's version and the phone's model filled in, so the report says which.
            Link(destination: PublicPages.reportProblem()) {
                Text("Raportează o problemă", comment: "About: opens the form on the app's website for reporting a problem, with the app's version and the phone's model already filled in.")
                    .frame(minHeight: DS.Control.minimumHitTarget)
            }
            // Only while a file shared from another app didn't arrive, or its page is open: fewer
            // rows otherwise, and never a page taken away under the person.
            if ShareProblems.showsRow(shareProblems, pageIsOpen: isShowingShareProblems) {
                NavigationLink {
                    ShareProblemsScreen()
                        .onAppear { isShowingShareProblems = true }
                        .onDisappear { isShowingShareProblems = false }
                } label: {
                    VStack(alignment: .leading, spacing: DS.Space.xxs) {
                        Text(verbatim: ShareProblemsWording.title)
                        Text(verbatim: SettingsStatus.shareProblems(ShareProblems.files(shareProblems)))
                            .dsFont(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .frame(minHeight: DS.Control.minimumHitTarget, alignment: .leading)
                    .accessibilityElement(children: .combine)
                }
            }
            #if DEBUG
            Button {
                isShowingGallery = true
            } label: {
                Text(verbatim: "Galerie design (doar în versiunea de test)")
                    .frame(minHeight: 44)
            }
            .dsSheet(isPresented: $isShowingGallery) { DesignSystemGallery() }
            #endif
            // Last, so it's easy to find: which build this phone runs, copyable.
            DSActionValueRow(title: Text("Versiunea", comment: "About: app version and build."), value: BuildInfo.current.summary, action: .copy)
        } header: {
            // On the header, the one view of the section that stays: a modifier on the Section
            // would reach every row.
            Text("Despre", comment: "Settings section.")
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active { shareProblems = ShareProblems.read() }
                }
                // „Golește lista” takes the row away once its page closes, and its "Anulează"
                // brings it back.
                .onReceive(NotificationCenter.default.publisher(for: ShareFailureLog.didChangeNotification)) { _ in
                    shareProblems = ShareProblems.read()
                }
        }
    }
}
