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
        var games = (0..3).map { game("1. e4 e5 2. Qh5 Nc6", Outcome.LOSS, it) }
        fun mistakes(repertoire: Repertoire): List<Mistake> {
            val habits = GameTree(Side.WHITE, games).habits(2)
            val verdicts = habits.filter { it.move.uci == "d1h5" }.associate { it.id to Verdict(move("g1f3"), 60, -60) }
            return mistakes(habits, verdicts, repertoire)
        }
        val empty = Repertoire(Side.WHITE)
        assertEquals(listOf("g1f3"), mistakes(empty).map { it.better.uci })
        assertEquals(
            listOf(Mistake.Reason.LeftRepertoire(move("b1c3"))), mistakes(empty.adding(moves("1. e4 e5 2. Nc3"))).map { it.reason })
        games = games + (5..7).map { game("1. e4 e5 2. Nf3 Nc6", Outcome.WIN, it) }
        assertEquals(emptyList<Mistake>(), mistakes(empty))
    }

    @Test fun slightlyInferiorMovesThatWinAreNotMistakes() {
        fun count(outcome: Outcome, played: Int): Int {
            val habits = GameTree(Side.WHITE, (0..19).map { game("1. g3 e5", outcome, it) }).habits(2)
            return mistakes(habits, mapOf(habits[0].id to Verdict(move("e2e4"), 60, played)), Repertoire(Side.WHITE)).size
        }
        assertEquals(0, count(Outcome.WIN, -10))
        assertEquals(1, count(Outcome.LOSS, -10))
        assertEquals(1, count(Outcome.WIN, -300))
    }

    @Test fun openingResults() {
        val book = OpeningBook("${moves("1. e4 e5").position.epd}\tC20\tKing's Pawn Game: Test\n")
        val weak = GameTree(Side.WHITE, (0..2).map { game("1. e4 e5 2. Nf3", Outcome.LOSS, it) }).openingResults(book).single()
        assertEquals("King's Pawn Game", weak.name)
        assertEquals(2, weak.path.size)
    }

    @Test fun addRemoveAndSave() {
        var r = Repertoire(Side.WHITE).adding(moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6")).adding(moves("1. e4 c5 2. Nf3"))
        assertEquals(4, r.count)
        assertTrue(r.covers(moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6")))
        assertEquals(2, r.lines().size)
        val copy = Json.decodeFromString(Repertoire.Json, Json.encodeToString(Repertoire.Json, r))
        assertEquals(4, copy.count)
        assertEquals(2, copy.lines().size)
        r = r.removing(move("g1f3"), moves("1. e4 e5").position)
        assertEquals(2, r.count)
        assertTrue(r.removing(move("e2e4"), Position.START).isEmpty)
    }

    @Test fun readsBackupsFromTheIPhoneApp() {
        val raw = 12 or (28 shl 6)
        val text = """[{"side":0,"moves":[{"epd":"${Position.START.epd}","move":$raw,"card":{"streak":2,"misses":1}}]},{"side":1,"moves":[]}]"""
        val (white, black) = Json.decodeFromString(Repertoire.backup, text)
        assertEquals(RepertoireMove(Position.START.epd, move("e2e4"), Card(2, 1)), white.answers(Position.START.key).single())
        assertTrue(black.isEmpty)
        assertEquals(text, Json.encodeToString(Repertoire.backup, listOf(white, black)))
    }

    @Test fun gaps() {
        val r = Repertoire(Side.BLACK).adding(moves("1. e4 c5 2. Nf3 d6"))
        val tree = GameTree(Side.BLACK, listOf(
            game("1. e4 c5 2. c3 d5", Outcome.LOSS, side = Side.BLACK), game("1. e4 c5 2. c3 e6", Outcome.LOSS, side = Side.BLACK),
            game("1. e4 c5 2. Nf3 d6", Outcome.WIN, side = Side.BLACK), game("1. d4 d5", Outcome.WIN, side = Side.BLACK)))
        assertEquals(listOf("1. e4 c5 2. c3", "1. d4"), r.gaps(tree, 1).map { it.path.notation })
    }

    @Test fun buildFromGamesUsesTheEngineWhereAMoveIsBad() {
        val tree = GameTree(Side.WHITE, (0..2).map { game("1. e4 e5 2. Qh5 Nc6 3. Bc4", Outcome.WIN, it) })
        val id = "${moves("1. e4 e5").position.epd}|d1h5"
        val r = Repertoire(Side.WHITE).adding(tree, mapOf(id to Verdict(move("g1f3"), 60, -60)), 2)
        assertEquals(listOf("1. e4 e5 2. Nf3"), r.lines().map { it.notation })
    }

    @Test fun linesContainEveryMoveDespiteTranspositions() {
        val r = Repertoire(Side.WHITE).adding(moves("1. d4 Nf6 2. c4 e6 3. Nc3")).adding(moves("1. c4 Nf6 2. d4 e6 3. Nc3"))
        assertEquals(5, r.count)
        assertEquals(5, r.lines().flatMap(r::answersIn).toSet().size)
    }

    @Test fun merge() {
        val b = Repertoire(Side.WHITE).adding(moves("1. e4 e5 2. Nf3")).reviewed(move("e2e4"), Position.START.key, true)
        val r = Repertoire(Side.WHITE).adding(moves("1. e4 c5 2. Nc3")).merged(b)
        assertEquals(3, r.count)
        assertEquals(2, r.lines().size)
        assertEquals(1, r.answers(Position.START.key).first().card?.streak)
    }

    @Test fun continuationsDontStopDuringAnExchange() {
        val before = moves("1. d4 f5 2. Bf4 Nf6 3. e3 e6 4. Bd3 b6 5. c3 Bb7 6. Qc2 Be7 7. Nf3 O-O 8. Nbd2 d6 9. O-O-O")
        val all = moves(before.notation + " Nbd7 10. Ng5 Bd5 11. c4 h6 12. cxd5 hxg5 13. dxe6 gxf4 14. exd7 Qxd7 15. exf4 c5")
        val line = Continuation(before.position, all.drop(before.size))
        assertEquals(13, line.moves.size)
        assertEquals(13, line.settled(8).moves.size)
        assertEquals(1, line.settled(1).moves.size)
        assertEquals(13, line.settled(40).moves.size)
    }

    @Test fun drawbacks() {
        fun drawback(before: String, after: String, better: String): String? {
            val played = moves(before)
            fun line(text: String) = Continuation(played.position, moves("$before $text").drop(played.size))
            return line(after).drawback(line(better))
        }
        assertEquals("You get checkmated.", drawback("1. f3 e5", "2. g4 Qh4#", "2. e4 Nc6"))
        assertNull(drawback("1. e4 d5", "2. Nc3 dxe4 3. Nxe4 e5 4. Nf3 Nc6", "2. exd5 Qxd5 3. Nc3 Qa5"))
        assertEquals("Compared with the better move, you end up a pawn down.", drawback("1. e4 d5", "2. Nf3 dxe4 3. Ng5 Nf6", "2. exd5 Qxd5 3. Nc3 Qa5"))
        assertEquals("Compared with the better move, you end up a piece down.",
            drawback("1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Nxd4 Nxd4", "5. Nc3 Nc6 6. Bc4 Nf6", "5. Qxd4 d6 6. Nc3 Nf6"))
        assertEquals("Your king can't castle any more.", drawback("1. e4 e5", "2. Ke2 Nf6 3. d3 d5", "2. Nf3 Nc6"))
        assertNull(drawback("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5", "4. O-O Nf6 5. d3 O-O", "4. c3 Nf6"))
    }

    // Lessons and puzzles

    private fun ideas(before: String, san: String, reader: Side): List<String> {
        val position = moves(before).position
        return position.ideas(position.move(san)!!, reader)
    }

    @Test fun ideas() {
        assertEquals(listOf("is checkmate"), ideas("1. f3 e5 2. g4", "Qh4", Side.WHITE))
        assertEquals(listOf("attacks their queen on d5", "develops your knight"), ideas("1. e4 d5 2. exd5 Qxd5", "Nc3", Side.WHITE))
        assertEquals(listOf("protects your pawn on e5", "develops your knight"), ideas("1. e4 e5 2. Nf3", "Nc6", Side.BLACK))
        assertEquals(listOf("brings your king to safety"), ideas("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5", "O-O", Side.WHITE))
        assertEquals(listOf("takes your knight on e5"), ideas("1. e4 e5 2. Nf3 Nc6 3. Nxe5", "Nxe5", Side.WHITE))
        assertEquals(listOf("takes space in the center"), ideas("1. e4", "e5", Side.BLACK))
        assertEquals(listOf("challenges their pawn on d5"), ideas("1. d4 d5", "c4", Side.WHITE))
        assertEquals("takes your pawn on c7", ideas("1. e4 e5 2. Nc3 Nc6 3. Nd5 h6 4. a3 a6", "Nxc7", Side.BLACK).first())
    }

    private fun explain(before: String, played: String, better: String): Explanation {
        val path = moves(before)
        fun line(text: String) = Continuation(path.position, moves("$before $text").drop(path.size))
        return Explanation(line(played), line(better))
    }

    @Test fun explanation() {
        val text = explain("1. e4 d5", "2. Nf3 dxe4 3. Ng5 Nf6", "2. exd5 Qxd5 3. Nf3 Bg4")
        assertEquals("Nf3 allows dxe4, which takes your pawn on e4 and attacks your knight on f3. Compared with the better move, you end up a pawn down.", text.problem)
        assertEquals("exd5 takes their pawn on d5. Nf3 works right after it.", text.solution)
    }

    @Test fun explanationNamesTheGuardThatStays() {
        val text = explain("1. Nf3 d5 2. g3 Nc6 3. Bg2 e5 4. d3 Nf6 5. O-O Bc5 6. Nbd2 O-O", "7. Re1 Bxf2+ 8. Kh1", "7. c3 e4 8. dxe4")
        assertEquals("With c3, your rook on f1 keeps protecting f2.", text.solution)
    }

    @Test fun lessonsGroupTheSameMistakeAndAreLearnedByPractice() {
        val book = OpeningBook("${moves("1. e4 e5").position.epd}\tC20\tKing's Pawn Game\n")
        val games = (0..1).flatMap {
            listOf(game("1. e4 e5 2. Qh5 Nc6", Outcome.LOSS, it), game("1. e4 e5 2. a3 a6 3. Qh5 Nc6", Outcome.LOSS, it))
        }
        val tree = GameTree(Side.WHITE, games)
        val habits = tree.habits(2).filter { it.move.uci == "d1h5" }
        val mistakes = mistakes(habits, habits.associate { it.id to Verdict(move("g1f3"), 60, -60) }, Repertoire(Side.WHITE))
        val lesson = Lesson.group(mistakes, book, mapOf(Side.WHITE to tree)).single()
        assertEquals(2, lesson.mistakes.size)
        assertEquals(Tally(0, 0, 4), lesson.tally)

        assertFalse(lesson.isLearned(emptyMap()))
        val records = mistakes.associate { Puzzle(it).id to PuzzleRecord().reviewed(true, 10 * 86_400) }
        assertTrue(lesson.isLearned(records))
        assertFalse("it happened again after the practice", lesson.isLearned(records.mapValues { it.value.copy(last = 0) }))
    }

    @Test fun puzzleOrder() {
        fun puzzle(text: String, isMistake: Boolean) =
            Puzzle(Side.WHITE, moves(text), move("g1f3"), if (isMistake) move("a2a3") else null, 1)
        val all = listOf(
            puzzle("1. e4 e5", true), puzzle("1. e4 c5", true), puzzle("1. e4 e6", false), puzzle("1. e4 c6", false), puzzle("1. e4 d6", false))
        val records = HashMap<String, PuzzleRecord>()
        val recent = ArrayList<String>()
        fun answer(correct: Boolean): Int {
            val next = all.next(records, recent)!!
            records[next.id] = (records[next.id] ?: PuzzleRecord()).reviewed(correct, recent.size.toLong())
            recent.add(next.id)
            return all.indexOf(next)
        }
        assertEquals(0, answer(false))
        assertEquals(listOf(2, 1, 3), List(3) { answer(true) })
        assertEquals("the missed one comes back after three others", 0, answer(true))
        assertEquals(4, answer(true))
        assertEquals("then the one solved longest ago", 2, answer(true))
    }

    @Test fun linesToMove12AreNotShort() {
        val text = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6 5. O-O Be7 6. Re1 b5 7. Bb3 d6 8. c3 O-O 9. h3 Nb8 10. d4 Nbd7 11. Nbd2 Bb7 12. Bc2 Re8"
        for (side in Side.entries) {
            assertEquals(0, Repertoire(side).adding(moves(text)).shortLines().size)
            assertEquals(1, Repertoire(side).adding(moves(text).dropLast(2)).shortLines().size)
        }
        assertEquals("the game is over", 0, Repertoire(Side.BLACK).adding(moves("1. f3 e5 2. g4 Qh4")).shortLines().size)
    }

    @Test fun moveOrders() {
        val r = Repertoire(Side.BLACK).adding(moves("1. d4 Nf6 2. c4 e6 3. Nf3 d5"))
        val tree = GameTree(Side.BLACK, (0..1).map { game("1. d4 Nf6 2. Nf3 e6 3. c4 d5", Outcome.WIN, it, Side.BLACK) })
        val orders = r.moveOrders(tree, emptySet())
        assertEquals(listOf("1. d4 Nf6 2. Nf3 e6 3. c4"), orders.map { it.notation })
        assertEquals(1, r.lines().size)
        val more = r.adding(orders[0])
        assertEquals(2, more.lines().size)
        assertEquals(emptyList<List<Move>>(), more.moveOrders(tree, emptySet()))
        val bad = "${moves("1. d4 Nf6 2. Nf3").position.epd}|e7e6"
        assertEquals(emptyList<List<Move>>(), r.moveOrders(tree, setOf(bad)))
    }

    // Reviews and playing on

    private fun review(game: Game, verdicts: Map<String, Verdict>, strictness: Strictness = Strictness.NORMAL, all: List<Game> = listOf(game)) =
        GameReview.of(game, OpeningBook(""), verdicts, GameTree(game.side, all), strictness)

    @Test fun strictness() {
        // Around an equal position, 11 centipawns are worth about 1 point.
        val text = "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6"
        val game = game(text, Outcome.WIN)
        fun levels(costs: List<Int>, isCareful: Boolean = true, games: Int = 1): List<Boolean?> {
            val verdicts = game.ownMoves.zip(costs).associate { (move, cost) ->
                move.id to Verdict(move("a2a3"), cost / 2, cost / 2 - cost, isCareful)
            }
            val all = (0 until games).map { game(text, Outcome.WIN, it) }
            return Strictness.entries.map { level -> review(game, verdicts, level, all)?.let { it.slip == null } }
        }
        assertEquals(listOf(false, false, false), levels(listOf(0, 0, 0, 120)))
        assertEquals(listOf(true, false, false), levels(listOf(0, 0, 0, 80)))
        assertEquals(listOf(true, true, false), levels(listOf(0, 0, 0, 50)))
        assertEquals(listOf(true, true, true), levels(listOf(35, 35, 35, 35)))
        assertEquals("needs a careful search", listOf(null, null, null), levels(listOf(0, 0, 0, 50), isCareful = false))
        assertEquals("it works in practice", listOf(true, true, true), levels(listOf(0, 0, 0, 80), games = 20))
        assertEquals(listOf(false, false, false), levels(listOf(0, 0, 0, 150), games = 20))

        val verdicts = game.ownMoves.zip(listOf(0, 80, 120, 70)).associate { (move, cost) -> move.id to Verdict(move("a2a3"), 0, -cost, true) }
        assertEquals("the costliest, not the first", "Bc4 was the mistake", review(game, verdicts)!!.title)
    }

    @Test fun worstSlipAndMissedChance() {
        // 2... g5 allows mate, and White misses it.
        val game = game("1. e4 f6 2. d4 g5 3. Nc3 a6", Outcome.LOSS)
        val ids = game.ownMoves.map { it.id }
        assertEquals(3, ids.size)
        val verdicts = hashMapOf(ids[0] to Verdict(move("e2e4"), 30, 30), ids[1] to Verdict(move("d2d4"), 90, 90))
        assertNull("the third move hasn't been judged", review(game, verdicts))
        verdicts[ids[2]] = Verdict(move("d1h5"), 9999, 100)

        val found = review(game, verdicts)!!
        assertEquals("Nc3 was the mistake", found.title)
        assertEquals(4, found.slip!!.path.size)
        assertEquals(Verdict.winChance(100), found.whiteChance, 0.01)

        val steps = mapOf(game.url to ids)
        val chance = MissedChance.find(listOf(game, game("1. e4 e5", Outcome.WIN, 1)), steps, verdicts).single()
        assertEquals("1. e4 f6 2. d4 g5", chance.path.notation)
        assertEquals("Qh5#", chance.position.san(chance.verdict.best))

        // An advantage that was there before isn't due to the opponent's last move.
        verdicts[ids[1]] = Verdict(move("d2d4"), 9999, 9999)
        assertEquals(emptyList<MissedChance>(), MissedChance.find(listOf(game), steps, verdicts))
    }

    @Test fun replies() {
        val tree = GameTree(Side.WHITE, listOf("e5", "e5", "e5", "c5").map { game("1. e4 $it", Outcome.WIN) })
        val played = tree[moves("1. e4").position.key]!!.branches
        for (chance in listOf(0.0, 0.5, 0.99)) assertEquals("e7e5", PlayOn.reply(played, emptyList(), chance)?.uci)
        val engine = listOf(ScoredMove(move("e7e5"), -20), ScoredMove(move("c7c5"), -30), ScoredMove(move("g7g5"), -200))
        assertEquals("e7e5", PlayOn.reply(emptyList(), engine, 0.0)?.uci)
        assertEquals("c7c5", PlayOn.reply(emptyList(), engine, 0.99)?.uci)
        assertNull(PlayOn.reply(emptyList(), emptyList(), 0.5))
    }

    @Test fun frequentPositions() {
        val shared = "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6"
        val tree = GameTree(Side.WHITE, listOf("$shared 4. Ba4", "$shared 4. Bxc6", "1. d4").map { game(it, Outcome.WIN) })
        assertEquals(listOf(shared), tree.frequentPositions().map { it.notation })
    }

    // Openings

    @Test fun fixesAreTheCostliestFewAndEachPositionCountsOnce() {
        val book = OpeningBook("${moves("1. e4 e5").position.epd}\tC20\tKing's Pawn Game\n${moves("1. e4 c5").position.epd}\tB20\tSicilian Defense\n")
        val games = (0..5).map { game("1. e4 e5 2. Qh5 Nc6", Outcome.LOSS, it) } + (6..9).map { game("1. e4 c5 2. a3", Outcome.LOSS, it) }
        val tree = GameTree(Side.WHITE, games)
        val habits = tree.habits(2).filter { it.move.uci == "d1h5" }
        val bad = mistakes(habits, habits.associate { it.id to Verdict(move("g1f3"), 60, -60) }, Repertoire(Side.WHITE))
        val lessons = Lesson.group(bad, book, mapOf(Side.WHITE to tree))
        val gaps = Repertoire(Side.WHITE).adding(moves("1. e4 g6 2. d4")).gaps(tree, 2)
        assertEquals(listOf("e5", "c5"), gaps.map { it.path.dropLast(1).position.san(it.path.last()) })
        val answers = gaps.associate { it.path.position.epd to move("g1f3") }

        val fixes = Fix.find(lessons, emptyList(), gaps, answers, emptyMap(), book)
        assertEquals("1. e4 e5 is a mistake already, so it isn't unanswered too", 2, fixes.size)
        assertEquals(setOf(6, 4), fixes.map { it.count }.toSet())
        assertEquals("no answer yet", 1, Fix.find(lessons, emptyList(), gaps, emptyMap(), emptyMap(), book).size)
        val solved = mapOf(lessons[0].main.habit.position.epd to PuzzleRecord(1, 0, Long.MAX_VALUE))
        assertEquals("Sicilian Defense", Fix.find(lessons, emptyList(), gaps, answers, solved, book).single().opening)

        val plans = OpeningPlan.all(Side.WHITE, tree.openingResults(book), List(5) { fixes[0] }, mapOf("Pirc Defense" to listOf(moves("1. e4 d6"))))
        assertEquals(fixes[0].opening, plans[0].name)
        assertEquals(3, plans[0].fixes.size)
        assertEquals(3, plans.size)
    }

    @Test fun agreesUnlessAnotherMoveIsStored() {
        val r = Repertoire(Side.BLACK).adding(moves("1. e4 e5 2. Nf3 Nc6"))
        assertTrue(r.agrees(moves("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6")))
        assertTrue(r.agrees(moves("1. d4 d5 2. c4")))
        assertFalse(r.agrees(moves("1. e4 e5 2. Nf3 f6 3. Nxe5")))
    }

    /** Lines of White after 1. e4, by their last move: "e5", "c5" and "e6" have answers, "d5" has none. */
    private class Lines {
        val book = OpeningBook("${moves("1. e4").position.epd}\tB00\tKing's Pawn Game\n")
        val tree = GameTree(Side.WHITE, listOf("e5 2. Qh5 Nc6" to 5, "c5 2. Nf3" to 4, "e6 2. d4" to 3, "d5 2. exd5" to 2)
            .flatMap { (moves, count) -> (0 until count).map { game("1. e4 $moves", Outcome.LOSS, it) } })
        var repertoire = Repertoire(Side.WHITE)
        var records = emptyMap<String, PuzzleRecord>()
        val fixes: List<Fix>

        init {
            for (line in listOf("e5 2. Nf3 Nc6 3. Bb5", "c5 2. Nf3", "e6 2. d4")) repertoire = repertoire.adding(moves("1. e4 $line"))
            val bad = mistakes(tree.habits(2), emptyMap(), repertoire)
            fixes = Fix.find(Lesson.group(bad, book, mapOf(Side.WHITE to tree)), emptyList(), emptyList(), emptyMap(), emptyMap(), book)
        }

        fun know(text: String) {
            for (item in repertoire.answersIn(moves(text))) repertoire = repertoire.reviewed(item.move, Position.of(item.epd)!!.key, true)
        }

        fun all(fixes: List<Fix> = this.fixes) =
            OpeningLine.all(repertoire, tree, repertoire.gaps(tree, 2), fixes, emptyMap(), records, book).getValue("King's Pawn Game")
    }

    @Test fun linesShowWhatThePlayerKnowsWeakestFirst() {
        val it = Lines()
        fun states() = it.all().map { line -> line.path.notation.removePrefix("1. e4 ") to line.status }
        it.know("1. e4 e6 2. d4")
        assertEquals(
            listOf(
                "e5 2. Nf3 Nc6 3. Bb5" to OpeningLine.Status.SHAKY, "d5" to OpeningLine.Status.MISSING,
                "c5 2. Nf3" to OpeningLine.Status.NEW, "e6 2. d4" to OpeningLine.Status.KNOWN), states())
        assertEquals(listOf(5, 2, 4, 3), it.all().map { line -> line.games })
        assertEquals("d1h5" to 2, it.all().first().problem!!.let { (puzzle, move) -> puzzle.mistake!!.uci to move })

        // Solved, the mistake no longer counts until it happens again.
        it.records = mapOf(moves("1. e4 e5").position.epd to PuzzleRecord(1, 0, Long.MAX_VALUE))
        assertEquals(OpeningLine.Status.NEW, it.all().first { line -> line.path.size == 5 }.status)
        // A move that was missed in practice makes its line shaky.
        it.repertoire = it.repertoire.reviewed(move("g1f3"), moves("1. e4 c5").position.key, false)
        assertEquals("c5 2. Nf3" to OpeningLine.Status.SHAKY, states().first())
        assertTrue(it.all().first { line -> line.status == OpeningLine.Status.MISSING }.isOpen)
    }

    @Test fun mistakesOutsideTheLinesGetLinesOfTheirOwn() {
        val it = Lines()
        fun fix(text: String, best: String): Fix {
            val puzzle = Puzzle(Side.WHITE, moves(text), move(best), null, 1)
            return Fix("King's Pawn Game", Fix.Source.Missed(MissedChance(Side.WHITE, puzzle.path, puzzle.position, move(best), Verdict(move(best), 0, 0), listOf("g"), 0)), listOf(puzzle), 1.0)
        }
        val far = listOf("a6", "b6", "d6", "g6").map { reply -> fix("1. e4 e5 2. Nc3 $reply", "g1f3") }
        val extra = it.all(far).filter { line -> line.isOpen && line.status == OpeningLine.Status.SHAKY }
        assertEquals("only the costliest", 3, extra.size)
        assertEquals(far[0].puzzle, extra[0].puzzles.values.single())
        // Where the repertoire plays something else than the engine would, its line stays as it is.
        val other = it.all(listOf(fix("1. e4 c5", "b1c3")))
        assertEquals(OpeningLine.Status.NEW, other.first { line -> line.path == moves("1. e4 c5 2. Nf3") }.status)
    }

    @Test fun groupsSplitUntilTheyAreShortEnoughToRead() {
        val tree = GameTree(Side.WHITE, listOf(game("1. e4 e5", Outcome.WIN, 0), game("1. e4 e5", Outcome.WIN, 1), game("1. e4 c5", Outcome.WIN, 2)))
        fun line(text: String) = OpeningLine(moves(text), OpeningLine.Status.NEW, false, emptyMap(), 0)
        val few = listOf("1. e4 c5 2. Nf3", "1. e4 e5 2. Nf3").map(::line)
        assertEquals(listOf("1. e4"), LineGroup.of(few, tree).map { it.path.notation })
        val many = listOf("a6", "b6", "d6", "g6", "h6", "Nc6").map { line("1. e4 e5 2. Nf3 $it 3. Nc3") }
        val groups = LineGroup.of(few.take(1) + many, tree)
        assertEquals(listOf("1. e4 e5", "1. e4 c5"), groups.map { it.path.take(it.heads.single()).notation })
        assertEquals(listOf(2, 1), groups.map { it.games })
        val deep = LineGroup.of(few.take(1) + many + many.map { line -> OpeningLine(moves(line.path.notation.replace("2. Nf3", "2. d4")), line.status, false, emptyMap(), 0) }, tree)
        assertEquals(setOf(listOf(2, 3), listOf(2)), deep.map { it.heads }.toSet())
        assertEquals(listOf(listOf(4)), groups[0].rows.map { it.forks }.distinct())
        assertEquals(emptyList<Int>(), groups[1].rows.single().forks)
        assertEquals("a line can go on where another ends", listOf(emptyList(), listOf(4)),
            LineGroup.of(listOf("1. e4 e5 2. Nf3", "1. e4 e5 2. Nf3 a6").map(::line), tree).single().rows.map { it.forks })
        assertEquals(emptyList<LineGroup>(), LineGroup.of(emptyList(), tree))
    }

    @Test fun answersComeFromTheRepertoireThenHabitsUnlessBad() {
        val tree = GameTree(Side.BLACK, (0..2).map { game("1. e4 d5 2. exd5", Outcome.WIN, it, Side.BLACK) })
        val habit = tree.habits(2).single()
        val fine = mapOf(habit.id to Verdict(move("e7e5"), -20, -50))
        val bad = mapOf(habit.id to Verdict(move("e7e5"), -20, -300))
        val none = Repertoire(Side.BLACK)
        assertEquals("d7d5", answerPuzzles(listOf(habit), fine, none).single().best.uci)
        assertNull(answerPuzzles(listOf(habit), fine, none).single().mistake)
        assertEquals("e7e5", answerPuzzles(listOf(habit), bad, none).single().best.uci)
        assertEquals("d7d5", answerPuzzles(listOf(habit), bad, none).single().mistake?.uci)
        assertEquals("c7c5", answerPuzzles(listOf(habit), emptyMap(), none.adding(moves("1. e4 c5"))).single().best.uci)
        assertEquals(emptyList<Puzzle>(), answerPuzzles(listOf(habit), emptyMap(), none))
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
        val own = Strategy(Side.WHITE, strategies.ideas(position, Side.WHITE))
        assertEquals("Attack the king", own.title(position.king(Side.BLACK)))
        assertEquals("Push e5, which attacks their knight on f6. Then push h4 and bring your knight to f1.", own.text(position, Side.WHITE))
        assertEquals(listOf("e5", "h4", "Nf1"), own.ideas.map { it.name })
        val unsound = own.ideas.map { it.moves.first() }.toSet()
        assertTrue(strategies.ideas(position, Side.WHITE, unsound).none { it.moves.first() in unsound })
        val theirs = Strategy(Side.BLACK, listOf(Idea(Kind.PAWN, listOf(33, 25)), Idea(Kind.PAWN, listOf(48, 32, 24))))
        assertEquals("Pawns on the queenside", theirs.title(position.king(Side.WHITE)))
        assertEquals("They want to push b4 and push the a-pawn to a4.", theirs.text(position, Side.WHITE))
        assertEquals("castle short", Idea(Kind.KING, listOf(4, 6)).text("your"))
    }

    @Test fun ideaProgress() {
        val knight = Idea(Kind.KNIGHT, listOf(11, 5, 15, 30)) // d2-f1-h2-g4
        fun after(vararg moves: String) = knight.after(moves.map(::move))
        assertEquals(Idea.Progress(false, knight), after("e4e5", "f6d7"))
        assertEquals(Idea.Progress(false, Idea(Kind.KNIGHT, listOf(5, 15, 30))), after("d2f1", "a7a5"))
        assertEquals(Idea.Progress(true, null), after("d2f1", "a7a5", "f1h2", "a5a4", "h2g4"))
        assertEquals("another way there counts too", Idea.Progress(true, null), after("d2f1", "a7a5", "f1e3", "a5a4", "e3g4"))
        assertEquals("elsewhere", Idea.Progress(false, null), after("d2b3"))
        assertEquals("taken", Idea.Progress(false, null), after("e4e5", "b4d2"))
    }
}

class PlacesTest {
    private fun resource(name: String) = File(System.getProperty("resources"), name).readText()
    private val places by lazy { Places(resource("places.txt")) }
    private val book by lazy { OpeningBook(resource("openings.tsv")) }

    @Test fun everyOpeningHasAPlace() {
        val drawn = listOf("Sicilian Defense", "Queen's Gambit Declined", "Petrov's Defense", "King's Indian Attack", "Réti Opening")
        assertEquals("each has its own", drawn.size, drawn.map(places::of).toSet().size)
        for (name in listOf("Modern Defense", "Owen Defense", "Other")) {
            assertTrue(places.of(name).windows > 10)
            assertSame(places.of(name), places.of(name))
        }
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

    @Test fun mapShowsWhatIsPlayedMost() {
        fun games(count: Int, side: Side, moves: String, outcome: Outcome = Outcome.WIN, day: Long = 1000) =
            List(count) { Game("$moves$side$it", day * 86_400 + it, "blitz", side, outcome, "x", parseMoves(moves, Game.PLIES)) }
        val all = games(30, Side.WHITE, "1. Nf3 d5 2. g3 Nf6 3. Bg2 e6") + games(12, Side.BLACK, "1. e4 d5 2. exd5 Qxd5", Outcome.LOSS) +
            games(4, Side.WHITE, "1. e4 d5 2. exd5 Qxd5") + games(1, Side.BLACK, "1. b4 e5") +
            games(100, Side.BLACK, "1. e4 d6 2. d4 Nf6 3. Nc3 g6", day = 100)
        val trees = Side.entries.associateWith { GameTree(it, all) }
        val plans = Side.entries.associateWith { OpeningPlan.all(it, trees.getValue(it).openingResults(book), emptyList(), emptyMap()) }
        val map = OpeningMap.of(plans, { _, _ -> emptyList() })
        assertEquals(listOf("King's Indian Attack", "Scandinavian Defense"), map.stops.map { it.name })
        assertEquals("neither one game nor many old ones make a place", 2, map.others)
        val scandinavian = map.stops[1]
        assertEquals(16, scandinavian.games)
        assertEquals(Side.BLACK, scandinavian.side)
        assertEquals(0.25, scandinavian.score, 0.001)
    }

    @Test fun linesAreCalledByTheirVariation() {
        val start = "1. e4 d5 2. exd5 Qxd5 3. "
        val lines = listOf("Nc3 Qa5 4. d4 Nf6", "Nc3 Qa5 4. b4 Qxb4", "Nf3 Bg4")
            .map { OpeningLine(parseMoves(start + it, Game.PLIES), OpeningLine.Status.NEW, false, emptyMap(), 0) }
        val titles = LineTitles.of(LineGroup.of(lines, GameTree(Side.BLACK, emptyList())), "Scandinavian Defense", book)
        assertEquals(listOf("Main Line, Mieses Variation", "Main Line, Leonhardt Gambit", "3.\u00A0Nf3"), titles.single().rows)
        val open = listOf("c4", "c4 g6").map { OpeningLine(parseMoves("1. e4 d5 2. $it", Game.PLIES), OpeningLine.Status.NEW, false, emptyMap(), 0) }
        val both = LineTitles.of(LineGroup.of(open, GameTree(Side.BLACK, emptyList())), "Scandinavian Defense", book).single().rows
        assertEquals("a line that ends early has a name of its own", 2, both.toSet().size)
        assertEquals(null, book.variation(parseMoves("1. e4 d5", 9), "Scandinavian Defense"))
        assertEquals(null, book.variation(parseMoves("1. e4 d5", 9), "Dutch Defense"))
    }

    @Test fun signsAreShort() {
        assertEquals("Sicilian", signName("Sicilian Defense"))
        assertEquals("King's Indian Attack", signName("King's Indian Attack"))
        assertEquals("Bishop's Opening", signName("Bishop's Opening"))
    }
}
