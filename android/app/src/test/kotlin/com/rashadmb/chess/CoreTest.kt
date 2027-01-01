package com.rashadmb.chess

import com.rashadmb.chess.core.*
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun moves(text: String) = parseMoves(text, 100)
private fun move(uci: String) = Move.of(uci)!!

private fun game(text: String, outcome: Outcome, day: Int = 0, side: Side = Side.WHITE) =
    Game("$day", day * 86_400L, "blitz", side, outcome, "x", moves(text))

/** The same cases as Tests/CoreTests.swift, so that both apps behave the same. */
class CoreTest {
    private fun perft(p: Position, depth: Int): Int =
        if (depth == 0) 1 else p.legalMoves().sumOf { perft(p.after(it), depth - 1) }

    @Test fun moveCounts() {
        assertEquals(8902, perft(Position.START, 3))
        assertEquals(2039, perft(Position.of("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq -")!!, 2))
        assertEquals(2812, perft(Position.of("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - -")!!, 3))
        assertEquals(9467, perft(Position.of("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq -")!!, 3))
    }

    @Serializable
    private class Line(val sans: List<String>, val epds: List<String>)

    /** Notation and positions of random games, compared with python-chess. */
    @Test fun randomGames() {
        val text = File(System.getProperty("fixtures"), "random-games.json").readText()
        for (line in Json.decodeFromString<List<Line>>(text)) {
            var p = Position.START
            line.sans.zip(line.epds).forEach { (san, epd) ->
                val move = p.move(san) ?: throw AssertionError("$san in ${p.epd}")
                assertEquals(san, p.san(move))
                assertEquals(move, Move.of(move.uci))
                p = p.after(move)
                assertEquals(epd, p.epd)
                assertEquals(p, Position.of(epd))
                assertEquals(p.key, Position.of(epd)!!.key)
            }
        }
    }

    @Test fun chessComArchive() {
        val pgn = """[Event \"Live Chess\"]\n[Termination \"a (b) won {x}\"]\n\n1. e4 {[%clk 0:02:59.9]} 1... c5 {[%clk 0:02:58]} """ +
            """2. Nf3 $1 {[%clk 0:02:57]} (2. c3 d5 (2... e6)) 2... d6 3. Bb5+ 1-0\n"""
        fun entry(rules: String) = """{"url":"https://www.chess.com/game/live/1","pgn":"$pgn","time_control":"180",
            "end_time":1700000000,"rated":true,"time_class":"blitz","rules":"$rules",
            "white":{"rating":1500,"result":"timeout","username":"Someone"},
            "black":{"rating":1500,"result":"win","username":"Me"}}"""
        val game = ChessCom.parse("""{"games":[${entry("chess")},${entry("chess960")}]}""", "me").single()
        assertEquals(Side.BLACK, game.side)
        assertEquals(Outcome.WIN, game.outcome)
        assertEquals("Someone", game.opponent)
        assertEquals("1. e4 c5 2. Nf3 d6 3. Bb5+", game.moves.notation)
    }

    @Test fun compactMoveNumbersAndLimit() {
        assertEquals(4, moves("1.e4 e5 2.Nf3 Nc6 *").size)
        assertEquals(3, parseMoves("1. e4 e5 2. Nf3 Nc6", 3).size)
    }

    @Test fun treeMergesTranspositions() {
        val tree = GameTree(Side.WHITE, listOf(
            game("1. d4 Nf6 2. c4 e6", Outcome.WIN), game("1. c4 Nf6 2. d4 e6", Outcome.LOSS),
            game("1. e4 e5", Outcome.DRAW, side = Side.BLACK)))
        val node = tree[moves("1. d4 Nf6 2. c4").position.key]!!
        assertEquals(Tally(1, 0, 1), node.tally)
        assertEquals(1, node.branches.size)
        assertEquals(2, tree[Position.START.key]!!.tally.total)
    }

    private fun spot(text: String, move: String? = null) = Spot(Side.WHITE, moves(text), move?.let(::move))

    @Test fun missedPositionsComeBackAfterTwoOthers() {
        val all = listOf("1. e4 e5", "1. d4 d5", "1. c4 c5", "1. b3 b6").map { spot(it) }
        val other = Queue(listOf(spot("1. g3 g6")), "b")
        var queue = Queue(all, "a")
        fun next(missed: Boolean) = queue.next(missed) { other }.also { queue = it }.spots[0].path
        assertEquals(all[1].path, next(missed = true))
        assertEquals(all[2].path, next(missed = false))
        assertEquals("after two others", all[0].path, next(missed = false))
        assertEquals(all[3].path, next(missed = false))
        assertEquals("the next hole", other.spots[0].path, next(missed = true))
        assertEquals("b", queue.hole)
        assertEquals("what was missed at the end of a hole comes back too", all[3].path, next(missed = false))
    }

    @Test fun singleMistakesAreRanked() {
        val games = (0..3).map { game("1. e4 e5 2. Nf3 Nc6 3. h4 d5", Outcome.LOSS, it) } + game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng1 Nxe4", Outcome.LOSS, 4)
        val all = OwnMove.of(games)
        fun mistakes(score: Int) = mistakes(
            all, all.filter { it.move.uci in listOf("h2h4", "f3g1") }.associate { it.id to Verdict(move("f1b5"), 60, score) }, emptyList())
        assertEquals(listOf("h2h4", "f3g1"), mistakes(-200).map { it.move!!.uci })
        assertEquals(4, mistakes(-200)[0].games)
        assertEquals("a small slip is only a style", emptyList<Spot>(), mistakes(-60))
    }

    @Test fun frequentPositionsThatGoBadlyComeFirst() {
        val bad = "1. e4 c5 2. Nf3 d6 3. d4 cxd4 4. Nxd4 Nf6"
        val good = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6"
        val tree = GameTree(Side.WHITE, (0..4).map { game(good, Outcome.WIN, it) } + (0..3).map { game(bad, Outcome.LOSS, it) })
        assertEquals(moves("1. e4 c5 2. Nf3 d6 3. d4 cxd4"), tree.frequent()[0].path)
        assertEquals(listOf(6, 8), tree.frequent(moves("1. e4 e5")).map { it.path.size })
    }

    // Holes

    /** Six games with White: in some, 4. Re1 allows Bxf2+. */
    private val fallen = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. Re1"
    private val safe = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3"

    /** The holes when the engine calls 5. Re1 a mistake that costs [cost] and allows [answers]. */
    private fun holes(games: List<Game>, cost: Int = 300, answers: List<String> = listOf("c5f2")): List<Hole> {
        val all = OwnMove.of(games)
        val glances = glances(all, cost, answers)
        val look = Look(move("d2d3"), 0, -cost, answers.map { Look.Answer(move(it), cost) })
        return Holes.find(all, Holes.suspects(all, glances), all.filter { it.move.uci == "f1e1" }.associate { it.id to look }) { "Italian Game" }
    }

    private fun glances(all: List<OwnMove>, cost: Int, answers: List<String> = listOf("c5f2")): Map<Long, Glance> {
        val glances = HashMap<Long, Glance>()
        for (item in all) {
            glances[item.position.key] = Glance(0, move("d2d3"))
            glances.putIfAbsent(item.after.key, Glance(0, move("a7a6")))
        }
        for (item in all) if (item.move.uci == "f1e1") glances[item.after.key] = Glance(cost, move(answers[0]))
        return glances
    }

    @Test fun theSearchGoesOnWhereItStopped() {
        val old = game("$safe d6", Outcome.WIN, 0)
        val new = game("$fallen d6", Outcome.WIN, 1)
        val known = glances(OwnMove.of(listOf(old)), 0)
        assertEquals("only the new game is left", setOf(old.url), Holes.searched(OwnMove.of(listOf(old, new)), known))
        assertEquals(emptySet<String>(), Holes.searched(OwnMove.of(listOf(old, new)), emptyMap()))
        val mate = OwnMove.of(listOf(game("1. e4 f6 2. d4 g5 3. Qh5#", Outcome.WIN, 2)))
        assertEquals("there is nothing to look at after mate", 1, Holes.searched(mate, glances(mate, 0) - mate.last().after.key).size)
    }

    @Test fun theCostliestSingleMistakeIsFoundWithoutAHole() {
        val all = OwnMove.of(listOf(game("$fallen Bxf2+", Outcome.LOSS, 0), game("$safe d6", Outcome.WIN, 1)))
        assertEquals(listOf("f1e1"), Holes.costliest(all, glances(all, 300), 8).map { it.move.uci })
        assertEquals("a style", 0, Holes.costliest(all, glances(all, 100), 8).size)
        assertEquals(0, holes(all.map { it.game }.distinct()).size)
    }

    @Test fun holesAreMistakesThatComeBack() {
        val fell = (0..2).map { game("$fallen ${if (it == 1) "Bxf2+" else "d6"}", Outcome.LOSS, it) }
        val out = (3..8).map { game("$safe d6", Outcome.WIN, it) }
        val hole = holes(fell + out).single()
        assertEquals(List(3) { true } + List(6) { false }, hole.games)
        assertEquals(listOf(3, 1, 6), listOf(hole.fell, hole.punished, hole.streak))
        assertEquals(moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6"), hole.spots.single().path)
        assertEquals("f1e1" to "c5f2", hole.spots[0].move!!.uci to hole.spots[0].answer!!.uci)
        assertTrue("three times in a row can't be luck after three in three", hole.needed == 3 && hole.isClosed)
        assertFalse(holes(fell + out.take(2)).single().isClosed)
        assertTrue(hole.isConfirmed)
        val twice = holes(fell.take(2) + out.take(1)).single()
        assertFalse("twice is not a habit", twice.isConfirmed || twice.isClosed)
        assertEquals("once is a slip", 0, holes(fell.take(1) + out).size)
        assertEquals("a style", 0, holes(fell + out, cost = 100).size)
        val later = game("1. d4 d5 2. c4 e6", Outcome.WIN, 200)
        assertEquals("what isn't met any more is no hole", 0, holes(fell + later).size)
        assertEquals(hole, Json.decodeFromString(Hole.serializer(), Json.encodeToString(Hole.serializer(), hole)))
    }

    @Test fun holesAreGroupedByTheAnswer() {
        // The same answer after another move order is the same hole.
        val other = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O d6 5. Re1"
        val games = (0..1).map { game(fallen, Outcome.LOSS, it) } + game(other, Outcome.LOSS, 2)
        val hole = holes(games).single()
        assertEquals(listOf(2, 1), hole.spots.map { it.games })
        assertEquals("a quiet answer has to follow the same move", 1, holes(games, answers = listOf("a7a5")).size)
    }

    @Test fun glancesArePacked() {
        for ((score, uci) in listOf(-9999 to "h7h8q", 0 to "a1a2", 312 to "e2e4", -1 to "e8g8")) {
            val glance = Glance(score, move(uci))
            assertEquals(score to uci, glance.score to glance.best.uci)
        }
    }

    @Test fun playerProfile() {
        val profile = """{"username":"someone","joined":1577836800,"status":"premium","league":"Silver","followers":3}"""
        val stats = """{"chess_blitz":{"last":{"rating":1610,"date":1,"rd":30},"best":{"rating":1702,"date":1,"game":"x"},
            "record":{"win":60,"loss":30,"draw":10}},"chess_daily":{"last":{"rating":900,"date":1,"rd":90},"record":{"win":500,"loss":0,"draw":0}},
            "tactics":{"highest":{"rating":2100,"date":1},"lowest":{}},"fide":0}"""
        val player = Player.of("someone", profile, stats)
        assertEquals(Player.Rating(1610, 1702, 60, 10, 30), player.ratings["blitz"])
        assertEquals("blitz" to 2020, player.favorite to player.since)
        assertEquals(2100 to Player.Level.ADVANCED, player.puzzles to player.level)
        val games = listOf(game("1. e4", Outcome.WIN, 3), game("1. e4", Outcome.WIN, 5), game("1. e4", Outcome.WIN, 40))
        assertEquals(mapOf("1970-01" to mapOf("blitz" to 2), "1970-02" to mapOf("blitz" to 1)), player.with(games).activity)
        assertNull("a new account has no ratings", Player.of("x", "{}", "{}").favorite)
    }

    private fun review(game: Game, verdicts: Map<String, Verdict>, strictness: Strictness = Strictness.NORMAL, all: List<Game> = listOf(game)) =
        GameReview.of(game, OpeningBook(""), verdicts, GameTree(game.side, all), strictness)

    @Test fun strictness() {
        // Around an equal position, 11 centipawns are worth about 1 point.
        val text = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6"
        val game = game(text, Outcome.WIN)
        fun levels(costs: List<Int>, games: Int = 1): List<Boolean?> {
            val verdicts = game.ownMoves.zip(costs).associate { (move, cost) -> move.id to Verdict(move("a2a3"), cost / 2, cost / 2 - cost) }
            val all = (0 until games).map { game(text, Outcome.WIN, it) }
            return Strictness.entries.map { level -> review(game, verdicts, level, all)?.let { it.slip == null } }
        }
        assertEquals(listOf(false, false, false), levels(listOf(0, 0, 0, 300)))
        assertEquals(listOf(true, false, false), levels(listOf(0, 0, 0, 200)))
        assertEquals(listOf(true, true, false), levels(listOf(0, 0, 0, 125)))
        assertEquals(listOf(true, true, true), levels(listOf(80, 80, 80, 80)))
        assertEquals("it works in practice", listOf(true, true, true), levels(listOf(0, 0, 0, 125), games = 20))
        assertEquals(listOf(true, false, false), levels(listOf(0, 0, 0, 200), games = 20))

        val verdicts = game.ownMoves.zip(listOf(0, 200, 300, 250)).associate { (move, cost) -> move.id to Verdict(move("a2a3"), 0, -cost) }
        assertEquals("the costliest, not the first", "f1c4", review(game, verdicts)!!.slip!!.move.uci)
        assertNull("one move hasn't been judged", review(game, verdicts - game.ownMoves.last().id))
        val unchecked = GameReview.unchecked(game, OpeningBook(""))
        assertFalse(unchecked.isChecked)
        assertEquals("it is listed where its opening ends", game.moves, unchecked.path)
    }

    /** The best line in a position, written as in a game. */
    private fun best(before: String, line: String, score: Int): ScoredMove =
        moves("$before $line").drop(moves(before).size).let { ScoredMove(it[0], score, it) }

    private fun text(fact: Fact) = "${fact.label}: ${fact.value}"

    @Test fun commentsOnCostlyMoves() {
        fun wrong(before: String, played: String, reply: String, score: Int) = text(Comments.wrong(
            moves(before).position, moves("$before $played").last(), best("$before $played", reply, score)))
        assertEquals("Costs: a pawn", wrong("1. e4 e5 2. Qh5", "2... a6", "3. Qxe5+ Be7", 100))
        assertEquals("Costs: the game", wrong("1. e4 e5 2. Bc4 Nc6 3. Qh5", "3... Nf6", "4. Qxf7#", 9999))
        assertEquals("Position: Slightly worse", wrong("1. e4", "1... f6", "2. Nf3 d6", 90))
        assertEquals(
            "Costs: knight for pawn",
            wrong("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3 O-O", "6. Ng5", "6... h6 7. Nxf7 Rxf7 8. Nc3", 200))
        assertEquals("Then comes: d4", wrong("1. e4", "1... f6", "2. Nf3 d6 3. d4", 190))
        assertEquals("Position: Clearly worse", wrong("1. e4", "1... f6", "2. Nf3 d6", 190))
        assertEquals("Position: Advantage gone", wrong("1. e4 e5 2. Nf3 a6", "3. h4", "3... d6 4. Nc3", 0))
        assertEquals("Leads to: mate", wrong("1. e4", "1... f6", "2. Nf3 d6", 9995))
    }

    @Test fun commentsOnGoodMoves() {
        fun right(before: String, line: String, threat: Threat? = null, reply: ScoredMove? = null, own: Threat? = null) =
            text(Comments.right(moves(before).position, best(before, line, 50), moves(before).lastOrNull(), threat, reply, own))
        assertEquals("Position: Checkmate", right("1. e4 f6 2. d4 g5", "3. Qh5#"))
        assertEquals("Wins: a pawn", right("1. e4 e5 2. Nf3 a6", "3. Nxe5 d6 4. Nf3"))
        assertEquals("taking back explains itself", "Position: Slightly better", right("1. e4 d5 2. exd5", "2... Qxd5 3. Nc3 Qa5"))
        val threat = Threat(move("h5e5"), "Qxe5+")
        assertEquals("Stops: Qxe5+", right("1. e4 e5 2. Qh5", "2... Qe7 3. Nc3 Nf6 4. Qh4", threat = Threat(move("h5e8"), "Qxe5+")))
        assertEquals(
            "Defuses: Qxe5+",
            right("1. e4 e5 2. Qh5", "2... Nc6 3. Nc3", threat, best("1. e4 e5 2. Qh5 Nc6", "3. Bc4 g6", 0)))
        val own = Threat(move("h5f7"), "Qxf7#")
        assertEquals("Threatens: Qxf7#", right("1. e4 e5 2. Bc4 Nc6", "3. Qh5 g6", own = own))
        assertEquals("Threatens: Bxf7+", right("1. e4", "1... e5", own = Threat(own.move, "Bxf7+")))
        assertEquals("Position: Slightly better", right("1. e4", "1... e5 2. Nf3"))
    }

    @Test fun threats() {
        val quiet = moves("1. e4 e5 2. Qh5 Nf6").position
        // White has just attacked e5, and it is Black's move.
        val position = moves("1. e4 e5 2. Qh5").position
        val passed = position.withTurn(Side.WHITE)
        val taking = passed.move("Qxe5+")!!
        val line = listOf(taking, passed.after(taking).move("Be7")!!)
        assertEquals(Threat(taking, "Qxe5+"), Comments.threat(position, 0, ScoredMove(taking, 200, line)))
        assertNull("it changes little", Comments.threat(position, 0, ScoredMove(taking, 50, line)))
        assertNull("nothing is taken", Comments.threat(quiet, 0, ScoredMove(move("e8e7"), 300)))
    }

    @Test fun linesShowOwnAndOpponentMoves() {
        val lines = listOf("1. e4 e5 2. Nf3 Nc6" to 6, "1. e4 c5 2. Nf3 d6" to 5, "1. d4 d5 2. c4 e6" to 4, "1. d4 Nf6" to 3, "1. b3 e5" to 2, "1. g3 e5" to 1)
        val tree = GameTree(Side.WHITE, lines.flatMap { (text, count) -> (0 until count).map { game(text, Outcome.WIN, it) } })
        val book = OpeningBook("${moves("1. e4 c5").position.epd}\tB20\tSicilian Defense\n")
        val names = OpeningNames(book, tree)
        fun text(map: LineMap) = map.nodes.map { if (it.more != null) "+${it.more}" else it.path.notation }
        val map = LineMap.of(tree, names, emptyList(), 8)
        assertEquals(listOf("", "1. e4", "1. e4 e5", "1. e4 c5", "1. d4", "1. d4 d5", "1. d4 Nf6", "1. b3", "1. b3 e5", "1. g3"), text(map))
        assertEquals(6, map.rows)
        assertEquals("Sicilian Defense", map.nodes[3].name)
        assertEquals("a branch stands between those that follow it", (map.nodes[2].row + map.nodes[3].row) / 2, map.nodes[1].row, 0.001)
        assertEquals(21, map.nodes[0].tally.total)

        val small = LineMap.of(tree, names, emptyList(), 3)
        assertEquals(listOf("", "1. e4", "1. d4", "+2"), text(small).filterNot { " " in it.drop(3) })
        assertTrue(small.rows <= 3)
        val rest = LineMap.of(tree, names, emptyList(), 3, skipped = 2)
        assertEquals(listOf("", "1. b3", "1. b3 e5", "1. g3", "+0"), text(rest))
    }

    @Test fun vagueNamesGiveWayToWhatFollows() {
        val book = OpeningBook(listOf("1. e4 e5" to "King's Pawn Game", "1. e4 e5 2. Nf3" to "King's Knight Opening", "1. e4 e5 2. Nf3 Nc6 3. Bc4" to "Italian Game",
            "1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6" to "Italian Game: Two Knights Defense").joinToString("") { (text, name) -> "${moves(text).position.epd}\tC\t$name\n" })
        val tree = GameTree(Side.WHITE, (0..2).map { game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6", Outcome.WIN, it) } + game("1. e4 e5 2. Nf3 d6", Outcome.WIN))
        val names = OpeningNames(book, tree)
        assertEquals("Italian Game", names.of(moves("1. e4 e5 2. Nf3")))
        assertEquals("King's Knight Opening", OpeningNames(book, GameTree(Side.WHITE)).of(moves("1. e4 e5 2. Nf3")))
        assertEquals(listOf("Italian Game: Two Knights Defense", "Italian Game"), names.all(moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6")).take(2))
        assertEquals("Two Knights Defense", "Italian Game: Two Knights Defense".variation)
        assertNull(names.of(moves("1. d4")))
    }

    /** The format of https://lichess.org/api/cloud-eval, with castling as the king taking its rook. */
    @Test fun cloudEvaluation() {
        fun read(text: String, position: Position) =
            Json { ignoreUnknownKeys = true }.decodeFromString<CloudEvaluation>(text).moves(position)
        val before = moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 Nf6 4. d3").position
        val found = read(
            """{"fen":"x","knodes":1,"depth":40,"pvs":[{"moves":"e8h8 e1h1 d7d6","cp":25},{"moves":"f8c5 e1g1","mate":-3}]}""",
            moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 Nf6 4. d3 Bc5 5. c3").position).single() // f8c5 isn't legal here
        assertEquals(listOf("e8g8", "e1g1", "d7d6"), found.line.map { it.uci })
        assertEquals(-25, found.score)
        assertEquals(9994, read("""{"depth":40,"pvs":[{"moves":"f8c5 e1h1","mate":-3}]}""", before).single().score)
    }

    private val strategies by lazy { StrategyBook(File(System.getProperty("resources"), "plans.tsv").readText()) }

    /** The same plans as tools/make_plans.py finds. */
    @Test fun strategies() {
        for (line in File(System.getProperty("fixtures"), "plans.tsv").readLines()) {
            val (fen, own, theirs) = line.split('\t')
            val position = Position.of(fen)!!
            for ((side, wanted) in listOf(position.turn to own, position.turn.other to theirs)) {
                val found = strategies.ideas(position, side, limit = 3).joinToString(" ") { idea -> idea.route.joinToString("") { squareName(it) } }
                assertEquals("$side in $fen", wanted, found)
            }
        }
    }

    @Test fun strategiesAreFilledUp() {
        val position = Position.of("r1bq1rk1/p3bppp/2n1pn2/1ppp4/4P3/3P1NP1/PPPN1PBP/R1BQR1K1 w - -")!!
        val own = strategies.ideas(position, Side.WHITE, limit = 3)
        val hidden = own.map { it.moves.first() }.toSet()
        assertTrue(strategies.ideas(position, Side.WHITE, hidden).none { it.moves.first() in hidden })
        val line = listOf("c2c3", "h7h6", "e4d5", "e6d5").map(::move)
        assertEquals("without the capture", own + Idea(Kind.PAWN, listOf(10, 18)), StrategyBook.fill(own, position, Side.WHITE, line))
        val onward = parseMoves("1. a3 a6 2. a4 a5 3. h3 h6 4. c3", 7)
        assertEquals("one arrow for each piece", listOf(8, 15, 10), StrategyBook.fill(emptyList(), Position.START, Side.WHITE, onward).map { it.route[0] })
        assertEquals("captures are better than nothing", 2, StrategyBook.fill(emptyList(), position, Side.WHITE, line).size)
    }

    @Test fun guardsAndPunishments() {
        val before = moves("1. Nf3 d5 2. g3 Nf6 3. Bg2 Nc6 4. d3 e5 5. Nbd2 Bc5 6. O-O O-O").position
        assertEquals("f1f2", Comments.lostGuard(before, move("f1e1"), 13)?.uci)
        assertNull("still guarded", Comments.lostGuard(before, move("a2a3"), 13))
        val line = listOf("c5f2", "g1f2", "f6g4", "f2g1", "g4e3").map(::move)
        assertEquals("until nothing is lost for good, three moves", 3, Comments.plies(before, move("f1e1"), line))
        val scholar = moves("1. e4 e5 2. Bc4 Nc6 3. Qh5").position
        assertEquals("mate", 1, Comments.plies(scholar, move("g8f6"), listOf(move("h5f7"))))
    }
}

class PlacesTest {
    private fun resource(name: String) = File(System.getProperty("resources"), name).readText()
    private val places by lazy { Places(resource("places.txt")) }

    @Test fun everyOpeningHasAPlace() {
        val drawn = listOf("Sicilian Defense", "Queen's Gambit Declined", "Petrov's Defense", "King's Indian Attack", "Réti Opening")
        assertEquals("each has its own", drawn.size, drawn.map { places.of(listOf(it)) }.toSet().size)
        assertSame(places.of(listOf("Modern Defense")), places.of(listOf("Modern Defense: Pseudo", "Modern Defense")))
        assertSame(
            "a side line keeps the place of its opening",
            places.of(listOf("Italian Game")), places.of(listOf("Bishop's Opening", "Italian Game: Two Knights Defense")))
        assertTrue(places.of(emptyList()).openings.isEmpty())
    }

    @Test fun movesAlongItsKeyFrames() {
        fun frame(time: Float, x: Float) = PlaceDrawing.Frame(time, x, 0f, 0f, 1f, 1f, 0f, 1f)
        fun group(alternates: Boolean) =
            PlaceDrawing.Item.Group(emptyList(), 0f, 0f, 2f, 0f, alternates, true, listOf(frame(0f, 0f), frame(0.5f, 10f), frame(1f, 40f)), emptyList(), null)
        assertEquals(5f, group(false).frame(0.5f).x, 0.001f)
        assertEquals(25f, group(false).frame(1.5f).x, 0.001f)
        assertEquals(5f, group(false).frame(2.5f).x, 0.001f)
        assertEquals("on the way back", 25f, group(true).frame(2.5f).x, 0.001f)
    }
}

class LessonTest {
    private fun resource(name: String) = File(System.getProperty("resources"), name).readText()
    private val courses by lazy { Courses(resource("lessons.tsv")) }
    private fun games(text: String, side: Side, won: Int, lost: Int) =
        List(won + lost) { game(text, if (it < won) Outcome.WIN else Outcome.LOSS, it, side).copy(url = "$text $it") }

    /** The file can be edited by hand, so everything in it is checked. */
    @Test fun everyLessonCanBePlayed() {
        val places = Places(resource("places.txt"))
        assertEquals(10, courses.all.size)
        assertEquals("each has its own picture", 10, courses.all.map { places.of(listOf(it.name)) }.toSet().size)
        val text = resource("lessons.tsv").lines().map { it.split('\t') }
        val all = courses.all.flatMap { it.lessons }
        assertEquals("every move is legal", text.filter { it[0] == "lesson" }.map { it[5].split(' ').size }, all.map { it.line.size })
        assertEquals(all.size, all.map { it.id }.toSet().size)
        for (lesson in all) {
            val own = lesson.side.ordinal
            assertEquals("${lesson.title} ends with the player's move", 1 - own, lesson.line.size % 2)
            assertEquals("${lesson.title} is about the opponent's move", 1 - own, lesson.ply % 2)
            assertTrue(lesson.ply < lesson.line.size)
            for (ply in own until lesson.line.size step 2) assertTrue("${lesson.title}, move ${ply / 2 + 1}", courses.step(lesson.line.take(ply + 1)) != null)
            var position = lesson.line.position
            for (move in lesson.plan) {
                position = position.withTurn(lesson.side)
                assertTrue("${lesson.title}, plan ${move.uci}", position.isLegal(move))
                position = position.after(move)
            }
        }
    }

    @Test fun gamesOfALesson() {
        val course = courses["Italian Game"]!!
        val (first, second) = course.lessons
        var learning = Learning()
        assertSame(first, course.next(learning))
        assertEquals(listOf(true, false), courses.games(first, learning, 0.0 to 0.0).map { it.isGuided })
        learning = learning.reach(Learning.State.LEARNED, first)
        assertEquals("an older answer comes as well", listOf(second, first, second), courses.games(second, learning, 0.9 to 0.1).map { it.lesson })
        assertEquals("known goals don't come again", listOf(false), courses.games(first, learning, 0.0 to 0.0).map { it.isGuided })
        learning = learning.reach(Learning.State.KNOWN, first).reach(Learning.State.LEARNED, first)
        assertEquals(Learning.State.KNOWN, learning.state(first))
        assertSame(second, course.next(learning))
        assertEquals(1 / 17.0, course.share(learning), 0.001)
        assertEquals(learning, Json.decodeFromString(Learning.serializer(), Json.encodeToString(Learning.serializer(), learning)))
        assertSame(first, course.drawn(0.0))
        assertSame(course.lessons.last(), course.drawn(1.0))
    }

    @Test fun gapsAreFilledByWhatWorksBest() {
        val all = games("1. d4 d5", Side.BLACK, 1, 6) + games("1. d4 Nf6", Side.BLACK, 1, 5) + games("1. d4 f5", Side.BLACK, 3, 1) +
            games("1. e4 c6", Side.BLACK, 2, 8)
        val tree = GameTree(Side.BLACK, all)
        val gaps = courses.gaps(tree, Learning())
        assertEquals("1. e4 has a steady answer", listOf(moves("1. d4")), gaps.map { it.path })
        assertEquals("Dutch Defense", gaps[0].course.name)
        assertEquals(4, gaps[0].tried?.total)
        assertTrue(courses.gaps(tree, Learning().reach(Learning.State.LEARNED, gaps[0].lesson)).isEmpty())
    }

    @Test fun linesShowWhatWasLearned() {
        val tree = GameTree(Side.WHITE, games("1. e4 c5 2. Nf3", Side.WHITE, 2, 1))
        val map = LineMap.of(
            tree, OpeningNames(OpeningBook(""), tree), moves("1. e4"), 8,
            learned = listOf(moves("1. e4 e5 2. Nf3"), moves("1. e4 c5 2. Nf3")), next = listOf(moves("1. e4 e6 2. d4")))
        val found = map.nodes.drop(1).map { "${it.move!!.uci}${if (it.isLearned) " learned" else ""}${if (it.isNext) " next" else ""} ${it.tally.total}" }
        assertEquals(listOf("c7c5 learned 3", "g1f3 learned 3", "e7e5 learned 0", "g1f3 learned 0", "e7e6 next 0", "d2d4 next 0"), found)
    }

    @Test fun aMistakeBelongsToALesson() {
        val spot = Spot(Side.WHITE, moves("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4"), move("f3e5"))
        assertEquals("The pawn on e5 is bait", courses["Italian Game"]!!.lesson(spot)?.title)
    }
}
