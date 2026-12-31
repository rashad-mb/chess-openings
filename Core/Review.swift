import Foundation

/// Only the first 12 moves count as the opening.
let openingPlies = 24

/// One of the player's moves in a game.
struct GameMove: Hashable, Sendable {
    let ply: Int
    let move: Move
    let position: Position
    /// Key of the verdict.
    let id: String
}

extension Game {
    /// The player's own moves in the opening.
    var ownMoves: [GameMove] {
        var result: [GameMove] = []
        var position = Position.start
        for (ply, move) in moves.prefix(openingPlies).enumerated() {
            if position.turn == side {
                result.append(GameMove(ply: ply, move: move, position: position, id: Verdict.id(move, in: position)))
            }
            position = position.after(move)
        }
        return result
    }
}

/// How good the moves of an opening must be for it to count as clean.
enum Strictness: Int, CaseIterable, Sendable {
    case relaxed, normal, strict

    var name: String {
        switch self {
        case .relaxed: "Only big mistakes"
        case .normal: "Normal"
        case .strict: "Smaller ones too"
        }
    }

    /// Winning chance that a single move may not give away.
    var move: Double {
        switch self {
        case .relaxed: 25
        case .normal: Holes.mistake
        case .strict: Verdict.costly
        }
    }

    var explanation: String { "A move counts as a mistake when it costs \(Int(move)) points of your winning chance." }
}

/// How the opening of one game went.
struct GameReview: Identifiable, Hashable, Sendable {
    struct Slip: Hashable, Sendable {
        let path: [Move]
        let move: Move
        let verdict: Verdict
    }
    let id: String
    let side: Side
    let outcome: Outcome
    let date: Date
    let opening: String
    /// The costliest move. Nil if the opening was clean.
    let slip: Slip?
    /// White's winning chance before the slip, or where the opening ends without one. In percent.
    let whiteChance: Double
    /// Before the slip, or where the opening ends: after move 12, or at the end of a shorter game.
    let path: [Move]
    /// False while some of the moves haven't been judged.
    let isChecked: Bool

    init(unchecked game: Game, book: OpeningBook) { self.init(game, book, slip: nil, whiteChance: 50, isChecked: false) }

    private init(_ game: Game, _ book: OpeningBook, slip: Slip?, whiteChance: Double, isChecked: Bool) {
        self.slip = slip
        self.whiteChance = whiteChance
        self.isChecked = isChecked
        path = slip?.path ?? Array(game.moves.prefix(openingPlies))
        id = game.id
        side = game.side
        outcome = game.outcome
        date = game.date
        opening = book.name(of: game.moves)?.family ?? "Opening"
    }

    /// Nil while some of the moves haven't been judged. `tree` tells which dubious moves work for the player.
    init?(_ game: Game, book: OpeningBook, verdicts: [String: Verdict], tree: GameTree, strictness: Strictness) {
        var worst: Slip?
        var chance = 50.0
        func white(_ score: Int) -> Double { game.side == .white ? Verdict.winChance(score) : 100 - Verdict.winChance(score) }
        for item in game.ownMoves {
            guard let verdict = verdicts[item.id] else { return nil }
            if worst == nil { chance = white(verdict.playedScore) }
            guard verdict.best != item.move, verdict.cost >= strictness.move, verdict.cost > worst?.verdict.cost ?? 0 else { continue }
            let tally = tree[item.position.key]?.branches.first { $0.move == item.move }?.tally
            if tally?.worksInPractice(verdict) == true { continue }
            worst = Slip(path: Array(game.moves.prefix(item.ply)), move: item.move, verdict: verdict)
            chance = white(verdict.bestScore)
        }
        self.init(game, book, slip: worst, whiteChance: chance, isChecked: true)
    }

    /// What to look at after this game.
    func spot(repeats: Int) -> Spot { Spot(side: side, path: path, move: slip?.move, games: repeats) }
}

extension Tally {
    /// A slightly inferior move that has kept winning over many games is a style, not a failure.
    func worksInPractice(_ verdict: Verdict) -> Bool { verdict.cost < 2 * Verdict.doubt && total >= 20 && score > 0.5 }
}
