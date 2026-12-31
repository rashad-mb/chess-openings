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

enum AppTab { case board, games, lines }

/// Everything the screens show, and the only place that changes it.
@MainActor @Observable
final class AppModel {
    // MARK: State

    var tab = AppTab.board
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
    /// Which of the two helpers is open under the board.
    var helper: Helper? {
        didSet { UserDefaults.standard.set(helper?.rawValue, forKey: "helper") }
    }

    private(set) var archive: GameArchive
    private(set) var isSyncing = false
    private(set) var syncStatus = ""
    var syncError: String?

    private var trees: [Side: GameTree] = [.white: GameTree(side: .white), .black: GameTree(side: .black)]
    /// The latest games, as far as they have been looked at.
    private(set) var reviews: [GameReview] = []
    /// Latest games still waiting for the engine.
    private(set) var unreviewed = 0
    /// False until saved games have been read into the trees.
    private(set) var isReady = false
    /// What the player keeps getting wrong with both colors, costliest first.
    private(set) var mistakes: [Moment] = []

    /// The game on the board.
    @ObservationIgnored private(set) lazy var round = Round(model: self)

    let places: Places
    private let book: OpeningBook
    private var names: [Side: OpeningNames] = [:]
    @ObservationIgnored private var habits: [Habit] = []
    @ObservationIgnored private var frequent: [Moment] = []
    /// Remembers what was solved and what was missed.
    @ObservationIgnored private var schedule: Schedule
    @ObservationIgnored private var verdicts: [String: Verdict]
    @ObservationIgnored private var suggestions: [String: [ScoredMove]] = [:]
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
        helper = defaults.string(forKey: "helper").flatMap(Helper.init(rawValue:))
        archive = Store.load("games") ?? GameArchive()
        verdicts = Store.load("verdicts") ?? [:]
        schedule = Store.load("schedule") ?? Schedule()
        book = OpeningBook(tsv: AppModel.resource("openings", "tsv"))
        places = Places(AppModel.resource("places", "txt"))
        refresh()
    }

    private nonisolated static func resource(_ name: String, _ type: String) -> String {
        Bundle.main.url(forResource: name, withExtension: type).flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
    }

    func tree(_ side: Side) -> GameTree { trees[side]! }
    func names(_ side: Side) -> OpeningNames { names[side] ?? OpeningNames(book: book, tree: tree(side)) }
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
                var names: [Side: OpeningNames] = [:]
                for side in Side.allCases {
                    let tree = GameTree(side: side, games: shown)
                    trees[side] = tree
                    names[side] = OpeningNames(book: book, tree: tree)
                }
                let habits = trees.values.flatMap { $0.habits() }.sorted { ($0.tally.total, $1.id) > ($1.tally.total, $0.id) }
                let frequent = trees.values.flatMap { Moment.frequent(in: $0) }.sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }
                return (trees, names, habits, frequent)
            }
            let result = await work.value
            if Task.isCancelled { return }
            (trees, names, habits, frequent) = result
            isReady = true
            updateMistakes()
            updateReviews()
            if round.moment == nil { startNext() }
            // The first check of all moves takes long, so a few games come before it.
            await reviewGames(5)
            await checkHabits()
            await reviewGames(AppModel.reviewedGames)
            // Someone who seldom repeats a mistake has the ones from their latest games to train.
            await reviewGames(AppModel.searchedGames)
        }
    }

    private func updateMistakes() {
        let found = Moment.mistakes(habits, verdicts)
        if found != mistakes { mistakes = found }
    }

    // MARK: Latest games

    private static let reviewedGames = 40
    private static let checkedMoves = 500
    private static let searchedGames = 100

    private func latestGames(_ count: Int) -> [Game] {
        Array(trees.values.flatMap { $0.games.suffix(count) }.sorted { $0.date > $1.date }.prefix(count))
    }

    private func updateReviews() {
        let latest = latestGames(AppModel.reviewedGames)
        reviews = latest.compactMap {
            GameReview($0, book: book, verdicts: verdicts, tree: tree($0.side), strictness: strictness)
        }
        unreviewed = latest.count - reviews.count
    }

    /// Judges every move of the latest games.
    private func reviewGames(_ count: Int) async {
        for game in latestGames(count) {
            let waiting = game.ownMoves.filter { verdicts[$0.id] == nil }
            if waiting.isEmpty { continue }
            await judge(waiting.map { ($0.move, $0.position) })
            if Task.isCancelled { return }
            updateReviews()
            updateMistakes()
        }
    }

    /// Asks the engine about the most played moves first.
    private func checkHabits() async {
        let waiting = habits.prefix(AppModel.checkedMoves).filter { verdicts[$0.id] == nil }
        // In groups, because every change redraws the screens.
        for start in stride(from: 0, to: waiting.count, by: 10) {
            await judge(waiting[start..<min(start + 10, waiting.count)].map { ($0.move, $0.position) })
            if Task.isCancelled { return }
            updateMistakes()
            // These moves are in the latest games too.
            updateReviews()
        }
    }

    private func judge(_ moves: [(move: Move, position: Position)]) async {
        for item in moves {
            await letScreensGoFirst()
            if Task.isCancelled { break }
            let verdict = await inBackground { await Engine.shared.judge(item.move, in: item.position) }
            // Kept also when newer games interrupt this.
            if let verdict { verdicts[Verdict.id(item.move, in: item.position)] = verdict }
        }
        Store.save(verdicts, "verdicts")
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

    // MARK: Training

    /// The mistakes, and then the positions the player often gets and doesn't do well in.
    private func moments(_ branch: Branch?) -> [Moment] {
        guard let branch else {
            let all = (mistakes + frequent).unique()
            return all.isEmpty ? latestGames(1).map { Moment(side: $0.side, path: Array($0.moves.prefix(4)), reason: .picked) } : all
        }
        let own = (mistakes.filter(branch.contains) + Moment.frequent(in: tree(branch.side), after: branch.path)).unique()
        return own.isEmpty ? [Moment(side: branch.side, path: branch.path, reason: .picked)] : own
    }

    /// Remembers how the game on the board went. A game without a move is passed over with `isSkipped`.
    private func close(isSkipped: Bool = false) {
        guard let moment = round.moment else { return }
        if round.isTouched {
            schedule.close(moment, isMissed: round.isMissed, isSolved: round.good > 0, slips: round.slips)
        } else if isSkipped, !round.isVisit {
            schedule.skip(moment)
        }
        Store.save(schedule, "schedule")
    }

    private func startNext() {
        if let next = schedule.next(of: moments(round.branch), after: round.moment, in: round.branch) { round.start(next) }
    }

    func next() {
        close(isSkipped: true)
        startNext()
    }

    /// From now on, only positions of a branch come up.
    func train(_ branch: Branch) {
        close()
        // The position it was picked in comes first, if it is one to train.
        let here = moments(branch).first { $0.path.count == branch.path.count }
        round.clear(branch)
        if let here { round.start(here) } else { startNext() }
        tab = .board
    }

    /// Trains what happened in a game.
    func visit(_ review: GameReview) {
        close()
        round.start(review.moment(repeats: repeats(review)), isVisit: true)
        tab = .board
    }

    /// Back from a single game, or from a branch, to the mix of all openings.
    func leaveScope() {
        close()
        round.clear(round.isVisit ? round.branch : nil)
        startNext()
    }

    /// Whether the player goes wrong somewhere after these moves.
    func hasMistake(_ side: Side, after path: [Move]) -> Bool { mistakes.contains { $0.side == side && $0.path.starts(with: path) } }

    /// How often the player has made the mistake of this game, in this and all other games.
    func repeats(_ review: GameReview) -> Int {
        guard let slip = review.slip else { return 0 }
        return tree(review.side)[slip.path.position.key]?.branches.first { $0.move == slip.move }?.tally.total ?? 1
    }

    // MARK: Engine

    private func askEngine<Value: Sendable>(_ question: () async -> Value) async -> Value {
        openRequests += 1
        defer { openRequests -= 1 }
        return await question()
    }

    /// The best three moves. Empty where the game is over.
    func suggest(for position: Position) async -> [ScoredMove] {
        if let known = suggestions[position.epd] { return known }
        let found = await askEngine { await Engine.shared.best(in: position, count: 3) }
        if !found.isEmpty { suggestions[position.epd] = found }
        return found
    }

    /// What the engine says about a move.
    func verdict(on move: Move, in position: Position) async -> Verdict? {
        if let known = verdicts[Verdict.id(move, in: position)] { return known }
        return await askEngine { await Engine.shared.judge(move, in: position) }
    }

    /// The opponent's next move, or nil when there is none.
    func reply(after path: [Move], side: Side) async -> Move? {
        let position = path.position
        let played = tree(side)[position.key]?.branches ?? []
        // The engine is only needed where the player's opponents haven't shown what they play.
        let engine = played.contains { $0.tally.total >= 2 } ? [] : await suggest(for: position)
        return Openings.reply(played: played, engine: engine, chance: .random(in: 0..<1))
    }

    /// What the side that has just moved is up to. Nil when that is nothing.
    func threat(in position: Position) async -> Threat? {
        guard !position.isCheck, let now = await suggest(for: position).first,
              let passed = await suggest(for: position.with(turn: position.turn.other)).first else { return nil }
        return Comments.threat(position, now: now.score, passed: passed)
    }

    /// The table of plans, read when it is first needed.
    private static let strategies = Task.detached(priority: .userInitiated) { StrategyBook(tsv: resource("plans", "tsv")) }

    /// What strong players would do next as `side`, without the moves in `hidden` and those that lose something. Empty when
    /// that isn't clear.
    func plan(in position: Position, for side: Side, hiding hidden: Set<Move>) async -> [Idea] {
        guard !position.isCheck else { return [] }
        let book = await AppModel.strategies.value
        let own = position.with(turn: side)
        var sound = Set<Move>(), unsound = hidden
        for _ in 0..<4 {
            let ideas = book.ideas(in: position, for: side, without: unsound)
            guard ideas.count >= StrategyBook.minimum else { return [] }
            // Moves that only become possible later can't be checked yet.
            for move in ideas.map({ $0.moves[0] }) where !sound.contains(move) && own.isLegal(move) {
                if Task.isCancelled { return [] }
                let cost = await verdict(on: move, in: own)?.cost ?? 0
                if cost < Verdict.costly { sound.insert(move) } else { unsound.insert(move) }
            }
            if !ideas.contains(where: { unsound.contains($0.moves[0]) }) { return ideas }
        }
        return []
    }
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
