// path: ios/DosarCuSina/Views/Upcoming/ExampleRow.swift
let line = DosarFormat.day(obligation.due)
let month = DosarFormat.monthYear(item.dueDay)
let when = WhenWording.phrase(entry.urgency, due: entry.obligation.due, daysRemaining: entry.daysRemaining)
let done = DosarFormat.longDay(HistoryDeletion(of: entry).reopensCycle)
// DosarFormat.day(obligation.dueDay) in a comment never counts.
