import XCTest
@testable import OpeningCore

final class ChessTests: XCTestCase {
    private func perft(_ p: Position, _ depth: Int) -> Int {
        depth == 0 ? 1 : p.legalMoves().reduce(0) { $0 + perft(p.after($1), depth - 1) }
    }

    func testMoveCounts() {
        XCTAssertEqual(perft(.start, 3), 8902)
        XCTAssertEqual(perft(Position(fen: "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq -")!, 2), 2039)
        XCTAssertEqual(perft(Position(fen: "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - -")!, 3), 2812)
        XCTAssertEqual(perft(Position(fen: "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq -")!, 3), 9467)
    }

    /// Notation and positions of random games, compared with python-chess.
    func testRandomGames() throws {
        struct Line: Decodable { let sans: [String], epds: [String] }
        let url = Bundle.module.url(forResource: "random-games", withExtension: "json", subdirectory: "Fixtures")!
        for line in try JSONDecoder().decode([Line].self, from: Data(contentsOf: url)) {
            var p = Position.start
            for (san, epd) in zip(line.sans, line.epds) {
                let move = try XCTUnwrap(p.move(san: san), "\(san) in \(p.epd)")
                XCTAssertEqual(p.san(move), san)
                XCTAssertEqual(Move(uci: move.uci), move)
                p = p.after(move)
                XCTAssertEqual(p.epd, epd)
                XCTAssertEqual(Position(fen: epd)?.key, p.key)
            }
        }
    }
}

final class GameTests: XCTestCase {
    static func moves(_ text: String) -> [Move] { parseMoves(pgn: text, limit: 100) }

    static func game(_ text: String, _ outcome: Outcome, day: Int = 0, side: Side = .white) -> Game {
        Game(url: UUID().uuidString, date: Date(timeIntervalSince1970: Double(day) * 86_400), timeClass: "blitz",
             side: side, outcome: outcome, opponent: "x", moves: moves(text))
    }

    func testChessComArchive() throws {
        let pgn = """
        [Event "Live Chess"]\\n[Termination "a (b) won {x}"]\\n\\n1. e4 {[%clk 0:02:59.9]} 1... c5 {[%clk 0:02:58]} 2. Nf3 $1 {[%clk 0:02:57]} (2. c3 d5 (2... e6)) 2... d6 3. Bb5+ 1-0\\n
        """
        func entry(_ rules: String) -> String {
            """
            {"url":"https://www.chess.com/game/live/1","pgn":"\(pgn.replacingOccurrences(of: "\"", with: "\\\""))","time_control":"180","end_time":1700000000,
             "rated":true,"time_class":"blitz","rules":"\(rules)",
             "white":{"rating":1500,"result":"timeout","username":"Someone"},"black":{"rating":1500,"result":"win","username":"Me"}}
            """
        }
        let json = "{\"games\":[\(entry("chess")),\(entry("chess960"))]}"
        let archive = try JSONDecoder().decode(MonthlyArchive.self, from: Data(json.utf8))
        let games = archive.games.compactMap { Game($0, username: "me") }
        XCTAssertEqual(games.count, 1)
        XCTAssertEqual(games[0].side, .black)
        XCTAssertEqual(games[0].outcome, .win)
        XCTAssertEqual(games[0].opponent, "Someone")
        XCTAssertEqual(games[0].moves.notation, "1. e4 c5 2. Nf3 d6 3. Bb5+")
    }

    func testCompactMoveNumbersAndLimit() {
        XCTAssertEqual(GameTests.moves("1.e4 e5 2.Nf3 Nc6 *").count, 4)
        XCTAssertEqual(parseMoves(pgn: "1. e4 e5 2. Nf3 Nc6", limit: 3).count, 3)
    }

    func testTreeMergesTranspositions() {
        let tree = GameTree(side: .white, games: [
            Self.game("1. d4 Nf6 2. c4 e6", .win), Self.game("1. c4 Nf6 2. d4 e6", .loss),
            Self.game("1. e4 e5", .draw, side: .black),
        ])
        let node = tree[GameTests.moves("1. d4 Nf6 2. c4").position.key]
        XCTAssertEqual(node?.tally, Tally(win: 1, draw: 0, loss: 1))
        XCTAssertEqual(node?.branches.count, 1)
        XCTAssertEqual(tree[Position.start.key]?.tally.total, 2)
    }

}

final class TrainingTests: XCTestCase {
    private func moves(_ text: String) -> [Move] { GameTests.moves(text) }

    private func spot(_ text: String) -> Spot { Spot(side: .white, path: moves(text)) }

    func testMissedPositionsComeBackAfterTwoOthers() {
        let all = ["1. e4 e5", "1. d4 d5", "1. c4 c5", "1. b3 b6"].map(spot), other = Queue([spot("1. g3 g6")], hole: "b")
        var queue = Queue(all, hole: "a")
        func next(isMissed: Bool) -> [Move] {
            queue = queue.next(isMissed: isMissed) { other }
            return queue.spots[0].path
        }
        XCTAssertEqual(next(isMissed: true), all[1].path)
        XCTAssertEqual(next(isMissed: false), all[2].path)
        XCTAssertEqual(next(isMissed: false), all[0].path, "after two others")
        XCTAssertEqual(next(isMissed: false), all[3].path)
        XCTAssertEqual(next(isMissed: true), other.spots[0].path, "the next hole")
        XCTAssertEqual(queue.hole, "b")
        XCTAssertEqual(next(isMissed: false), all[3].path, "what was missed at the end of a hole comes back too")
    }

    func testSingleMistakesAreRanked() {
        let games = (0..<4).map { GameTests.game("1. e4 e5 2. Nf3 Nc6 3. h4 d5", .loss, day: $0) }
            + [GameTests.game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng1 Nxe4", .loss, day: 4)]
        let all = OwnMove.of(games)
        func found(_ score: Int) -> [Spot] {
            var verdicts: [String: Verdict] = [:]
            for item in all where ["h2h4", "f3g1"].contains(item.move.uci) { verdicts[item.id] = Verdict(best: Move(uci: "f1b5")!, bestScore: 60, playedScore: score) }
            return mistakesOutside(all, verdicts, [])
        }
        XCTAssertEqual(found(-200).map { $0.move!.uci }, ["h2h4", "f3g1"])
        XCTAssertEqual(found(-200)[0].games, 4)
        XCTAssertEqual(found(-60), [], "a small slip is only a style")
    }

    func testFrequentPositionsThatGoBadlyComeFirst() {
        let bad = "1. e4 c5 2. Nf3 d6 3. d4 cxd4 4. Nxd4 Nf6", good = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6"
        let games = (0..<5).map { GameTests.game(good, .win, day: $0) } + (0..<4).map { GameTests.game(bad, .loss, day: $0) }
        let tree = GameTree(side: .white, games: games)
        XCTAssertEqual(tree.frequent()[0].path, moves("1. e4 c5 2. Nf3 d6 3. d4 cxd4"))
        XCTAssertEqual(tree.frequent(moves("1. e4 e5")).map(\.path.count), [6, 8])
    }

    private func review(_ game: Game, _ verdicts: [String: Verdict], _ strictness: Strictness = .normal, all: [Game]? = nil) -> GameReview? {
        GameReview(game, book: OpeningBook(tsv: ""), verdicts: verdicts, tree: GameTree(side: game.side, games: all ?? [game]), strictness: strictness)
    }

    func testStrictness() {
        // Around an equal position, 11 centipawns are worth about 1 point.
        let text = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6", game = GameTests.game(text, .win), other = Move(uci: "a2a3")!
        func levels(_ costs: [Int], games: Int = 1) -> [Bool?] {
            let verdicts = Dictionary(uniqueKeysWithValues: zip(game.ownMoves, costs).map { ($0.id, Verdict(best: other, bestScore: $1 / 2, playedScore: $1 / 2 - $1)) })
            let all = (0..<games).map { GameTests.game(text, .win, day: $0) }
            return Strictness.allCases.map { review(game, verdicts, $0, all: all).map { $0.slip == nil } }
        }
        XCTAssertEqual(levels([0, 0, 0, 300]), [false, false, false])
        XCTAssertEqual(levels([0, 0, 0, 200]), [true, false, false])
        XCTAssertEqual(levels([0, 0, 0, 125]), [true, true, false])
        XCTAssertEqual(levels([80, 80, 80, 80]), [true, true, true])
        XCTAssertEqual(levels([0, 0, 0, 125], games: 20), [true, true, true], "it works in practice")
        XCTAssertEqual(levels([0, 0, 0, 200], games: 20), [true, false, false])

        var verdicts = Dictionary(uniqueKeysWithValues: zip(game.ownMoves, [0, 200, 300, 250]).map { ($0.id, Verdict(best: other, bestScore: 0, playedScore: -$1)) })
        XCTAssertEqual(review(game, verdicts)?.slip?.move.uci, "f1c4", "the costliest, not the first")
        verdicts[game.ownMoves.last!.id] = nil
        XCTAssertNil(review(game, verdicts), "one move hasn't been judged")
        let unchecked = GameReview(unchecked: game, book: OpeningBook(tsv: ""))
        XCTAssertFalse(unchecked.isChecked)
        XCTAssertEqual(unchecked.path, game.moves, "it is listed where its opening ends")
    }

}

final class HoleTests: XCTestCase {
    /// In some games, 5. Re1 allows Bxf2+.
    private let fallen = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. Re1", safe = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3"

    /// The holes when the engine calls 5. Re1 a mistake that costs `cost` and allows `answers`.
    private func holes(_ games: [Game], cost: Int = 300, answers: [String] = ["c5f2"]) -> [Hole] {
        let all = OwnMove.of(games), glances = glances(all, cost: cost, answers: answers)
        let answers = answers.map { Look.Answer(move: Move(uci: $0)!, score: cost) }
        let look = Look(best: Move(uci: "d2d3")!, bestScore: 0, playedScore: -cost, answers: answers)
        let looks = Dictionary(all.filter { $0.move.uci == "f1e1" }.map { ($0.id, look) }) { $1 }
        return Holes.find(all, suspects: Holes.suspects(all, glances), looks: looks) { _ in "Italian Game" }
    }

    private func glances(_ all: [OwnMove], cost: Int, answers: [String] = ["c5f2"]) -> [UInt64: Glance] {
        var glances: [UInt64: Glance] = [:]
        for item in all {
            glances[item.key] = Glance(score: 0, best: Move(uci: "d2d3")!)
            if glances[item.afterKey] == nil { glances[item.afterKey] = Glance(score: 0, best: Move(uci: "a7a6")!) }
        }
        for item in all where item.move.uci == "f1e1" { glances[item.afterKey] = Glance(score: cost, best: Move(uci: answers[0])!) }
        return glances
    }

    func testTheSearchGoesOnWhereItStopped() {
        let old = GameTests.game("\(safe) d6", .win, day: 0), new = GameTests.game("\(fallen) d6", .win, day: 1)
        let mate = GameTests.game("1. e4 f6 2. d4 g5 3. Qh5#", .win, day: 2), known = glances(OwnMove.of([old]), cost: 0)
        XCTAssertEqual(Holes.searched(OwnMove.of([old, new]), known), [old.url], "only the new game is left")
        XCTAssertEqual(Holes.searched(OwnMove.of([old, new]), [:]), [])
        var mated = glances(OwnMove.of([mate]), cost: 0)
        mated[OwnMove.of([mate]).last!.afterKey] = nil
        XCTAssertEqual(Holes.searched(OwnMove.of([mate]), mated), [mate.url], "there is nothing to look at after mate")
    }

    func testTheCostliestSingleMistakeIsFoundWithoutAHole() {
        let games = [GameTests.game("\(fallen) Bxf2+", .loss, day: 0), GameTests.game("\(safe) d6", .win, day: 1)], all = OwnMove.of(games)
        XCTAssertEqual(Holes.costliest(all, glances(all, cost: 300), limit: 8).map(\.move.uci), ["f1e1"])
        XCTAssertEqual(Holes.costliest(all, glances(all, cost: 100), limit: 8).count, 0, "a style")
        XCTAssertEqual(holes(games), [])
    }

    func testMistakesThatComeBack() throws {
        let fell = (0..<3).map { GameTests.game("\(fallen) \($0 == 1 ? "Bxf2+" : "d6")", .loss, day: $0) }
        let out = (3..<9).map { GameTests.game("\(safe) d6", .win, day: $0) }
        let all = holes(fell + out)
        XCTAssertEqual(all.count, 1)
        let hole = try XCTUnwrap(all.first)
        XCTAssertEqual(hole.games, [true, true, true] + [Bool](repeating: false, count: 6))
        XCTAssertEqual([hole.fell, hole.punished, hole.streak], [3, 1, 6])
        XCTAssertEqual(hole.spots.map(\.path), [GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6")])
        XCTAssertEqual([hole.spots[0].move?.uci, hole.spots[0].answer?.uci], ["f1e1", "c5f2"])
        XCTAssertTrue(hole.needed == 3 && hole.isClosed, "three times in a row can't be luck after three in three")
        XCTAssertEqual(holes(fell + out.prefix(2)).map(\.isClosed), [false])
        XCTAssertTrue(hole.isConfirmed)
        XCTAssertEqual(holes(Array(fell.prefix(2) + out.prefix(1))).map { [$0.isConfirmed, $0.isClosed] }, [[false, false]], "twice is not a habit")
        XCTAssertEqual(holes(Array(fell.prefix(1)) + out), [], "once is a slip")
        XCTAssertEqual(holes(fell + out, cost: 100), [], "a style")
        XCTAssertEqual(holes(fell + [GameTests.game("1. d4 d5 2. c4 e6", .win, day: 200)]), [], "what isn't met any more is no hole")
    }

    func testGroupedByTheAnswer() {
        // The same answer after another move order is the same hole.
        let games = (0..<2).map { GameTests.game(fallen, .loss, day: $0) } + [GameTests.game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O d6 5. Re1", .loss, day: 2)]
        XCTAssertEqual(holes(games).map { $0.spots.map(\.games) }, [[2, 1]])
        XCTAssertEqual(holes(games, answers: ["a7a5"]).count, 1, "a quiet answer has to follow the same move")
    }

    func testGlancesArePacked() {
        for (score, uci) in [(-9999, "h7h8q"), (0, "a1a2"), (312, "e2e4"), (-1, "e8g8")] {
            let glance = Glance(score: score, best: Move(uci: uci)!)
            XCTAssertEqual(glance.score, score)
            XCTAssertEqual(glance.best.uci, uci)
        }
    }

    func testPlayerProfile() throws {
        let profile = #"{"username":"someone","joined":1577836800,"status":"premium","league":"Silver","followers":3}"#
        let stats = #"""
            {"chess_blitz":{"last":{"rating":1610,"date":1,"rd":30},"best":{"rating":1702,"date":1,"game":"x"},"record":{"win":60,"loss":30,"draw":10}},
            "chess_daily":{"last":{"rating":900,"date":1,"rd":90},"record":{"win":500,"loss":0,"draw":0}},
            "tactics":{"highest":{"rating":2100,"date":1},"lowest":{}},"fide":0}
            """#
        let player = try Player(name: "someone", profile: Data(profile.utf8), stats: Data(stats.utf8))
        XCTAssertEqual(player.ratings["blitz"], Player.Rating(now: 1610, best: 1702, win: 60, draw: 10, loss: 30))
        XCTAssertEqual(player.favorite, "blitz")
        XCTAssertEqual([player.since, player.puzzles], [2020, 2100])
        XCTAssertEqual(player.level, .advanced)
        let games = [3, 5, 40].map { GameTests.game("1. e4", .win, day: $0) }
        XCTAssertEqual(player.with(games).activity, ["1970-01": ["blitz": 2], "1970-02": ["blitz": 1]])
        XCTAssertNil(try Player(name: "x", profile: Data("{}".utf8), stats: Data("{}".utf8)).favorite, "a new account has no ratings")
    }
}

final class CommentTests: XCTestCase {
    private func moves(_ text: String) -> [Move] { GameTests.moves(text) }

    /// The best line in a position, written as in a game.
    private func best(_ before: String, _ line: String, _ score: Int) -> ScoredMove {
        let line = Array(moves("\(before) \(line)").dropFirst(moves(before).count))
        return ScoredMove(move: line[0], score: score, line: line)
    }

    private func text(_ fact: Fact) -> String { "\(fact.label): \(fact.value)" }

    private let taking = Threat(move: Move(uci: "h5e5")!, san: "Qxe5+")

    func testCostlyMoves() {
        func wrong(_ before: String, _ played: String, _ line: String, _ score: Int) -> String {
            text(Comments.wrong(moves(before).position, moves("\(before) \(played)").last!, reply: best("\(before) \(played)", line, score)))
        }
        XCTAssertEqual(wrong("1. e4 e5 2. Qh5", "2... a6", "3. Qxe5+ Be7", 100), "Costs: a pawn")
        XCTAssertEqual(wrong("1. e4 e5 2. Bc4 Nc6 3. Qh5", "3... Nf6", "4. Qxf7#", 9999), "Costs: the game")
        XCTAssertEqual(wrong("1. e4", "1... f6", "2. Nf3 d6", 90), "Position: Slightly worse")
        XCTAssertEqual(wrong("1. e4", "1... f6", "2. Nf3 d6 3. d4", 190), "Then comes: d4")
        XCTAssertEqual(
            wrong("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3 O-O", "6. Ng5", "6... h6 7. Nxf7 Rxf7 8. Nc3", 200),
            "Costs: knight for pawn")
        XCTAssertEqual(wrong("1. e4", "1... f6", "2. Nf3 d6", 190), "Position: Clearly worse")
        XCTAssertEqual(wrong("1. e4 e5 2. Nf3 a6", "3. h4", "3... d6 4. Nc3", 0), "Position: Advantage gone")
        XCTAssertEqual(wrong("1. e4", "1... f6", "2. Nf3 d6", 9995), "Leads to: mate")
    }

    func testGoodMoves() {
        func right(_ before: String, _ line: String, threat: Threat? = nil, reply: ScoredMove? = nil, own: Threat? = nil) -> String {
            text(Comments.right(moves(before).position, best(before, line, 50), previous: moves(before).last, threat: threat, reply: reply, own: own))
        }
        XCTAssertEqual(right("1. e4 f6 2. d4 g5", "3. Qh5#"), "Position: Checkmate")
        XCTAssertEqual(right("1. e4 e5 2. Nf3 a6", "3. Nxe5 d6 4. Nf3"), "Wins: a pawn")
        XCTAssertEqual(right("1. e4 d5 2. exd5", "2... Qxd5 3. Nc3 Qa5"), "Position: Slightly better", "taking back explains itself")
        let blocked = Threat(move: Move(uci: "h5e8")!, san: "Qxe5+")
        XCTAssertEqual(right("1. e4 e5 2. Qh5", "2... Qe7 3. Nc3 Nf6 4. Qh4", threat: blocked), "Stops: Qxe5+")
        XCTAssertEqual(
            right("1. e4 e5 2. Qh5", "2... Nc6 3. Nc3", threat: taking, reply: best("1. e4 e5 2. Qh5 Nc6", "3. Bc4 g6", 0)),
            "Defuses: Qxe5+")
        let mate = Threat(move: Move(uci: "h5f7")!, san: "Qxf7#"), rook = Threat(move: mate.move, san: "Bxf7+")
        XCTAssertEqual(right("1. e4 e5 2. Bc4 Nc6", "3. Qh5 g6", own: mate), "Threatens: Qxf7#")
        XCTAssertEqual(right("1. e4", "1... e5", own: rook), "Threatens: Bxf7+")
        XCTAssertEqual(right("1. e4", "1... e5 2. Nf3"), "Position: Slightly better")
    }

    func testGuardsAndPunishments() {
        let before = moves("1. Nf3 d5 2. g3 Nf6 3. Bg2 Nc6 4. d3 e5 5. Nbd2 Bc5 6. O-O O-O").position
        func move(_ uci: String) -> Move { Move(uci: uci)! }
        XCTAssertEqual(Comments.lostGuard(before, move("f1e1"), 13)?.uci, "f1f2")
        XCTAssertNil(Comments.lostGuard(before, move("a2a3"), 13), "still guarded")
        let line = ["c5f2", "g1f2", "f6g4", "f2g1", "g4e3"].map(move)
        XCTAssertEqual(Comments.plies(before, move("f1e1"), line), 3, "until nothing is lost for good, three moves")
        XCTAssertEqual(Comments.plies(moves("1. e4 e5 2. Bc4 Nc6 3. Qh5").position, move("g8f6"), [move("h5f7")]), 1, "mate")
    }

    func testThreats() {
        // White has just attacked e5, and it is Black's move.
        let position = moves("1. e4 e5 2. Qh5").position, passed = position.with(turn: .white)
        let line = [taking.move, passed.after(taking.move).move(san: "Be7")!]
        XCTAssertEqual(Comments.threat(position, now: 0, passed: ScoredMove(move: taking.move, score: 200, line: line)), taking)
        XCTAssertNil(Comments.threat(position, now: 0, passed: ScoredMove(move: taking.move, score: 50, line: line)), "it changes little")
        let quiet = moves("1. e4 e5 2. Qh5 Nf6").position
        XCTAssertNil(Comments.threat(quiet, now: 0, passed: ScoredMove(move: Move(uci: "e8e7")!, score: 300)), "nothing is taken")
    }
}

final class LineTests: XCTestCase {
    private func moves(_ text: String) -> [Move] { GameTests.moves(text) }

    func testLinesShowOwnAndOpponentMoves() {
        let lines = [("1. e4 e5 2. Nf3 Nc6", 6), ("1. e4 c5 2. Nf3 d6", 5), ("1. d4 d5 2. c4 e6", 4), ("1. d4 Nf6", 3), ("1. b3 e5", 2), ("1. g3 e5", 1)]
        let tree = GameTree(side: .white, games: lines.flatMap { text, count in (0..<count).map { GameTests.game(text, .win, day: $0) } })
        let names = OpeningNames(book: OpeningBook(tsv: "\(moves("1. e4 c5").position.epd)\tB20\tSicilian Defense\n"), tree: tree)
        func text(_ map: LineMap) -> [String] { map.nodes.map { node in node.more.map { "+\($0)" } ?? node.path.notation } }
        let map = LineMap(tree: tree, names: names, path: [], room: 8)
        XCTAssertEqual(text(map), ["", "1. e4", "1. e4 e5", "1. e4 c5", "1. d4", "1. d4 d5", "1. d4 Nf6", "1. b3", "1. b3 e5", "1. g3"])
        XCTAssertEqual(map.rows, 6)
        XCTAssertEqual(map.nodes[3].name, "Sicilian Defense")
        XCTAssertEqual(map.nodes[1].row, (map.nodes[2].row + map.nodes[3].row) / 2, "a branch stands between those that follow it")
        XCTAssertEqual(map.nodes[0].tally.total, 21)

        XCTAssertEqual(text(LineMap(tree: tree, names: names, path: [], room: 3)).last, "+2")
        let rest = LineMap(tree: tree, names: names, path: [], room: 3, skipped: 2)
        XCTAssertEqual(text(rest), ["", "1. b3", "1. b3 e5", "1. g3", "+0"])
    }

    func testVagueNamesGiveWayToWhatFollows() {
        let book = OpeningBook(tsv: [
            ("1. e4 e5", "King's Pawn Game"), ("1. e4 e5 2. Nf3", "King's Knight Opening"), ("1. e4 e5 2. Nf3 Nc6 3. Bc4", "Italian Game"),
            ("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6", "Italian Game: Two Knights Defense"),
        ].map { "\(moves($0.0).position.epd)\tC\t\($0.1)\n" }.joined())
        let games = (0..<3).map { GameTests.game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6", .win, day: $0) } + [GameTests.game("1. e4 e5 2. Nf3 d6", .win)]
        let names = OpeningNames(book: book, tree: GameTree(side: .white, games: games))
        XCTAssertEqual(names.name(of: moves("1. e4 e5 2. Nf3")), "Italian Game")
        XCTAssertEqual(OpeningNames(book: book, tree: GameTree(side: .white)).name(of: moves("1. e4 e5 2. Nf3")), "King's Knight Opening")
        XCTAssertEqual(names.all(on: moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6")).prefix(2), ["Italian Game: Two Knights Defense", "Italian Game"])
        XCTAssertEqual("Italian Game: Two Knights Defense".variation, "Two Knights Defense")
        XCTAssertNil(names.name(of: moves("1. d4")))
    }
}

final class EvaluationTests: XCTestCase {
    /// The format of https://lichess.org/api/cloud-eval, with castling as the king taking its rook.
    func testCloudEvaluation() throws {
        let json = #"{"fen":"x","knodes":1,"depth":40,"pvs":[{"moves":"e8h8 e1h1 d7d6","cp":25},{"moves":"f8c5 e1g1","mate":-3}]}"#
        let position = GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 Nf6 4. d3 Bc5 5. c3").position
        let found = try JSONDecoder().decode(CloudEvaluation.self, from: Data(json.utf8)).moves(in: position)
        XCTAssertEqual(found.first?.line.map(\.uci), ["e8g8", "e1g1", "d7d6"])
        XCTAssertEqual(found.first?.score, -25)
        XCTAssertEqual(found.count, 1, "f8c5 isn't legal here")
        let mate = #"{"depth":40,"pvs":[{"moves":"f8c5 e1h1","mate":-3}]}"#
        let before = GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 Nf6 4. d3").position
        XCTAssertEqual(try JSONDecoder().decode(CloudEvaluation.self, from: Data(mate.utf8)).moves(in: before).first?.score, 9994)
    }
}

final class StrategyTests: XCTestCase {
    private func file(_ path: String) throws -> String {
        try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent(path), encoding: .utf8)
    }

    /// The same plans as tools/make_plans.py finds.
    func testStrategies() throws {
        let book = StrategyBook(tsv: try file("../Resources/plans.tsv"))
        let lines = try file("Fixtures/plans.tsv").split(separator: "\n")
        XCTAssertGreaterThan(lines.count, 100)
        for line in lines {
            let parts = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            let position = Position(fen: parts[0])!
            for (side, wanted) in [(position.turn, parts[1]), (position.turn.other, parts[2])] {
                let found = book.ideas(in: position, for: side, limit: 3).map { $0.route.map(squareName).joined() }.joined(separator: " ")
                XCTAssertEqual(found, wanted, "\(side) in \(parts[0])")
            }
        }
    }

    func testStrategiesAreFilledUp() throws {
        let book = StrategyBook(tsv: try file("../Resources/plans.tsv"))
        let position = Position(fen: "r1bq1rk1/p3bppp/2n1pn2/1ppp4/4P3/3P1NP1/PPPN1PBP/R1BQR1K1 w - -")!
        let own = book.ideas(in: position, for: .white, limit: 3)
        let hidden = Set(own.map { $0.moves[0] })
        XCTAssertTrue(book.ideas(in: position, for: .white, without: hidden).allSatisfy { !hidden.contains($0.moves[0]) })
        let line = ["c2c3", "h7h6", "e4d5", "e6d5"].map { Move(uci: $0)! }
        XCTAssertEqual(StrategyBook.fill(own, in: position, for: .white, with: line), own + [Idea(kind: .pawn, route: [10, 18])], "without the capture")
        let onward = ["a2a3", "a7a6", "a3a4", "a6a5", "h2h3", "h7h6", "c2c3"].map { Move(uci: $0)! }
        XCTAssertEqual(StrategyBook.fill([], in: .start, for: .white, with: onward).map { $0.route[0] }, [8, 15, 10], "one arrow for each piece")
        XCTAssertEqual(StrategyBook.fill([], in: position, for: .white, with: line).count, 2, "captures are better than nothing")
    }
}

final class PlacesTests: XCTestCase {
    private func resource(_ name: String) throws -> String {
        try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../Resources/\(name)"), encoding: .utf8)
    }

    func testEveryOpeningHasAPlace() throws {
        let places = Places(try resource("places.txt"))
        let drawn = ["Sicilian Defense", "Queen's Gambit Declined", "Petrov's Defense", "King's Indian Attack", "Réti Opening"]
        XCTAssertEqual(Set(drawn.compactMap { places.of([$0]) }.map(ObjectIdentifier.init)).count, drawn.count, "each has its own")
        XCTAssertTrue(places.of(["Modern Defense: Pseudo"]) === places.of(["Modern Defense"]))
        XCTAssertTrue(places.of(["Italian Game"]) === places.of(["Bishop's Opening", "Italian Game: Two Knights Defense"]), "a side line keeps the place of its opening")
        XCTAssertNotNil(places.of([]))
    }

    func testMovesAlongItsKeyFrames() {
        func frame(_ time: Double, _ x: Double) -> PlaceDrawing.Frame { .init(time: time, x: x, y: 0, degrees: 0, scaleX: 1, scaleY: 1, skew: 0, opacity: 1) }
        func x(_ seconds: Double, alternates: Bool) -> Double {
            PlaceDrawing.Group(
                matrix: [], pivot: (0, 0), duration: 2, delay: 0, alternates: alternates, isLinear: true,
                frames: [frame(0, 0), frame(0.5, 10), frame(1, 40)], items: [], clip: nil).frame(at: seconds).x
        }
        XCTAssertEqual(x(0.5, alternates: false), 5, accuracy: 0.001)
        XCTAssertEqual(x(1.5, alternates: false), 25, accuracy: 0.001)
        XCTAssertEqual(x(2.5, alternates: false), 5, accuracy: 0.001)
        XCTAssertEqual(x(2.5, alternates: true), 25, accuracy: 0.001, "on the way back")
    }
}

final class LessonTests: XCTestCase {
    private func resource(_ name: String) throws -> String {
        try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../Resources/\(name)"), encoding: .utf8)
    }
    private func moves(_ text: String) -> [Move] { parseMoves(pgn: text, limit: 40) }
    private func games(_ text: String, _ side: Side, won: Int, lost: Int) -> [Game] {
        (0..<(won + lost)).map {
            Game(url: "\(text) \($0)", date: Date(timeIntervalSince1970: Double($0)), timeClass: "blitz", side: side, outcome: $0 < won ? .win : .loss,
                 opponent: "someone", moves: moves(text))
        }
    }

    /// The file can be edited by hand, so everything in it is checked.
    func testEveryLessonCanBePlayed() throws {
        let courses = Courses(tsv: try resource("lessons.tsv")), places = Places(try resource("places.txt"))
        XCTAssertEqual(courses.all.count, 10)
        XCTAssertEqual(Set(courses.all.map { ObjectIdentifier(places.of([$0.name])!) }).count, 10, "each has its own picture")
        let text = try resource("lessons.tsv").split(separator: "\n").map { $0.split(separator: "\t", omittingEmptySubsequences: false) }
        let lengths = text.filter { $0[0] == "lesson" }.map { $0[5].split(separator: " ").count }
        let all = courses.all.flatMap(\.lessons)
        XCTAssertEqual(all.map(\.line.count), lengths, "every move is legal")
        XCTAssertEqual(Set(all.map(\.id)).count, all.count)
        for lesson in all {
            XCTAssertEqual(lesson.line.count % 2, 1 - lesson.side.rawValue, "\(lesson.title) ends with the player's move")
            XCTAssertEqual(lesson.ply % 2, 1 - lesson.side.rawValue, "\(lesson.title) is about the opponent's move")
            XCTAssertLessThan(lesson.ply, lesson.line.count)
            for ply in stride(from: lesson.side.rawValue, to: lesson.line.count, by: 2) {
                XCTAssertNotNil(courses.step(Array(lesson.line.prefix(ply + 1))), "\(lesson.title), move \(ply / 2 + 1)")
            }
            var position = lesson.line.position
            for move in lesson.plan {
                position = position.with(turn: lesson.side)
                XCTAssertTrue(position.isLegal(move), "\(lesson.title), plan \(move.uci)")
                position = position.after(move)
            }
        }
        for line in text where line[0] == "move" { XCTAssertEqual(moves(String(line[1])).count, line[1].split(separator: " ").count, "\(line[1])") }
    }

    func testGamesOfALesson() throws {
        let courses = Courses(tsv: try resource("lessons.tsv")), course = courses["Italian Game"]!
        var learning = Learning()
        let first = course.lessons[0], second = course.lessons[1]
        XCTAssertEqual(course.next(learning), first)
        XCTAssertEqual(courses.games(first, learning, random: (0, 0)).map(\.isGuided), [true, false])
        learning.reach(.learned, in: first)
        XCTAssertEqual(courses.games(second, learning, random: (0.9, 0.1)).map(\.lesson), [second, first, second], "an older answer comes as well")
        XCTAssertEqual(courses.games(first, learning, random: (0, 0)).map(\.isGuided), [false], "known goals don't come again")
        learning.reach(.known, in: first)
        learning.reach(.learned, in: first)
        XCTAssertEqual(learning.state(first), .known)
        XCTAssertEqual(course.next(learning), second)
        XCTAssertEqual(course.share(learning), 1 / 17, accuracy: 0.001)
        XCTAssertEqual(try JSONDecoder().decode(Learning.self, from: JSONEncoder().encode(learning)), learning)
        XCTAssertEqual(course.drawn(0), first)
        XCTAssertEqual(course.drawn(1), course.lessons.last)
    }

    func testGapsAreFilledByWhatWorksBest() throws {
        let courses = Courses(tsv: try resource("lessons.tsv"))
        var learning = Learning()
        let all = games("1. d4 d5", .black, won: 1, lost: 6) + games("1. d4 Nf6", .black, won: 1, lost: 5) + games("1. d4 f5", .black, won: 3, lost: 1)
            + games("1. e4 c6", .black, won: 2, lost: 8)
        let tree = GameTree(side: .black, games: all)
        let gaps = courses.gaps(tree, learning)
        XCTAssertEqual(gaps.map(\.path), [moves("1. d4")], "1. e4 has a steady answer")
        XCTAssertEqual(gaps.first?.course.name, "Dutch Defense")
        XCTAssertEqual(gaps.first?.tried?.total, 4)
        learning.reach(.learned, in: gaps[0].lesson)
        XCTAssertTrue(courses.gaps(tree, learning).isEmpty)
    }

    func testLinesShowWhatWasLearned() throws {
        let tree = GameTree(side: .white, games: games("1. e4 c5 2. Nf3", .white, won: 2, lost: 1))
        let names = OpeningNames(book: OpeningBook(tsv: ""), tree: tree)
        let map = LineMap(tree: tree, names: names, path: moves("1. e4"), room: 8, learned: [moves("1. e4 e5 2. Nf3"), moves("1. e4 c5 2. Nf3")], next: [moves("1. e4 e6 2. d4")])
        let found = map.nodes.dropFirst().map { "\($0.move!.uci)\($0.isLearned ? " learned" : "")\($0.isNext ? " next" : "") \($0.tally.total)" }
        XCTAssertEqual(found, ["c7c5 learned 3", "g1f3 learned 3", "e7e5 learned 0", "g1f3 learned 0", "e7e6 next 0", "d2d4 next 0"])
    }

    func testAMistakeBelongsToALesson() throws {
        let course = Courses(tsv: try resource("lessons.tsv"))["Italian Game"]!
        let spot = Spot(side: .white, path: moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4"), move: Move(uci: "f3e5"))
        XCTAssertEqual(course.lesson(for: spot)?.title, "The pawn on e5 is bait")
    }
}
