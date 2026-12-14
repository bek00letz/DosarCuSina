import Foundation
import Testing
@testable import DosarCuSina

/// The pages Settings › Despre opens, and the App Store links to, are the ones in the list both apps
/// share (`shared/public-pages.json`), on atelierul.de. The old GitHub Pages addresses (`site/`,
/// published by `.github/workflows/pages.yml`) each send a person on to the same page there, so
/// versions already installed still land on the right one.
@Suite("Public pages")
struct PublicPagesTests {
    /// The repository, from this file: `ios/DosarCuSinaTests/PublicPagesTests.swift`.
    static var repository: URL {
        URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    }

    static var siteFolder: URL { repository.appending(path: "site", directoryHint: .isDirectory) }

    /// Where `.github/workflows/pages.yml` publishes `site/`, the address versions before the move link to.
    static let oldSite = URL(string: "https://bek00letz.github.io/DosarCuSina/")!

    /// Each page the old site had, and the page of the shared list it now sends a person to.
    static let moved: [(file: String, page: String, language: String)] = [
        ("index.html", "home", "ro"),
        ("404.html", "home", "ro"),
        ("confidentialitate/index.html", "privacyPolicy", "ro"),
        ("ajutor/index.html", "help", "ro"),
        ("en/index.html", "home", "en"),
        ("en/privacy/index.html", "privacyPolicy", "en"),
        ("en/help/index.html", "help", "en"),
    ]

    /// The shared list both apps link from, `shared/public-pages.json`.
    static func sharedList() throws -> [String: Any] {
        let data = try Data(contentsOf: repository.appending(path: "shared/public-pages.json"))
        return try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    static func shared(_ page: String, _ language: String = "ro") throws -> URL {
        let entry = try #require(try sharedList()[page] as? [String: String], "public-pages.json has no \(page)")
        return try #require(entry[language].flatMap(URL.init(string:)), "public-pages.json has no \(page).\(language)")
    }

    /// The app speaks Romanian, so it opens the Romanian pages; each links to its English version.
    @Test func theAppOpensTheSharedListsRomanianPages() throws {
        #expect(PublicPages.privacyPolicy == (try Self.shared("privacyPolicy")))
        #expect(PublicPages.help == (try Self.shared("help")))
        #expect(PublicPages.reportForm == (try Self.shared("reportProblem")))
        #expect(PublicPages.supportEmail == (try Self.sharedList()["supportEmail"] as? String))
    }

    @Test(arguments: PublicPages.all)
    func everyPageIsOnTheSiteOverHTTPS(_ url: URL) {
        #expect(url.scheme == "https")
        #expect(url.host() == "atelierul.de")
        #expect(url.path().hasSuffix("/"), "the site's addresses end in a slash; without it, a redirect first")
    }

    /// A report carries the version and the phone, under the names the form reads, and nothing else.
    @Test func aReportFillsInTheVersionAndThePhone() throws {
        let build = BuildInfo(info: ["CFBundleShortVersionString": "1.0", "CFBundleVersion": "1186", "DosarCommit": "abc1234"])
        let device = DeviceDescription(model: "iPhone17,3", system: "iOS 26.1")
        let url = PublicPages.reportProblem(build: build, device: device)
        let parts = try #require(URLComponents(url: url, resolvingAgainstBaseURL: false))
        let report = try #require(try Self.sharedList()["reportProblem"] as? [String: String])

        #expect(url.absoluteString.hasPrefix(PublicPages.reportForm.absoluteString + "?"))
        #expect(parts.queryItems == [
            URLQueryItem(name: try #require(report["versionParameter"]), value: "1.0 (1186)"),
            URLQueryItem(name: try #require(report["deviceParameter"]), value: "iPhone17,3 · iOS 26.1"),
        ])
    }

    @Test func thePhoneIsDescribedByItsModelAndSystem() {
        let device = DeviceDescription.current
        #expect(!device.model.isEmpty)
        #expect(device.system.hasPrefix("iOS "))
    }

    /// The help page, in both languages, offers the support address as a contact that needs no
    /// account, the same one `PublicPages` keeps.
    @Test func bothHelpPagesOfferTheSupportAddress() throws {
        for page in ["help.ro.md", "help.en.md"] {
            let text = try String(contentsOf: Self.repository.appending(path: "docs/site/\(page)"), encoding: .utf8)
            #expect(text.contains("mailto:\(PublicPages.supportEmail)"), "\(page) links to the support address")
        }
    }

    @Test func theWorkflowStillPublishesTheOldAddresses() throws {
        let workflow = try String(contentsOf: Self.repository.appending(path: ".github/workflows/pages.yml"), encoding: .utf8)
        #expect(workflow.contains("path: site\n"))
    }

    /// Every page the old site had sends a person on, at once and for search engines too, to the
    /// page of the shared list it was, in its own language; and the folder holds nothing else.
    @Test func everyOldAddressSendsAPersonOnToItsPage() throws {
        let files = try FileManager.default.subpathsOfDirectory(atPath: Self.siteFolder.path(percentEncoded: false))
            .filter { !$0.hasPrefix(".") && $0.contains(".") }
        #expect(Set(files) == Set(Self.moved.map(\.file)), "site/ holds only the pages that moved")
        for (file, page, language) in Self.moved {
            let target = try Self.shared(page, language).absoluteString
            let html = try String(contentsOf: Self.siteFolder.appending(path: file), encoding: .utf8)
            #expect(html.contains(#"<html lang="\#(language)">"#), "\(file)")
            #expect(html.contains(#"<link rel="canonical" href="\#(target)">"#), "\(file)")
            #expect(html.contains(#"<meta http-equiv="refresh" content="0; url=\#(target)">"#), "\(file)")
            #expect(html.contains(#"location.replace("\#(target)""#), "\(file)")
            #expect(html.contains(#"<a href="\#(target)">"#), "\(file): a link for when neither runs")
        }
    }

    /// The addresses App Store Connect and installed versions used are all among the moved pages.
    @Test func theAddressesVersionsBeforeTheMoveOpenStillWork() {
        for old in ["confidentialitate/", "ajutor/", "en/privacy/", "en/help/"] {
            #expect(Self.moved.contains { $0.file == old + "index.html" }, "\(Self.oldSite)\(old)")
        }
    }
}
