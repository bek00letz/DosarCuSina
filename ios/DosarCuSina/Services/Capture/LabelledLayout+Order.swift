import Foundation

/// Documents whose fields are numbered in a fixed order (an EU driving licence: 1, 2, 3, 4a,
/// 4b, 4c, 4d, 5, …) print each value beside its number, so where a number wasn't read, the
/// order still says where its value stands: between the rows of the numbers before and after
/// it, to the right of the numbers' column. Read from the table itself (its `.numbered`
/// wordings, the labels whose values aren't read included), for every table that numbers its
/// labels; a table without numbers reads nothing here.
extension LabelledLayout {

    /// A value placed by the numbers' order: the lines it was read from and its text.
    struct Placed {
        /// The lines holding the value, top to bottom.
        let lines: [Int]
        let value: String
        /// The value in folded form, for dates and numbers.
        let folded: String
        let source: String
    }

    /// The value of `key`, whose number wasn't read, found by the order of the numbers that were:
    ///
    /// - Its neighbours are the nearest numbers before and after it in the order that were read
    ///   in one column (numbers printed one under the other; a licence's 4c and 8 stand in a
    ///   second column). Each column of read numbers is tried, the one with the most numbers
    ///   first, until one places a value.
    /// - The numbers lost between them are those of the order that weren't read anywhere: the
    ///   asked one, and each one `printed` says always stands for a printed value (a number
    ///   that may print nothing, such as a licence's 6 for the photo, isn't counted).
    /// - Its lines are those between the two neighbours' rows (not on either row, never a
    ///   label's line), starting where the numbers' column ends, within `reach` line heights of
    ///   it and before the next column of numbers read to its right; a word on such a line that stands over the numbers' column (a misread number)
    ///   is left out. When the first numbers are lost the band reaches up from the next one
    ///   read, and when the last are lost down from the one before, by as many rows as numbers
    ///   were lost and half a row more, a row being the smallest step between two rows of the
    ///   column's numbers. Without positions (pasted text) the lines are counted instead: the
    ///   lines between, or as many lines as numbers were lost.
    /// - With one number lost, every row of the band is its value, top to bottom. With several,
    ///   each takes its row in order only when the band holds exactly one row for each;
    ///   otherwise which is which can't be told and nothing is placed.
    ///
    /// Nil when the field's own label was read (it is read there), when fewer than two numbers
    /// were read in a column, or when nothing stands where its value would.
    func placedByOrder(_ key: Key, printed: Set<Key>) -> Placed? {
        guard !positions.contains(where: { $0.key == key }),
              let asked = numberedOrder.firstIndex(where: { $0.key == key }) else { return nil }
        // Where each number of the order was read, the first place it was.
        let read: [(index: Int, position: Position)] = numberedOrder.indices.compactMap { index in
            positions.first { $0.wording == numberedOrder[index].number }.map { (index, $0) }
        }
        let lost = Set(numberedOrder.indices).subtracting(read.map(\.index))
        for column in columns(of: read) {
            if let placed = place(asked, in: column, read: read, lost: lost, printed: printed) { return placed }
        }
        return nil
    }

    /// The numbers read, grouped into columns: on one page, their labels starting within a
    /// line's height of each other (every number one column without positions). The column
    /// with the most numbers first, then the leftmost.
    private func columns(of read: [(index: Int, position: Position)]) -> [[(index: Int, position: Position)]] {
        var columns: [[(index: Int, position: Position)]] = []
        for entry in read {
            let label = self.span(of: entry.position)
            let joins = columns.firstIndex { column in
                guard let first = column.first, text.pages[first.position.line] == text.pages[entry.position.line] else { return false }
                let other = self.span(of: first.position)
                guard let label, let other else { return label == nil && other == nil }
                return abs(label.minX - other.minX) <= max(label.height, other.height)
            }
            if let joins { columns[joins].append(entry) } else { columns.append([entry]) }
        }
        return columns
            .filter { $0.count >= 2 }
            .sorted { lhs, rhs in
                if lhs.count != rhs.count { return lhs.count > rhs.count }
                return (span(of: lhs[0].position)?.minX ?? 0) < (span(of: rhs[0].position)?.minX ?? 0)
            }
    }

    /// The value of the order's `asked` number placed in one column of numbers read, or nil.
    private func place(_ asked: Int, in column: [(index: Int, position: Position)], read: [(index: Int, position: Position)],
                       lost: Set<Int>, printed: Set<Key>) -> Placed? {
        let before = column.last { $0.index < asked }
        let after = column.first { $0.index > asked }
        guard before != nil || after != nil else { return nil }
        let gap = ((before?.index ?? -1) + 1)..<(after?.index ?? numberedOrder.count)
        let lostHere = gap.filter { lost.contains($0) && ($0 == asked || printed.contains(numberedOrder[$0].key)) }
        guard let which = lostHere.firstIndex(of: asked) else { return nil }
        let rows = band(between: before?.position, and: after?.position, column: column, read: read, rowsLost: lostHere.count)
        let chosen: [[(line: Int, text: String)]]
        if lostHere.count == 1 {
            chosen = rows
        } else if rows.count == lostHere.count {
            chosen = [rows[which]]
        } else {
            return nil
        }
        let pieces = chosen.flatMap { $0 }
        guard !pieces.isEmpty else { return nil }
        let value = pieces.map(\.text).joined(separator: " ")
        return Placed(lines: pieces.map(\.line), value: value, folded: RomanianText.fold(value),
                      source: pieces.map { text.original[$0.line] }.joined(separator: " "))
    }

    /// The rows between two numbers' rows, top to bottom, each row's lines left to right with the
    /// part of each that stands right of the numbers' column.
    private func band(between before: Position?, and after: Position?, column: [(index: Int, position: Position)],
                      read: [(index: Int, position: Position)], rowsLost: Int) -> [[(line: Int, text: String)]] {
        let anchor = (after ?? before)!
        guard text.boxes[anchor.line] != nil else {
            // Without positions: the lines between, or as many as were lost next to the one read.
            let from = before.map { $0.line + 1 } ?? max(0, anchor.line - rowsLost)
            let to = after?.line ?? min(text.original.count, anchor.line + 1 + rowsLost)
            guard from < to else { return [] }
            return (from..<to).filter { !isLabelLine($0) && text.boxes[$0] == nil }.map { [($0, text.original[$0])] }
        }
        let spans = column.compactMap { span(of: $0.position) }
        let rowBoxes = column.compactMap { text.boxes[$0.position.line] }
        guard let left = spans.map(\.minX).min(), let right = spans.map(\.maxX).max(),
              let height = rowBoxes.map(\.height).max() else { return [] }
        let page = text.pages[anchor.line]
        // The next column of numbers to the right, where this column's values end.
        let next = read.filter { entry in
            text.pages[entry.position.line] == page && !column.contains { $0.index == entry.index }
        }.compactMap { span(of: $0.position)?.minX }.filter { $0 > right }.min()
        let beforeBox = before.flatMap { text.boxes[$0.line] }
        let afterBox = after.flatMap { text.boxes[$0.line] }
        // A row of the column: the smallest step between two of its numbers' rows.
        let middles = rowBoxes.map(\.midY).sorted()
        let step = zip(middles, middles.dropFirst()).map { $1 - $0 }.filter { $0 > height / 2 }.min()
        let reachLost = (Double(rowsLost) + 0.5) * (step ?? 0)
        guard let top = beforeBox?.midY ?? afterBox.map({ $0.midY - reachLost }),
              let bottom = afterBox?.midY ?? beforeBox.map({ $0.midY + reachLost }),
              top < bottom else { return [] }
        let lines = text.boxes.indices.filter { index in
            guard text.pages[index] == page, !isLabelLine(index), let box = text.boxes[index] else { return false }
            if let beforeBox, box.isOnSameRow(as: beforeBox) { return false }
            if let afterBox, box.isOnSameRow(as: afterBox) { return false }
            return box.midY > top && box.midY < bottom && box.maxX > right
                && box.minX >= left - height && box.minX - right <= reach * height && box.minX < (next ?? .infinity)
        }
        var rows: [[Int]] = []
        for line in lines.sorted(by: { (text.boxes[$0]?.midY ?? 0) < (text.boxes[$1]?.midY ?? 0) }) {
            guard let box = text.boxes[line] else { continue }
            if let last = rows.indices.last, let first = rows[last].first, let firstBox = text.boxes[first], box.isOnSameRow(as: firstBox) {
                rows[last].append(line)
            } else {
                rows.append([line])
            }
        }
        return rows.map { row in
            row.sorted { (text.boxes[$0]?.minX ?? 0) < (text.boxes[$1]?.minX ?? 0) }
                .compactMap { line in rightOf(right, line).map { (line, $0) } }
        }.filter { !$0.isEmpty }
    }

    /// The words of a line that stand right of `x`, by where each falls in the line's box.
    private func rightOf(_ x: Double, _ line: Int) -> String? {
        let original = text.original[line]
        guard let box = text.boxes[line] else { return original }
        guard box.minX < x else { return original }
        var kept: [Substring] = []
        var offset = 0
        for word in original.split(separator: " ", omittingEmptySubsequences: false) {
            let start = offset
            offset += word.count + 1
            guard !word.isEmpty else { continue }
            if box.slice(from: start, to: start + word.count, of: original.count).midX >= x { kept.append(word) }
        }
        let joined = kept.joined(separator: " ")
        return joined.contains(where: { $0.isLetter || $0.isNumber }) ? joined : nil
    }
}
