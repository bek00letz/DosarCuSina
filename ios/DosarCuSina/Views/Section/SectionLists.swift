import SwiftUI
import SwiftData

/// The full lists behind each pocket's "Vezi tot".
///
/// A shaped screen: a list's empty line is its pocket's, in the category's words
/// (`SectionPocket.emptyLine(in:)`), and every other word is `SectionListWording`'s; the file
/// holds no words of its own (the `text-in-shaped-screen` check), and `docs/COPY_MATRIX.md`
/// shows them with the pockets (`CopyMatrixTests.pocketsSection`).
struct SectionListScreen: View {
    let route: SectionListRoute
    @Query private var matches: [Asset]

    init(route: SectionListRoute) {
        self.route = route
        let id: UUID
        switch route {
        case .obligations(let asset), .history(let asset), .people(let asset), .documents(let asset), .children(let asset, _):
            id = asset
        }
        _matches = Query(filter: #Predicate<Asset> { $0.id == id })
    }

    var body: some View {
        if let asset = matches.first {
            LockGate(asset: asset) {
                switch route {
                case .obligations: ObligationListScreen(asset: asset)
                case .history: HistoryListScreen(asset: asset)
                case .people: PeopleListScreen(asset: asset)
                case .documents: DocumentListScreen(asset: asset)
                case .children(_, let key): ChildrenListScreen(asset: asset, templateKey: key)
                }
            }
        } else {
            MissingRecordView()
        }
    }
}

/// Shows `content` only when the asset's category isn't locked right now, by the one answer
/// (`Asset.isSensitive(template:)`): a section whose category hasn't arrived yet stays closed.
/// The sheets `content` presents live behind the same lock (`EnvironmentValues.screenLock`): when
/// the lock comes back, `content` goes, and a sheet still up shows the locked state.
struct LockGate<Content: View>: View {
    let asset: Asset
    @ViewBuilder var content: Content
    @Environment(BiometricVaultManager.self) private var vault
    @Query private var templates: [CategoryTemplate]

    init(asset: Asset, @ViewBuilder content: () -> Content) {
        self.asset = asset
        self.content = content()
        let key = asset.templateKey
        _templates = Query(filter: #Predicate<CategoryTemplate> { $0.key == key })
    }

    var body: some View {
        if vault.isLocked(asset, template: templates.first) {
            LockedSectionView(title: asset.name)
                .navigationTitle(Text(verbatim: asset.name))
                .navigationBarTitleDisplayMode(.inline)
        } else {
            content
                .screenLock(.section(asset.id))
        }
    }
}

// MARK: - Termene

struct ObligationListScreen: View {
    let asset: Asset
    @Environment(\.modelContext) private var context
    @Query private var templates: [CategoryTemplate]
    @State private var datePrompt: ObligationBlueprint?
    @State private var isAddingCustom = false
    @State private var error: UserFacingError?
    /// Adding to an example asks "Păstrezi … ca al tău?"; yes adds it again.
    @State private var exampleQuestion: ExampleSectionQuestion?
    @State private var retryAfterKeeping: (() -> Void)?
    @State private var saveRequest: ReminderSaveRequest?
    @State private var addedCount = 0

    /// Off: the list doesn't offer the category's usual deadlines as rows of their own ("Poți
    /// adăuga", each with its own date sheet, `FirstDateSheet`), since the one deadline form
    /// offers them; "Adaugă un termen" opens that form. Kept as the way back until the owner
    /// has used the form from here; remove it with the owner's OK.
    nonisolated static let offersSuggestionRows = false

    init(asset: Asset) {
        self.asset = asset
        let key = asset.templateKey
        _templates = Query(filter: #Predicate<CategoryTemplate> { $0.key == key })
    }

    var body: some View {
        let obligations = UpcomingPocket.listed(asset)
        let suggestions = Self.offersSuggestionRows ? unusedBlueprints : []
        let definition = templates.first?.definition ?? BuiltInTemplates.definition(for: asset.templateKey) ?? BuiltInTemplates.other
        List {
            Section {
                if obligations.isEmpty {
                    Text(verbatim: SectionPocket.upcoming.emptyLine(in: definition))
                        .dsFont(.subheadline)
                }
                ForEach(obligations) { obligation in
                    NavigationLink(value: AppRoute.obligation(obligation.id)) {
                        ObligationRow(obligation: obligation)
                    }
                }
            } header: {
                Text(verbatim: SectionListWording.deadlines)
            }
            if !suggestions.isEmpty {
                Section {
                    ForEach(suggestions) { blueprint in
                        SuggestionRow(blueprint: blueprint, values: asset.values) { add(blueprint) }
                    }
                } header: {
                    Text(verbatim: SectionListWording.suggestions)
                } footer: {
                    Text(verbatim: SectionListWording.suggestionsFor(asset.name))
                }
            }
            Section {
                Button {
                    isAddingCustom = true
                } label: {
                    Group {
                        if Self.offersSuggestionRows {
                            Label { Text(verbatim: SectionListWording.anotherDeadline) } icon: { Image(systemName: "plus") }
                        } else {
                            Label { Text(verbatim: PocketAddition.deadline.title) } icon: { Image(systemName: PocketAddition.deadline.systemImage) }
                        }
                    }
                    .frame(minHeight: 44)
                }
            }
        }
        .navigationTitle(Text(SectionPocket.upcoming.title))
        .dsSheet(item: $datePrompt) { blueprint in
            FirstDateSheet(title: blueprint.title, reminders: blueprint.dueReminders(for: asset.values)) { day in
                create(blueprint, firstDue: day)
            }
        }
        .dsSheet(isPresented: $isAddingCustom) {
            NavigationStack {
                // The one form: the category's usual deadlines this section doesn't have yet, and one of the person's own.
                DeadlineForm(assetID: asset.id, startsWithOwn: Self.offersSuggestionRows) { _ in
                    isAddingCustom = false
                    addedCount += 1
                }
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { DSCancelButton() }
                }
            }
        }
        .userErrorAlert($error)
        .examplePrompt($exampleQuestion) { retryAfterKeeping?() }
        .reminderPermissionGate($saveRequest)
        .sensoryFeedback(.success, trigger: addedCount)
    }

    private var unusedBlueprints: [ObligationBlueprint] {
        guard let template = templates.first else { return [] }
        let used = Set((asset.obligations ?? []).compactMap(\.blueprintKey))
        return template.blueprints.filter { !used.contains($0.key) && ($0.appliesWhen?.isMet(by: asset.values) ?? true) }
    }

    private func add(_ blueprint: ObligationBlueprint) {
        let today = CalendarDay(Date())
        if RecurrenceEngine.firstDue(for: blueprint, values: asset.values, today: today) != nil {
            create(blueprint, firstDue: nil)
        } else {
            datePrompt = blueprint
        }
    }

    private func create(_ blueprint: ObligationBlueprint, firstDue: CalendarDay?) {
        saveRequest = ReminderSaveRequest { performCreate(blueprint, firstDue: firstDue) }
    }

    private func performCreate(_ blueprint: ObligationBlueprint, firstDue: CalendarDay?) {
        do {
            try ObligationActions(context: context).create(from: blueprint, for: asset, firstDue: firstDue)
            addedCount += 1
        } catch let question as ExampleSectionQuestion {
            retryAfterKeeping = { performCreate(blueprint, firstDue: firstDue) }
            exampleQuestion = question
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

/// A suggested obligation with its reminders in plain words and an Add button.
private struct SuggestionRow: View {
    let blueprint: ObligationBlueprint
    let values: FieldValues
    let add: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: DS.Space.s) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: blueprint.title).dsFont(.headline)
                Text(verbatim: ReminderWording.sentence(blueprint.dueReminders(for: values)))
                    .dsFont(.subheadline)
                if let note = blueprint.shownNote {
                    Text(verbatim: note).dsFont(.footnote)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            DSCompactButton(verbatim: SectionListWording.add, action: add)
        }
        .padding(.vertical, DS.Space.xxs)
        .accessibilityElement(children: .combine)
        .accessibilityAction(named: Text(verbatim: SectionListWording.add), add)
    }
}

/// Asks for the first due date of an obligation that can't work it out alone
/// (the current ITP's expiry, say).
struct FirstDateSheet: View {
    let title: String
    let reminders: ReminderProfile
    let onSave: (CalendarDay) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.calendar) private var calendar
    @State private var date: Date? = nil
    @State private var reveals = DSValidationReveal()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: DS.Space.l) {
                    Text(verbatim: SectionListWording.nextDateQuestion(title))
                        .dsFont(.title)
                    if reminders.duePrecision == .month {
                        DSDateField(LocalizedStringKey(SectionListWording.month), date: $date, precision: .month, isRequired: true,
                                    footnote: LocalizedStringKey(SectionListWording.monthFootnote))
                    } else {
                        DSDateField(LocalizedStringKey(SectionListWording.date), date: $date, isRequired: true,
                                    footnote: LocalizedStringKey(SectionListWording.dateFootnote))
                    }
                    Text(verbatim: ReminderWording.sentence(reminders))
                        .dsFont(.subheadline)
                }
                .padding(DS.Space.m)
                .dsReadableWidth()
            }
            .background(DS.Palette.background)
            .dsRevealsValidation(reveals)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { DSCancelButton() }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        guard let date else { reveals.reveal(); return }
                        onSave(CalendarDay(date, calendar: calendar))
                        dismiss()
                    } label: {
                        Text(verbatim: SectionListWording.add)
                    }
                }
            }
        }
        .dsDiscardGuard(hasChanges: date != nil)
        .presentationDetents([.medium, .large])
    }
}

// MARK: - Istoric

struct HistoryListScreen: View {
    let asset: Asset
    @Query private var templates: [CategoryTemplate]

    init(asset: Asset) {
        self.asset = asset
        let key = asset.templateKey
        _templates = Query(filter: #Predicate<CategoryTemplate> { $0.key == key })
    }

    var body: some View {
        let definition = templates.first?.definition ?? BuiltInTemplates.definition(for: asset.templateKey) ?? BuiltInTemplates.other
        let lines = HistoryLines.make(asset: asset, definition: definition)
        let hasComponents = lines.first.map { $0.id != $0.entryID.uuidString } ?? false
        List {
            if hasComponents {
                Section {
                    ForEach(lines) { line in
                        NavigationLink(value: AppRoute.historyEntry(line.entryID)) {
                            DSListRow(title: Text(verbatim: line.title), subtitle: Text(verbatim: line.detail)) { EmptyView() }
                        }
                    }
                } header: {
                    Text(verbatim: SectionListWording.lastTime)
                }
            }
            Section {
                if asset.timeline.isEmpty {
                    Text(verbatim: SectionPocket.history.emptyLine(in: definition)).dsFont(.subheadline)
                }
                ForEach(asset.timeline) { entry in
                    NavigationLink(value: AppRoute.historyEntry(entry.id)) {
                        HistoryEntryRow(entry: entry)
                    }
                }
            } header: {
                Text(verbatim: SectionListWording.wholeHistory)
            }
        }
        .navigationTitle(Text(SectionPocket.history.title))
    }
}

/// A history entry: what was done, when, and what it cost.
struct HistoryEntryRow: View {
    let entry: HistoryEntry
    var showsAsset = false

    var body: some View {
        let detail = [showsAsset ? entry.asset?.name : nil, DosarFormat.day(entry.occurredAt), entry.effectiveCost.isEmpty ? nil : entry.effectiveCost.formatted()]
            .compactMap { $0 }
            .joined(separator: " · ")
        DSListRow(title: Text(verbatim: entry.title), subtitle: Text(verbatim: detail)) { EmptyView() }
    }
}

// MARK: - Oameni

struct PeopleListScreen: View {
    let asset: Asset
    @Environment(\.modelContext) private var context
    @State private var isAdding = false

    var body: some View {
        let people = ProviderDirectory(context: context).providers(for: asset)
        ScrollView {
            VStack(spacing: DS.Space.s) {
                ForEach(people) { provider in
                    DSCard { ProviderCard(provider: provider) }
                }
                DSSecondaryButton(verbatim: PocketAddition.person.title, systemImage: PocketAddition.person.systemImage) { isAdding = true }
            }
            .padding(DS.Space.m)
            .dsReadableWidth()
        }
        .background(DS.Palette.background)
        .navigationTitle(Text(SectionPocket.people.title))
        .dsSheet(isPresented: $isAdding) { ProviderEditSheet(provider: nil, linkTo: asset) }
    }
}

// MARK: - Acte

struct DocumentListScreen: View {
    let asset: Asset
    @Query private var templates: [CategoryTemplate]

    var body: some View {
        // The pocket's own rule: a visit's invoice or a bill opens from its record in Istoric.
        let personal = DocumentPageFacts.currentFirst(SectionPapers.personal(asset, templates: templates)) { $0.name < $1.name }
        let papers = SectionPapers.listed(asset)
        let definition = templates.first { $0.key == asset.templateKey }?.definition
            ?? BuiltInTemplates.definition(for: asset.templateKey) ?? BuiltInTemplates.other
        List {
            if !personal.isEmpty {
                Section {
                    ForEach(personal) { DocumentRowLink(item: .personal($0)) }
                } header: {
                    Text(verbatim: SectionListWording.personalDocuments)
                }
            }
            Section {
                if papers.isEmpty {
                    Text(verbatim: SectionPocket.documents.emptyLine(in: definition)).dsFont(.subheadline)
                }
                ForEach(papers) { DocumentRowLink(item: .paper($0)) }
            } header: {
                Text(verbatim: SectionListWording.documents)
            }
            let archived = SectionPapers.archived(asset)
            if !archived.isEmpty {
                Section {
                    ForEach(archived) { DocumentRowLink(item: .paper($0)) }
                } header: {
                    Text(verbatim: SectionListWording.archived)
                } footer: {
                    Text(verbatim: SectionListWording.archivedFootnote(CaptureKindProfile.papersKept(inCategory: definition.key)))
                }
            }
        }
        .navigationTitle(Text(SectionPocket.documents.title))
    }
}

// MARK: - Children

struct ChildrenListScreen: View {
    let asset: Asset
    let templateKey: String
    @Environment(ShellRouter.self) private var router
    @Query private var templates: [CategoryTemplate]

    var body: some View {
        let children = (asset.children ?? []).filter { $0.templateKey == templateKey }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        // The category's own definition, a category of one's own's too.
        let definition = templates.first { $0.key == templateKey }?.definition
        List {
            // Under their groups, as their category lists them (`SubscriptionGroup.listing`).
            ForEach(SubscriptionGroup.listing(children, in: definition, values: \.values)) { listed in
                Section {
                    ForEach(listed.items) { child in
                        NavigationLink(value: AppRoute.asset(child.id)) {
                            ChildRow(child: child, definition: definition)
                        }
                    }
                } header: {
                    if let group = listed.group { Text(verbatim: group.label) }
                }
            }
            Button {
                router.present(.addSection(AddSectionRequest(parentID: asset.id, templateKey: templateKey)))
            } label: {
                Label { Text(verbatim: SectionListWording.add) } icon: { Image(systemName: "plus") }
                    .frame(minHeight: 44)
            }
        }
        .navigationTitle(Text(verbatim: asset.name))
    }
}
