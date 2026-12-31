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

    @Test fun mistakesAreRankedAndForgottenOnceFixed() {
        var games = (0..3).map { game("1. e4 e5 2. Nf3 Nc6 3. h4 d5", Outcome.LOSS, it) } + game("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng1 Nxe4", Outcome.LOSS, 4)
        fun mistakes(score: Int): List<Moment> {
            val habits = GameTree(Side.WHITE, games).habits()
            val verdicts = habits.filter { it.move.uci in listOf("h2h4", "f3g1") }.associate { it.id to Verdict(move("f1b5"), 60, score) }
            return Moment.mistakes(habits, verdicts)
        }
        val found = mistakes(-200)
        assertEquals("the more frequent one first", listOf("h2h4", "f3g1"), found.map { it.move!!.uci })
        assertEquals(4, found[0].games)
        assertEquals(3 * 86_400L, found[0].date)
        assertEquals(Outcome.LOSS, found[0].outcome)
        assertEquals("a small slip is only a style", emptyList<Moment>(), mistakes(-60))
        games = games + (5..7).map { game("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6", Outcome.WIN, it) }
        assertEquals("three times something else", listOf("f3g1"), mistakes(-200).map { it.move!!.uci })
    }

    private fun moment(text: String, reason: Moment.Reason = Moment.Reason.MISTAKE) = Moment(Side.WHITE, moves(text), reason)

    @Test fun missedPositionsComeBackTwoGamesLater() {
        val all = listOf("1. e4 e5", "1. d4 d5", "1. c4 c5", "1. b3 b6", "1. g3 g6").map(::moment)
        var schedule = Schedule()
        var now: Moment? = null
        fun next(branch: Branch? = null) = schedule.next(all, now, branch).let { (moment, changed) ->
            schedule = changed
            now = moment
            all.indexOfFirst { it.id == moment!!.id }
        }
        fun close(isMissed: Boolean, slips: List<Moment> = emptyList()) {
            schedule = schedule.closed(now!!, isMissed, !isMissed, slips)
        }
        assertEquals(0, next())
        close(isMissed = true)
        assertEquals(1, next())
        close(isMissed = false)
        assertEquals(2, next())
        close(isMissed = false)
        assertEquals("two games later", 0, next())
        close(isMissed = false)
        assertEquals(3, next())
        // Passed over without a move, so it waits until the others are done.
        schedule = schedule.skipped(now!!)
        assertEquals(4, next())
        close(isMissed = false)
        assertEquals(3, next())
        close(isMissed = false)
        assertEquals("all are solved, so it starts again", 0, next())

        // A slip later in a game is a position of its own.
        val slip = moment("1. e4 e5 2. Nf3 Nc6", Moment.Reason.SLIP)
        close(isMissed = false, slips = listOf(slip))
        val branch = Branch(Side.WHITE, moves("1. e4 e5"), "King's Pawn Game")
        assertEquals("only what belongs to the branch", slip.id, schedule.next(all.filter { it in branch }, now, branch).first!!.id)
        assertEquals(schedule, Json.decodeFromString(Schedule.serializer(), Json.encodeToString(Schedule.serializer(), schedule)))
    }

    @Test fun frequentPositionsThatGoBadlyComeFirst() {
        val good = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6"
        val bad = "1. e4 c5 2. Nf3 d6 3. d4 cxd4"
        val tree = GameTree(Side.WHITE, (0..4).map { game(good, Outcome.WIN, it) } + (0..3).map { game(bad, Outcome.LOSS, it) })
        val found = Moment.frequent(tree)
        assertEquals(moves("1. e4 c5 2. Nf3 d6"), found[0].path)
        assertEquals(0.0, found[0].won, 0.0)
        assertEquals(4, found[0].games)
        assertEquals(listOf(4, 6), Moment.frequent(tree, moves("1. e4 e5")).map { it.path.size })

        val long = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6 5. O-O"
        val deep = Moment.frequent(GameTree(Side.WHITE, (0..3).map { game(bad, Outcome.LOSS, it) } + (0..2).map { game(long, Outcome.WIN, it) }))
        assertEquals("the first moves are known, so they come last", 8, deep.first().path.size)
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
    }

    @Test fun replies() {
        val tree = GameTree(Side.WHITE, listOf("e5", "e5", "e5", "c5").map { game("1. e4 $it", Outcome.WIN) })
        val played = tree[moves("1. e4").position.key]!!.branches
        for (chance in listOf(0.0, 0.5, 0.99)) assertEquals("e7e5", reply(played, emptyList(), chance)?.uci)
        val engine = listOf(ScoredMove(move("e7e5"), -20), ScoredMove(move("c7c5"), -30), ScoredMove(move("g7g5"), -200))
        assertEquals("e7e5", reply(emptyList(), engine, 0.0)?.uci)
        assertEquals("c7c5", reply(emptyList(), engine, 0.99)?.uci)
        assertNull(reply(emptyList(), emptyList(), 0.5))
    }

    /** The best line in a position, written as in a game. */
    private fun best(before: String, line: String, score: Int): ScoredMove =
        moves("$before $line").drop(moves(before).size).let { ScoredMove(it[0], score, it) }

    @Test fun commentsOnCostlyMoves() {
        fun wrong(before: String, played: String, reply: String, score: Int, threat: Threat? = null) = Comments.wrong(
            moves(before).position, moves("$before $played").last(), best("$before $played", reply, score), threat)
        assertEquals("After Qxe5+ you lose a pawn.", wrong("1. e4 e5 2. Qh5", "2... a6", "3. Qxe5+ Be7", 100))
        assertEquals("Qxf7# is mate.", wrong("1. e4 e5 2. Bc4 Nc6 3. Qh5", "3... Nf6", "4. Qxf7#", 9999))
        assertEquals("After Nf3 White is a bit better.", wrong("1. e4", "1... f6", "2. Nf3 d6", 90))
        assertEquals("After Nf3 White is clearly better.", wrong("1. e4", "1... f6", "2. Nf3 d6", 190))
        assertEquals("After e5 your advantage is gone.", wrong("1. e4 e5 2. Nf3 a6", "3. h4", "3... d6 4. Nc3", 0).replace("d6", "e5"))
        val threat = Threat(move("h5e5"), "Qxe5+", "a pawn")
        assertEquals("Qxe5+ was the threat, and you lose a pawn.", wrong("1. e4 e5 2. Qh5", "2... a6", "3. Qxe5+ Be7", 100, threat))
    }

    @Test fun commentsOnGoodMoves() {
        fun right(before: String, line: String, threat: Threat? = null, reply: ScoredMove? = null, own: Threat? = null) =
            Comments.right(moves(before).position, best(before, line, 50), moves(before).lastOrNull(), threat, reply, own)
        assertEquals("Checkmate.", right("1. e4 f6 2. d4 g5", "3. Qh5#"))
        assertEquals("That wins a pawn.", right("1. e4 e5 2. Nf3 a6", "3. Nxe5 d6 4. Nf3"))
        assertEquals("taking back explains itself", "", right("1. e4 d5 2. exd5", "2... Qxd5 3. Nc3 Qa5"))
        val threat = Threat(move("h5e5"), "Qxe5+", "a pawn")
        assertEquals("That stops Qxe5+.", right("1. e4 e5 2. Qh5", "2... Qe7 3. Nc3 Nf6 4. Qh4", threat = Threat(move("h5e8"), "Qxe5+", "a pawn")))
        assertEquals(
            "That takes the sting out of Qxe5+.",
            right("1. e4 e5 2. Qh5", "2... Nc6 3. Nc3", threat, best("1. e4 e5 2. Qh5 Nc6", "3. Bc4 g6", 0)))
        val own = Threat(move("h5f7"), "Qxf7#", null)
        assertEquals("Now you threaten mate with Qxf7#.", right("1. e4 e5 2. Bc4 Nc6", "3. Qh5 g6", own = own))
        assertEquals("Now you threaten Bxf7+, which wins a rook.", right("1. e4", "1... e5", own = Threat(own.move, "Bxf7+", "a rook")))
        assertEquals("", right("1. e4", "1... e5 2. Nf3"))
    }

    @Test fun threats() {
        val quiet = moves("1. e4 e5 2. Qh5 Nf6").position
        // White has just attacked e5, and it is Black's move.
        val position = moves("1. e4 e5 2. Qh5").position
        val passed = position.withTurn(Side.WHITE)
        val taking = passed.move("Qxe5+")!!
        val line = listOf(taking, passed.after(taking).move("Be7")!!)
        assertEquals(Threat(taking, "Qxe5+", "a pawn"), Comments.threat(position, 0, ScoredMove(taking, 200, line)))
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
                val found = strategies.ideas(position, side).joinToString(" ") { idea -> idea.route.joinToString("") { squareName(it) } }
                assertEquals("$side in $fen", wanted, found)
            }
        }
    }

    @Test fun strategyTexts() {
        val position = Position.of("r1bq1rk1/p3bppp/2n1pn2/1ppp4/4P3/3P1NP1/PPPN1PBP/R1BQR1K1 w - -")!!
        val own = strategies.ideas(position, Side.WHITE)
        assertEquals("Push e5, h4 and bring your knight to f1.", own.sentence)
        val hidden = own.map { it.moves.first() }.toSet()
        assertTrue(strategies.ideas(position, Side.WHITE, hidden).none { it.moves.first() in hidden })
        assertEquals("Push the a-pawn to a4 and castle short.", listOf(Idea(Kind.PAWN, listOf(48, 32, 24)), Idea(Kind.KING, listOf(4, 6))).sentence)
        assertEquals("Bring your king to f1.", listOf(Idea(Kind.KING, listOf(4, 5))).sentence)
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
