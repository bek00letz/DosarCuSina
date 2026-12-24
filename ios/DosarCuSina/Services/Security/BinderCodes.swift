import Foundation
import SwiftData

/// The codes a section keeps, as one list: its secret fields' sealed values and its secret rows
/// under Date importante (`SecretFields`). What a backup with a password carries, what a copy kept
/// on the phone carries, and what the backup screen counts, all read here.
enum BinderCodes {
    /// One code of a section, as the phone keeps it.
    struct Code: Hashable, Sendable {
        /// A secret field's key, or nil for a row.
        var field: String?
        /// The row, its value left out, or nil for a field.
        var fact: CustomFact?
        /// The code, sealed (`SecretSealer`).
        var sealed: String
    }

    /// How a backup carries the codes (`DossierV3.Secret`).
    enum Carrying: Sendable {
        /// Left out: a backup without a password.
        case leftOut
        /// Opened, the code itself: a backup with a password, which seals the whole archive. A code
        /// this phone can't open (another device's key hasn't come yet) goes as it is kept.
        case opened(SecretSealer)
        /// As the phone keeps it: a copy kept on the phone (`KeptCopies`), which never leaves it.
        case asKept
    }

    /// The codes `asset` keeps: each sealed value it reads, and each secret row with a code.
    static func of(_ asset: Asset) -> [Code] {
        var codes: [Code] = []
        for (key, value) in SecretFields.sealedValues(in: asset.values).storage.sorted(by: { $0.key < $1.key }) {
            guard case .text(let sealed) = value, SecretSealer.isSealed(sealed) else { continue }
            codes.append(Code(field: key, sealed: sealed))
        }
        for fact in SecretFields.secretFacts(of: asset.keptFacts).items where SecretSealer.isSealed(fact.value) {
            var row = fact
            row.value = ""
            codes.append(Code(fact: row, sealed: fact.value))
        }
        return codes
    }

    /// How many codes each section keeps, for the sections that keep any.
    static func countBySection(in context: ModelContext) throws -> [UUID: Int] {
        var counts: [UUID: Int] = [:]
        for asset in try context.fetch(FetchDescriptor<Asset>()) {
            let count = of(asset).count
            if count > 0 { counts[asset.id, default: 0] += count }
        }
        return counts
    }

    /// How many codes the binder keeps.
    static func count(in context: ModelContext) throws -> Int {
        try countBySection(in: context).values.reduce(0, +)
    }

    /// The archive's entries for `asset`'s codes, carried as `carrying` says.
    static func entries(of asset: Asset, carrying: Carrying) -> [DossierV3.Secret] {
        let id = DossierV3.id(asset.id)
        return of(asset).compactMap { code in
            var entry = DossierV3.Secret(asset: id, field: code.field, fact: code.fact)
            switch carrying {
            case .leftOut:
                return nil
            case .asKept:
                entry.sealed = code.sealed
            case .opened(let sealer):
                if let plain = try? sealer.open(code.sealed) { entry.value = plain } else { entry.sealed = code.sealed }
            }
            return entry
        }
    }
}
