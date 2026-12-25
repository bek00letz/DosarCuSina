import CryptoKit
import Foundation
import SwiftData
import Testing
@testable import DosarCuSina

/// The codes (a PIN, a secret row) in a backup: inside a password the code itself, in a copy kept on
/// the phone sealed, in a plain backup none; on the way in, with its record, never clearing one.
@MainActor
@Suite("Codes in backups")
struct CodesInBackupsTests {
    static let password = "parola-exemplu"
    /// Another placeholder code, told apart from `BackupHousehold.pin`.
    static let otherCode = "00000"

    /// The household with a secret row on the person beside the card's PIN, both `BackupHousehold.pin`,
    /// and a service that opens and seals with its key.
    private func household() throws -> (BackupHousehold, DossierArchiveService) {
        let household = try BackupHousehold()
        try household.actions.setCustomFacts(household.person, [
            CustomFact(label: "Cod alarmă", value: BackupHousehold.pin, isSecret: true),
            CustomFact(label: "Număr contract apă", value: "123"),
        ])
        var service = household.service
        service.sealer = household.sealer
        return (household, service)
    }

    /// An empty binder on another phone, with a key of its own.
    private func otherPhone(sealer: SecretSealer = .ephemeral()) throws -> (ModelContainer, DossierArchiveService) {
        let container = try makeInMemoryContainer()
        try TemplateStore(context: ModelContext(container)).installBuiltIns()
        var service = DossierArchiveService(container: container, calendar: .bucharest)
        service.sealer = sealer
        return (container, service)
    }

    private func asset(_ id: UUID, in container: ModelContainer) throws -> Asset {
        try #require(try ModelContext(container).fetch(FetchDescriptor<Asset>(predicate: #Predicate { $0.id == id })).first)
    }

    private func pin(of card: Asset, _ sealer: SecretSealer) throws -> String {
        try sealer.open(try #require(card.value("document.pinAuthentication")?.textValue))
    }

    private func alarm(of person: Asset, _ sealer: SecretSealer) throws -> String {
        try sealer.open(try #require(person.customFacts.first { $0.isSecret }).value)
    }

    // MARK: Writing

    @Test func aBackupWithAPasswordCarriesEachCodeItself() throws {
        let (household, service) = try household()
        let data = try service.exportData(password: Self.password)
        let package = try DossierArchiveReader.read(data, password: Self.password)

        #expect(package.manifest.counts.secrets == 2)
        #expect(package.manifest.checksums[DossierV3.Path.secrets] != nil)
        let pin = try #require(package.secrets.first { $0.field == "document.pinAuthentication" })
        #expect(pin.asset == DossierV3.id(household.card.id))
        #expect(pin.value == BackupHousehold.pin && pin.sealed == nil)
        let row = try #require(package.secrets.first { $0.fact != nil })
        #expect(row.asset == DossierV3.id(household.person.id))
        #expect(row.fact?.label == "Cod alarmă" && row.fact?.value == "" && row.fact?.isSecret == true)
        #expect(row.value == BackupHousehold.pin)
        // The section's values and rows still hold none.
        let card = try #require(package.assets.first { $0.id == DossierV3.id(household.card.id) })
        #expect(card.values.value["document.pinAuthentication"] == nil)
        let person = try #require(package.assets.first { $0.id == DossierV3.id(household.person.id) })
        #expect(person.customFacts?.map(\.label) == ["Număr contract apă"])
    }

    @Test(arguments: [nil, BinderCodes.Carrying.opened(.ephemeral())])
    func aPlainBackupCarriesNone(asked: BinderCodes.Carrying?) throws {
        let (_, service) = try household()
        let data = try service.exportData(codes: asked)
        #expect(try DosarZipEngine.unpackArchive(data).allSatisfy { $0.path != DossierV3.Path.secrets })
        let package = try DossierArchiveReader.read(data)
        #expect(package.secrets.isEmpty)
        #expect(package.manifest.counts.secrets == nil)
        #expect(data.range(of: Data("Cod alarmă".utf8)) == nil)
    }

    @Test func aKeptCopyCarriesThemAsThePhoneKeepsThem() throws {
        let (household, service) = try household()
        let package = try DossierArchiveReader.read(try service.exportData(codes: .asKept))
        #expect(package.secrets.count == 2)
        for entry in package.secrets {
            #expect(entry.value == nil)
            #expect(try household.sealer.open(try #require(entry.sealed)) == BackupHousehold.pin)
        }
    }

    // MARK: Reading

    @Test func aBackupWithAPasswordBringsTheCodesToAnotherPhone() throws {
        let (household, service) = try household()
        let data = try service.exportData(password: Self.password)
        let otherKey = SecretSealer.ephemeral()
        let (target, other) = try otherPhone(sealer: otherKey)

        let result = try other.importArchive(data, password: Self.password, mode: .replace)

        #expect(result.codesNotBack == 0)
        #expect(try pin(of: try asset(household.card.id, in: target), otherKey) == BackupHousehold.pin, "Sealed with that phone's own key")
        let person = try asset(household.person.id, in: target)
        #expect(try alarm(of: person, otherKey) == BackupHousehold.pin)
        #expect(person.customFacts.count == 2)
        #expect(person.customFacts.first { $0.isSecret }?.isSensitive == true)
    }

    @Test func aKeptCopyBringsThemBackOnlyWhereTheyOpen() throws {
        let (household, service) = try household()
        let data = try service.exportData(codes: .asKept)

        let (home, here) = try otherPhone(sealer: household.sealer)
        #expect(try here.importArchive(data, mode: .replace).codesNotBack == 0)
        #expect(try pin(of: try asset(household.card.id, in: home), household.sealer) == BackupHousehold.pin)

        let (away, elsewhere) = try otherPhone()
        #expect(try elsewhere.importArchive(data, mode: .replace).codesNotBack == 2, "A key this phone doesn't have: counted, never kept")
        #expect(try asset(household.card.id, in: away).value("document.pinAuthentication") == nil)
        #expect(try asset(household.person.id, in: away).customFacts.allSatisfy { !$0.isSecret })
    }

    @Test func replacingEverythingTakesTheBackupsCode() throws {
        let (household, service) = try household()
        let package = try DossierArchiveReader.read(try service.exportData(password: Self.password), password: Self.password)
        try changeTheCode(of: household)

        let result = try service.importPackage(package, mode: .replace)

        #expect(result.codesNotBack == 0)
        #expect(try pin(of: try household.asset(household.card.id), household.sealer) == BackupHousehold.pin)
    }

    @Test(arguments: [true, false])
    func addingTakesTheNewerRecordsCode(backupIsNewer: Bool) throws {
        let (household, service) = try household()
        var package = try DossierArchiveReader.read(try service.exportData(password: Self.password), password: Self.password)
        try changeTheCode(of: household)
        let index = try #require(package.assets.firstIndex { $0.id == DossierV3.id(household.card.id) })
        package.assets[index].updatedAt = backupIsNewer ? Date() : noon("2026-01-01")

        try service.importPackage(package, mode: .merge)

        let code = try pin(of: try household.asset(household.card.id), household.sealer)
        #expect(code == (backupIsNewer ? BackupHousehold.pin : Self.otherCode))
    }

    @Test(arguments: [ArchiveImportMode.merge, .replace])
    func aBackupWithoutCodesNeverClearsOne(mode: ArchiveImportMode) throws {
        let (household, service) = try household()
        var package = try DossierArchiveReader.read(try service.exportData())
        for index in package.assets.indices { package.assets[index].updatedAt = Date() }

        try service.importPackage(package, mode: mode)

        #expect(try pin(of: try household.asset(household.card.id), household.sealer) == BackupHousehold.pin)
        #expect(try alarm(of: try household.asset(household.person.id), household.sealer) == BackupHousehold.pin)
    }

    /// What the phone keeps for the card's PIN before a backup is added over it, the backup's copy
    /// of the card staying the phone's.
    enum PhonePIN: String, CaseIterable, Sendable {
        /// A code this phone opens.
        case opens
        /// A code none of its keys opens, the card the same version as the backup's.
        case deadSameVersion
        /// The same, the phone's card changed since the backup.
        case deadNewer
        /// No code: cleared, perhaps on purpose.
        case none
    }

    @Test(arguments: PhonePIN.allCases)
    func addingOverACodeThatNoLongerOpens(phone: PhonePIN) throws {
        let (household, service) = try household()
        var package = try DossierArchiveReader.read(try service.exportData(password: Self.password), password: Self.password)
        // Saved straight to the store: no change time moves, so the card stays the backup's version.
        var values = household.card.values
        switch phone {
        case .opens: values["document.pinAuthentication"] = .text(try household.sealer.seal(Self.otherCode))
        case .deadSameVersion, .deadNewer: values["document.pinAuthentication"] = .text(try SecretSealer.ephemeral().seal(Self.otherCode))
        case .none: values["document.pinAuthentication"] = nil
        }
        let before = values["document.pinAuthentication"]
        household.card.valuesData = StoredJSON.encode(values)
        try household.context.save()
        if phone == .deadNewer {
            let index = try #require(package.assets.firstIndex { $0.id == DossierV3.id(household.card.id) })
            package.assets[index].updatedAt = noon("2026-01-01")
        }

        let result = try service.importPackage(package, mode: .merge)

        let card = try household.asset(household.card.id)
        switch phone {
        case .deadSameVersion:
            #expect(try pin(of: card, household.sealer) == BackupHousehold.pin, "The same version: the backup's code takes the dead one's place")
            #expect(result.codesNotBack == 0)
        case .deadNewer:
            #expect(card.value("document.pinAuthentication") == before, "The phone's newer card keeps its code")
            #expect(result.codesNotBack == 1, "and the person is told")
        case .opens, .none:
            #expect(card.value("document.pinAuthentication") == before)
            #expect(result.codesNotBack == 0)
        }
    }

    @Test func whatCantComeBackIsCountedAndThePhonesOwnStays() throws {
        let (household, service) = try household()
        var package = try DossierArchiveReader.read(try service.exportData(password: Self.password), password: Self.password)
        let card = DossierV3.id(household.card.id)
        package.secrets += [
            DossierV3.Secret(asset: DossierV3.id(UUID()), field: "document.pinAuthentication", value: Self.otherCode),
            DossierV3.Secret(asset: card, field: "document.number", value: Self.otherCode),
            DossierV3.Secret(asset: card, value: Self.otherCode),
            DossierV3.Secret(asset: card, field: "document.pinSigning", sealed: try SecretSealer.ephemeral().seal(Self.otherCode)),
        ]
        package.secretsNotRead = 1
        for index in package.assets.indices { package.assets[index].updatedAt = Date() }

        let result = try service.importPackage(package, mode: .merge)

        #expect(result.codesNotBack == 5)
        let restored = try household.asset(household.card.id)
        #expect(try pin(of: restored, household.sealer) == BackupHousehold.pin)
        #expect(restored.value("document.pinSigning") == nil)
        #expect(restored.value("document.number")?.textValue.map(SecretSealer.isSealed) != true)
        #expect(BackupWording.result(result).contains("5 coduri din copie nu au intrat în dosar"))
    }

    @Test func aCodeItselfOutsideAPasswordIsLeftOut() throws {
        let (household, service) = try household()
        let entries = [DossierV3.Secret(asset: DossierV3.id(household.card.id), field: "document.pinAuthentication", value: Self.otherCode)]
        let data = try Self.adding(DossierV3.Path.secrets, try JSONEncoder().encode(entries), to: try service.exportData())

        let package = try DossierArchiveReader.read(data)

        #expect(package.secrets.isEmpty)
        #expect(package.secretsNotRead == 1)
    }

    /// A reader from before `data/secrets.json` meets it as a listed data file it doesn't know: it
    /// checks it and brings in everything else.
    @Test func aListedFileTheReaderDoesntKnowLeavesTheRestWhole() throws {
        let (household, service) = try household()
        let plain = try service.exportData()
        let data = try Self.adding("data/from_a_later_version.json", Data(#"[{"asset":"x","value":"0000"}]"#.utf8), to: plain)
        let (target, other) = try otherPhone()

        try other.importArchive(data, mode: .replace)

        let expected = try DossierArchiveReader.read(plain).assets.count
        #expect(try ModelContext(target).fetch(FetchDescriptor<Asset>()).count == expected)
        #expect(try asset(household.card.id, in: target).name == household.card.name)
        #expect(try asset(household.person.id, in: target).customFacts.map(\.label) == ["Număr contract apă"])
    }

    /// The data files are written to the import's folder and read from there one at a time; the
    /// codes never are. Reading stops at the first file, which can't be read, so the folder still
    /// holds all that was written for the rest.
    @Test func theCodesAreNeverWrittenToTheImportsFolder() throws {
        let (_, service) = try household()
        let opened = try ArchiveEncryption.decrypt(try service.exportData(password: Self.password), password: Self.password)
        let files = try DosarZipEngine.unpackArchive(opened)
        let codes = try #require(files.first { $0.path == DossierV3.Path.secrets }).data
        let sections = try #require(files.first { $0.path == DossierV3.Path.assets }).data
        let broken = try Self.replacing(DossierV3.Path.templates, with: Data("[".utf8), in: opened)
        let protected = try ArchiveEncryption.encrypt(broken, password: Self.password)
        let folder = URL.temporaryDirectory.appending(path: "read-test-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }

        #expect(throws: ArchiveError.unreadableFile(DossierV3.Path.templates)) {
            try ArchiveFile.holding(protected) { try DossierArchiveReader.read(contentsOf: $0, password: Self.password, extractingTo: folder) }
        }

        let written = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).map { try Data(contentsOf: $0) }
        #expect(written.contains(sections), "The other data files were written, so the folder says what was")
        #expect(!written.contains(codes), "The codes' file was not")
    }

    // MARK: The backup screen

    @Test func replacingSaysHowManyCodesGo() {
        #expect(!BackupWording.replaceWarning(everyDevice: false).contains("cod"))
        #expect(BackupWording.replaceWarning(everyDevice: false, codesGoing: 1).hasSuffix("Un cod e într-o secțiune pe care copia nu o are; rămâne doar în copia păstrată acum."))
        #expect(BackupWording.replaceWarning(everyDevice: true, codesGoing: 3).hasSuffix("3 coduri sunt în secțiuni pe care copia nu le are; rămân doar în copia păstrată acum."))
    }

    @Test func faceIDIsAskedBeforeABackupCarriesCodesLockOrNot() async {
        let authenticator = FakeAuthenticator(.succeed)
        let vault = BiometricVaultManager(authenticator: authenticator, appLockEnabled: { false }, observesAppLifecycle: false)
        #expect(await vault.confirmWholeBinder(anySectionLocked: false, reason: "Copie") == .success)
        #expect(authenticator.prompts == 0)
        #expect(await vault.confirmWholeBinder(anySectionLocked: false, carriesCodes: true, reason: "Copie") == .success)
        #expect(authenticator.prompts == 1)
    }

    @Test func theBinderCountsItsCodes() throws {
        let (household, _) = try household()
        #expect(try BinderCodes.count(in: household.context) == 2)
        #expect(try BinderCodes.countBySection(in: household.context) == [household.card.id: 1, household.person.id: 1])
    }

    // MARK: Helpers

    /// The card's PIN changed on the phone to `otherCode`, sealed as the app keeps it.
    private func changeTheCode(of household: BackupHousehold) throws {
        var values = household.card.values
        values["document.pinAuthentication"] = .text(try household.sealer.seal(Self.otherCode))
        household.card.valuesData = StoredJSON.encode(values)
        try household.context.save()
    }

    /// `archive` with one more file, listed in its manifest's checksums.
    static func adding(_ path: String, _ contents: Data, to archive: Data) throws -> Data {
        try rewriting(archive, path, contents) { entries in entries.insert(DosarZipEngine.Entry(path: path, data: contents), at: 0) }
    }

    /// `archive` with the file at `path` holding `contents`, its checksum with it.
    static func replacing(_ path: String, with contents: Data, in archive: Data) throws -> Data {
        try rewriting(archive, path, contents) { entries in
            let index = try #require(entries.firstIndex { $0.path == path })
            entries[index] = DosarZipEngine.Entry(path: path, data: contents)
        }
    }

    /// `archive` with its files changed by `change`, and `contents`' checksum listed for `path`.
    private static func rewriting(_ archive: Data, _ path: String, _ contents: Data, _ change: (inout [DosarZipEngine.Entry]) throws -> Void) throws -> Data {
        var entries = try DosarZipEngine.unpackArchive(archive)
        let index = try #require(entries.firstIndex { $0.path == DossierV3.Path.manifest })
        var manifest = try #require(try JSONSerialization.jsonObject(with: entries[index].data) as? [String: Any])
        var checksums = try #require(manifest["checksums"] as? [String: String])
        checksums[path] = SHA256.hash(data: contents).map { String(format: "%02x", $0) }.joined()
        manifest["checksums"] = checksums
        entries[index] = DosarZipEngine.Entry(path: DossierV3.Path.manifest, data: try JSONSerialization.data(withJSONObject: manifest))
        try change(&entries)
        return try DosarZipEngine.createArchive(entries: entries)
    }
}
