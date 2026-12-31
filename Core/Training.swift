import Foundation

/// Mistakes that aren't part of a hole, costliest first: how often the player makes them, times what they cost.
func mistakesOutside(_ moves: [OwnMove], _ verdicts: [String: Verdict], _ holes: [Hole]) -> [Spot] {
    /// Where a position was lost before the move, there is little to learn.
    let decided = 300
    let known = Set(holes.flatMap { $0.spots.map(\.id) })
    return moves.grouped { $0.id }.compactMap { id, all -> (spot: Spot, weight: Double)? in
        let first = all[0]
        guard let verdict = verdicts[id], verdict.best != first.move, verdict.cost >= Holes.mistake, abs(verdict.bestScore) <= decided else { return nil }
        let games = Set(all.map(\.game.url)).count
        let spot = Spot(side: first.game.side, path: Array(first.game.moves.prefix(first.ply)), move: first.move, games: games)
        return known.contains(spot.id) ? nil : (spot, Double(games) * verdict.cost)
    }.sorted { ($0.weight, $1.spot.id) > ($1.weight, $0.spot.id) }.map(\.spot).unique()
}

extension GameTree {
    /// Positions the player gets often and doesn't do well in, within a branch.
    func frequent(_ branch: [Move] = [], limit: Int = 30) -> [Spot] {
        /// Whoever gets a position often knows the moves before this one.
        let familiar = 6
        let often = nodes.values
            .filter { $0.ply % 2 == side.rawValue && (familiar..<openingPlies).contains($0.ply) && $0.tally.total >= 3 }
            .map { (node: $0, weight: Double($0.tally.total) * (1.05 - $0.tally.score)) }
            .sorted { ($0.weight, $1.node.game, $1.node.ply) > ($1.weight, $0.node.game, $0.node.ply) }
        var found: [Spot] = []
        for (node, _) in often where found.count < limit {
            let path = path(to: node)
            if path.starts(with: branch), !path.position.legalMoves().isEmpty { found.append(Spot(side: side, path: path, games: node.tally.total)) }
        }
        return found
    }
}

/// A branch the player trains on its own.
struct Branch: Hashable, Sendable {
    let side: Side
    let path: [Move]
    let name: String

    func contains(_ spot: Spot) -> Bool { spot.side == side && spot.path.starts(with: path) }
}

/// The positions that come up one after the other: the one on the board, and those after it.
struct Queue: Hashable, Sendable {
    var spots: [Spot] = []
    var hole: String?

    /// So many other positions come before something missed returns.
    static let pause = 2
    /// So many positions of a hole are trained.
    static let count = 4

    init(_ spots: [Spot] = [], hole: String? = nil) {
        self.spots = spots
        self.hole = hole
    }
    init(_ hole: Hole) { self.init(Array(hole.spots.prefix(Queue.count)), hole: hole.id) }

    /// After the first position. One that was missed comes back after two others. When nothing is left, `refill` says what
    /// follows.
    func next(isMissed: Bool, refill: () -> Queue) -> Queue {
        guard let done = spots.first else { return refill() }
        var next = Queue(Array(spots.dropFirst()), hole: hole)
        if next.spots.isEmpty { next = refill() }
        if isMissed, !next.spots.contains(where: { $0.id == done.id }) { next.spots.insert(done, at: min(Queue.pause, next.spots.count)) }
        return next
    }
}
