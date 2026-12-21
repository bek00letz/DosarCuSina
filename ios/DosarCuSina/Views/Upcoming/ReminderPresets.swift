import Foundation

/// The simple choices on "Când te anunț", and how lead days read in plain words.
///
/// Lead days are the obligation's own (`ReminderProfile.leadDays`); presets are
/// only a friendlier way to pick them. A profile from a blueprint may hold
/// other values (a passport's 90 days): those show as their own rows, worded
/// the same way, so nothing the engine knows is hidden.
enum ReminderPreset: Int, CaseIterable, Identifiable, Sendable {
    case dueDay = 0
    case oneDay = 1
    case oneWeek = 7
    case twoWeeks = 14
    case oneMonth = 30
    case twoMonths = 60

    var id: Int { rawValue }
    var days: Int { rawValue }

    /// The rows offered, largest lead first, with any other values the profile holds.
    static func rows(for leadDays: [Int]) -> [Int] {
        Array(Set(allCases.map(\.days) + leadDays)).sorted(by: >)
    }

    /// Lead days with `days` switched on or off, kept in the engine's order (largest first).
    static func toggling(_ days: Int, in leadDays: [Int]) -> [Int] {
        var set = Set(leadDays)
        if set.contains(days) { set.remove(days) } else { set.insert(days) }
        return set.sorted(by: >)
    }
}

enum ReminderWording {
    /// A lead in words: "o zi", "7 zile", "o lună", "6 luni", "un an". The one wording
    /// for leads (`DurationWording.lead`), so the reminder that fires reads the same.
    static func phrase(days: Int) -> String {
        DurationWording.lead(days: days)
    }

    /// The day a profile's leads count back from, as the person reads it: the due day, for a
    /// document with a travel cut-off (a passport) the last day it is good for travel, and for a
    /// deadline known only by its month (a first-aid kit) the month's first day.
    enum Anchor: Sendable {
        case dueDay
        case travelCutoff
        case monthStart

        init(_ profile: ReminderProfile) {
            if profile.hasTravelCutoff {
                self = .travelCutoff
            } else {
                self = profile.duePrecision == .month ? .monthStart : .dueDay
            }
        }
    }

    /// The row title for one lead: "În ziua termenului", "Cu 7 zile înainte", and for a
    /// passport "În ultima zi bună de călătorit".
    static func rowTitle(days: Int, from anchor: Anchor) -> String {
        guard days == 0 else {
            return String(localized: "Cu \(phrase(days: days)) înainte", comment: "Reminder choice: this long before the due day")
        }
        switch anchor {
        case .dueDay: return String(localized: "În ziua termenului", comment: "Reminder choice: on the due day")
        case .travelCutoff: return String(localized: "În ultima zi bună de călătorit", comment: "Reminder choice: on the last day a passport is good for travel")
        case .monthStart: return String(localized: "În prima zi a lunii", comment: "Reminder choice: on the first day of the month a deadline known only by its month falls in (a first-aid kit)")
        }
    }

    /// "Te anunț cu o lună și cu 7 zile înainte și în ziua termenului." For a passport:
    /// "Te anunț cu 3 luni înainte de ultima zi bună de călătorit și în ziua aceea."
    static func sentence(_ profile: ReminderProfile) -> String {
        guard let when = whenPhrase(profile) else {
            return String(localized: "Nu te anunț dinainte.", comment: "Reminder sentence: no reminders chosen")
        }
        return String(localized: "Te anunț \(when).", comment: "Reminder sentence: when it reminds, e.g. „Te anunț cu o lună și cu 7 zile înainte și în ziua termenului.”")
    }

    /// What happens with a deadline whose day has already passed, in place of when it reminds:
    /// no reminder can come before it, and it shows as late in Urmează.
    static var alreadyLate: String {
        String(localized: "Data a trecut, așa că termenul apare de acum în Urmează.",
               comment: "Under a day already passed: the deadline is made late, and shows in Urmează as such, instead of reminders before it.")
    }

    /// "Bun de călătorit până pe 12 februarie 2031." for a document with a travel cut-off
    /// expiring on `day`; nil for every other document.
    static func travelLine(expiring day: CalendarDay, profile: ReminderProfile, today: CalendarDay, calendar: Calendar = .dosar) -> String? {
        guard let cutoff = profile.urgencyRule.travelCutoff(before: day, calendar: calendar) else { return nil }
        let date = DueWording.date(cutoff, today: today)
        return cutoff < today
            ? String(localized: "A fost bun de călătorit până pe \(date).", comment: "A passport's last day good for travel, six months before it expires, already passed")
            : String(localized: "Bun de călătorit până pe \(date).", comment: "A passport's last day good for travel, six months before it expires")
    }

    /// "Expiră pe 12 august 2031. Te anunț cu 3 luni și cu o lună înainte." The line
    /// under an expiry date, shown before saving so the reminder is never a surprise. A
    /// passport's says when it stops being good for travel too. A document whose validity
    /// follows its issue by a rule (`validityMonths`: a cazier judiciar) says so instead of
    /// "Expiră pe".
    static func expiryLine(_ day: CalendarDay, profile: ReminderProfile, today: CalendarDay, validityMonths: Int? = nil,
                           calendar: Calendar = .dosar) -> String {
        let passed = day < today
        let opening: String
        if let validityMonths {
            opening = validityOpening(day, months: validityMonths, today: today)
        } else if profile.duePrecision == .month {
            // Known only by its month (a first-aid kit): „Expiră în mai 2028.”
            let month = DueWording.date(DueDate(day, precision: .month), today: today)
            opening = passed
                ? String(localized: "A expirat în \(month).", comment: "Under an expiry month already passed, such as „aprilie 2026”.")
                : String(localized: "Expiră în \(month).", comment: "Under an expiry known only by its month, such as „mai 2028”.")
        } else {
            let date = DueWording.date(day, today: today)
            opening = passed ? String(localized: "A expirat pe \(date).", comment: "Under an expiry date already passed.") : String(localized: "Expiră pe \(date).")
        }
        return [opening, travelLine(expiring: day, profile: profile, today: today, calendar: calendar), passed ? alreadyLate : sentence(profile)]
            .compactMap { $0 }
            .joined(separator: " ")
    }

    /// "E valabil până pe 15 aprilie 2027, la 6 luni de la eliberare." A validity worked out
    /// from the issue date by the document's rule, not printed on it. The one wording, for
    /// "Scriu eu" and capture's review.
    static func validityOpening(_ day: CalendarDay, months: Int, today: CalendarDay) -> String {
        let date = DueWording.date(day, today: today)
        let after = CalendarCount.months(months)
        return day < today
            ? String(localized: "A fost valabil până pe \(date), la \(after) de la eliberare.",
                     comment: "Capture review: a document's validity worked out from its issue date, already passed, e.g. „la 6 luni de la eliberare”.")
            : String(localized: "E valabil până pe \(date), la \(after) de la eliberare.",
                     comment: "Capture review: a document's validity worked out from its issue date, e.g. „la 6 luni de la eliberare”.")
    }

    /// A deadline's reminder time as its row shows it: "Ora obișnuită (09:00)" for the general
    /// time from Settings (`nil`), "07:30" for one of its own.
    static func time(_ minuteOfDay: Int?, usual: Int, calendar: Calendar = .dosar) -> String {
        guard let minuteOfDay else {
            let usualTime = DosarFormat.time(minuteOfDay: usual, calendar: calendar)
            return String(localized: "Ora obișnuită (\(usualTime))", comment: "A deadline's reminder time: the general one from Settings, e.g. „Ora obișnuită (09:00)”.")
        }
        return DosarFormat.time(minuteOfDay: minuteOfDay, calendar: calendar)
    }

    /// Under a reminder time the clocks skip on one day of the next year: „Pe 28 martie, când
    /// se trece la ora de vară, îți amintesc la 04:00.” The time is the one that day's reminders
    /// come at (`ReminderClock.springForward`); nil when the time exists every day.
    static func springForward(_ minuteOfDay: Int, now: Date = Date(), calendar: Calendar = .dosar) -> String? {
        guard let skipped = ReminderClock.springForward(minuteOfDay: minuteOfDay, after: now, calendar: calendar) else { return nil }
        let day = DosarFormat.dayMonth(skipped.day)
        let time = DosarFormat.time(minuteOfDay: skipped.remindsAt, calendar: calendar)
        return String(localized: "Pe \(day), când se trece la ora de vară, îți amintesc la \(time).",
                      comment: "Under a reminder time the clocks skip on the morning summer time starts (03:30 when 03:00 becomes 04:00): the day, and the time its reminders come at instead.")
    }

    /// "Îți amintesc la 07:30." or "Îți amintesc la ora obișnuită, 09:00.": the time in a
    /// sentence, on the deadline's page and after it changes.
    static func atTime(_ minuteOfDay: Int?, usual: Int, calendar: Calendar = .dosar) -> String {
        guard let minuteOfDay else {
            let usualTime = DosarFormat.time(minuteOfDay: usual, calendar: calendar)
            return String(localized: "Îți amintesc la ora obișnuită, \(usualTime).", comment: "A deadline reminds at the general time from Settings, e.g. „Îți amintesc la ora obișnuită, 09:00.”")
        }
        let time = DosarFormat.time(minuteOfDay: minuteOfDay, calendar: calendar)
        return String(localized: "Îți amintesc la \(time).", comment: "A deadline reminds at a time of its own, e.g. „Îți amintesc la 07:30.”")
    }

    /// When it reminds and at what time, in words, without the full stop: „Îți amintesc cu o zi
    /// înainte, la 07:30”, „Îți amintesc cu o lună și cu 7 zile înainte și în ziua termenului, la
    /// ora obișnuită (09:00)”. For a passport the leads count from the last day good for travel.
    static func summary(_ profile: ReminderProfile, minuteOfDay: Int?, usual: Int, calendar: Calendar = .dosar) -> String {
        guard let when = whenPhrase(profile) else {
            return String(localized: "Nu te anunț dinainte", comment: "A deadline's schedule line: no reminders chosen.")
        }
        guard let minuteOfDay else {
            let usualTime = DosarFormat.time(minuteOfDay: usual, calendar: calendar)
            return String(localized: "Îți amintesc \(when), la ora obișnuită (\(usualTime))",
                          comment: "A deadline's schedule line: when it reminds, at the general time, e.g. „Îți amintesc cu o zi înainte, la ora obișnuită (09:00)”.")
        }
        let time = DosarFormat.time(minuteOfDay: minuteOfDay, calendar: calendar)
        return String(localized: "Îți amintesc \(when), la \(time)",
                      comment: "A deadline's schedule line: when it reminds, at its own time, e.g. „Îți amintesc cu o zi înainte, la 07:30”.")
    }

    /// How a deadline repeats and when it reminds, in one line, as its page says it: „La fiecare
    /// 3 zile, de la data la care l-ai făcut · Îți amintesc cu o zi înainte, la 07:30”. `profile`
    /// is the cycle's (`Obligation.cycleReminders`), what it actually sends.
    static func schedule(rule: RecurrenceRule, profile: ReminderProfile, minuteOfDay: Int?, usual: Int, calendar: Calendar = .dosar) -> String {
        "\(RepeatWording.phrase(rule)) · \(summary(profile, minuteOfDay: minuteOfDay, usual: usual, calendar: calendar))"
    }

    /// The leads in words, in the middle of a sentence: „cu o zi înainte”, „în ziua termenului”,
    /// „cu 3 luni înainte de ultima zi bună de călătorit și în ziua aceea”; nil for none.
    private static func whenPhrase(_ profile: ReminderProfile) -> String? {
        let before = profile.leadDays.filter { $0 > 0 }.sorted(by: >).map { String(localized: "cu \(phrase(days: $0))", comment: "Part of the reminder sentence") }
        let onTheDay = profile.leadDays.contains(0)
        let anchor = Anchor(profile)
        guard !before.isEmpty else {
            guard onTheDay else { return nil }
            switch anchor {
            case .dueDay: return String(localized: "în ziua termenului", comment: "Part of a deadline's schedule line: it reminds on the due day.")
            case .travelCutoff: return String(localized: "în ultima zi bună de călătorit", comment: "Part of a deadline's schedule line: on the last day a passport is good for travel.")
            case .monthStart: return String(localized: "în prima zi a lunii", comment: "Part of a deadline's schedule line: on the first day of the month a deadline known only by its month falls in.")
            }
        }
        let list = before.formatted(.list(type: .and).locale(.dosarDefault))
        switch anchor {
        case .dueDay:
            return onTheDay
                ? String(localized: "\(list) înainte și în ziua termenului", comment: "Part of a deadline's schedule line: leads before, and on the day.")
                : String(localized: "\(list) înainte", comment: "Part of a deadline's schedule line: leads before the due day.")
        case .travelCutoff:
            return onTheDay
                ? String(localized: "\(list) înainte de ultima zi bună de călătorit și în ziua aceea", comment: "Part of a deadline's schedule line for a passport: leads before its last day good for travel, and on that day.")
                : String(localized: "\(list) înainte de ultima zi bună de călătorit", comment: "Part of a deadline's schedule line for a passport: leads before its last day good for travel.")
        case .monthStart:
            return onTheDay
                ? String(localized: "\(list) înainte de începutul lunii și în prima ei zi", comment: "Part of a deadline's schedule line for a deadline known only by its month (a first-aid kit): leads before its month starts, and on its first day.")
                : String(localized: "\(list) înainte de începutul lunii", comment: "Part of a deadline's schedule line for a deadline known only by its month: leads before its month starts.")
        }
    }

    /// The follow-up line under the sentence, when it is on.
    static let followUp = String(localized: "Dacă nu e rezolvat, îți mai amintesc o dată a doua zi după termen.", comment: "Reminder sentence: follow-up after the due date")
}
