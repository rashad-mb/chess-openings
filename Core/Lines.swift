import Foundation

/// The moves that followed a position in the player's games and in what they learned, laid out as branches from left to right.
struct LineMap: Sendable {
    /// `depth` is 0 for the position itself. `row` is where it stands, and can lie between two rows.
    struct Node: Identifiable, Hashable, Sendable {
        let path: [Move]
        let move: Move?
        let tally: Tally
        let depth: Int
        var row: Double
        /// Index of the node it follows.
        let parent: Int?
        /// Set where the name of the opening changes.
        let name: String?
        /// For the entry that stands for moves not shown: how many there are. 0 when only the way back to the first is left.
        var more: Int?
        /// Whether the player learned it, or would learn it next.
        var isLearned = false
        var isNext = false

        var id: String { more != nil ? "more" : path.map(\.uci).joined(separator: " ") }
    }
    let nodes: [Node]
    let rows: Int

    /// Branches this much rarer than the position aren't shown further right.
    private static let rare = 0.012

    /// A move on the way to its place. `next` are the moves that can still be shown after it.
    private final class Item {
        let path: [Move], tally: Tally, move: Move?, depth: Int, next: [Choice]
        let isLearned: Bool, isNext: Bool
        var shown: [Item] = []

        init(path: [Move], tally: Tally, move: Move?, depth: Int, next: [Choice], isLearned: Bool = false, isNext: Bool = false) {
            self.path = path
            self.tally = tally
            self.move = move
            self.depth = depth
            self.next = next
            self.isLearned = isLearned
            self.isNext = isNext
        }
    }

    /// A move from a position. What the player learned counts as if it had been played a few times more.
    private struct Choice {
        let move: Move
        var tally = Tally()
        var isLearned = false, isNext = false
        var weight: Int { tally.total + (isLearned ? 6 : 0) + (isNext ? 2 : 0) }
    }

    private static func choices(_ path: [Move], _ tree: GameTree, _ learned: [[Move]], _ next: [[Move]]) -> [Choice] {
        var found = (tree[path.position.key]?.branches ?? []).map { Choice(move: $0.move, tally: $0.tally) }
        func at(_ line: [Move]) -> Int? {
            guard line.count > path.count, line.starts(with: path) else { return nil }
            if let known = found.firstIndex(where: { $0.move == line[path.count] }) { return known }
            found.append(Choice(move: line[path.count]))
            return found.count - 1
        }
        for line in learned { if let i = at(line) { found[i].isLearned = true } }
        for line in next { if let i = at(line) { found[i].isNext = !found[i].isLearned && found[i].tally.total == 0 } }
        return found.enumerated().sorted { ($0.element.weight, $1.offset) > ($1.element.weight, $0.offset) }.map(\.element)
    }

    /// As many branches as fit into `room` rows, two moves deep, the most played first. The first `skipped` moves are left
    /// out, to page through the rarer ones. `learned` and `next` are lines the player has learned, and those to learn next.
    init(tree: GameTree, names: OpeningNames, path: [Move], room: Int, skipped: Int = 0, learned: [[Move]] = [], next: [[Move]] = []) {
        let root = Item(
            path: path, tally: tree[path.position.key]?.tally ?? Tally(), move: nil, depth: 0,
            next: Array(LineMap.choices(path, tree, learned, next).dropFirst(skipped)))
        var hasMore: Bool { skipped > 0 || root.shown.count < root.next.count }
        func leaves(_ item: Item) -> Int {
            item.shown.isEmpty ? 1 : item.shown.reduce(0) { $0 + leaves($1) } + (item === root && hasMore ? 1 : 0)
        }
        var open = [root]
        while !open.isEmpty {
            // Three of the next moves come first, so that there is always a choice.
            var item = root
            if !(open.contains { $0 === root } && root.shown.count < 3 && root.shown.count < root.next.count) {
                var found: Item?
                for other in open where other.shown.count < other.next.count {
                    if found.map({ other.next[other.shown.count].weight > $0.next[$0.shown.count].weight }) ?? true { found = other }
                }
                guard let found else { break }
                item = found
            }
            let branch = item.next[item.shown.count]
            if item !== root, !branch.isLearned, !branch.isNext, branch.tally.total < 2 || Double(branch.tally.total) < Double(root.tally.total) * LineMap.rare {
                open.removeAll { $0 === item }
                continue
            }
            let moves = item.path + [branch.move]
            let child = Item(
                path: moves, tally: branch.tally, move: branch.move, depth: item.depth + 1, next: LineMap.choices(moves, tree, learned, next),
                isLearned: branch.isLearned, isNext: branch.isNext)
            item.shown.append(child)
            if leaves(root) > room {
                item.shown.removeLast()
                open.removeAll { $0 === item }
            } else if child.depth < 2 {
                open.append(child)
            }
        }
        var nodes: [Node] = []
        var row = 0
        @discardableResult
        func add(_ item: Item, _ parent: Int?, _ name: String?) -> Double {
            let at = nodes.count
            let own = names.name(of: item.path)
            nodes.append(Node(
                path: item.path, move: item.move, tally: item.tally, depth: item.depth, row: 0, parent: parent,
                name: own != name && item !== root ? own : nil, isLearned: item.isLearned, isNext: item.isNext))
            var rows = item.shown.map { add($0, at, own) }
            if item === root, hasMore {
                nodes.append(Node(
                    path: path, move: nil, tally: Tally(), depth: 1, row: Double(row), parent: at, name: nil, more: root.next.count - root.shown.count))
                rows.append(Double(row))
                row += 1
            }
            if rows.isEmpty {
                rows.append(Double(row))
                row += 1
            }
            nodes[at].row = (rows[0] + rows[rows.count - 1]) / 2
            return nodes[at].row
        }
        add(root, nil, nil)
        self.nodes = nodes
        rows = row
    }
}

/// Names of openings for the ways into them.
struct OpeningNames: Sendable {
    private let book: OpeningBook
    /// The openings that most games end up in, by early position.
    private var ends: [UInt64: String] = [:]

    private static let early = 4
    private static let vague: Set = [
        "Zukertort Opening", "King's Pawn Game", "King's Pawn Opening", "Queen's Pawn Game", "Indian Defense", "King's Knight Opening",
    ]

    init(book: OpeningBook, tree: GameTree) {
        self.book = book
        var found: [UInt64: [String: Int]] = [:]
        for game in tree.games {
            guard let family = book.name(of: game.moves)?.family else { continue }
            var position = Position.start
            for move in game.moves.prefix(OpeningNames.early) {
                position = position.after(move)
                found[position.key, default: [:]][family, default: 0] += 1
            }
        }
        for (key, families) in found {
            if let most = families.max(by: { $0.value < $1.value }), 2 * most.value > families.values.reduce(0, +) { ends[key] = most.key }
        }
    }

    /// The last name on the way. First moves such as 1. Nf3 have names that say little, so there it is the opening that
    /// most of the player's games go on to.
    func name(of path: [Move]) -> String? {
        guard let name = book.name(of: path)?.name else { return nil }
        guard OpeningNames.vague.contains(name), path.count <= OpeningNames.early, let end = ends[path.position.key],
              !OpeningNames.vague.contains(end) else { return name }
        return end
    }

    /// The names on the way, the last one first.
    func all(on path: [Move]) -> [String] {
        var found: [String] = []
        for count in stride(from: path.count, to: 0, by: -1) {
            if let name = name(of: Array(path.prefix(count))), !found.contains(name) { found.append(name) }
        }
        return found
    }
}

extension String {
    /// What a branch is called next to the name of its opening: "Najdorf Variation" for "Sicilian Defense: Najdorf Variation".
    var variation: String { range(of: ": ").map { String(self[$0.upperBound...]) } ?? self }
}
