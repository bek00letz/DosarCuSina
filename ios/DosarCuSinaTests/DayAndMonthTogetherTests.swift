import Foundation
import Testing
@testable import DosarCuSina

/// A date's day and month stay on one line: „8 ianuarie 2027” wrapped as „8 / ianuarie 2027” read
/// as a stray number. Every style the formatter writes with a day joins it to its month with a
/// space that doesn't break, on every day of a leap year and on a day only an older build kept;
/// search still finds the date typed with an ordinary space, and a line that loses a value keeps
/// the date joined.
@Suite("A day and its month stay together")
struct DayAndMonthTogetherTests {
    /// Every day of 2028, 29 February and each month's end among them, and days the calendar
    /// doesn't have that a backup may carry.
    static let days: [CalendarDay] = {
        let first = CalendarDay(year: 2028, month: 1, day: 1)
        return (0..<366).map { first.adding(days: $0, calendar: Calendar.dosar(in: .gmt)) }
            + [CalendarDay("2026-02-30"), CalendarDay("2026-04-31")]
    }()

    /// The styles that write a day, from a due day and from a moment.
    static var styles: [(name: String, day: (CalendarDay) -> String, moment: (Date, Calendar) -> String)] { [
        ("day", { DosarFormat.day($0) }, { DosarFormat.day($0, calendar: $1) }),
        ("longDay", { DosarFormat.longDay($0) }, { DosarFormat.longDay($0, calendar: $1) }),
        ("dayMonth", { DosarFormat.dayMonth($0) }, { DosarFormat.dayMonth($0, calendar: $1) }),
    ] }

    @Test("Every style with a day joins it to its month with a space that doesn't break")
    func everyStyleJoinsDayAndMonth() {
        let calendar = Calendar.dosar(in: .gmt)
        for style in Self.styles {
            for day in Self.days {
                #expect(Self.joinsDayAndMonth(style.day(day), day: day.day), "\(style.name) \(day.isoString)")
                guard day.isOnCalendar else { continue }
                let moment = day.noonDate(in: calendar)
                #expect(Self.joinsDayAndMonth(style.moment(moment, calendar), day: day.day), "\(style.name) at noon \(day.isoString)")
            }
        }
    }

    @Test("The month and the year may still part, and the styles without a day stay as they were")
    func onlyTheDayIsJoined() {
        let day = CalendarDay(year: 2027, month: 1, day: 8)
        #expect(DosarFormat.longDay(day) == "8\u{00A0}ianuarie 2027")
        #expect(DosarFormat.day(day) == "8\u{00A0}ian. 2027")
        #expect(DosarFormat.dayMonth(day) == "8\u{00A0}ianuarie")
        #expect(DosarFormat.monthYear(day) == "ianuarie 2027")
        #expect(DosarFormat.numericDay(day.noonDate(in: .dosar)) == "8.01.2027")
    }

    @Test("Search finds a date typed with an ordinary space")
    func searchFindsTheDateTypedPlainly() {
        let written = "RCA · \(DosarFormat.longDay(CalendarDay(year: 2027, month: 1, day: 8)))"
        let index = SearchIndex([
            SearchDocument(id: "rca", kind: .obligation, title: "RCA", subtitle: written, route: .home,
                           fields: [SearchField(written, weight: SearchField.Weight.title)]),
        ])
        #expect(RomanianText.fold(written) == RomanianText.fold("RCA · 8 ianuarie 2027"))
        #expect(index.search("8 ianuarie").map(\.id) == ["rca"])
    }

    @Test("A line that loses a value keeps its date joined")
    func aLineThatLosesAValueKeepsTheDateJoined() {
        let date = DosarFormat.longDay(CalendarDay(year: 2027, month: 1, day: 8))
        let line = "Pașaport 1800101990006 · \(date)"
        #expect(SearchPrivacy.shown(line) == "Pașaport · \(date)")
        #expect(SearchPrivacy.outsideText(line) == "Pașaport · \(date)")
    }

    /// Whether `text` starts with the day's number joined to a month's name by a space that
    /// doesn't break, with no space that breaks before the month.
    private static func joinsDayAndMonth(_ text: String, day: Int) -> Bool {
        let number = String(day)
        guard text.hasPrefix(number) else { return false }
        let rest = text.dropFirst(number.count)
        return rest.first == DosarFormat.dayAndMonth && rest.dropFirst().first?.isLetter == true
    }
}
