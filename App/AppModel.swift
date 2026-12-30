import Foundation
import Observation

enum GameRange: String, CaseIterable, Identifiable {
    case quarter, year, all
    var id: Self { self }
    var title: String {
        switch self {
        case .quarter: "Last 3 months"
        case .year: "Last 12 months"
        case .all: "All games"
        }
    }
    var start: Date {
        switch self {
        case .quarter: Calendar.current.date(byAdding: .month, value: -3, to: .now)!
        case .year: Calendar.current.date(byAdding: .year, value: -1, to: .now)!
        case .all: .distantPast
        }
    }
}

enum AppTab: String { case openings, games, puzzles, tree }

/// Everything the screens show, and the only place that changes it.
@MainActor @Observable
final class AppModel {
    // MARK: State

    var tab: AppTab
    private(set) var username: String
    var range: GameRange {
        didSet {
            UserDefaults.standard.set(range.rawValue, forKey: "range")
            refresh()
            sync()
        }
    }
    /// Nil shows every time control.
    var timeClass: String? {
        didSet {
            UserDefaults.standard.set(timeClass, forKey: "timeClass")
            refresh()
        }
    }
    /// What counts as a clean opening in the latest games.
    var strictness: Strictness {
        didSet {
            UserDefaults.standard.set(strictness.rawValue, forKey: "strictness")
            updateReviews()
        }
    }

    private(set) var archive: GameArchive
    private(set) var isSyncing = false
    private(set) var syncStatus = ""
    var syncError: String?

    private(set) var trees: [Side: GameTree] = [.white: GameTree(side: .white), .black: GameTree(side: .black)]
    private(set) var lessons: [Lesson] = []
    private(set) var puzzleRecords: [String: PuzzleRecord]
    /// Set while lines are being made longer.
    private(set) var extending: (side: Side, done: Int, total: Int)?
    /// Every opening with one color, those with the most to gain first.
    private(set) var plans: [Side: [OpeningPlan]] = [:]
    private var openingLines: [Side: [String: [OpeningLine]]] = [:]
    /// Positions the player often gets, to find their answer in.
    private(set) var puzzles: [Side: [Puzzle]] = [:]
    /// The latest games, as far as they have been looked at.
    private(set) var reviews: [GameReview] = []
    private(set) var chances: [MissedChance] = []
    /// Latest games still waiting for the engine.
    private(set) var unreviewed = 0
    /// Moves still waiting for the engine.
    private(set) var unchecked = 0
    /// False until saved games have been read into the trees.
    private(set) var isReady = false

    private(set) var repertoires: [Side: Repertoire]

    /// The openings screen. Nil until the first games are in.
    private(set) var map: OpeningMap?

    let book: OpeningBook
    let places: Places
    private var habits: [Side: [Habit]] = [:]
    private var results: [Side: [OpeningResult]] = [:]
    /// The best replies to moves that the repertoire has no answer to, by position.
    private var answers: [String: Move]
    /// Verdict keys of the player's own moves, for each game.
    private var steps: [String: [String]] = [:]
    private var verdicts: [String: Verdict]
    private var suggestions: [String: [EngineMove]] = [:]
    private var continuations: [String: Continuation] = [:]
    /// Engine questions from the screens that are still being answered.
    @ObservationIgnored private var openRequests = 0
    /// Downloaded games that aren't in the trees yet.
    @ObservationIgnored private var hasUnshownGames = false
    @ObservationIgnored private var refreshTask: Task<Void, Never>?
    @ObservationIgnored private var syncTask: Task<Void, Never>?

    init() {
        let defaults = UserDefaults.standard
        username = defaults.string(forKey: "username") ?? ""
        range = GameRange(rawValue: defaults.string(forKey: "range") ?? "") ?? .year
        timeClass = defaults.string(forKey: "timeClass")
        strictness = (defaults.object(forKey: "strictness") as? Int).flatMap(Strictness.init(rawValue:)) ?? .normal
        tab = AppTab(rawValue: defaults.string(forKey: "tab") ?? "") ?? .openings
        archive = Store.load("games") ?? GameArchive()
        verdicts = Store.load("verdicts") ?? [:]
        answers = Store.load("answers") ?? [:]
        puzzleRecords = Store.load("puzzle-records") ?? [:]
        repertoires = [
            .white: Store.load("repertoire-white") ?? Repertoire(side: .white),
            .black: Store.load("repertoire-black") ?? Repertoire(side: .black),
        ]
        let url = Bundle.main.url(forResource: "openings", withExtension: "tsv")
        book = OpeningBook(tsv: url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "")
        let drawings = Bundle.main.url(forResource: "places", withExtension: "txt")
        places = Places(drawings.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "")
        refresh()
    }

    func tree(_ side: Side) -> GameTree { trees[side]! }
    func repertoire(_ side: Side) -> Repertoire { repertoires[side]! }
    var gameCount: Int { trees.values.reduce(0) { $0 + $1.games.count } }
    var timeClasses: [String] { ["bullet", "blitz", "rapid", "daily"].filter { c in archive.games.contains { $0.timeClass == c } } }

    // MARK: Syncing

    func signIn(_ name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.lowercased() != username.lowercased() else { return }
        syncTask?.cancel()
        isSyncing = false
        username = name
        UserDefaults.standard.set(name, forKey: "username")
        archive = GameArchive()
        Store.save(archive, "games")
        refresh()
        sync()
    }

    func syncIfStale() {
        if Date.now.timeIntervalSince(archive.synced ?? .distantPast) > 600 { sync() }
    }

    func sync() {
        guard !username.isEmpty else { return }
        syncTask?.cancel()
        isSyncing = true
        syncError = nil
        syncStatus = "Looking for games"
        syncTask = Task {
            do {
                try await download()
                try Task.checkCancellation()
                archive.synced = .now
                // Left over from a sync that was interrupted.
                if hasUnshownGames { refresh() }
            } catch {
                // A newer sync has taken over.
                if Task.isCancelled { return }
                if hasUnshownGames { refresh() }
                syncError = (error as? ChessCom.Failure)?.message ?? "Couldn't reach chess.com. Check your connection and try again."
            }
            Store.save(archive, "games")
            isSyncing = false
        }
    }

    private func download() async throws {
        let name = username
        let months = try await ChessCom.months(of: name).filter { $0.end > range.start && !archive.isComplete($0) }
        var isFirst = true
        for (index, month) in months.enumerated() {
            syncStatus = "Loading \(month.title)"
            let games = try await ChessCom.games(of: name, in: month)
            try Task.checkCancellation()
            // Most syncs bring nothing new, and then all results still hold.
            if archive.replace(month, with: games) { hasUnshownGames = true }
            // Show the newest games at once, and the rest when everything is in.
            if hasUnshownGames, isFirst || index == months.count - 1 {
                refresh()
                isFirst = false
            }
        }
    }

    // MARK: Trees and mistakes

    private func refresh() {
        hasUnshownGames = false
        refreshTask?.cancel()
        let games = archive.games, start = range.start, timeClass = timeClass, book = book
        refreshTask = Task {
            let work = Task.detached(priority: .userInitiated) {
                let shown = games.filter { $0.date >= start && (timeClass == nil || $0.timeClass == timeClass) }
                var trees: [Side: GameTree] = [:]
                var habits: [Side: [Habit]] = [:]
                var results: [Side: [OpeningResult]] = [:]
                for side in Side.allCases {
                    let tree = GameTree(side: side, games: shown)
                    trees[side] = tree
                    // With few games, a single occurrence is all there is to go on.
                    habits[side] = Array(tree.habits(minimum: tree.games.count < 30 ? 1 : 2).prefix(300))
                    results[side] = tree.openingResults(book: book)
                }
                let steps = Dictionary(shown.map { ($0.id, $0.ownMoves.map(\.id)) }) { first, _ in first }
                return (trees, habits, results, steps)
            }
            let result = await work.value
            if Task.isCancelled { return }
            (trees, habits, results, steps) = result
            isReady = true
            updateMistakes()
            updateReviews()
            unchecked = uncheckedHabits.count
            // The first check of all moves takes long, so a few games come before it.
            await reviewGames(5)
            if !Task.isCancelled { await checkHabits() }
            if !Task.isCancelled { await reviewGames(AppModel.reviewedGames) }
            if !Task.isCancelled { await findAnswers() }
            // Missed chances are rare, so more games are searched for them once everything else is done.
            if !Task.isCancelled { await reviewGames(AppModel.searchedGames, doubt: Mistake.threshold) }
        }
    }

    private func updateMistakes() {
        let mistakes = Side.allCases.flatMap { tree($0).mistakes(habits: habits[$0] ?? [], verdicts: verdicts, repertoire: repertoire($0)) }
        lessons = Lesson.group(mistakes, book: book, trees: trees)
        for side in Side.allCases {
            puzzles[side] = answerPuzzles(habits: habits[side] ?? [], verdicts: verdicts, repertoire: repertoire(side))
        }
        updatePlans()
    }

    // MARK: Latest games

    static let reviewedGames = 20
    static let searchedGames = 100

    private func latestGames(_ count: Int) -> [Game] {
        Array(trees.values.flatMap { $0.games.suffix(count) }.sorted { $0.date > $1.date }.prefix(count))
    }

    private func updateReviews() {
        let latest = latestGames(AppModel.reviewedGames)
        reviews = latest.compactMap {
            GameReview($0, book: book, verdicts: verdicts, tree: tree($0.side), strictness: strictness)
        }
        unreviewed = latest.count - reviews.count
        let found = MissedChance.find(in: trees.values.flatMap(\.games), steps: steps, verdicts: verdicts)
        if found != chances {
            chances = found
            updatePlans()
        }
    }

    /// Judges every move of the latest games. Moves that seem to give away `doubt` or more are searched carefully.
    private func reviewGames(_ count: Int, doubt: Double = GameReview.doubt) async {
        var hasNews = false
        for game in latestGames(count) {
            let waiting = game.ownMoves.filter { verdicts[$0.id]?.isSettled(from: doubt) != true }
            if waiting.isEmpty { continue }
            for item in waiting {
                await letScreensGoFirst()
                let verdict = await inBackground { await Engine.shared.judge(item.move, in: item.position, doubt: doubt) }
                if Task.isCancelled { return }
                guard let verdict else { break }
                verdicts[item.id] = verdict
                hasNews = true
            }
            Store.save(verdicts, "verdicts")
            updateReviews()
        }
        // A careful search can turn a move of the openings into a mistake, or the other way round.
        if hasNews { updateMistakes() }
    }

    private var uncheckedHabits: [Habit] { habits.values.flatMap { $0 }.filter { verdicts[$0.id] == nil } }

    /// Asks the engine about the most played moves first.
    private func checkHabits() async {
        let waiting = uncheckedHabits.sorted { $0.tally.total > $1.tally.total }
        unchecked = waiting.count
        var found: [String: Verdict] = [:]
        for (index, habit) in waiting.enumerated() {
            await letScreensGoFirst()
            found[habit.id] = await inBackground { await Engine.shared.judge(habit.move, in: habit.position) }
            // In groups, because every change redraws the screens.
            let isLast = index == waiting.count - 1
            if index % 10 == 9 || isLast || Task.isCancelled {
                verdicts.merge(found) { $1 }
                found = [:]
                Store.save(verdicts, "verdicts")
                if Task.isCancelled { return }
                unchecked = waiting.count - index - 1
                updateMistakes()
            }
        }
    }

    /// Runs engine work that nobody is waiting for, then rests as long as it took, or longer when the phone is
    /// warm or saving power. When it is hot, the work waits until it has cooled down.
    private func inBackground<Value: Sendable>(_ work: () async -> Value) async -> Value {
        await coolDown()
        let phone = ProcessInfo.processInfo
        let start = ContinuousClock.now
        let value = await Engine.$isBackground.withValue(true) { await work() }
        let isStrained = phone.thermalState != .nominal || phone.isLowPowerModeEnabled
        try? await Task.sleep(for: (ContinuousClock.now - start) * (isStrained ? 4 : 1))
        return value
    }

    /// Waits while the phone is hot.
    private func coolDown() async {
        let phone = ProcessInfo.processInfo
        while phone.thermalState == .serious || phone.thermalState == .critical, !Task.isCancelled {
            try? await Task.sleep(for: .seconds(5))
        }
    }

    /// Someone may be waiting for the engine on a screen.
    private func letScreensGoFirst() async {
        while openRequests > 0, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(100)) }
    }

    // MARK: Openings and puzzles

    /// Works out again what there is to do in the openings. After training, because reviews of single moves don't.
    func updatePlans() {
        for side in Side.allCases {
            // Leaving the repertoire with a good move isn't a mistake.
            let own = lessons.filter { $0.side == side }.compactMap { lesson -> Lesson? in
                let bad = lesson.mistakes.filter { !isPlayable($0.habit.move, in: $0.habit.position) }
                return bad.isEmpty ? nil : Lesson(side: side, opening: lesson.opening, mistakes: bad, latest: lesson.latest)
            }
            let gaps = gaps(side)
            let fixes = Fix.find(
                lessons: own, chances: chances.filter { $0.side == side }, gaps: gaps, answers: answers, records: puzzleRecords, book: book)
            let saved = Dictionary(openings(side).map { ($0.name, $0.lines) }) { first, _ in first }
            plans[side] = OpeningPlan.all(side: side, results: results[side] ?? [], fixes: fixes, lines: saved)
            openingLines[side] = OpeningLine.all(
                repertoire: repertoire(side), tree: tree(side), gaps: gaps, fixes: fixes, answers: answers, records: puzzleRecords, book: book)
        }
        map = gameCount == 0 ? nil : OpeningMap(plans: plans, lines: lines, trees: trees, book: book, places: places)
    }

    func plan(_ side: Side, _ name: String) -> OpeningPlan? { plans[side]?.first { $0.name == name } }

    /// The lines of an opening with what the player knows of them, weakest first.
    func lines(_ side: Side, _ opening: String) -> [OpeningLine] { openingLines[side]?[opening] ?? [] }

    private func gaps(_ side: Side) -> [Repertoire.Gap] { repertoire(side).gaps(in: tree(side), minimum: commonGames(side)) }

    /// Finds the best replies to common moves that the repertoire has no answer to.
    private func findAnswers() async {
        for side in Side.allCases {
            let gaps = gaps(side)
            // Those that cost points come first.
            let open = (gaps.filter { $0.tally.score < 0.5 } + gaps.filter { $0.tally.score >= 0.5 })
                .map(\.path.position).filter { answers[$0.epd] == nil }
            for position in open.prefix(20) {
                await letScreensGoFirst()
                let best = await inBackground { await Engine.shared.best(in: position, count: 1, carefully: true) }.first
                if Task.isCancelled { return }
                guard let best else { continue }
                answers[position.epd] = best.move
                Store.save(answers, "answers")
                updatePlans()
            }
        }
    }

    func reviewPuzzle(_ puzzle: Puzzle, correct: Bool) {
        puzzleRecords[puzzle.id, default: PuzzleRecord()].review(correct: correct, now: .now)
        Store.save(puzzleRecords, "puzzle-records")
        updatePlans()
    }

    /// Puts a move that fixes a mistake into the repertoire, with the way there, unless it has other answers already.
    func keep(_ move: Move, for puzzle: Puzzle) -> Bool {
        let repertoire = repertoire(puzzle.side)
        if repertoire.isEmpty || !repertoire.answers(at: puzzle.position.key).isEmpty || !repertoire.agrees(with: puzzle.path) { return false }
        add(puzzle.path + [move], to: puzzle.side)
        return true
    }

    /// How often the player has made the mistake of this game, in this and all other games.
    func repeats(_ review: GameReview) -> Int {
        guard let slip = review.slip else { return 0 }
        let lesson = lessons.first { lesson in
            lesson.side == review.side && lesson.mistakes.contains { $0.habit.move == slip.move && $0.habit.position.epd == slip.position.epd }
        }
        return lesson?.tally.total ?? tree(review.side)[slip.position.key]?.branches.first { $0.move == slip.move }?.tally.total ?? 1
    }

    /// White's winning chance after some moves, in percent.
    func whiteChance(after path: [Move]) async -> Double? { await whiteScore(after: path).map(Verdict.winChance) }

    /// The evaluation after some moves, in centipawns for White.
    func whiteScore(after path: [Move]) async -> Int? {
        let position = path.position
        let mover: Int
        if position.legalMoves().isEmpty {
            mover = position.isCheck ? -10_000 : 0
        } else if let last = path.last, let known = verdicts[Verdict.id(last, in: Array(path.dropLast()).position)] {
            mover = -known.playedScore
        } else if let score = await suggest(for: position).first?.score {
            mover = score
        } else {
            return nil
        }
        return position.turn == .white ? mover : -mover
    }

    // MARK: Playing against the engine

    /// The opponent's next move, or nil when there is none.
    func reply(after path: [Move], side: Side) async -> Move? {
        let position = path.position
        let played = tree(side)[position.key]?.branches ?? []
        // The engine is only needed where the player's opponents haven't shown what they play.
        let engine = played.contains { $0.tally.total >= 2 } ? [] : await suggest(for: position)
        return PlayOn.reply(played: played, engine: engine.map { ($0.move, $0.score) }, chance: .random(in: 0..<1))
    }

    /// What the engine says about a move: its score for the player who made it, and the slip if it gave something away.
    func check(_ move: Move, after path: [Move]) async -> (score: Int?, slip: Slip?) {
        let verdict = await verdict(on: move, in: path.position, doubt: PlayOn.tolerance)
        guard let verdict, verdict.best != move, verdict.cost >= PlayOn.tolerance else { return (verdict?.playedScore, nil) }
        guard let slip = await slip(move, after: path) else { return (verdict.playedScore, nil) }
        return (slip.played.score, slip.cost >= PlayOn.tolerance ? slip : nil)
    }

    /// Compares a move with the engine's favourites.
    func slip(_ move: Move, after path: [Move]) async -> Slip? {
        let position = path.position
        openRequests += 1
        defer { openRequests -= 1 }
        guard let found = await Engine.shared.lines(move, in: position, count: 3) else { return nil }
        let others = Array(found.best.filter { $0.move != move }.prefix(2))
        return others.isEmpty ? nil : Slip(path: path, position: position, best: others, played: found.played)
    }

    /// The table of plans, read when it is first needed.
    private static let strategies = Task.detached(priority: .userInitiated) {
        let url = Bundle.main.url(forResource: "plans", withExtension: "tsv")
        return StrategyBook(tsv: url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "")
    }

    /// What strong players would do next as `side`, without moves the engine has something serious against. Nil when
    /// that isn't clear.
    func strategy(in position: Position, for side: Side) async -> Strategy? {
        guard !position.isCheck else { return nil }
        let book = await AppModel.strategies.value
        let own = position.with(turn: side)
        var sound = Set<Move>(), unsound = Set<Move>()
        for _ in 0..<3 {
            let ideas = book.ideas(in: position, for: side, without: unsound)
            guard ideas.count >= StrategyBook.minimum else { return nil }
            // Moves that only become possible later can't be checked yet.
            for move in ideas.map({ $0.moves[0] }) where !sound.contains(move) && own.isLegal(move) {
                if Task.isCancelled { return nil }
                let cost = await verdict(on: move, in: own, doubt: PlayOn.threshold)?.cost ?? 0
                if cost < PlayOn.threshold { sound.insert(move) } else { unsound.insert(move) }
            }
            if !ideas.contains(where: { unsound.contains($0.moves[0]) }) { return Strategy(side: side, ideas: ideas) }
        }
        return nil
    }

    // MARK: Engine

    /// The engine's favourite moves, for browsing.
    func suggest(for position: Position) async -> [EngineMove] {
        if let known = suggestions[position.epd] { return known }
        openRequests += 1
        defer { openRequests -= 1 }
        let found = await Engine.shared.best(in: position, count: 3)
        if !found.isEmpty { suggestions[position.epd] = found }
        return found
    }

    /// What happens after a move with best play from both sides.
    func follow(_ move: Move, in position: Position) async -> Continuation {
        let key = "\(position.epd)|\(move.uci)"
        if let known = continuations[key] { return known }
        openRequests += 1
        defer { openRequests -= 1 }
        let found = await Engine.shared.follow(move, in: position)
        continuations[key] = found
        return found
    }

    /// Winning chance that a move gives away, in percentage points.
    func cost(of move: Move, in position: Position) async -> Double {
        await verdict(on: move, in: position)?.cost ?? 0
    }

    func verdict(on move: Move, in position: Position, doubt: Double = Mistake.threshold) async -> Verdict? {
        if let known = verdicts[Verdict.id(move, in: position)], known.isSettled(from: doubt) { return known }
        openRequests += 1
        defer { openRequests -= 1 }
        return await Engine.shared.judge(move, in: position, doubt: doubt)
    }

    /// What the engine said about a move while looking for mistakes.
    func score(of move: Move, in position: Position) -> Int? {
        verdicts["\(position.epd)|\(move.uci)"]?.playedScore
    }

    /// Whether the engine has nothing serious against a move that isn't in the repertoire.
    func isPlayable(_ move: Move, in position: Position) -> Bool {
        (verdicts["\(position.epd)|\(move.uci)"]?.cost ?? 0) < Mistake.threshold
    }

    /// Said instead of an explanation when a move only differs from the repertoire.
    func playableNote(_ move: Move, better: Move, in position: Position) -> String? {
        guard repertoire(position.turn).contains(better, at: position.key), isPlayable(move, in: position) else { return nil }
        return "\(position.san(move)) is playable, but your repertoire has \(position.san(better)) here."
    }

    // MARK: Repertoire

    /// How many games make a move common enough to prepare for: 1 in 100, but at least 2.
    func commonGames(_ side: Side) -> Int { max(2, tree(side).games.count / 100) }

    private func edit(_ side: Side, _ change: (inout Repertoire) -> Void) {
        change(&repertoires[side]!)
        Store.save(repertoires[side]!, side == .white ? "repertoire-white" : "repertoire-black")
    }

    func add(_ line: [Move], to side: Side) {
        edit(side) { $0.add(line) }
        updateMistakes()
    }

    func remove(_ move: Move, at position: Position, from side: Side) {
        edit(side) { $0.remove(move, at: position) }
        updateMistakes()
    }

    func buildRepertoire(_ side: Side) {
        let tree = tree(side), verdicts = verdicts
        edit(side) { $0.add(from: tree, verdicts: verdicts, minimum: commonGames(side)) }
        updateMistakes()
        extendLines(side)
    }

    /// Adds the opponents' other move orders, and carries short lines on to move 12: with the moves from the
    /// player's games where there are any, otherwise with the engine's.
    func extendLines(_ side: Side) {
        guard extending == nil else { return }
        let tree = tree(side)
        let bad = badMoves
        for line in repertoire(side).moveOrders(in: tree, bad: bad).prefix(30) { edit(side) { $0.add(line) } }
        let short = repertoire(side).shortLines()
        extending = (side, 0, short.count)
        Task {
            openRequests += 1
            for (index, start) in short.enumerated() {
                await coolDown()
                let line = await extended(start, side, tree, bad)
                edit(side) { $0.add(line) }
                extending = (side, index + 1, short.count)
            }
            openRequests -= 1
            extending = nil
            updateMistakes()
        }
    }

    private var badMoves: Set<String> { Set(verdicts.filter { $0.value.cost >= Mistake.threshold }.keys) }

    /// Carries a line that has just been added on to move 12.
    func extend(_ line: [Move], _ side: Side) {
        Task {
            openRequests += 1
            let longer = await extended(line, side, tree(side), badMoves)
            openRequests -= 1
            edit(side) { $0.add(longer) }
            updateMistakes()
        }
    }

    private func extended(_ start: [Move], _ side: Side, _ tree: GameTree, _ bad: Set<String>) async -> [Move] {
        var line = start
        while line.count < Repertoire.depth {
            let position = line.position
            // It has come back to a position with an answer.
            if position.turn == side, !repertoire(side).answers(at: position.key).isEmpty { break }
            let played = tree[position.key]?.branches.first
            let usable = played.map { $0.tally.total >= 2 && !bad.contains("\(position.epd)|\($0.move.uci)") } ?? false
            if let played, usable {
                line.append(played.move)
            } else if let best = await Engine.shared.best(in: position, count: 1).first {
                line.append(best.move)
            } else {
                break
            }
        }
        return line
    }

    /// Repertoire lines by opening family, the largest first.
    func openings(_ side: Side) -> [Opening] {
        Dictionary(grouping: repertoire(side).lines()) { book.name(of: $0)?.family ?? "Other" }
            .map { Opening(side: side, name: $0.key, lines: $0.value) }
            .sorted { ($0.lines.count, $1.name) > ($1.lines.count, $0.name) }
    }

    /// Places to play on from: where the repertoire's lines end, or where the player's games stop being familiar.
    func playOnStarts(_ side: Side) -> [String: [[Move]]] {
        let lines = repertoire(side).lines().filter { $0.count >= 6 }
        let starts = lines.isEmpty ? frequentPositions(side) : lines
        return byOpening(starts)
    }

    /// Positions to play on from, whatever the repertoire says.
    func frequentStarts(_ side: Side) -> [String: [[Move]]] { byOpening(frequentPositions(side)) }

    private func byOpening(_ starts: [[Move]]) -> [String: [[Move]]] {
        Dictionary(grouping: starts.filter { !$0.position.legalMoves().isEmpty }) { book.name(of: $0)?.family ?? "Other" }
    }

    /// Without those that only a mistake of the player leads to.
    private func frequentPositions(_ side: Side) -> [[Move]] {
        let found = tree(side).frequentPositions(limit: 80).filter { path in
            var position = Position.start
            return path.allSatisfy { move in
                defer { position = position.after(move) }
                return position.turn != side || isPlayable(move, in: position)
            }
        }
        return Array(found.prefix(40))
    }

    /// Writes both repertoires to a file that can be shared.
    func backup() -> URL? {
        let url = URL.temporaryDirectory.appending(path: "Openings repertoire.json")
        guard let data = try? JSONEncoder().encode(Side.allCases.map(repertoire)) else { return nil }
        return (try? data.write(to: url)) == nil ? nil : url
    }

    /// Adds the moves from a backup to the repertoires, and returns how many were new.
    func restore(from url: URL) throws -> Int {
        let isScoped = url.startAccessingSecurityScopedResource()
        defer { if isScoped { url.stopAccessingSecurityScopedResource() } }
        let saved = try JSONDecoder().decode([Repertoire].self, from: Data(contentsOf: url))
        let count = { Side.allCases.reduce(0) { $0 + self.repertoire($1).count } }
        let before = count()
        for item in saved { edit(item.side) { $0.merge(item) } }
        updateMistakes()
        return count() - before
    }

    func review(_ move: Move, at position: Position, side: Side, correct: Bool) {
        edit(side) { $0.review(move, at: position.key, correct: correct) }
    }
}

struct Opening: Identifiable, Hashable {
    let side: Side
    let name: String
    let lines: [[Move]]
    var id: String { name }
}

/// JSON files in the app's private folder.
enum Store {
    private static func url(_ name: String) -> URL {
        URL.applicationSupportDirectory.appending(path: "\(name).json")
    }
    static func load<T: Decodable>(_ name: String) -> T? {
        guard let data = try? Data(contentsOf: url(name)) else { return nil }
        return try? JSONDecoder().decode(T.self, from: data)
    }
    static func save(_ value: some Encodable, _ name: String) {
        do {
            try FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
            try JSONEncoder().encode(value).write(to: url(name), options: .atomic)
        } catch {
            print("Could not save \(name): \(error)")
        }
    }
}
