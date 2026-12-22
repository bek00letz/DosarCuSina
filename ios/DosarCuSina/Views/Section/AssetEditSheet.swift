import SwiftUI
import SwiftData
import PhotosUI

/// Edits a section's name, photo and fields with the design-system controls.
/// "Salvează" saves and closes; swiping down with changes asks first, so a draft is
/// never lost by accident.
struct AssetEditSheet: View {
    let asset: Asset
    let definition: TemplateDefinition
    /// Says what the edit changed that the person didn't see in the form (a bill reminder
    /// paused by direct debit), as a toast on the page they return to.
    let announce: (DSToast) -> Void

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var values: FieldValues
    @State private var notes: String
    @State private var photoData: Data?
    @State private var photoItem: PhotosPickerItem?
    @State private var revealsValidation = DSValidationReveal()
    @State private var error: UserFacingError?
    @State private var readingQuestion: LowerReadingQuestion?
    @State private var savedCount = 0
    @State private var isMoving = false
    @State private var toast: DSToast?
    /// What was typed and not saved, kept on the phone until it is (`FormDraft`).
    @State private var draft: FormDraft

    private let originalPhoto: Data?
    /// What the form started from: saving writes only what changed from it, so a change made
    /// meanwhile on another device stays. A draft put back brings the start it was typed over.
    @State private var start: AssetActions.SectionEditStart

    init(asset: Asset, definition: TemplateDefinition, announce: @escaping (DSToast) -> Void = { _ in }) {
        self.asset = asset
        self.definition = definition
        self.announce = announce
        _name = State(initialValue: asset.name)
        _values = State(initialValue: asset.values)
        _notes = State(initialValue: asset.notes ?? "")
        _photoData = State(initialValue: asset.photoData)
        originalPhoto = asset.photoData
        _start = State(initialValue: AssetActions.SectionEditStart(asset))
        _draft = State(initialValue: FormDraft(FormDrafts.Key(.sectionEdit, asset.id)))
    }

    /// The form as a draft keeps it. Its photo isn't kept: a picture waits only in the form.
    private var draftValue: SectionEditDraft {
        SectionEditDraft(name: name, values: values, notes: notes, start: start)
    }

    private func putBack(_ kept: SectionEditDraft) {
        let back = kept.puttingBack(over: draftValue, definition: definition)
        name = back.name
        values = back.values
        notes = back.notes
        start = back.start
    }

    private var hasFieldChanges: Bool {
        trimmedName != start.name || values != start.values || notes != (start.notes ?? "")
    }

    private var hasChanges: Bool {
        hasFieldChanges || photoData != originalPhoto
    }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: DS.Space.xl) {
                    FormDraftNotice(draft)
                    VStack(alignment: .leading, spacing: DS.Space.m) {
                        DSTextField("Nume", text: $name, isRequired: true)
                        PhotoPickerRow(photoData: $photoData, item: $photoItem)
                        if AssetActions.canMove(asset) {
                            moveRow
                        }
                    }
                    SectionFieldsForm(asset: asset, definition: definition, values: $values)
                    VStack(alignment: .leading, spacing: DS.Space.m) {
                        DSSectionHeader("Note")
                        DSTextField("Note", text: $notes, kind: .longText, prompt: "Orice vrei să ții minte")
                    }
                }
                .padding(DS.Space.m)
                .dsReadableWidth()
            }
            .scrollDismissesKeyboard(.interactively)
            .background(DS.Palette.background)
            .dsRevealsValidation(revealsValidation)
            .navigationTitle(Text("Editează", comment: "Title of the edit sheet."))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { DSCancelButton() }
                ToolbarItem(placement: .confirmationAction) {
                    Button { save() } label: {
                        Text("Salvează", comment: "Saves what was typed in an editor and closes it.")
                    }
                    .keyboardShortcut(.return, modifiers: .command)
                }
            }
            .userErrorAlert($error)
            .sensoryFeedback(.success, trigger: savedCount)
            .dsSheet(isPresented: $isMoving) {
                MoveAssetSheet(asset: asset) { moved in
                    followName(from: moved.previousName)
                    let renamed = asset.name
                    toast = .undo(moved.toastTitle, receipt: moved.receipt) { followName(from: renamed) }
                }
            }
            .dsToast($toast)
        }
        .dsDiscardGuard(hasChanges: hasChanges)
        .formDraft(draft, value: draftValue, hasChanges: hasFieldChanges, kept: { $0.kept(definition: definition) }, apply: putBack)
        .readingPrompt($readingQuestion) { save(lowerReading: $0) }
    }

    /// Where it is filed, and "Mută la…".
    private var moveRow: some View {
        Button { isMoving = true } label: {
            DSListRow(
                title: Text("Mută la…", comment: "Menu item that files something under another parent."),
                subtitle: asset.parent.map { Text("Acum e la „\($0.name)”.", comment: "Where the item is filed now, in the move sheet.") },
                systemImage: "arrow.turn.up.right",
                showsChevron: true
            ) { EmptyView() }
        }
        .buttonStyle(.dsPressable)
    }

    /// A move that renamed the document carries the new name into the form, unless
    /// the person had already typed one of their own.
    private func followName(from previousName: String) {
        if name == previousName { name = asset.name }
    }

    private func save(lowerReading: LowerReadingAnswer? = nil) {
        guard hasChanges else { draft.finish(); dismiss(); return }
        guard !trimmedName.isEmpty, FieldValuesCheck.canSave(values, fields: definition.allFields) else {
            revealsValidation.reveal()
            return
        }
        do {
            let actions = AssetActions(context: context)
            // A lower counter is asked before the photo is written (`StepQuestion`).
            try actions.askFirst(updating: asset, to: values, startedFrom: start, lowerReading: lowerReading)
            // The photo and the fields are one change: both are kept, or neither.
            let outcome = try UnitOfWork.perform(in: context) { () -> AssetActions.EditOutcome? in
                if photoData != originalPhoto {
                    try actions.setPhoto(asset, photoData)
                }
                guard hasFieldChanges else { return nil }
                let note = notes.trimmingCharacters(in: .whitespacesAndNewlines)
                return try actions.update(asset, name: trimmedName, values: values, notes: note.isEmpty ? nil : note,
                                          startedFrom: start, lowerReading: lowerReading)
            }
            savedCount += 1
            draft.finish()
            if let bill = outcome?.billReminder {
                announce(.undo(bill.value.toastTitle, receipt: bill.receipt))
            }
            dismiss()
        } catch let question as LowerReadingQuestion {
            readingQuestion = question
        } catch {
            self.error = UserFacingError(error)
        }
    }
}

/// A category's fields, group by group, with the design system's field editors: what every
/// edit sheet (a section's, a document's) shows. Only the fields that apply to the values
/// typed so far appear (a document's variant on its type).
struct SectionFieldsForm: View {
    let asset: Asset
    let definition: TemplateDefinition
    @Binding var values: FieldValues

    var body: some View {
        ForEach(definition.sections) { section in
            let fields = section.fields.filter { $0.applies(to: values) }
            if !fields.isEmpty {
                VStack(alignment: .leading, spacing: DS.Space.m) {
                    DSSectionHeader(verbatim: section.title)
                    ForEach(fields) { field in
                        FieldEditor(field: field, values: $values,
                                    urgencyRule: DateUrgency.rule(forField: field.key, values: values, definition: definition, asset: asset))
                    }
                }
            }
        }
    }
}

/// Picks a photo from the library (no permission needed) or removes it.
struct PhotoPickerRow: View {
    @Binding var photoData: Data?
    @Binding var item: PhotosPickerItem?

    /// The long edge a section's photo is kept at: it shows as a box and a hero, never full screen.
    nonisolated static let photoLongEdge = 1200

    /// A picked photo as it is kept: upright, at most `photoLongEdge`, as a JPEG.
    nonisolated static func keptPhoto(from data: Data) -> Data? {
        ImageScaling.decoded(data, maxLongEdge: photoLongEdge).flatMap { UIImage(cgImage: $0).jpegData(compressionQuality: 0.8) }
    }

    var body: some View {
        HStack(spacing: DS.Space.m) {
            if let photoData, let image = UIImage(data: photoData) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 64, height: 64)
                    .clipShape(.rect(cornerRadius: DS.Radius.control, style: .continuous))
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: DS.Space.xs) {
                let title = photoData == nil
                    ? Text("Alege o poză", comment: "Button that picks a photo for a section.")
                    : Text("Schimbă poza", comment: "Button that picks a photo for a section.")
                PhotosPicker(selection: $item, matching: .images) {
                    Label {
                        title
                    } icon: {
                        Image(systemName: "photo")
                    }
                    .frame(minHeight: 44)
                }
                if photoData != nil {
                    Button(role: .destructive) {
                        photoData = nil
                        item = nil
                    } label: {
                        Text("Scoate poza", comment: "Button that removes a section's photo.")
                            .frame(minHeight: 44)
                    }
                    .buttonStyle(.borderless)
                }
            }
            Spacer(minLength: 0)
        }
        .onChange(of: item) { _, newItem in
            guard let newItem else { return }
            Task { @MainActor in
                guard let data = try? await newItem.loadTransferable(type: Data.self),
                      let small = await Task.detached(priority: .userInitiated, operation: { PhotoPickerRow.keptPhoto(from: data) }).value
                else { return }
                photoData = small
            }
        }
    }
}
