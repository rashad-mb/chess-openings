import Foundation

struct Tally: Hashable, Sendable {
    var win = 0, draw = 0, loss = 0

    var total: Int { win + draw + loss }
    /// Points per game, from 0 to 1.
    var score: Double { total == 0 ? 0 : (Double(win) + Double(draw) / 2) / Double(total) }
    /// Share of games won, from 0 to 1.
    var won: Double { total == 0 ? 0 : Double(win) / Double(total) }

    mutating func add(_ outcome: Outcome) {
        switch outcome {
        case .win: win += 1
        case .draw: draw += 1
        case .loss: loss += 1
        }
    }
}

/// Every position reached in a set of games with one color. Transpositions share a node.
struct GameTree: Sendable {
    struct Branch: Sendable {
        let move: Move
        var tally = Tally()
        /// Indexes into `games`, oldest first.
        var games: [Int] = []
    }
    struct Node: Sendable {
        var tally = Tally()
        var branches: [Branch] = []
        /// One way to get here: the first `ply` moves of `games[game]`.
        let game: Int
        let ply: Int
        /// The latest three moves played here, oldest first.
        var recent: [Move] = []
    }

    let side: Side
    let games: [Game]
    private(set) var nodes: [UInt64: Node] = [:]

    init(side: Side, games all: [Game] = []) {
        self.side = side
        games = all.filter { $0.side == side }.sorted { $0.date < $1.date }
        for (index, game) in games.enumerated() {
            var position = Position.start
            var seen = Set<UInt64>()
            for ply in 0...game.moves.count {
                let key = position.key
                let next = ply < game.moves.count ? game.moves[ply] : nil
                if seen.insert(key).inserted {
                    nodes[key, default: Node(game: index, ply: ply)].record(next, game.outcome, index)
                }
                if let next { position = position.after(next) }
            }
        }
        for key in nodes.keys {
            nodes[key]!.branches.sort { ($0.tally.total, $1.move.raw) > ($1.tally.total, $0.move.raw) }
        }
    }

    subscript(key: UInt64) -> Node? { nodes[key] }

    /// Moves that lead to a node.
    func path(to node: Node) -> [Move] { Array(games[node.game].moves.prefix(node.ply)) }
}

private extension GameTree.Node {
    mutating func record(_ move: Move?, _ outcome: Outcome, _ game: Int) {
        tally.add(outcome)
        guard let move else { return }
        var i = branches.firstIndex { $0.move == move } ?? -1
        if i < 0 {
            i = branches.count
            branches.append(.init(move: move))
        }
        branches[i].tally.add(outcome)
        branches[i].games.append(game)
        recent.append(move)
        if recent.count > 3 { recent.removeFirst() }
    }
}
