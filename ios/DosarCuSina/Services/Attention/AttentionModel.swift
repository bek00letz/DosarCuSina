import Foundation

// `AttentionUrgency` and the one rule behind it, `UrgencyRule`, live in ios/Shared/Urgency.swift,
// so the widget counts the same way.

/// One ranked obligation.
public struct AttentionEntry: Hashable, Sendable, Identifiable {
    public var obligation: ObligationSnapshot
    /// Whole days until due; negative when overdue.
    public var daysRemaining: Int
    public var urgency: AttentionUrgency
    /// Higher needs attention sooner. Only meaningful for ordering.
    public var score: Int

    public var id: UUID { obligation.id }
}

/// Upcoming obligations of one asset, collapsed under it. The whole household's share one group,
/// and so do those whose section is gone, whichever section each named, never with the household's.
public struct AttentionAssetGroup: Hashable, Sendable, Identifiable {
    /// Its section; nil for the household's group and for the group of those whose section is gone.
    public var assetId: UUID?
    /// The name it is ordered by: its section's, „Rămase fără secțiune” for those whose section is
    /// gone, „Fără secțiune” for the household's (the screen names that one itself).
    public var assetName: String
    /// The group of deadlines whose section can't be found (`ObligationSnapshot.sectionIsGone`).
    public var sectionIsGone: Bool = false
    public var symbol: String
    public var tint: TemplateTint
    /// Soonest first.
    public var entries: [AttentionEntry]

    public var id: String { assetId?.uuidString ?? (sectionIsGone ? "lost" : "unassigned") }
    public var nextDay: CalendarDay? { entries.first?.obligation.dueDay }
    /// The soonest deadline's day with how exactly it is known, as it is written.
    public var nextDue: DueDate? { entries.first?.obligation.due }
}

/// Everything beyond the "soon" window, summarized instead of listed.
public struct AttentionLaterSummary: Hashable, Sendable {
    public var count: Int
    /// The soonest of them, with how exactly its day is known, as it is written.
    public var nextDue: DueDate?
    public var estimatedCost: MoneyTotals

    public var nextDay: CalendarDay? { nextDue?.day }

    public static let empty = AttentionLaterSummary(count: 0, nextDue: nil, estimatedCost: MoneyTotals())
}

/// What deserves attention now, shaped so the Radar stays short however much is tracked:
/// a few items in `now`, the rest of the near future grouped per asset in `soon`,
/// and everything further out as counts in `later`.
public struct AttentionDigest: Hashable, Sendable {
    public var now: [AttentionEntry]
    public var soon: [AttentionAssetGroup]
    public var later: AttentionLaterSummary
    /// Items that qualified for `now` but were moved into `soon` because of the cap.
    public var overflowCount: Int
    /// Snoozed and paused items, not shown.
    public var hiddenCount: Int
    /// Overdue plus due today, for badges and widgets.
    public var needsActionCount: Int

    public var isAllClear: Bool { now.isEmpty && needsActionCount == 0 }
}

/// Ranks obligations by consequence, then by how soon, then by cost.
public enum AttentionModel {
    /// Which group of Curând a deadline goes in: its section's while it is here, the one group of
    /// those whose section is gone, else the household's.
    private struct GroupKey: Hashable {
        var assetId: UUID?
        var sectionIsGone: Bool

        init(of obligation: ObligationSnapshot) {
            sectionIsGone = obligation.sectionIsGone
            assetId = obligation.sectionIsGone ? nil : obligation.assetId
        }
    }

    public struct Limits: Hashable, Sendable {
        /// Most items shown as "needs you now".
        public var maxNow: Int

        public init(maxNow: Int = 5) {
            self.maxNow = maxNow
        }

        public static let standard = Limits()
    }

    public static func digest(
        _ obligations: [ObligationSnapshot],
        now: Date = Date(),
        calendar: Calendar = .dosar,
        limits: Limits = .standard
    ) -> AttentionDigest {
        let today = CalendarDay(now, calendar: calendar)
        var hidden = 0
        var nowCandidates: [AttentionEntry] = []
        var soonEntries: [AttentionEntry] = []
        var later = AttentionLaterSummary.empty
        var needsAction = 0

        for obligation in obligations {
            switch obligation.status {
            case .done, .archived:
                continue
            case .paused:
                hidden += 1
                continue
            case .active:
                break
            }
            if obligation.isSnoozed(at: now, calendar: calendar) {
                hidden += 1
                continue
            }
            let item = Self.entry(for: obligation, today: today, calendar: calendar)
            if item.urgency.isAlarming { needsAction += 1 }
            if item.urgency.needsAttentionNow {
                nowCandidates.append(item)
            } else if item.urgency == .upcoming {
                // "Curând" is what the rule calls upcoming: the next month, or the month
                // before a passport stops being good for travel.
                soonEntries.append(item)
            } else {
                later.count += 1
                if later.nextDue.map({ obligation.dueDay < $0.day }) ?? true { later.nextDue = obligation.due }
                if let cost = obligation.estimatedCost { later.estimatedCost.add(cost) }
            }
        }

        nowCandidates.sort(by: rank)
        let nowEntries = Array(nowCandidates.prefix(limits.maxNow))
        let overflow = Array(nowCandidates.dropFirst(limits.maxNow))
        soonEntries.append(contentsOf: overflow)

        let groups = Dictionary(grouping: soonEntries) { GroupKey(of: $0.obligation) }
            .map { key, entries -> AttentionAssetGroup in
                let sorted = entries.sorted { lhs, rhs in
                    lhs.obligation.dueDay != rhs.obligation.dueDay ? lhs.obligation.dueDay < rhs.obligation.dueDay : rank(lhs, rhs)
                }
                let first = sorted[0].obligation
                return AttentionAssetGroup(
                    assetId: key.assetId,
                    assetName: key.sectionIsGone
                        ? LockedWording.lostSection
                        : first.assetName ?? String(localized: "Fără secțiune", comment: "Group for obligations not tied to an asset"),
                    sectionIsGone: key.sectionIsGone,
                    symbol: first.symbol,
                    tint: first.tint,
                    entries: sorted
                )
            }
            .sorted { lhs, rhs in
                if lhs.nextDay != rhs.nextDay { return (lhs.nextDay ?? today) < (rhs.nextDay ?? today) }
                return lhs.assetName.localizedStandardCompare(rhs.assetName) == .orderedAscending
            }

        return AttentionDigest(
            now: nowEntries,
            soon: groups,
            later: later,
            overflowCount: overflow.count,
            hiddenCount: hidden,
            needsActionCount: needsAction
        )
    }

    /// One obligation as every surface sees it: days left, its urgency by the one rule
    /// (`UrgencyRule`, from its reminder profile) and its rank.
    public static func entry(for obligation: ObligationSnapshot, today: CalendarDay, calendar: Calendar = .dosar) -> AttentionEntry {
        let days = today.days(to: obligation.dueDay, calendar: calendar)
        let rule = obligation.reminders.urgencyRule
        return AttentionEntry(
            obligation: obligation,
            daysRemaining: days,
            urgency: rule.urgency(of: obligation.dueDay, today: today, calendar: calendar),
            score: score(daysRemaining: days, obligation: obligation, window: rule.windowDays(before: obligation.dueDay, calendar: calendar))
        )
    }

    /// Consequence carries the most weight. Closeness can lift an item by up to
    /// four consequence steps: an overdue tax beats an ITP due in ten days, but
    /// not one due in two, and an overdue chore never beats a legal deadline.
    /// Lateness within the grace period counts like "due soon", not like
    /// overdue. Cost breaks ties.
    static func score(daysRemaining days: Int, obligation: ObligationSnapshot, window attentionWindow: Int) -> Int {
        let profile = obligation.reminders
        let consequence = profile.consequence.weight * 10
        let closeness: Int
        if days < 0, -days > profile.graceDays {
            closeness = 400 + min(-days, 30)
        } else if days < 0 {
            closeness = 200
        } else {
            let window = max(attentionWindow, 1)
            closeness = max(0, (window - min(days, window)) * 280 / window)
        }
        let cost = obligation.estimatedCost.map { RomanianNumber.double($0.amount) } ?? 0
        let costNudge = cost > 0 ? min(Int(log10(cost + 1) * 3), 9) : 0
        return consequence + closeness + costNudge
    }

    private static func rank(_ lhs: AttentionEntry, _ rhs: AttentionEntry) -> Bool {
        if lhs.score != rhs.score { return lhs.score > rhs.score }
        if lhs.obligation.dueDay != rhs.obligation.dueDay { return lhs.obligation.dueDay < rhs.obligation.dueDay }
        return lhs.obligation.title.localizedStandardCompare(rhs.obligation.title) == .orderedAscending
    }
}
