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

    func testMistakesAreRankedAndForgottenOnceFixed() {
        var games = (0..<4).map { Self.game("1. e4 e5 2. Qh5 Nc6", .loss, day: $0) }
        let empty = Repertoire(side: .white)
        func mistakes(_ repertoire: Repertoire) -> [Mistake] {
            let tree = GameTree(side: .white, games: games)
            let habits = tree.habits(minimum: 2)
            let bad = habits.first { $0.move.uci == "d1h5" }
            let verdicts = bad.map { [$0.id: Verdict(best: Move(uci: "g1f3")!, bestScore: 60, playedScore: -60)] } ?? [:]
            return tree.mistakes(habits: habits, verdicts: verdicts, repertoire: repertoire)
        }
        XCTAssertEqual(mistakes(empty).map(\.better.uci), ["g1f3"])

        var repertoire = empty
        repertoire.add(Self.moves("1. e4 e5 2. Nc3"))
        XCTAssertEqual(mistakes(repertoire).map(\.reason), [.leftRepertoire(expected: Move(uci: "b1c3")!)])

        games += (5..<8).map { Self.game("1. e4 e5 2. Nf3 Nc6", .win, day: $0) }
        XCTAssertEqual(mistakes(empty), [])
    }

    func testSlightlyInferiorMovesThatWinAreNotMistakes() {
        func mistakes(_ outcome: Outcome, played: Int) -> Int {
            let tree = GameTree(side: .white, games: (0..<25).map { Self.game("1. Nf3 Nc6 2. g3", outcome, day: $0) })
            let habits = tree.habits(minimum: 2).filter { $0.move.uci == "g2g3" }
            let verdict = Verdict(best: Move(uci: "e2e4")!, bestScore: 70, playedScore: played)
            return tree.mistakes(habits: habits, verdicts: [habits[0].id: verdict], repertoire: Repertoire(side: .white)).count
        }
        XCTAssertEqual(mistakes(.win, played: -10), 0)
        XCTAssertEqual(mistakes(.loss, played: -10), 1)
        XCTAssertEqual(mistakes(.win, played: -300), 1)
    }

    func testOpeningResults() {
        let book = OpeningBook(tsv: "\(GameTests.moves("1. e4 e5").position.epd)\tC20\tKing's Pawn Game: Test\n")
        let tree = GameTree(side: .white, games: (0..<3).map { Self.game("1. e4 e5 2. Nf3", .loss, day: $0) })
        let weak = tree.openingResults(book: book)
        XCTAssertEqual(weak.map(\.name), ["King's Pawn Game"])
        XCTAssertEqual(weak.first?.path.count, 2)
    }
}

final class RepertoireTests: XCTestCase {
    func testAddRemoveAndSave() throws {
        var r = Repertoire(side: .white)
        r.add(GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6"))
        r.add(GameTests.moves("1. e4 c5 2. Nf3"))
        XCTAssertEqual(r.count, 4)
        XCTAssertTrue(r.covers(GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6")))
        XCTAssertEqual(r.lines().count, 2)

        let copy = try JSONDecoder().decode(Repertoire.self, from: JSONEncoder().encode(r))
        XCTAssertEqual(copy.count, 4)
        XCTAssertEqual(copy.lines().count, 2)

        r.remove(Move(uci: "g1f3")!, at: GameTests.moves("1. e4 e5").position)
        XCTAssertEqual(r.count, 2)
        r.remove(Move(uci: "e2e4")!, at: .start)
        XCTAssertTrue(r.isEmpty)
    }

    func testGaps() {
        var r = Repertoire(side: .black)
        r.add(GameTests.moves("1. e4 c5 2. Nf3 d6"))
        let tree = GameTree(side: .black, games: [
            GameTests.game("1. e4 c5 2. c3 d5", .loss, side: .black), GameTests.game("1. e4 c5 2. c3 e6", .loss, side: .black),
            GameTests.game("1. e4 c5 2. Nf3 d6", .win, side: .black), GameTests.game("1. d4 d5", .win, side: .black),
        ])
        XCTAssertEqual(r.gaps(in: tree, minimum: 1).map(\.path.notation), ["1. e4 c5 2. c3", "1. d4"])
    }

    func testBuildFromGamesUsesTheEngineWhereAMoveIsBad() {
        let games = (0..<3).map { GameTests.game("1. e4 e5 2. Qh5 Nc6 3. Bc4", .win, day: $0) }
        let tree = GameTree(side: .white, games: games)
        let position = GameTests.moves("1. e4 e5").position
        var r = Repertoire(side: .white)
        let verdict = Verdict(best: Move(uci: "g1f3")!, bestScore: 60, playedScore: -60)
        r.add(from: tree, verdicts: ["\(position.epd)|d1h5": verdict], minimum: 2)
        XCTAssertEqual(r.lines().map(\.notation), ["1. e4 e5 2. Nf3"])
    }

    func testLinesContainEveryMoveDespiteTranspositions() {
        var r = Repertoire(side: .white)
        r.add(GameTests.moves("1. d4 Nf6 2. c4 e6 3. Nc3"))
        r.add(GameTests.moves("1. c4 Nf6 2. d4 e6 3. Nc3"))
        XCTAssertEqual(r.count, 5)
        XCTAssertEqual(Set(r.lines().flatMap { r.answers(in: $0) }).count, 5)
    }

    func testRepertoireSavedByFirstVersionStillLoads() throws {
        let move = Move(uci: "e2e4")!.raw
        let json = """
        {"side":0,"moves":[{"epd":"\(Position.start.epd)","move":\(move),"card":{"interval":3,"due":757382400.5,"lapses":2}}]}
        """
        let r = try JSONDecoder().decode(Repertoire.self, from: Data(json.utf8))
        XCTAssertEqual(r.answers(at: Position.start.key).first?.card, Card(streak: 1, misses: 2))
    }

    func testMerge() {
        var a = Repertoire(side: .white), b = a
        a.add(GameTests.moves("1. e4 e5 2. Nf3"))
        b.add(GameTests.moves("1. e4 c5 2. Nf3"))
        b.review(Move(uci: "e2e4")!, at: Position.start.key, correct: true)
        a.merge(b)
        XCTAssertEqual(a.count, 3)
        XCTAssertEqual(a.lines().count, 2)
        XCTAssertEqual(a.answers(at: Position.start.key).first?.card?.streak, 1)
    }

    func testContinuationsDontStopDuringAnExchange() {
        let before = GameTests.moves("1. d4 f5 2. Bf4 Nf6 3. e3 e6 4. Bd3 b6 5. c3 Bb7 6. Qc2 Be7 7. Nf3 O-O 8. Nbd2 d6 9. O-O-O")
        let text = before.notation + " Nbd7 10. Ng5 Bd5 11. c4 h6 12. cxd5 hxg5 13. dxe6 gxf4 14. exd7 Qxd7 15. exf4 c5"
        let line = Continuation(start: before.position, moves: Array(GameTests.moves(text).dropFirst(before.count)))
        XCTAssertEqual(line.moves.count, 13)
        XCTAssertEqual(line.settled(minimum: 8).moves.count, 13)
        XCTAssertEqual(line.settled(minimum: 1).moves.count, 1)
        XCTAssertEqual(line.settled(minimum: 40).moves.count, 13)
    }

    func testDrawbacks() {
        func drawback(_ before: String, _ after: String, insteadOf better: String) -> String? {
            let played = GameTests.moves(before)
            func line(_ text: String) -> Continuation {
                Continuation(start: played.position, moves: Array(GameTests.moves(before + " " + text).dropFirst(played.count)))
            }
            return line(after).drawback(comparedWith: line(better))
        }
        XCTAssertEqual(drawback("1. f3 e5", "2. g4 Qh4#", insteadOf: "2. e4 Nc6"), "You get checkmated.")
        XCTAssertNil(drawback("1. e4 d5", "2. Nc3 dxe4 3. Nxe4 e5 4. Nf3 Nc6", insteadOf: "2. exd5 Qxd5 3. Nc3 Qa5"))
        XCTAssertEqual(drawback("1. e4 d5", "2. Nf3 dxe4 3. Ng5 Nf6", insteadOf: "2. exd5 Qxd5 3. Nc3 Qa5"), "Compared with the better move, you end up a pawn down.")
        XCTAssertEqual(drawback("1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Nxd4 Nxd4", "5. Nc3 Nc6 6. Bc4 Nf6", insteadOf: "5. Qxd4 d6 6. Nc3 Nf6"), "Compared with the better move, you end up a piece down.")
        XCTAssertEqual(drawback("1. e4 e5", "2. Ke2 Nf6 3. d3 d5", insteadOf: "2. Nf3 Nc6"), "Your king can't castle any more.")
        XCTAssertNil(drawback("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5", "4. O-O Nf6 5. d3 O-O", insteadOf: "4. c3 Nf6"))
    }
}

final class LessonTests: XCTestCase {
    private func ideas(_ before: String, _ san: String, reader: Side) -> [String] {
        let position = GameTests.moves(before).position
        return position.ideas(of: position.move(san: san)!, reader: reader)
    }

    func testIdeas() {
        XCTAssertEqual(ideas("1. f3 e5 2. g4", "Qh4", reader: .white), ["is checkmate"])
        XCTAssertEqual(ideas("1. e4 d5 2. exd5 Qxd5", "Nc3", reader: .white), ["attacks their queen on d5", "develops your knight"])
        XCTAssertEqual(ideas("1. e4 e5 2. Nf3", "Nc6", reader: .black), ["protects your pawn on e5", "develops your knight"])
        XCTAssertEqual(ideas("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5", "O-O", reader: .white), ["brings your king to safety"])
        XCTAssertEqual(ideas("1. e4 e5 2. Nf3 Nc6 3. Nxe5", "Nxe5", reader: .white), ["takes your knight on e5"])
        XCTAssertEqual(ideas("1. e4", "e5", reader: .black), ["takes space in the center"])
        XCTAssertEqual(ideas("1. d4 d5", "c4", reader: .white), ["challenges their pawn on d5"])
        // Knight fork of king and rook: the check and the attacked rook.
        XCTAssertEqual(ideas("1. e4 e5 2. Nc3 Nc6 3. Nd5 h6 4. a3 a6", "Nxc7", reader: .black).first, "takes your pawn on c7")
    }

    func testExplanation() {
        let before = GameTests.moves("1. e4 d5")
        func line(_ text: String) -> Continuation {
            Continuation(start: before.position, moves: Array(GameTests.moves(before.notation + " " + text).dropFirst(2)))
        }
        let text = Explanation(played: line("2. Nf3 dxe4 3. Ng5 Nf6"), better: line("2. exd5 Qxd5 3. Nf3 Bg4"))
        XCTAssertEqual(text.problem, "Nf3 allows dxe4, which takes your pawn on e4 and attacks your knight on f3. Compared with the better move, you end up a pawn down.")
        XCTAssertEqual(text.solution, "exd5 takes their pawn on d5. Nf3 works right after it.")
    }

    func testFullLinesAreNotShort() {
        // Knights going back and forth, up to move 12.
        let moves = GameTests.moves((1...12).map { $0 % 2 == 1 ? "\($0). Nf3 Nf6" : "\($0). Ng1 Ng8" }.joined(separator: " "))
        for side in Side.allCases {
            var repertoire = Repertoire(side: side)
            repertoire.add(moves)
            XCTAssertTrue(repertoire.shortLines().isEmpty, side.name)
        }
        var short = Repertoire(side: .white)
        short.add(Array(GameTests.moves("1. e4 e5 2. Nf3")))
        XCTAssertEqual(short.shortLines().count, 1)
    }

    func testExplanationNamesTheGuardThatStays() {
        let before = GameTests.moves("1. Nf3 d5 2. g3 Nc6 3. Bg2 e5 4. d3 Nf6 5. O-O Bc5 6. Nbd2 O-O")
        func line(_ text: String) -> Continuation {
            Continuation(start: before.position, moves: Array(GameTests.moves(before.notation + " " + text).dropFirst(12)))
        }
        let text = Explanation(played: line("7. Re1 Bxf2+ 8. Kh1"), better: line("7. c3 e4 8. dxe4"))
        XCTAssertEqual(text.solution, "With c3, your rook on f1 keeps protecting f2.")
    }

    func testLessonsGroupTheSameMistakeAndAreLearnedByPractice() {
        let book = OpeningBook(tsv: "\(GameTests.moves("1. e4 e5").position.epd)\tC20\tKing's Pawn Game\n")
        let games = (0..<2).flatMap { day in
            [GameTests.game("1. e4 e5 2. Qh5 Nc6", .loss, day: day), GameTests.game("1. e4 e5 2. a3 a6 3. Qh5 Nc6", .loss, day: day)]
        }
        let tree = GameTree(side: .white, games: games)
        let habits = tree.habits(minimum: 2).filter { $0.move.uci == "d1h5" }
        let verdict = Verdict(best: Move(uci: "g1f3")!, bestScore: 60, playedScore: -60)
        let mistakes = tree.mistakes(habits: habits, verdicts: Dictionary(uniqueKeysWithValues: habits.map { ($0.id, verdict) }), repertoire: Repertoire(side: .white))
        let lessons = Lesson.group(mistakes, book: book, trees: [.white: tree])
        XCTAssertEqual(lessons.count, 1)
        XCTAssertEqual(lessons[0].mistakes.count, 2)
        XCTAssertEqual(lessons[0].tally, Tally(win: 0, draw: 0, loss: 4))

        var records: [String: PuzzleRecord] = [:]
        XCTAssertFalse(lessons[0].isLearned(records))
        for mistake in mistakes { records[Puzzle(mistake).id, default: PuzzleRecord()].review(correct: true, now: .now) }
        XCTAssertTrue(lessons[0].isLearned(records))
        for id in records.keys { records[id]!.last = Date(timeIntervalSince1970: 0) }
        XCTAssertFalse(lessons[0].isLearned(records), "it happened again after the practice")
    }

    func testPuzzleOrder() {
        func puzzle(_ text: String, mistake: Bool) -> Puzzle {
            Puzzle(side: .white, path: GameTests.moves(text), best: Move(uci: "g1f3")!, mistake: mistake ? Move(uci: "a2a3") : nil, games: 1)
        }
        let all = [puzzle("1. e4 e5", mistake: true), puzzle("1. e4 c5", mistake: true), puzzle("1. e4 e6", mistake: false),
                   puzzle("1. e4 c6", mistake: false), puzzle("1. e4 d6", mistake: false)]
        var records: [String: PuzzleRecord] = [:]
        var recent: [String] = []
        func answer(_ correct: Bool) -> Int {
            let next = all.next(records: records, recent: recent)!
            records[next.id, default: PuzzleRecord()].review(correct: correct, now: Date(timeIntervalSince1970: Double(recent.count)))
            recent.append(next.id)
            return all.firstIndex(of: next)!
        }
        XCTAssertEqual(answer(false), 0)
        XCTAssertEqual([answer(true), answer(true), answer(true)], [2, 1, 3])
        XCTAssertEqual(answer(true), 0, "the missed one comes back after three others")
        XCTAssertEqual(answer(true), 4)
        XCTAssertEqual(answer(true), 2, "then the one solved longest ago")
    }

    func testMoveOrders() {
        var r = Repertoire(side: .black)
        r.add(GameTests.moves("1. d4 Nf6 2. c4 e6 3. Nf3 d5"))
        let games = (0..<2).map { GameTests.game("1. d4 Nf6 2. Nf3 e6 3. c4 d5", .win, day: $0, side: .black) }
        let tree = GameTree(side: .black, games: games)
        let orders = r.moveOrders(in: tree, bad: [])
        XCTAssertEqual(orders.map(\.notation), ["1. d4 Nf6 2. Nf3 e6 3. c4"])
        XCTAssertEqual(r.lines().count, 1)
        r.add(orders[0])
        XCTAssertEqual(r.lines().count, 2)
        XCTAssertEqual(r.moveOrders(in: tree, bad: []), [])

        let bad = "\(GameTests.moves("1. d4 Nf6 2. Nf3").position.epd)|e7e6"
        var fresh = Repertoire(side: .black)
        fresh.add(GameTests.moves("1. d4 Nf6 2. c4 e6 3. Nf3 d5"))
        XCTAssertEqual(fresh.moveOrders(in: tree, bad: [bad]), [])
    }
}

final class ReviewTests: XCTestCase {
    private func verdict(_ best: String, _ bestScore: Int, _ playedScore: Int) -> Verdict {
        Verdict(best: Move(uci: best)!, bestScore: bestScore, playedScore: playedScore)
    }

    private func review(_ game: Game, _ verdicts: [String: Verdict]) -> GameReview? {
        GameReview(game, book: OpeningBook(tsv: ""), verdicts: verdicts, tree: GameTree(side: .white, games: [game]), strictness: .normal)
    }

    func testWorstSlipAndMissedChance() {
        // 2... g5 allows mate, and White misses it.
        let game = GameTests.game("1. e4 f6 2. d4 g5 3. Nc3 a6", .loss)
        let ids = game.ownMoves.map(\.id)
        XCTAssertEqual(ids.count, 3)
        var verdicts = [ids[0]: verdict("e2e4", 30, 30), ids[1]: verdict("d2d4", 90, 90)]
        XCTAssertNil(review(game, verdicts), "the third move hasn't been judged")
        verdicts[ids[2]] = verdict("d1h5", 9999, 100)

        let found = review(game, verdicts)
        XCTAssertEqual(found?.title, "Nc3 was the mistake")
        XCTAssertEqual(found?.slip?.path.count, 4)
        XCTAssertEqual(found?.whiteChance ?? 0, Verdict.winChance(100), accuracy: 0.01)

        let chances = MissedChance.find(in: [game, GameTests.game("1. e4 e5", .win)], steps: [game.id: ids], verdicts: verdicts)
        XCTAssertEqual(chances.count, 1)
        XCTAssertEqual(chances.first?.path.notation, "1. e4 f6 2. d4 g5")
        XCTAssertEqual(chances.first.map { $0.position.san($0.verdict.best) }, "Qh5#")

        // An advantage that was there before isn't due to the opponent's last move.
        verdicts[ids[1]] = verdict("d2d4", 9999, 9999)
        XCTAssertTrue(MissedChance.find(in: [game], steps: [game.id: ids], verdicts: verdicts).isEmpty)
    }

    func testStrictness() {
        // Around an equal position, 11 centipawns are worth about 1 point.
        let game = GameTests.game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6", .win)
        func levels(_ costs: [Int], isCareful: Bool = true, games: Int = 1) -> [Bool?] {
            var verdicts: [String: Verdict] = [:]
            for (move, cost) in zip(game.ownMoves, costs) {
                verdicts[move.id] = Verdict(best: Move(uci: "a2a3")!, bestScore: cost / 2, playedScore: cost / 2 - cost, isCareful: isCareful)
            }
            let tree = GameTree(side: .white, games: (0..<games).map { GameTests.game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6", .win, day: $0) })
            return Strictness.allCases.map { level in
                GameReview(game, book: OpeningBook(tsv: ""), verdicts: verdicts, tree: tree, strictness: level).map { $0.slip == nil }
            }
        }
        XCTAssertEqual(levels([0, 0, 0, 120]), [false, false, false])
        XCTAssertEqual(levels([0, 0, 0, 80]), [true, false, false])
        XCTAssertEqual(levels([0, 0, 0, 50]), [true, true, false])
        XCTAssertEqual(levels([35, 35, 35, 35]), [true, true, true])
        XCTAssertEqual(levels([0, 0, 0, 50], isCareful: false), [nil, nil, nil], "needs a careful search")
        XCTAssertEqual(levels([0, 0, 0, 80], games: 20), [true, true, true], "it works in practice")
        XCTAssertEqual(levels([0, 0, 0, 150], games: 20), [false, false, false])

        var verdicts: [String: Verdict] = [:]
        for (move, cost) in zip(game.ownMoves, [0, 80, 120, 70]) {
            verdicts[move.id] = Verdict(best: Move(uci: "a2a3")!, bestScore: 0, playedScore: -cost, isCareful: true)
        }
        XCTAssertEqual(review(game, verdicts)?.title, "Bc4 was the mistake", "the costliest, not the first")
    }

    func testVerdictsSavedByOlderVersionsStillLoad() throws {
        let move = Move(uci: "e2e4")!.raw
        let old = try JSONDecoder().decode(Verdict.self, from: Data(#"{"best":\#(move),"bestScore":30,"playedScore":-20}"#.utf8))
        XCTAssertFalse(old.isSettled(from: 3))
        XCTAssertTrue(old.isSettled(from: 6))
    }

    func testReplies() {
        let tree = GameTree(side: .white, games: ["e5", "e5", "e5", "c5"].map { GameTests.game("1. e4 \($0)", .win) })
        let played = tree[GameTests.moves("1. e4").position.key]!.branches
        for chance in [0, 0.5, 0.99] { XCTAssertEqual(PlayOn.reply(played: played, engine: [], chance: chance)?.uci, "e7e5") }
        let engine = [(Move(uci: "e7e5")!, -20), (Move(uci: "c7c5")!, -30), (Move(uci: "g7g5")!, -200)]
        XCTAssertEqual(PlayOn.reply(played: [], engine: engine, chance: 0)?.uci, "e7e5")
        XCTAssertEqual(PlayOn.reply(played: [], engine: engine, chance: 0.99)?.uci, "c7c5")
        XCTAssertNil(PlayOn.reply(played: [], engine: [], chance: 0.5))
    }

    func testFrequentPositions() {
        let shared = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6"
        let tree = GameTree(side: .white, games: ["\(shared) 4. Ba4", "\(shared) 4. Bxc6", "1. d4"].map { GameTests.game($0, .win) })
        XCTAssertEqual(tree.frequentPositions().map(\.notation), [shared])
    }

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

final class PlanTests: XCTestCase {
    func testFixesAreTheCostliestFewAndEachPositionCountsOnce() {
        let book = OpeningBook(tsv: "\(GameTests.moves("1. e4 e5").position.epd)\tC20\tKing's Pawn Game\n\(GameTests.moves("1. e4 c5").position.epd)\tB20\tSicilian Defense\n")
        let games = (0..<6).map { GameTests.game("1. e4 e5 2. Qh5 Nc6", .loss, day: $0) } + (6..<10).map { GameTests.game("1. e4 c5 2. a3", .loss, day: $0) }
        let tree = GameTree(side: .white, games: games)
        let habits = tree.habits(minimum: 2).filter { $0.move.uci == "d1h5" }
        let better = Move(uci: "g1f3")!
        let verdicts = Dictionary(uniqueKeysWithValues: habits.map { ($0.id, Verdict(best: better, bestScore: 60, playedScore: -60)) })
        let bad = tree.mistakes(habits: habits, verdicts: verdicts, repertoire: Repertoire(side: .white))
        let lessons = Lesson.group(bad, book: book, trees: [.white: tree])
        var repertoire = Repertoire(side: .white)
        repertoire.add(GameTests.moves("1. e4 g6 2. d4"))
        let gaps = repertoire.gaps(in: tree, minimum: 2)
        XCTAssertEqual(gaps.map(\.path.notation), ["1. e4 e5", "1. e4 c5"])
        let answers = Dictionary(uniqueKeysWithValues: gaps.map { ($0.path.position.epd, better) })

        let fixes = Fix.find(lessons: lessons, chances: [], gaps: gaps, answers: answers, records: [:], book: book)
        XCTAssertEqual(fixes.count, 2, "1. e4 e5 is a mistake already, so it isn't unanswered too")
        XCTAssertEqual(Set(fixes.map(\.count)), [6, 4])
        XCTAssertEqual(Fix.find(lessons: lessons, chances: [], gaps: gaps, answers: [:], records: [:], book: book).count, 1, "no answer yet")
        let solved = [lessons[0].main.habit.position.epd: PuzzleRecord(streak: 1, misses: 0, last: .distantFuture)]
        XCTAssertEqual(Fix.find(lessons: lessons, chances: [], gaps: gaps, answers: answers, records: solved, book: book).map(\.opening), ["Sicilian Defense"])

        let plans = OpeningPlan.all(
            side: .white, results: tree.openingResults(book: book), fixes: Array(repeating: fixes[0], count: 5),
            lines: ["Pirc Defense": [GameTests.moves("1. e4 d6")]])
        XCTAssertEqual(plans.map(\.name).first, fixes[0].opening)
        XCTAssertEqual(plans[0].fixes.count, 3)
        XCTAssertEqual(plans.count, 3)
    }

    func testAgreesUnlessAnotherMoveIsStored() {
        var r = Repertoire(side: .black)
        r.add(GameTests.moves("1. e4 e5 2. Nf3 Nc6"))
        XCTAssertTrue(r.agrees(with: GameTests.moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6")))
        XCTAssertTrue(r.agrees(with: GameTests.moves("1. d4 d5 2. c4")))
        XCTAssertFalse(r.agrees(with: GameTests.moves("1. e4 e5 2. Nf3 f6 3. Nxe5")))
    }

    /// Lines of White after 1. e4, by their last move: "e5", "c5" and "e6" have answers, "d5" has none.
    private struct Lines {
        let book = OpeningBook(tsv: "\(GameTests.moves("1. e4").position.epd)\tB00\tKing's Pawn Game\n")
        let tree = GameTree(side: .white, games: [("e5 2. Qh5 Nc6", 5), ("c5 2. Nf3", 4), ("e6 2. d4", 3), ("d5 2. exd5", 2)].flatMap { moves, count in
            (0..<count).map { GameTests.game("1. e4 \(moves)", .loss, day: $0) }
        })
        var repertoire = Repertoire(side: .white)
        var records: [String: PuzzleRecord] = [:]
        var fixes: [Fix] = []

        init() {
            for line in ["e5 2. Nf3 Nc6 3. Bb5", "c5 2. Nf3", "e6 2. d4"] { repertoire.add(GameTests.moves("1. e4 \(line)")) }
            let bad = tree.mistakes(habits: tree.habits(minimum: 2), verdicts: [:], repertoire: repertoire)
            fixes = Fix.find(
                lessons: Lesson.group(bad, book: book, trees: [.white: tree]), chances: [], gaps: [], answers: [:], records: [:], book: book)
        }

        func all(_ other: [Fix]? = nil) -> [OpeningLine] {
            OpeningLine.all(
                repertoire: repertoire, tree: tree, gaps: repertoire.gaps(in: tree, minimum: 2), fixes: other ?? fixes, answers: [:],
                records: records, book: book)["King's Pawn Game"]!
        }
    }

    func testLinesShowWhatThePlayerKnowsWeakestFirst() {
        var it = Lines()
        for item in it.repertoire.answers(in: GameTests.moves("1. e4 e6 2. d4")) {
            it.repertoire.review(item.move, at: Position(fen: item.epd)!.key, correct: true)
        }
        XCTAssertEqual(it.all().map(\.path.notation), ["1. e4 e5 2. Nf3 Nc6 3. Bb5", "1. e4 d5", "1. e4 c5 2. Nf3", "1. e4 e6 2. d4"])
        XCTAssertEqual(it.all().map(\.status), [.shaky, .missing, .new, .known])
        XCTAssertEqual(it.all().map(\.games), [5, 2, 4, 3])
        XCTAssertEqual(it.all()[0].problem?.puzzle.mistake?.uci, "d1h5")
        XCTAssertEqual(it.all()[0].problem?.move, 2)

        // Solved, the mistake no longer counts until it happens again.
        it.records = [GameTests.moves("1. e4 e5").position.epd: PuzzleRecord(streak: 1, misses: 0, last: .distantFuture)]
        XCTAssertEqual(it.all().first { $0.path.count == 5 }?.status, .new)
        // A move that was missed in practice makes its line shaky.
        it.repertoire.review(Move(uci: "g1f3")!, at: GameTests.moves("1. e4 c5").position.key, correct: false)
        XCTAssertEqual(it.all()[0].path.notation, "1. e4 c5 2. Nf3")
        XCTAssertEqual(it.all()[0].status, .shaky)
        XCTAssertEqual(it.all().first { $0.status == .missing }?.isOpen, true)
    }

    func testMistakesOutsideTheLinesGetLinesOfTheirOwn() {
        let it = Lines()
        func fix(_ text: String, _ best: String) -> Fix {
            let path = GameTests.moves(text), best = Move(uci: best)!
            let verdict = Verdict(best: best, bestScore: 0, playedScore: 0)
            let chance = MissedChance(side: .white, path: path, position: path.position, move: best, verdict: verdict, games: ["g"], latest: .now)
            return Fix(
                opening: "King's Pawn Game", source: .missed(chance),
                puzzles: [Puzzle(side: .white, path: path, best: best, mistake: nil, games: 1)], weight: 1)
        }
        let far = ["a6", "b6", "d6", "g6"].map { fix("1. e4 e5 2. Nc3 \($0)", "g1f3") }
        let extra = it.all(far).filter { $0.isOpen && $0.status == .shaky }
        XCTAssertEqual(extra.count, 3, "only the costliest")
        XCTAssertEqual(extra[0].puzzles.values.first, far[0].puzzle)
        // Where the repertoire plays something else than the engine would, its line stays as it is.
        let other = it.all([fix("1. e4 c5", "b1c3")])
        XCTAssertEqual(other.first { $0.path.notation == "1. e4 c5 2. Nf3" }?.status, .new)
    }

    func testGroupsSplitUntilTheyAreShortEnoughToRead() {
        let tree = GameTree(side: .white, games: ["e5", "e5", "c5"].enumerated().map { GameTests.game("1. e4 \($1)", .win, day: $0) })
        func line(_ text: String) -> OpeningLine { OpeningLine(path: GameTests.moves(text), status: .new, isOpen: false, puzzles: [:], games: 0) }
        let few = [line("1. e4 c5 2. Nf3"), line("1. e4 e5 2. Nf3")]
        XCTAssertEqual(LineGroup.of(few, tree: tree).map(\.path.notation), ["1. e4"])
        let many = ["a6", "b6", "d6", "g6", "h6", "Nc6"].map { line("1. e4 e5 2. Nf3 \($0) 3. Nc3") }
        let groups = LineGroup.of([few[0]] + many, tree: tree)
        XCTAssertEqual(groups.map { Array($0.path.prefix($0.heads[0])).notation }, ["1. e4 e5", "1. e4 c5"])
        XCTAssertEqual(groups.map(\.games), [2, 1])
        let queenPawn = many.map { line($0.path.notation.replacingOccurrences(of: "2. Nf3", with: "2. d4")) }
        XCTAssertEqual(Set(LineGroup.of([few[0]] + many + queenPawn, tree: tree).map(\.heads)), [[2, 3], [2]])
        XCTAssertEqual(Set(groups[0].rows.map(\.forks)), [[4]])
        XCTAssertEqual(groups[1].rows.map(\.forks), [[]])
        let nested = LineGroup.of([line("1. e4 e5 2. Nf3"), line("1. e4 e5 2. Nf3 a6")], tree: tree)
        XCTAssertEqual(nested.map { $0.rows.map(\.forks) }, [[[], [4]]], "a line can go on where another ends")
        XCTAssertEqual(LineGroup.of([], tree: tree), [])
    }

    func testAnswersComeFromTheRepertoireThenHabitsUnlessBad() {
        let tree = GameTree(side: .black, games: (0..<3).map { GameTests.game("1. e4 d5 2. exd5", .win, day: $0, side: .black) })
        let habits = tree.habits(minimum: 2)
        XCTAssertEqual(habits.count, 1)
        func verdict(_ score: Int) -> [String: Verdict] { [habits[0].id: Verdict(best: Move(uci: "e7e5")!, bestScore: -20, playedScore: score)] }
        let none = Repertoire(side: .black)
        var sicilian = none
        sicilian.add(GameTests.moves("1. e4 c5"))
        let fine = answerPuzzles(habits: habits, verdicts: verdict(-50), repertoire: none)
        XCTAssertEqual(fine.map(\.best.uci), ["d7d5"])
        XCTAssertNil(fine[0].mistake)
        let bad = answerPuzzles(habits: habits, verdicts: verdict(-300), repertoire: none)
        XCTAssertEqual(bad.map(\.best.uci), ["e7e5"])
        XCTAssertEqual(bad[0].mistake?.uci, "d7d5")
        XCTAssertEqual(answerPuzzles(habits: habits, verdicts: [:], repertoire: sicilian).map(\.best.uci), ["c7c5"])
        XCTAssertEqual(answerPuzzles(habits: habits, verdicts: [:], repertoire: none), [])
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
                let found = book.ideas(in: position, for: side).map { $0.route.map(squareName).joined() }.joined(separator: " ")
                XCTAssertEqual(found, wanted, "\(side) in \(parts[0])")
            }
        }
    }

    func testTexts() throws {
        let book = StrategyBook(tsv: try file("../Resources/plans.tsv"))
        let position = Position(fen: "r1bq1rk1/p3bppp/2n1pn2/1ppp4/4P3/3P1NP1/PPPN1PBP/R1BQR1K1 w - -")!
        let own = Strategy(side: .white, ideas: book.ideas(in: position, for: .white))
        XCTAssertEqual(own.title(opponent: position.king(.black)!), "Attack the king")
        XCTAssertEqual(own.text(in: position, reader: .white), "Push e5, which attacks their knight on f6. Then push h4 and bring your knight to f1.")
        XCTAssertEqual(own.ideas.map(\.name), ["e5", "h4", "Nf1"])
        let unsound = Set(own.ideas.map { $0.moves[0] })
        XCTAssertTrue(book.ideas(in: position, for: .white, without: unsound).allSatisfy { !unsound.contains($0.moves[0]) })
        let theirs = Strategy(side: .black, ideas: [Idea(kind: .pawn, route: [33, 25]), Idea(kind: .pawn, route: [48, 32, 24])])
        XCTAssertEqual(theirs.title(opponent: position.king(.white)!), "Pawns on the queenside")
        XCTAssertEqual(theirs.text(in: position, reader: .white), "They want to push b4 and push the a-pawn to a4.")
        XCTAssertEqual(Idea(kind: .king, route: [4, 6]).text(owner: "your"), "castle short")
    }

    func testProgress() {
        let knight = Idea(kind: .knight, route: [11, 5, 15, 30]) // d2-f1-h2-g4
        func check(_ moves: String, _ isDone: Bool, _ rest: Idea?, line: UInt = #line) {
            let found = knight.after(moves.split(separator: " ").map { Move(uci: String($0))! })
            XCTAssertEqual(found.isDone, isDone, line: line)
            XCTAssertEqual(found.rest, rest, line: line)
        }
        check("e4e5 f6d7", false, knight)
        check("d2f1 a7a5", false, Idea(kind: .knight, route: [5, 15, 30]))
        check("d2f1 a7a5 f1h2 a5a4 h2g4", true, nil)
        check("d2f1 a7a5 f1e3 a5a4 e3g4", true, nil) // another way there counts too
        check("d2b3", false, nil)
        check("e4e5 b4d2", false, nil) // taken
    }
}

final class PlacesTests: XCTestCase {
    private func resource(_ name: String) throws -> String {
        try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../Resources/\(name)"), encoding: .utf8)
    }

    func testEveryOpeningHasAPlace() throws {
        let places = Places(try resource("places.txt"))
        let drawn = ["Sicilian Defense", "Queen's Gambit Declined", "Petrov's Defense", "King's Indian Attack", "Réti Opening"]
        XCTAssertEqual(Set(drawn.compactMap(places.of).map(ObjectIdentifier.init)).count, drawn.count, "each has its own")
        for name in ["Modern Defense", "Owen Defense", "Other"] {
            let place = try XCTUnwrap(places.of(name))
            XCTAssertGreaterThan(place.windows, 10)
            XCTAssertTrue(place === places.of(name))
        }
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

    func testMapShowsWhatIsPlayedMost() throws {
        func games(_ count: Int, _ side: Side, _ moves: String, _ outcome: Outcome = .win, day: Double = 1000) -> [Game] {
            (0..<count).map {
                Game(
                    url: "\(moves)\(side)\($0)", date: Date(timeIntervalSince1970: day * 86_400 + Double($0)), timeClass: "blitz", side: side, outcome: outcome,
                    opponent: "x", moves: parseMoves(pgn: moves, limit: Game.plies))
            }
        }
        let all = games(30, .white, "1. Nf3 d5 2. g3 Nf6 3. Bg2 e6") + games(12, .black, "1. e4 d5 2. exd5 Qxd5", .loss)
            + games(4, .white, "1. e4 d5 2. exd5 Qxd5") + games(1, .black, "1. b4 e5")
            + games(100, .black, "1. e4 d6 2. d4 Nf6 3. Nc3 g6", day: 100)
        let book = OpeningBook(tsv: try resource("openings.tsv"))
        var trees: [Side: GameTree] = [:], plans: [Side: [OpeningPlan]] = [:]
        for side in Side.allCases {
            let tree = GameTree(side: side, games: all)
            trees[side] = tree
            plans[side] = OpeningPlan.all(side: side, results: tree.openingResults(book: book), fixes: [], lines: [:])
        }
        let map = OpeningMap(plans: plans, lines: { _, _ in [] })
        XCTAssertEqual(map.stops.map(\.name), ["King's Indian Attack", "Scandinavian Defense"])
        XCTAssertEqual(map.others, 2, "neither one game nor many old ones make a place")
        XCTAssertEqual(map.stops[1].games, 16)
        XCTAssertEqual(map.stops[1].side, .black)
        XCTAssertEqual(map.stops[1].score, 0.25, accuracy: 0.001)
    }

    func testLinesAreCalledByTheirVariation() throws {
        let book = OpeningBook(tsv: try resource("openings.tsv"))
        func titles(_ lines: [String]) -> [LineTitles] {
            let own = lines.map { OpeningLine(path: parseMoves(pgn: $0, limit: Game.plies), status: .new, isOpen: false, puzzles: [:], games: 0) }
            return LineTitles.of(LineGroup.of(own, tree: GameTree(side: .black, games: [])), opening: "Scandinavian Defense", book: book)
        }
        let start = "1. e4 d5 2. exd5 Qxd5 3. "
        XCTAssertEqual(
            titles([start + "Nc3 Qa5 4. d4 Nf6", start + "Nc3 Qa5 4. b4 Qxb4", start + "Nf3 Bg4"]).first?.rows,
            ["Main Line, Mieses Variation", "Main Line, Leonhardt Gambit", "3.\u{A0}Nf3"])
        XCTAssertEqual(book.variation(of: parseMoves(pgn: "1. e4 d5", limit: 9), in: "Scandinavian Defense"), nil)
        XCTAssertEqual(book.variation(of: parseMoves(pgn: "1. e4 d5", limit: 9), in: "Dutch Defense"), nil)
    }

    func testSignsAreShort() {
        XCTAssertEqual(signName("Sicilian Defense"), "Sicilian")
        XCTAssertEqual(signName("King's Indian Attack"), "King's Indian Attack")
        XCTAssertEqual(signName("Bishop's Opening"), "Bishop's Opening")
    }
}
