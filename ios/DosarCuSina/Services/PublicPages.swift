import Foundation

/// The app's public pages on atelierul.de: the privacy policy, help, and the form for reporting a
/// problem. Settings › Despre opens them, and App Store Connect is given the same policy and help.
/// The list both apps link from is `shared/public-pages.json`; `PublicPagesTests` checks these
/// against it. The pages' text is in `docs/site/`, which the site reads.
enum PublicPages {
    /// „Politica de confidențialitate”, in Romanian (its English version is linked from it).
    static let privacyPolicy = URL(string: "https://atelierul.de/apps/dosarcusina/confidentialitate/")!

    /// „Ajutor”: what the app is, how to ask for help and how to report a problem.
    static let help = URL(string: "https://atelierul.de/apps/dosarcusina/ajutor/")!

    /// The form for reporting a problem, without the app's details: `reportProblem(build:device:)`
    /// adds them.
    static let reportForm = URL(string: "https://atelierul.de/apps/dosarcusina/scrie/")!

    /// Every page the app or the App Store links to.
    static let all = [privacyPolicy, help, reportForm]

    /// The support address, a contact that needs no account: the owner's chosen public one,
    /// written on the help page in both languages (`PublicPagesTests` checks they agree).
    static let supportEmail = "ar6development@gmail.com"

    /// The form, with the version and the phone filled in, so a report says which build and which
    /// phone without the person looking them up. Only these two go: nothing from the binder.
    static func reportProblem(build: BuildInfo = .current, device: DeviceDescription = .current) -> URL {
        reportForm.appending(queryItems: [
            URLQueryItem(name: ReportParameter.version, value: "\(build.version) (\(build.build))"),
            URLQueryItem(name: ReportParameter.device, value: device.summary),
        ])
    }

    /// The names the form reads its details from.
    enum ReportParameter {
        static let version = "v"
        static let device = "d"
    }
}

/// Which phone and system the app runs on, as a report needs them: „iPhone17,3 · iOS 26.1”. The
/// model is the hardware identifier, not the phone's name, which the person may have set to theirs.
struct DeviceDescription: Equatable, Sendable {
    let model: String
    let system: String

    var summary: String { "\(model) · \(system)" }

    static var current: DeviceDescription {
        let version = ProcessInfo.processInfo.operatingSystemVersion
        let patch = version.patchVersion == 0 ? "" : ".\(version.patchVersion)"
        return DeviceDescription(
            model: hardwareModel(),
            system: "iOS \(version.majorVersion).\(version.minorVersion)\(patch)"
        )
    }

    /// The hardware identifier; in the Simulator, the identifier of the phone it plays.
    private static func hardwareModel() -> String {
        if let simulated = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] {
            return simulated
        }
        var system = utsname()
        uname(&system)
        return withUnsafeBytes(of: &system.machine) { bytes in
            String(decoding: bytes.prefix(while: { $0 != 0 }), as: UTF8.self)
        }
    }
}
