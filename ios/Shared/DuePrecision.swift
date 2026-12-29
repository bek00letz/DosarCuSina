import Foundation

/// How exactly a deadline's day is known: the day itself, or only its month and year (a car's
/// first-aid kit and extinguisher print „EXP 05/2028”). Declared by the kind of deadline, never
/// by a date (`ObligationBlueprint.duePrecision`), and read wherever its day is picked, written
/// or reminded about: a month-only deadline is picked as a month and a year, stored as the
/// month's last day (good through it), written as „mai 2028”, reminds from the month's first day
/// and is late only once its last day has passed (`UrgencyRule.duePrecision`).
public enum DuePrecision: String, Hashable, Sendable, Codable, CaseIterable {
    /// A day: „7 noiembrie 2027”.
    case day
    /// A month and a year: „noiembrie 2027”.
    case month

    /// A stored value: an unknown one (from a newer build) reads as a day, which shows and
    /// reminds as before.
    public init(stored raw: String?) {
        self = raw.flatMap(DuePrecision.init(rawValue:)) ?? .day
    }

    /// The day a day picked with this precision is stored as: the month's last day for a month
    /// (`CalendarDay.lastDayOfMonth`), the day itself otherwise.
    public func stored(_ day: CalendarDay, calendar: Calendar = .dosar) -> CalendarDay {
        switch self {
        case .day: day
        case .month: day.lastDayOfMonth(calendar: calendar)
        }
    }

    /// The day reminders count back from, for a deadline due on `due`: the month's first day for
    /// a month, so its reminders come before the month starts and as it starts; the day itself
    /// otherwise. A day typed before the precision was declared stays as stored and reminds from
    /// its own month's first day, never later.
    public func reminderAnchor(for due: CalendarDay) -> CalendarDay {
        switch self {
        case .day: due
        case .month: due.firstDayOfMonth
        }
    }

    /// Whether a day picked with this precision is still ahead on `today`, for a deadline that goes
    /// on from it (a new kit's expiry): a day after today, or a month that isn't over yet, today's
    /// own included, through its last day.
    public func isAhead(_ day: CalendarDay, of today: CalendarDay) -> Bool {
        switch self {
        case .day: day > today
        case .month: (day.year, day.month) >= (today.year, today.month)
        }
    }

    /// Whether `old`, picked again with this precision as `new`, is the same choice: for a month,
    /// the same month and year. A picker that hands back the month already chosen leaves a day typed
    /// before as it was, never moved to the month's end.
    public func isSame(_ old: CalendarDay, as new: CalendarDay) -> Bool {
        switch self {
        case .day: old == new
        case .month: old.year == new.year && old.month == new.month
        }
    }
}

/// A deadline's due day with how exactly it is known: what every surface writes it from
/// (`DosarFormat`, `DueWording`), so a month-only one is never written as a day.
public struct DueDate: Hashable, Sendable {
    public var day: CalendarDay
    public var precision: DuePrecision

    public init(_ day: CalendarDay, precision: DuePrecision = .day) {
        self.day = day
        self.precision = precision
    }
}
