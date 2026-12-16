import Foundation
import Testing
@testable import DosarCuSina

/// The example household (`ExampleHousehold.standard`), written to `shared/catalog/examples/` as
/// data, so the Android app loads the same household through its own actions and never keeps one
/// of its own (docs/ANDROID_PLAN.md, "How parity is kept", item 1), and beside it the store
/// screenshots' household (`ExampleHousehold.screenshots`), which Google Play's screenshots load on
/// Android. Two files, `household.json` and `screenshots.json`, which `shared/catalog/README.md`
/// describes: the loader's steps in order, each one key naming
/// its kind (`section`, `firm`, `record`, `pastCompletion`, `reading`) and holding it. The words in
/// it are the household's made-up names and values, data like the rest, not the app's copy.
///
/// Fresh or failing, as `CatalogExportTests` keeps the built-in catalog, and written by the same
/// switch (`CATALOG_WRITE=1`): a run that finds the file out of date leaves it made afresh in
/// `TEST_RUNNER_CATALOG_OUT`'s `examples/` folder.
@Suite("Example household export")
struct ExampleHouseholdExportTests {
    static var folder: URL { CatalogExportTests.folder.appending(path: "examples") }

    static let writtenBy = "ios/DosarCuSinaTests/ExampleHouseholdExportTests.swift"

    static let regenerate = """
    is out of date with the example household (ExampleHousehold.standard). Bring \
    shared/catalog/examples up to date: a failed run on GitHub keeps the file made afresh in its \
    test-results artifact, catalog/examples/ (copy it over), or TEST_RUNNER_CATALOG_WRITE=1 \
    ./tests/run_tests.sh (or run ExampleHouseholdExportTests in Xcode with CATALOG_WRITE=1 in the \
    scheme's environment); review the diff and commit it, then run the Android tests \
    (./gradlew :catalog:test :store:test in android/), which load the same household.
    """

    @Test("shared/catalog/examples is up to date with the example household")
    func householdIsUpToDate() throws {
        let files = try Self.files()
        let manager = FileManager.default
        if CatalogExportTests.writes { try manager.createDirectory(at: Self.folder, withIntermediateDirectories: true) }
        var outOfDate: [String] = []
        for (name, fresh) in files.sorted(by: { $0.key < $1.key }) {
            let url = Self.folder.appending(path: name)
            if CatalogExportTests.writes {
                try fresh.write(to: url, atomically: true, encoding: .utf8)
                continue
            }
            let committed = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
            if committed != fresh { outOfDate.append(name) }
        }
        // A file nothing writes any more goes, so Android never loads an old household.
        let present = (try? manager.contentsOfDirectory(atPath: Self.folder.path(percentEncoded: false))) ?? []
        for stale in present where stale.hasSuffix(".json") && files[stale] == nil {
            if CatalogExportTests.writes {
                try manager.removeItem(at: Self.folder.appending(path: stale))
            } else {
                Issue.record(Comment(rawValue: "\(stale) is written by nothing any more and " + Self.regenerate))
            }
        }
        if !outOfDate.isEmpty, let out = CatalogExportTests.outOfDateGoesTo?.appending(path: "examples") {
            try manager.createDirectory(at: out, withIntermediateDirectories: true)
            for (name, fresh) in files { try fresh.write(to: out.appending(path: name), atomically: true, encoding: .utf8) }
        }
        for name in outOfDate {
            Issue.record(Comment(rawValue: "shared/catalog/examples/\(name) " + Self.regenerate))
        }
    }

    @Test("Every step names a section, firm and deadline the household has made by then",
          arguments: [ExampleHousehold.standard, .screenshots])
    func theStepsHoldTogether(_ household: ExampleHousehold) {
        var sections: [String: String] = [:]
        var firms: Set<String> = []
        for step in household.steps {
            switch step {
            case .section(let section):
                #expect(BuiltInTemplates.definition(for: section.category) != nil, "\(section.ref)")
                #expect(section.parent.map { sections[$0] != nil } ?? true, "\(section.ref)'s parent comes first")
                #expect(sections[section.ref] == nil, "\(section.ref) is made once")
                sections[section.ref] = section.category
            case .firm(let firm):
                #expect(firm.linkedTo.allSatisfy { sections[$0] != nil }, "\(firm.ref)")
                firms.insert(firm.ref)
            case .record(let record):
                #expect(sections[record.section] != nil && record.firms.allSatisfy(firms.contains), "\(record.title)")
            case .pastCompletion(let completion):
                let blueprints = sections[completion.section].flatMap(BuiltInTemplates.definition(for:))?.blueprints ?? []
                #expect(blueprints.contains { $0.key == completion.deadline }, "\(completion.deadline)")
            case .reading(let reading):
                #expect(sections[reading.section] != nil, "\(reading.kind)")
            }
        }
    }

    /// Every day of a leap year as the day the household loads: the 29th of February and the end of
    /// every month among them.
    static let runDays: [CalendarDay] = {
        let first = CalendarDay(validYear: 2028, month: 1, day: 1)!
        return (0..<366).map { first.adding(days: $0, calendar: .dosar) }
    }()

    @Test("Every deadline of the household looks the same whatever day it loads",
          arguments: [ExampleHousehold.standard, .screenshots])
    func everyDeadlineLooksAsItSays(_ household: ExampleHousehold) throws {
        let calendar = Calendar.dosar
        for case .section(let section) in household.steps {
            let definition = try #require(BuiltInTemplates.definition(for: section.category), "\(section.ref)")
            #expect(section.firstDue.keys.allSatisfy { key in definition.blueprints.contains { $0.key == key } },
                    "\(section.ref) declares only its category's deadlines")
            var undeclared: [String: Set<AttentionUrgency>] = [:]
            for today in Self.runDays {
                var values = FieldValues()
                for (key, value) in section.values { values[key] = value.value(on: today, calendar: calendar) }
                values = values.applyingRules(of: definition, previous: nil, calendar: calendar)
                for blueprint in definition.blueprints where blueprint.appliesWhen?.isMet(by: values) ?? true {
                    let timing = ExampleHousehold.Due.Timing(of: blueprint, values: values, calendar: calendar)
                    let rule = timing.rule
                    if let due = section.firstDue[blueprint.key] {
                        // A declared look: its day is worked out from the deadline's own rule, on a day it may fall on.
                        let day = try #require(due.day(from: today, timing: timing, calendar: calendar),
                                               "\(section.ref) \(blueprint.key) never looks \(due.looks)")
                        #expect(timing.fallsOn(day), "\(section.ref) \(blueprint.key) loaded on \(today) falls on \(day)")
                        let looks = rule(day).urgency(of: day, today: today, calendar: calendar)
                        #expect(looks == due.looks, "\(section.ref) \(blueprint.key) loaded on \(today): \(looks)")
                    } else if blueprint.isSuggested,
                              let day = RecurrenceEngine.firstDue(for: blueprint, values: values, today: today, calendar: calendar) {
                        // One its section's values date (an expiry, a contract's end): the same look all year.
                        undeclared[blueprint.key, default: []].insert(rule(day).urgency(of: day, today: today, calendar: calendar))
                    }
                }
            }
            for (key, looks) in undeclared {
                #expect(looks.count == 1, "\(section.ref) \(key) looks \(looks.map(\.rawValue).sorted()) by the day it loads")
            }
        }
    }

    // MARK: The file

    static func files() throws -> [String: String] {
        [
            "household.json": try CatalogExportTests.render(File(steps: ExampleHousehold.standard.steps, writtenBy: writtenBy)),
            "screenshots.json": try CatalogExportTests.render(
                File(steps: ExampleHousehold.screenshots.steps, trip: .screenshots, writtenBy: writtenBy)
            ),
        ]
    }

    /// The household's steps, the screenshots' trip (none for the examples), and the test that
    /// writes them.
    struct File: Encodable {
        let steps: [ExampleHousehold.Step]
        var trip: ScreenshotTrip?
        let writtenBy: String
    }
}
