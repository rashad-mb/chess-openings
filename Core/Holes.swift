import Foundation

/// One of the player's own moves in a game.
final class OwnMove: Sendable {
    let game: Game
    let ply: Int
    let move: Move
    let position: Position
    let after: Position
    /// Of `position` and `after`.
    let key: UInt64
    let afterKey: UInt64
    /// The key of its verdict.
    let id: String

    private init(game: Game, ply: Int, move: Move, position: Position, after: Position, key: UInt64, afterKey: UInt64, id: String) {
        self.game = game
        self.ply = ply
        self.move = move
        self.position = position
        self.after = after
        self.key = key
        self.afterKey = afterKey
        self.id = id
    }

    /// What the opponent answered in the game.
    var reply: Move? { game.moves.indices.contains(ply + 1) ? game.moves[ply + 1] : nil }

    /// All own moves of `games` in the opening, from the player's second move on.
    static func of(_ games: [Game]) -> [OwnMove] {
        struct Step: Hashable {
            let key: UInt64
            let move: Move
        }
        // The same positions come up again and again.
        var next: [Step: (position: Position, key: UInt64)] = [:]
        var ids: [Step: String] = [:]
        var result: [OwnMove] = []
        for game in games {
            var now = (position: Position.start, key: Position.start.key)
            for (ply, move) in game.moves.prefix(openingPlies).enumerated() {
                let before = now, step = Step(key: before.key, move: move)
                if let known = next[step] {
                    now = known
                } else {
                    let after = before.position.after(move)
                    now = (after, after.key)
                    next[step] = now
                }
                guard before.position.turn == game.side, ply >= 2 else { continue }
                let id = ids[step] ?? Verdict.id(move, in: before.position)
                ids[step] = id
                result.append(OwnMove(
                    game: game, ply: ply, move: move, position: before.position, after: now.position, key: before.key, afterKey: now.key, id: id))
            }
        }
        return result
    }
}

/// What a quick look says about a position: the score for the side to move, and its best move. Small, because there are many.
struct Glance: Codable, Hashable, Sendable {
    let raw: Int32

    init(score: Int, best: Move) { raw = Int32(score * 32768 + Int(best.raw)) }
    init(from decoder: Decoder) throws { raw = try decoder.singleValueContainer().decode(Int32.self) }
    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(raw)
    }

    var score: Int { Int(raw >> 15) }
    var best: Move { Move(raw: UInt16(raw & 32767)) }
}

/// What a longer look says about a move. Both scores are for the player, and both come from positions in which the opponent
/// is to move, because engines favour the side to move.
struct Look: Codable, Hashable, Sendable {
    /// `score` is for the opponent.
    struct Answer: Codable, Hashable, Sendable {
        let move: Move
        let score: Int
    }
    let best: Move
    let bestScore: Int
    let playedScore: Int
    let answers: [Answer]

    /// Percentage points of winning chance given away.
    var cost: Double { Verdict.winChance(bestScore) - Verdict.winChance(playedScore) }
}

/// A position in which the player goes wrong: they are to move after `path`, and usually play `move`, which allows `answer`.
struct Spot: Codable, Hashable, Identifiable, Sendable {
    let side: Side
    let path: [Move]
    let move: Move?
    let answer: Move?
    let games: Int
    /// The same for every way into the position.
    let id: String

    init(side: Side, path: [Move], move: Move? = nil, answer: Move? = nil, games: Int = 1) {
        self.side = side
        self.path = path
        self.move = move
        self.answer = answer
        self.games = games
        id = path.position.epd
    }
}

extension [Spot] {
    /// The first one for each position.
    func unique() -> [Spot] {
        var seen = Set<String>()
        return filter { seen.insert($0.id).inserted }
    }
}

/// A mistake that keeps coming back: moves that allow the same answer, whatever the position.
struct Hole: Codable, Hashable, Identifiable, Sendable {
    let id: String
    let side: Side
    let name: String
    /// The positions it happens in, most frequent first.
    let spots: [Spot]
    /// Every game that came near it, oldest first. True where the player fell in.
    let games: [Bool]
    /// How often the opponent found the answer.
    let punished: Int
    /// So many games in a row the player must stay out before it counts as closed.
    let needed: Int
    let cost: Double

    var fell: Int { games.count { $0 } }
    var streak: Int { games.count - 1 - (games.lastIndex(of: true) ?? -1) }
    var isClosed: Bool { streak >= needed }
    /// What happened only twice is no habit yet.
    var isConfirmed: Bool { fell >= Holes.games }
}

extension Sequence {
    /// Groups in the order in which their first elements come.
    func grouped<Key: Hashable>(by key: (Element) -> Key) -> [(key: Key, items: [Element])] {
        var places: [Key: Int] = [:]
        var result: [(key: Key, items: [Element])] = []
        for item in self {
            let key = key(item)
            if let i = places[key] {
                result[i].items.append(item)
            } else {
                places[key] = result.count
                result.append((key, [item]))
            }
        }
        return result
    }
}

/// How the app finds holes. The same rules for every player; nothing in here knows an opening, a player or a position.
///
/// 1. Look at the player's own moves in the first 12 moves of their games.
/// 2. A quick look at each. Whatever seems to cost something in a game that was still open is a suspect.
/// 3. A longer look at the suspects whose answer turned up in two games. Only a move that costs 15 points of winning
///    chance or more is a mistake.
/// 4. Mistakes that allow the same answer (same piece to the same square, taking the same thing) are one hole. A quiet answer
///    says less, so there the player's own move has to be the same too.
/// 5. A hole needs three games. What happened twice is kept apart from them. The costliest comes first: recent games count more, unpunished ones half.
/// 6. Every game that comes within one move of the hole is an occasion: the player fell in, or stayed out. Where that would be
///    mostly games that went elsewhere, only its exact positions count.
///    What the player no longer meets isn't a hole any more.
/// 7. A hole is closed once the player stayed out so often in a row that luck is unlikely.
enum Holes {
    /// Winning chance a move must give away. Below that the engine often only dislikes a style, such as a slow setup.
    static let mistake = 15.0
    private static let open = 300
    static let games = 3
    private static let twice = 2
    private static let near = 4.0
    private static let seldom = 0.1
    private static let luck = 0.1
    private static let day = 86_400.0
    /// In days.
    private static let halfLife = 120.0
    private static let forgotten = 90.0
    private static let streak = 3...15

    /// What makes two answers the same.
    private static func key(_ move: OwnMove, _ answer: Move) -> String {
        func number(_ s: Square) -> UInt8 { move.after.board[s].raw & 7 }
        let target = number(answer.to)
        let rest = target > 0 ? "x\(target)" : "\(number(move.move.to))\(squareName(move.move.to))"
        return "\(move.after.turn.rawValue) \(number(answer.from))\(squareName(answer.to)) \(rest)"
    }

    /// What a move seems to cost, or nil where that isn't enough or `glances` don't know.
    private static func suspicion(_ move: OwnMove, _ glances: [UInt64: Glance]) -> Double? {
        guard let before = glances[move.key], abs(before.score) < open, let after = glances[move.afterKey], after.best.raw != 0 else { return nil }
        let cost = Verdict.winChance(before.score) - Verdict.winChance(-after.score)
        return cost >= mistake ? cost : nil
    }

    /// The games in which a quick look has been taken at every move that needs one.
    static func searched(_ moves: [OwnMove], _ glances: [UInt64: Glance]) -> Set<String> {
        var games = Set(moves.map(\.game.url))
        for move in moves where games.contains(move.game.url) {
            // The best move can't be a mistake, and a game that is over has no score.
            let isKnown = glances[move.key].map { $0.best == move.move || glances[move.afterKey] != nil || move.after.legalMoves().isEmpty }
            if isKnown != true { games.remove(move.game.url) }
        }
        return games
    }

    /// The moves that seem to cost most, all games taken together, whether they come back or not.
    static func costliest(_ moves: [OwnMove], _ glances: [UInt64: Glance], limit: Int) -> [OwnMove] {
        let found = moves.grouped { $0.id }.compactMap { id, all in suspicion(all[0], glances).map { (id: id, move: all[0], weight: $0 * Double(all.count)) } }
        return found.sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }.prefix(limit).map(\.move)
    }

    /// The moves worth a longer look. Moves without `glances` are left out.
    static func suspects(_ moves: [OwnMove], _ glances: [UInt64: Glance]) -> [OwnMove] {
        let found = moves.compactMap { move -> (move: OwnMove, key: String)? in
            suspicion(move, glances) == nil ? nil : (move, key(move, glances[move.afterKey]!.best))
        }
        var count: [String: Set<String>] = [:]
        for item in found { count[item.key, default: []].insert(item.move.game.url) }
        return found.filter { count[$0.key]!.count >= twice }.map(\.move)
    }

    private struct Mistake {
        let move: OwnMove
        let cost: Double
        let answers: [String: Move]
    }

    /// All holes in `moves`, also those that happened only twice, costliest first. `name` gives the opening of a line.
    static func find(_ moves: [OwnMove], suspects: [OwnMove], looks: [String: Look], name: ([Move]) -> String) -> [Hole] {
        var left = suspects.compactMap { move -> Mistake? in
            guard let look = looks[move.id], abs(look.bestScore) < open, look.cost >= mistake, let first = look.answers.first else { return nil }
            let top = Verdict.winChance(first.score)
            var answers: [String: Move] = [:]
            for item in look.answers where top - Verdict.winChance(item.score) <= near { answers[key(move, item.move)] = item.move }
            return Mistake(move: move, cost: look.cost, answers: answers)
        }
        if left.isEmpty { return [] }
        let byGame = Dictionary(grouping: moves) { $0.game.url }
        let now = moves.map(\.game.date).max() ?? .distantPast
        var holes: [Hole] = []
        // The answer that explains most games comes first, then the next one among what is left.
        while true {
            var found: [String: Set<String>] = [:]
            for item in left { for key in item.answers.keys { found[key, default: []].insert(item.move.game.url) } }
            guard let key = found.filter({ $0.value.count >= twice }).max(by: { ($0.value.count, $0.key) < ($1.value.count, $1.key) })?.key else { break }
            if let hole = hole(key, left.filter { $0.answers[key] != nil }, byGame, now, name) { holes.append(hole) }
            left.removeAll { $0.answers[key] != nil }
        }
        return holes.sorted { ($0.cost, $1.id) > ($1.cost, $0.id) }
    }

    private static func hole(_ key: String, _ own: [Mistake], _ byGame: [String: [OwnMove]], _ now: Date, _ name: ([Move]) -> String) -> Hole? {
        let wrong = Set(own.map(\.move.id)), exact = Set(own.map(\.move.key))
        let near = exact.union(own.compactMap { item in byGame[item.move.game.url]!.first { $0.ply == item.move.ply - 2 }?.key })
        func occasions(_ positions: Set<UInt64>) -> [(game: Game, isIn: Bool)] {
            byGame.values.compactMap { moves in
                let isIn = moves.contains { wrong.contains($0.id) }
                return isIn || moves.contains { positions.contains($0.key) } ? (moves[0].game, isIn) : nil
            }.sorted { ($0.game.date, $0.game.url) < ($1.game.date, $1.game.url) }
        }
        var found = occasions(near)
        if Double(found.count { $0.isIn }) < Double(found.count) * seldom { found = occasions(exact) }
        if now.timeIntervalSince(found.last!.game.date) > forgotten * day { return nil }
        let games = found.map(\.isIn)
        let rate = Double(games.count { $0 }) / Double(games.lastIndex(of: true)! + 1)
        let needed = Int((log(luck) / log(1 - min(0.99, rate))).rounded(.up))
        var cost = 0.0, punished = 0
        for item in own {
            let isHit = item.move.reply == item.answers[key]
            if isHit { punished += 1 }
            cost += item.cost * pow(0.5, now.timeIntervalSince(item.move.game.date) / day / halfLife) * (isHit ? 1 : 0.5)
        }
        let spots = own.grouped { $0.move.id }.map { _, items -> Spot in
            let latest = items.max { $0.move.game.date < $1.move.game.date }!, move = latest.move
            return Spot(
                side: move.game.side, path: Array(move.game.moves.prefix(move.ply)), move: move.move, answer: latest.answers[key],
                games: Set(items.map(\.move.game.url)).count)
        }.sorted { ($0.games, $1.id) > ($1.games, $0.id) }.unique()
        let names = own.grouped { name($0.move.game.moves) }.max { ($0.items.count, $0.key) < ($1.items.count, $1.key) }!
        return Hole(
            id: key, side: own[0].move.game.side, name: names.key, spots: spots, games: games, punished: punished,
            needed: min(max(needed, streak.lowerBound), streak.upperBound), cost: cost)
    }
}
