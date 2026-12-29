import SwiftUI

/// An optional date. Empty until the person adds one, and it can be cleared again.
struct DSDateField: View {
    let title: LocalizedStringKey
    @Binding var date: Date?
    var range: ClosedRange<Date>?
    /// A deadline known only by its month (`DuePrecision.month`) is picked as a month and a year.
    var precision: DuePrecision = .day
    var isRequired: Bool = false
    var footnote: LocalizedStringKey?
    var validator: ((Date) -> DSValidation)?

    @Environment(\.dsRevealsValidation) private var revealsValidation

    init(
        _ title: LocalizedStringKey,
        date: Binding<Date?>,
        in range: ClosedRange<Date>? = nil,
        precision: DuePrecision = .day,
        isRequired: Bool = false,
        footnote: LocalizedStringKey? = nil,
        validator: ((Date) -> DSValidation)? = nil
    ) {
        self.title = title
        self._date = date
        self.range = range
        self.precision = precision
        self.isRequired = isRequired
        self.footnote = footnote
        self.validator = validator
    }

    private var validation: DSValidation {
        guard let date else { return isRequired && revealsValidation ? .requiredMissing : .valid }
        return validator?(date) ?? .valid
    }

    var body: some View {
        DSFieldContainer(
            title: Text(title),
            isFocused: false,
            validation: validation,
            footnote: footnote.map { Text($0) }
        ) {
            DSDateInput(title: title, date: $date, range: range, precision: precision) { EmptyView() }
        }
        .dsValidationFeedback(validation)
    }
}

/// An expiry date that shows at a glance whether it's still valid. `urgencyRule` is
/// the rule of the deadline this date drives (from its reminders), so the badge here
/// says what Urmează and the section's page will say.
struct DSExpiryDateField: View {
    let title: LocalizedStringKey
    @Binding var date: Date?
    /// A deadline known only by its month (`DuePrecision.month`) is picked as a month and a year.
    var precision: DuePrecision = .day
    var urgencyRule: UrgencyRule = .noReminders
    var isRequired: Bool = false
    var footnote: LocalizedStringKey?
    /// What is wrong with the date picked, said under the field at once (a picker has no
    /// "leaving the field"); nil checks nothing.
    var validator: ((Date) -> DSValidation)?

    @Environment(\.dsRevealsValidation) private var revealsValidation
    @Environment(\.calendar) private var calendar

    init(
        _ title: LocalizedStringKey,
        date: Binding<Date?>,
        precision: DuePrecision = .day,
        urgencyRule: UrgencyRule = .noReminders,
        isRequired: Bool = false,
        footnote: LocalizedStringKey? = nil,
        validator: ((Date) -> DSValidation)? = nil
    ) {
        self.title = title
        self._date = date
        self.precision = precision
        self.urgencyRule = urgencyRule
        self.isRequired = isRequired
        self.footnote = footnote
        self.validator = validator
    }

    private var validation: DSValidation {
        guard let date else { return isRequired && revealsValidation ? .requiredMissing : .valid }
        return validator?(date) ?? .valid
    }

    var body: some View {
        DSFieldContainer(
            title: Text(title),
            isFocused: false,
            validation: validation,
            footnote: footnote.map { Text($0) }
        ) {
            DSDateInput(title: title, date: $date, range: nil, precision: precision) {
                if let date {
                    let today = CalendarDay(Date(), calendar: calendar)
                    let day = CalendarDay(date, calendar: calendar)
                    DSStatusBadge(
                        expiry: urgencyRule.urgency(of: day, today: today, calendar: calendar),
                        daysRemaining: today.days(to: day, calendar: calendar)
                    )
                    .transition(.opacity)
                }
            }
        }
        .dsValidationFeedback(validation)
    }
}

/// The inside of a date field: an "add" button when empty, otherwise a compact picker,
/// a trailing accessory (such as a status badge) and a clear button.
private struct DSDateInput<Accessory: View>: View {
    let title: LocalizedStringKey
    @Binding var date: Date?
    var range: ClosedRange<Date>?
    var precision: DuePrecision = .day
    @ViewBuilder var accessory: Accessory

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.calendar) private var calendar

    var body: some View {
        HStack(spacing: DS.Space.xs) {
            if let current = date {
                picker(selection: Binding(get: { current }, set: { date = $0 }))
                    .labelsHidden()
                    .accessibilityLabel(Text(title))
                Spacer(minLength: 0)
                accessory
                Button {
                    date = nil
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(DS.Palette.tertiaryLabel)
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(Text("Șterge data", comment: "Button that removes the date from a date field."))
            } else {
                Button {
                    let today = calendar.startOfDay(for: .now)
                    let start = range.map { min(max(today, $0.lowerBound), $0.upperBound) } ?? today
                    // A month starts as its last day, the day a month-only date is stored as.
                    date = precision.stored(CalendarDay(start, calendar: calendar), calendar: calendar).startDate(in: calendar)
                } label: {
                    Label {
                        Text("Adaugă data", comment: "Button in an empty date field.")
                    } icon: {
                        Image(systemName: "calendar.badge.plus")
                    }
                    .frame(maxWidth: .infinity, minHeight: DS.Control.minimumHitTarget, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.borderless)
                .accessibilityHint(Text(title))
            }
        }
        .animation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion), value: date == nil)
    }

    @ViewBuilder
    private func picker(selection: Binding<Date>) -> some View {
        if precision == .month {
            DSMonthYearPicker(title: title, day: Binding(
                get: { CalendarDay(selection.wrappedValue, calendar: calendar) },
                set: { selection.wrappedValue = $0.startDate(in: calendar) }
            ), limits: range.map { DSMonthYearPicker.Limits($0, calendar: calendar) })
        } else if let range {
            DatePicker(selection: selection, in: range, displayedComponents: .date) { Text(title) }
                .datePickerStyle(.compact)
        } else {
            DatePicker(selection: selection, displayedComponents: .date) { Text(title) }
                .datePickerStyle(.compact)
        }
    }
}

/// A month and a year, for a date known only by its month (`DuePrecision.month`: a first-aid kit's
/// „EXP 05/2028”). One row showing „mai 2028”, like the system's compact date picker; a tap opens
/// two wheels under it, the month and the year. A month picked is its last day, the day such a date
/// is stored as; picking a typed day's own month gives that day back, also after a look at another
/// month or year, so a day typed before the precision was declared is never moved later
/// (`DuePrecision.isSame`). With limits, only their months are offered.
struct DSMonthYearPicker: View {
    let title: LocalizedStringKey
    @Binding var day: CalendarDay
    var limits: Limits?

    @Environment(\.calendar) private var calendar
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isOpen = false
    /// A day this date had that isn't its month's last one: typed before, given back with its month.
    @State private var typed: CalendarDay?

    /// The earliest and the latest month that can be picked, each a whole month.
    struct Limits: Equatable {
        let first: CalendarDay
        let last: CalendarDay

        init(first: CalendarDay, last: CalendarDay) {
            self.first = first.firstDayOfMonth
            self.last = last.firstDayOfMonth
        }

        init(_ range: ClosedRange<Date>, calendar: Calendar) {
            self.init(first: CalendarDay(range.lowerBound, calendar: calendar), last: CalendarDay(range.upperBound, calendar: calendar))
        }
    }

    /// The years offered: from a few back (a date already passed) to well past any kit's life,
    /// within the limits, and always the one shown.
    static func years(around day: CalendarDay, today: CalendarDay, limits: Limits? = nil) -> ClosedRange<Int> {
        let first = max(today.year - 5, limits?.first.year ?? .min), last = min(today.year + 20, limits?.last.year ?? .max)
        return min(day.year, first)...max(day.year, last)
    }

    /// The months of `day`'s year that can be picked, and always the one shown.
    static func months(around day: CalendarDay, limits: Limits?) -> [Int] {
        (1...12).filter { month in
            guard month != day.month, let limits else { return true }
            return (limits.first...limits.last).contains(CalendarDay(year: day.year, month: month, day: 1))
        }
    }

    /// The day `month` of `year` is stored as: `typed` when it is that month's, else the month's
    /// last day; the nearest month allowed when it is outside `limits`.
    static func picking(month: Int, year: Int, typed: CalendarDay?, limits: Limits? = nil, calendar: Calendar = .dosar) -> CalendarDay {
        var first = CalendarDay(year: year, month: month, day: 1)
        if let limits { first = max(limits.first, min(first, limits.last)) }
        let picked = DuePrecision.month.stored(first, calendar: calendar)
        guard let typed, DuePrecision.month.isSame(typed, as: picked) else { return picked }
        return typed
    }

    var body: some View {
        let shown = DosarFormat.monthYear(day)
        VStack(alignment: .trailing, spacing: DS.Space.xs) {
            Button { isOpen.toggle() } label: {
                Text(verbatim: shown)
                    .dsFont(.body, numeric: true)
                    .foregroundStyle(isOpen ? DS.Palette.accent : DS.Palette.label)
                    .padding(.horizontal, DS.Space.s)
                    .padding(.vertical, DS.Space.xs)
                    .background(DS.Palette.fill, in: .rect(cornerRadius: DS.Radius.badge, style: .continuous))
                    .frame(minHeight: DS.Control.minimumHitTarget)
                    .contentShape(.rect)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(Text(title))
            .accessibilityValue(Text(verbatim: shown))
            .accessibilityHint(Text("Alege luna și anul.", comment: "VoiceOver hint of a date picked as a month and a year (a first-aid kit's expiry)."))
            if isOpen {
                wheels
                    .transition(.opacity)
            }
        }
        .animation(DS.Motion.animation(DS.Motion.standard, reduceMotion: reduceMotion), value: isOpen)
        .sensoryFeedback(.selection, trigger: day)
        .onChange(of: day, initial: true) { _, day in
            if day != DuePrecision.month.stored(day, calendar: calendar) { typed = day }
        }
    }

    private var wheels: some View {
        let years = Self.years(around: day, today: CalendarDay(Date(), calendar: calendar), limits: limits)
        return HStack(spacing: 0) {
            Picker(selection: Binding(get: { day.month }, set: { pick(month: $0, year: day.year) })) {
                ForEach(Self.months(around: day, limits: limits), id: \.self) { month in
                    Text(verbatim: DosarFormat.monthName(month)).tag(month)
                }
            } label: {
                Text("Lună", comment: "The month wheel of a date picked as a month and a year.")
            }
            Picker(selection: Binding(get: { day.year }, set: { pick(month: day.month, year: $0) })) {
                ForEach(Array(years), id: \.self) { year in
                    Text(verbatim: String(year)).tag(year)
                }
            } label: {
                Text("An", comment: "The year wheel of a date picked as a month and a year.")
            }
        }
        .pickerStyle(.wheel)
        .labelsHidden()
    }

    private func pick(month: Int, year: Int) {
        day = Self.picking(month: month, year: year, typed: typed, limits: limits, calendar: calendar)
    }
}
