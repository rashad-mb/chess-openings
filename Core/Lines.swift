import Foundation

/// One line of an opening, as the player sees and practises it.
struct OpeningLine: Hashable, Sendable {
    /// In the order they are practised.
    enum Status: Int, Sendable, CaseIterable {
        /// Something in it went wrong, in a game or the last time it was practised.
        case shaky
        /// The opponent's last move has no answer.
        case missing
        /// Not practised to the end yet.
        case new
        case known
    }

    let path: [Move]
    let status: Status
    /// Whether it ends with a position the player still has to find the answer to.
    let isOpen: Bool
    /// What goes wrong in the player's games on the way, by position.
    let puzzles: [UInt64: Puzzle]
    /// How many games have got to where the line leaves the others of its opening.
    let games: Int

    /// What goes wrong first, with the number of the move.
    var problem: (puzzle: Puzzle, move: Int)? {
        puzzles.values.min { $0.path.count < $1.path.count }.map { ($0, $0.path.count / 2 + 1) }
    }

    /// Only the costliest problems that no line leads to are worth a line of their own.
    private static let extras = 3

    /// All lines of one color by opening, weakest first. `gaps` are the opponents' moves without an answer, `fixes`
    /// everything that costs the player points, and `answers` the best moves for positions without one.
    static func all(
        repertoire: Repertoire, tree: GameTree, gaps: [Repertoire.Gap], fixes: [Fix], answers: [String: Move],
        records: [String: PuzzleRecord], book: OpeningBook
    ) -> [String: [OpeningLine]] {
        struct Draft {
            let opening: String
            let path: [Move]
            let isOpen: Bool
            var puzzles: [UInt64: Puzzle] = [:]
        }
        func family(_ path: [Move]) -> String { book.name(of: path)?.family ?? "Other" }

        var drafts: [Draft] = []
        // A problem belongs to one line only, the most played one: otherwise it would show in all that share it.
        var home: [UInt64: (draft: Int, games: Int)] = [:]
        for line in repertoire.lines() {
            var own: [UInt64] = [], games = 0
            var position = Position.start
            for move in line {
                if position.turn == repertoire.side { own.append(position.key) }
                position = position.after(move)
                games += tree[position.key]?.tally.total ?? 0
            }
            for key in own where games > home[key]?.games ?? -1 { home[key] = (drafts.count, games) }
            drafts.append(Draft(opening: family(line), path: line, isOpen: false))
        }
        var open: [UInt64: Int] = [:]
        for gap in gaps {
            let position = gap.path.position
            if open[position.key] != nil { continue }
            open[position.key] = drafts.count
            var draft = Draft(opening: family(gap.path), path: gap.path, isOpen: true)
            if let best = answers[position.epd] {
                draft.puzzles[position.key] = Puzzle(side: repertoire.side, path: gap.path, best: best, mistake: nil, games: gap.tally.total)
            }
            drafts.append(draft)
        }
        var extras: [String: Int] = [:]
        for fix in fixes {
            if case .unanswered = fix.source { continue }
            let puzzles = fix.waiting(records)
            var isPlaced = false
            for puzzle in puzzles {
                let key = puzzle.position.key
                // The repertoire's own move is the one to learn, whatever the engine prefers.
                let line = repertoire.contains(puzzle.best, at: key) ? home[key]?.draft : nil
                guard let draft = open[key] ?? line else { continue }
                drafts[draft].puzzles[key] = puzzle
                isPlaced = true
            }
            guard let puzzle = puzzles.first, !isPlaced else { continue }
            extras[fix.opening, default: 0] += 1
            if extras[fix.opening]! > OpeningLine.extras { continue }
            drafts.append(Draft(opening: fix.opening, path: puzzle.path, isOpen: true, puzzles: [puzzle.position.key: puzzle]))
        }

        let gapDrafts = Set(open.values)
        // A saved line that ends with the opponent's move is the same as the missing answer to it.
        let unanswered = Set(gapDrafts.map { drafts[$0].path })
        let shown = drafts.indices.filter { drafts[$0].isOpen || !drafts[$0].puzzles.isEmpty || !unanswered.contains(drafts[$0].path) }
        return Dictionary(grouping: shown, by: { drafts[$0].opening }).mapValues { items in
            let forks = OpeningLine.forks(items.map { drafts[$0].path })
            let lines = zip(items, forks).map { item, forks in
                let draft = drafts[item]
                let cards = repertoire.answers(in: draft.path).map { $0.card! }
                let status: Status =
                    if gapDrafts.contains(item) {
                        .missing
                    } else if !draft.puzzles.isEmpty || cards.contains(where: { !$0.isKnown && $0.misses > 0 }) {
                        .shaky
                    } else if cards.contains(where: { !$0.isKnown }) {
                        .new
                    } else {
                        .known
                    }
                let games = tree[Array(draft.path.prefix(forks.last ?? draft.path.count)).position.key]?.tally.total ?? 0
                return OpeningLine(path: draft.path, status: status, isOpen: draft.isOpen, puzzles: draft.puzzles, games: games)
            }
            // Equal ones keep their order.
            return lines.enumerated().sorted { a, b in
                (a.element.status.rawValue, -a.element.games, a.offset) < (b.element.status.rawValue, -b.element.games, b.offset)
            }
            .map(\.element)
        }
    }

    /// For each path, after how many moves it has just left some of the others.
    static func forks(_ paths: [[Move]]) -> [[Int]] {
        paths.map { path in
            Set(paths.compactMap { other in
                let shared = path.shared(with: other)
                return shared < path.count ? shared + 1 : nil
            })
            .sorted()
        }
    }
}

private extension [Move] {
    /// How many moves two lines have in common at their start.
    func shared(with other: [Move]) -> Int { zip(self, other).prefix { $0 == $1 }.count }
}

extension Fix {
    /// The positions of a problem that haven't been solved since it last went wrong.
    func waiting(_ records: [String: PuzzleRecord]) -> [Puzzle] {
        guard case .repeated(let lesson) = source else { return puzzles }
        return puzzles.filter { puzzle in
            guard let record = records[puzzle.id] else { return true }
            return record.streak == 0 || record.last <= lesson.latest
        }
    }
}

/// Lines that begin with the same moves, up to one of the opponent's.
struct LineGroup: Hashable, Sendable {
    struct Row: Hashable, Sendable {
        let line: OpeningLine
        /// The lengths of the line at which it leaves others of the group.
        let forks: [Int]
    }

    /// The moves the lines share.
    let path: [Move]
    /// The lengths of `path` at which the group leaves others, or its whole length when there are none.
    let heads: [Int]
    /// How many games have begun like this.
    let games: Int
    let rows: [Row]

    private static let rows = 6
    private static let groups = 12

    /// Splits the lines of an opening by the moves they begin with, until the groups are short enough to read.
    static func of(_ lines: [OpeningLine], tree: GameTree) -> [LineGroup] {
        struct Part {
            let head: Int
            let lines: [OpeningLine]
            /// The number of moves they share.
            let shared: Int

            init(head: Int, lines: [OpeningLine]) {
                self.head = head
                self.lines = lines
                shared = lines.map { $0.path.shared(with: lines[0].path) }.min()!
            }

            /// One line can end where others go on.
            var canSplit: Bool { lines.count > 1 && lines.allSatisfy { $0.path.count > shared } }

            func split() -> [Part] {
                var order: [Move] = [], byMove: [Move: [OpeningLine]] = [:]
                for line in lines {
                    let move = line.path[shared]
                    if byMove[move] == nil { order.append(move) }
                    byMove[move, default: []].append(line)
                }
                return order.map { Part(head: shared + 1, lines: byMove[$0]!) }
            }
        }
        if lines.isEmpty { return [] }
        var parts = [Part(head: 0, lines: lines)]
        while true {
            let large = parts.indices.filter { parts[$0].canSplit && parts[$0].lines.count > rows }
                .sorted { (-parts[$0].lines.count, $0) < (-parts[$1].lines.count, $1) }
            guard let index = large.first(where: { parts.count - 1 + parts[$0].split().count <= groups }) else { break }
            parts += parts.remove(at: index).split()
        }
        let heads = OpeningLine.forks(parts.map { Array($0.lines[0].path.prefix($0.head)) })
        return zip(parts, heads).map { part, heads in
            let path = Array(part.lines[0].path.prefix(part.shared))
            let head = part.head == 0 ? part.shared : part.head
            let rows = zip(part.lines, OpeningLine.forks(part.lines.map(\.path))).map { Row(line: $0, forks: $1) }
            return LineGroup(
                path: path, heads: heads.isEmpty ? [head] : heads, games: tree[Array(path.prefix(head)).position.key]?.tally.total ?? 0, rows: rows)
        }
        .enumerated().sorted { ($1.element.games, $0.offset) < ($0.element.games, $1.offset) }.map(\.element)
    }
}

/// "4. b4" for White, "4… Bg4" for Black.
func numbered(_ san: String, ply: Int) -> String { "\(ply / 2 + 1)\(ply % 2 == 0 ? "." : "…") \(san)" }

/// The last move of a line, such as "4. b4".
func moveName(_ line: [Move]) -> String {
    guard let move = line.last else { return "" }
    return numbered(Array(line.dropLast()).position.san(move), ply: line.count - 1)
}

/// What a group of lines and each of its rows are called.
struct LineTitles: Hashable, Sendable {
    let group: String
    let rows: [String]

    /// Names from the opening book, and moves where it has none or gives several the same.
    static func of(_ groups: [LineGroup], opening: String, book: OpeningBook) -> [LineTitles] {
        let names = groups.map { book.variation(of: $0.rows.count == 1 ? $0.rows[0].line.path : $0.path, in: opening) }
        let titles = distinct(names, groups.map { group in group.heads.map { name(group.path.prefix($0)) }.filter { !$0.isEmpty } }) { moves in
            // Two moves are enough to tell the groups apart.
            moves.isEmpty ? "All lines" : "After \(moves.suffix(2).joined(separator: ", "))"
        }
        return groups.indices.map { i in
            // The name of the group says nothing new about a line in it.
            let own = groups[i].rows.map { row in book.variation(of: row.line.path, in: opening).flatMap { $0 == names[i] ? nil : $0 } }
            let moves = groups[i].rows.map { row in row.forks.map { name(row.line.path.prefix($0)) } }
            let rows = distinct(own, moves) { $0.isEmpty ? "Main line" : $0.joined(separator: ", ") }
            return LineTitles(group: titles[i], rows: rows.indices.map { row in
                // Where another line ends, a longer one is told apart by how it goes on.
                let line = groups[i].rows[row], path = line.line.path, length = (line.forks.last ?? groups[i].path.count) + 1
                let isLonger = rows.indices.contains { $0 != row && rows[$0] == rows[row] && groups[i].rows[$0].line.path.count < length }
                return isLonger && length <= path.count ? "\(rows[row]), \(name(path.prefix(length)))" : rows[row]
            })
        }
    }

    /// Doesn't break between the number and the move.
    private static func name(_ path: ArraySlice<Move>) -> String { moveName(Array(path)).replacingOccurrences(of: " ", with: "\u{A0}") }

    private static func distinct(_ names: [String?], _ moves: [[String]], unnamed: ([String]) -> String) -> [String] {
        zip(names, moves).map { name, moves in
            guard let name else { return unnamed(moves) }
            return names.filter { $0 == name }.count == 1 || moves.isEmpty ? name : "\(name), \(moves.last!)"
        }
    }
}

extension OpeningBook {
    /// "Najdorf Variation" for a line of the "Sicilian Defense". Nil when the line has no name of its own there.
    func variation(of moves: [Move], in opening: String) -> String? {
        guard let entry = name(of: moves), entry.family == opening else { return nil }
        let rest = entry.name.dropFirst(opening.count).drop { ":, ".contains($0) }
        return rest.isEmpty ? nil : rest.prefix(1).uppercased() + rest.dropFirst()
    }
}
