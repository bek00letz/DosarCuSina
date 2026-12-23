import SwiftUI
import SwiftData

/// Full lists behind a pocket's "Vezi tot".
enum SectionListRoute: Hashable {
    case obligations(UUID)
    case history(UUID)
    case people(UUID)
    case documents(UUID)
    case children(UUID, templateKey: String)
}

/// The page of one asset: a hero, then the category's pockets in the global
/// order, all in one vertical scroll. Locked categories show a calm locked state
/// until Face ID opens them.
struct SectionScreen: View {
    let assetID: UUID
    @Query private var matches: [Asset]

    init(assetID: UUID) {
        self.assetID = assetID
        let id = assetID
        _matches = Query(filter: #Predicate<Asset> { $0.id == id })
    }

    var body: some View {
        if let asset = matches.first {
            SectionContent(asset: asset)
        } else {
            MissingRecordView()
        }
    }
}

/// Shown when a link points at something that was deleted.
struct MissingRecordView: View {
    var body: some View {
        DSEmptyState(
            "Nu mai e aici",
            systemImage: "questionmark.folder",
            message: "A fost șters sau mutat. Găsești restul în Dosar."
        )
        .background(DS.Palette.background)
    }
}

private struct SectionContent: View {
    let asset: Asset

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @Environment(\.announce) private var announce
    @Query private var templates: [CategoryTemplate]

    @State private var isEditing = false
    @State private var isMoving = false
    @State private var isConfirmingDelete = false
    @State private var error: UserFacingError?
    @State private var toast: DSToast?

    init(asset: Asset) {
        self.asset = asset
        let key = asset.templateKey
        _templates = Query(filter: #Predicate<CategoryTemplate> { $0.key == key })
    }

    private var template: CategoryTemplate? { templates.first }

    var body: some View {
        // A personal document opens as its document's page: the picture first, its values,
        // "Editează". The section page below is kept for it, switched off, as the way back.
        if DocumentPageLayout.opensAsDocumentPage(role: (template?.definition ?? BuiltInTemplates.definition(for: asset.templateKey))?.behavior.role) {
            PersonalDocumentPage(document: asset)
        } else {
            sectionPage
        }
    }

    private var sectionPage: some View {
        // The one gate: the page and the sheets it presents live behind the section's lock.
        LockGate(asset: asset) { page }
            .navigationTitle(Text(verbatim: asset.name))
            .navigationBarTitleDisplayMode(.inline)
    }

    private var page: some View {
        let definition = template?.definition ?? BuiltInTemplates.definition(for: asset.templateKey) ?? BuiltInTemplates.other
        return ScrollView {
            VStack(alignment: .leading, spacing: DS.Space.xl) {
                SectionHero(asset: asset, definition: definition, toast: $toast)
                if definition.behavior.role == .personalDocument, (asset.attachments ?? []).isEmpty {
                    DocumentPhotoPrompt(asset: asset, toast: $toast)
                }
                SecretFieldsCard(asset: asset, definition: definition)
                // The situations this section offers sit under what comes up next, or under the hero.
                SectionPocketList(asset: asset, definition: definition, pockets: definition.pockets, toast: $toast, error: $error) {
                    SituationsCard(assetID: asset.id, definition: definition)
                }
                deleteButton
            }
            .padding(.horizontal, DS.Space.m)
            .padding(.bottom, DS.Space.xxl)
            .dsReadableWidth()
        }
        .background(DS.Palette.background)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    isEditing = true
                } label: {
                    Text("Editează", comment: "Toolbar button that edits a section's details.")
                }
                .keyboardShortcut("e", modifiers: .command)
            }
            if AssetActions.canMove(asset) {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button {
                            isMoving = true
                        } label: {
                            Label { Text("Mută la…", comment: "Menu item that files something under another parent.") } icon: { Image(systemName: "arrow.turn.up.right") }
                        }
                    } label: {
                        Label { Text("Mai multe", comment: "Toolbar menu with more actions for a section.") } icon: { Image(systemName: "ellipsis.circle") }
                    }
                }
            }
        }
        .dsSheet(isPresented: $isEditing) {
            AssetEditSheet(asset: asset, definition: definition) { toast = $0 }
        }
        .dsSheet(isPresented: $isMoving) {
            MoveAssetSheet(asset: asset) { moved in
                toast = .undo(moved.toastTitle, receipt: moved.receipt)
            }
        }
        .confirmationDialog(deleteTitle, isPresented: $isConfirmingDelete, titleVisibility: .visible) {
            deleteActions
        } message: {
            deleteMessage
        }
        .dsToast($toast)
        .userErrorAlert($error)
    }

    // MARK: Delete

    private var deleteButton: some View {
        DSSecondaryButton(verbatim: String(localized: "Șterge „\(asset.name)”", comment: "Button at the bottom of a section page."),
                          systemImage: "trash", role: .destructive) {
            isConfirmingDelete = true
        }
        .padding(.top, DS.Space.l)
    }

    private var deleteTitle: Text {
        Text("Ștergi „\(asset.name)”?", comment: "Title of the delete confirmation for a section.")
    }

    @ViewBuilder
    private var deleteActions: some View {
        if asset.childCount > 0 {
            Button(role: .destructive) { delete(children: .delete) } label: {
                Text("Șterge tot, cu ce e în el", comment: "Delete an asset and everything filed under it.")
            }
            Button { delete(children: .keep) } label: {
                Text("Șterge doar „\(asset.name)”", comment: "Delete an asset but keep what is filed under it.")
            }
        } else {
            Button(role: .destructive) { delete(children: .keep) } label: {
                Text("Șterge", comment: "Confirm deleting.")
            }
        }
        Button(role: .cancel) {} label: { Text("Păstrează", comment: "Cancel a delete.") }
    }

    private var deleteMessage: Text {
        if asset.childCount > 0 {
            return Text("Are lucruri trecute sub el, de exemplu chiriași, produse sau acte. Dacă le păstrezi, rămân în dosar fără să fie sub „\(asset.name)”. Termenele, istoricul și documentele lui se șterg de pe acest telefon.", comment: "Delete confirmation when the asset has children.")
        }
        return Text("Termenele, istoricul și documentele lui se șterg de pe acest telefon.", comment: "Delete confirmation message.")
    }

    private func delete(children: AssetActions.ChildrenOnDelete) {
        let name = asset.name
        let withEverything = children == .delete && asset.childCount > 0
        do {
            let receipt = try AssetActions(context: context).delete(asset, children: children)
            // The page closes; the shell keeps the toast, and "Anulează" brings it all back.
            announce(.undoDeletion(withEverything
                ? LocalizedStringResource("Am șters „\(name)”, cu tot ce era în el.", comment: "Toast after deleting a section and everything filed under it.")
                : LocalizedStringResource("Am șters „\(name)”.", comment: "Toast after deleting a section."), receipt: receipt))
            dismiss()
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

/// A page's pockets, by one rule (`SectionPageLayout`): each that holds something in its usual
/// place, in the one global order; the empty ones folded into one "Adaugă…" menu; Bani only
/// once there is money. Whatever is added, from a pocket's own button or the menu, opens its
/// own flow over the page, for this section, so the person never leaves it.
struct SectionPocketList<UnderUpcoming: View>: View {
    let asset: Asset
    let definition: TemplateDefinition
    let pockets: [SectionPocket]
    @Binding var toast: DSToast?
    @Binding var error: UserFacingError?
    /// Shown under Urmează, or first when Urmează isn't shown (the situations).
    @ViewBuilder var underUpcoming: UnderUpcoming

    @Environment(\.modelContext) private var context
    @Environment(ShellRouter.self) private var router
    @Query private var templates: [CategoryTemplate]

    @State private var isAddingDeadline = false
    @State private var isChoosingPhoto = false
    @State private var isAddingPerson = false
    @State private var addsKeyFact = false
    /// A dated note being written in Istoric (a plant's "Adaugă o notă").
    @State private var noteRequest: HistoryNoteRequest?

    init(asset: Asset, definition: TemplateDefinition, pockets: [SectionPocket], toast: Binding<DSToast?>, error: Binding<UserFacingError?>,
         @ViewBuilder underUpcoming: () -> UnderUpcoming) {
        self.asset = asset
        self.definition = definition
        self.pockets = pockets
        _toast = toast
        _error = error
        self.underUpcoming = underUpcoming()
    }

    var body: some View {
        let contents = PocketContents(asset: asset, definition: definition, templates: templates,
                                      providers: ProviderDirectory(context: context).providers(for: asset))
        let layout = contents.layout(pockets: pockets, revealed: addsKeyFact ? [.listed(.keyFacts)] : [])
        VStack(alignment: .leading, spacing: DS.Space.xl) {
            // The section's own note isn't drawn on its page, only in „Editează”: what it holds
            // that looks like a code is said in Date importante (`KeyFactsPocket`), or here first.
            if !CodeNotice.sectionNoteInKeyFacts {
                CodeNotice(place: .sectionNote(asset), toast: $toast)
            }
            if !layout.shown.contains(.listed(.upcoming)) { underUpcoming }
            ForEach(layout.shown, id: \.self) { pocket in
                PocketView(pocket: pocket, asset: asset, definition: definition, toast: $toast, error: $error, addsKeyFact: $addsKeyFact, add: add)
                    .transition(.opacity)
                if pocket == .listed(.upcoming) { underUpcoming }
            }
            PocketAdditionsMenu(additions: layout.additions, add: add)
        }
        // A pocket that comes to hold something takes its place with the page's spring.
        .dsAnimation(value: layout.shown)
        .dsSheet(isPresented: $isAddingDeadline) {
            NavigationStack {
                DeadlineForm(assetID: asset.id) { message in
                    isAddingDeadline = false
                    toast = DSToast(title: message, actionTitle: nil, action: nil)
                }
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { DSCancelButton() }
                }
            }
        }
        .dsSheet(isPresented: $isAddingPerson) {
            ProviderEditSheet(provider: nil, linkTo: asset)
        }
        .historyNoteSheet($noteRequest, toast: $toast)
        .photoFirstCapture(
            isPresented: $isChoosingPhoto,
            title: Text(verbatim: PocketWording.addDocument),
            assetID: asset.id
        ) { filed in
            toast = filed
        } onError: { message in
            toast = DSToast(title: LocalizedStringResource(stringLiteral: message), systemImage: "exclamationmark.triangle.fill",
                            tint: DSStatus.overdue.color, actionTitle: nil, feedback: .error)
        }
    }

    /// Opens what the addition adds, for this section, over the page.
    private func add(_ addition: PocketAddition) {
        switch addition {
        case .deadline:
            isAddingDeadline = true
        case .child(_, let templateKey):
            router.present(.addSection(AddSectionRequest(parentID: asset.id, templateKey: templateKey)))
        case .document:
            router.present(.addDocument(holderID: asset.id))
        case .personalDocument:
            router.present(.addPersonalDocument(holderID: asset.id))
        case .paper:
            isChoosingPhoto = true
        case .visit:
            router.present(.addVisit(asset.id))
        case .note:
            noteRequest = HistoryNoteRequest(newNoteOn: asset.id)
        case .person:
            isAddingPerson = true
        case .keyFact:
            addsKeyFact = true
        }
    }
}

/// One pocket of a section page.
struct PocketView: View {
    let pocket: PagePocket
    let asset: Asset
    let definition: TemplateDefinition
    @Binding var toast: DSToast?
    @Binding var error: UserFacingError?
    @Binding var addsKeyFact: Bool
    let add: (PocketAddition) -> Void

    var body: some View {
        // The one place a pocket's empty line is read: the pocket's own words, Istoric's and
        // Oameni's in the words of the category's visits (`PagePocket.emptyLine`).
        let empty = pocket.emptyLine(in: definition)
        switch pocket {
        case .listed(.upcoming):
            UpcomingPocket(asset: asset, empty: empty, add: add)
        case .category, .listed(.tenants), .listed(.products), .listed(.subscriptions), .listed(.plants):
            ChildrenPocket(asset: asset, pocket: pocket, empty: empty, add: add)
        case .listed(.documents):
            DocumentsPocket(asset: asset, empty: empty, add: add)
        case .listed(.history):
            HistoryPocket(asset: asset, definition: definition, empty: empty, add: add)
        case .listed(.people):
            PeoplePocket(asset: asset, empty: empty, add: add)
        case .listed(.money):
            MoneyPocket(asset: asset, definition: definition, empty: empty)
        case .listed(.keyFacts):
            KeyFactsPocket(asset: asset, definition: definition, empty: empty, toast: $toast, error: $error, addsRow: $addsKeyFact)
        }
    }
}

/// On a document that has no picture yet: "Adaugă poza actului", front and
/// centre, as one card the whole of which is the action (a main button inside the
/// scrolling page would sit at the end of nothing). The photo goes through capture,
/// which fills in what it reads.
struct DocumentPhotoPrompt: View {
    let asset: Asset
    @Binding var toast: DSToast?

    @State private var isChoosingSource = false
    @State private var errorMessage: String?

    var body: some View {
        VStack(alignment: .leading, spacing: DS.Space.s) {
            DSActionCard(
                "Adaugă poza actului",
                subtitle: "Cu poza la îndemână nu mai cauți actul prin casă. Ce citesc din ea completez aici.",
                systemImage: "camera.fill"
            ) {
                errorMessage = nil
                isChoosingSource = true
            }
            if let errorMessage {
                DSNotice(.error, title: "Nu s-a deschis", message: LocalizedStringKey(errorMessage))
            }
        }
        .photoFirstCapture(
            isPresented: $isChoosingSource,
            title: Text("Adaugă poza actului", comment: "Title of the photo source choice for a document."),
            assetID: asset.id
        ) { filed in
            toast = filed
        } onError: { message in
            errorMessage = message
        }
    }
}

/// The asset's secret fields (an electronic identity card's PIN codes), masked.
/// Showing or copying one asks for Face ID every time, even with the section open.
struct SecretFieldsCard: View {
    let asset: Asset
    let definition: TemplateDefinition

    @Environment(BiometricVaultManager.self) private var vault

    var body: some View {
        let fields = SecretFields.fields(in: definition).filter { $0.applies(to: asset.values) }
        if !fields.isEmpty {
            DSPocketCard(String(localized: "Coduri PIN", comment: "Header of the secret codes on a document page.")) {
                ForEach(Array(fields.enumerated()), id: \.element.key) { index, field in
                    if index > 0 { DSRowSeparator() }
                    let sealed = asset.value(field.key)?.textValue
                    DSSecretValueRow(
                        title: Text(verbatim: field.label),
                        footnote: sealed == nil
                            ? Text("Îl poți scrie din Editează. Îl arăt doar după Face ID.", comment: "Footnote of an empty secret code row.")
                            : nil,
                        isSet: sealed != nil
                    ) {
                        guard let sealed else { return .notAuthenticated }
                        return await SecretReveal(vault: vault).open(
                            sealed,
                            reason: String(localized: "Arată \(field.label)", comment: "Face ID reason when showing a secret code.")
                        )
                    }
                }
            }
        }
    }
}
