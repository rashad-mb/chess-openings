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

enum AppTab { case openings, mistakes, tree }

/// Everything the screens show, and the only place that changes it.
@MainActor @Observable
final class AppModel {
    // MARK: State

    var tab = AppTab.openings
    /// The list of all mistakes, in the place of the board.
    var showsAll = false
    /// The latest games, in the place of the tree.
    var showsGames = false
    /// Learns openings without an account.
    private(set) var isGuest: Bool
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
    /// Whether the engine's lines are open above the board.
    private(set) var showsLines: Bool

    /// What chess.com tells about the player.
    private(set) var player: Player?
    /// Set from the moment the player gives their name until there is something to play.
    private(set) var isStarting = false
    private(set) var startError: String?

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
    /// Mistakes that keep coming back, costliest first.
    private(set) var holes: [Hole] = []
    /// Mistakes that happened only twice so far, costliest first.
    private(set) var twice: [Hole] = []
    /// How many games the search for holes has looked through, and how many there are.
    private(set) var searched = 0
    private(set) var searchable = 0
    /// Whether the engine still looks for holes.
    private(set) var isSearching = true
    /// All other mistakes in the opening, costliest first.
    private(set) var mistakes: [Spot] = []
    /// The branch that is trained on its own. Nil for everything.
    private(set) var branch: Branch?
    /// The position on the board was picked from the list of games.
    private(set) var isVisit = false

    /// The game on the board.
    @ObservationIgnored private(set) lazy var round = Round(model: self)

    /// The lesson on the board of Openings.
    @ObservationIgnored private(set) lazy var lessonRound = Round(model: self)
    /// All openings to learn.
    let courses: Courses
    private(set) var learning: Learning
    /// The opening the player is in. Nil for the list.
    private(set) var course: Course?
    /// What the player has picked in it. Nil for what comes next.
    var lesson: Lesson?
    /// A whole game instead of a lesson.
    var isFull = false
    /// Positions the player has no steady answer to, by their color, the costliest first.
    private(set) var gaps: [Side: [Courses.Gap]] = [:]

    let places: Places
    private let book: OpeningBook
    private var names: [Side: OpeningNames] = [:]
    @ObservationIgnored private var ownMoves: [OwnMove] = []
    /// The games that the search is through with.
    @ObservationIgnored private var searchedURLs = Set<String>()
    @ObservationIgnored private var frequent: [Spot] = []
    @ObservationIgnored private var queue = Queue()
    /// The order in which positions came up since the launch.
    @ObservationIgnored private var trained: [String: Int] = [:]
    @ObservationIgnored private var verdicts: [String: Verdict]
    @ObservationIgnored private var glances: [UInt64: Glance]
    @ObservationIgnored private var looks: [String: Look]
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
        showsLines = defaults.bool(forKey: "lines")
        isGuest = defaults.bool(forKey: "guest")
        player = Store.load("player")
        archive = Store.load("games") ?? GameArchive()
        verdicts = Store.load("verdicts") ?? [:]
        glances = Store.load("glances") ?? [:]
        looks = Store.load("looks") ?? [:]
        book = OpeningBook(tsv: AppModel.resource("openings", "tsv"))
        places = Places(AppModel.resource("places", "txt"))
        courses = Courses(tsv: AppModel.resource("lessons", "tsv"))
        learning = Store.load("learning") ?? Learning()
        course = defaults.string(forKey: "course").flatMap { courses[$0] }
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

    /// The first launch: checks the name, gets the games, and opens the board as soon as there is something to play.
    func start(_ text: String) {
        let name = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, !isStarting else { return }
        isStarting = true
        startError = nil
        Task {
            defer { isStarting = false }
            do {
                player = try await ChessCom.player(name)
            } catch {
                startError = describe(error)
                return
            }
            signIn(name)
            let began = ContinuousClock.now
            // A hole says more than a single mistake, so it gets some time to show up.
            while syncError == nil {
                let time = ContinuousClock.now - began
                let isOver = isReady && !isSyncing && (gameCount == 0 || !isSearching)
                // The costliest single mistake comes next, and positions without any only if that takes too long as well.
                let isDone = holes.contains { !$0.isClosed } || isOver || time > .seconds(45) && !mistakes.isEmpty || time > .seconds(90) && gameCount > 0
                if isDone, time > .seconds(3) { break }
                try? await Task.sleep(for: .milliseconds(100))
            }
            startNext(isFresh: true)
            // The first search ends at the mistake it has found. Otherwise the app opens with the openings.
            tab = .mistakes
        }
    }

    func signIn(_ text: String) {
        let name = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.lowercased() != username.lowercased() else { return }
        syncTask?.cancel()
        username = name
        isReady = false
        isSearching = true
        UserDefaults.standard.set(name, forKey: "username")
        UserDefaults.standard.removeObject(forKey: "hole")
        if player?.name.lowercased() != name.lowercased() { player = nil }
        archive = GameArchive()
        Store.save(archive, "games")
        round.clear()
        queue = Queue()
        branch = nil
        isVisit = false
        refresh()
        sync()
    }

    func toggleLines() {
        showsLines.toggle()
        UserDefaults.standard.set(showsLines, forKey: "lines")
        round.updateLines()
        if lessonRound.lesson != nil { lessonRound.updateLines() }
    }

    /// The first launch of somebody who wants to learn openings first.
    func startAsGuest() {
        isGuest = true
        UserDefaults.standard.set(true, forKey: "guest")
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
                try await updatePlayer()
            } catch {
                // A newer sync has taken over.
                if Task.isCancelled { return }
                if hasUnshownGames { refresh() }
                syncError = describe(error)
            }
            // Thousands of games would stop the screen for a moment.
            Store.saveSoon(archive, "games")
            isSyncing = false
        }
    }

    private func describe(_ error: Error) -> String {
        (error as? ChessCom.Failure)?.message ?? "Couldn't reach chess.com. Check your connection and try again."
    }

    /// Ratings, experience and how much the player plays, for features that fit the app to them.
    private func updatePlayer() async throws {
        let found = try await ChessCom.player(username).with(archive.games)
        try Task.checkCancellation()
        player = found
        Store.save(found, "player")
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

    // MARK: Trees

    private func refresh() {
        hasUnshownGames = false
        refreshTask?.cancel()
        let games = archive.games, start = range.start, timeClass = timeClass, book = book, glances = glances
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
                let frequent = trees.values.flatMap { $0.frequent() }.sorted { ($0.games, $1.id) > ($1.games, $0.id) }
                let moves = OwnMove.of(shown)
                return (trees, names, frequent, moves, Holes.searched(moves, glances))
            }
            let result = await work.value
            if Task.isCancelled { return }
            (trees, names, frequent, ownMoves, searchedURLs) = result
            searchable = Set(ownMoves.map(\.game.url)).count
            searched = searchedURLs.count
            let waiting = await findHoles()
            if Task.isCancelled { return }
            // Everything found earlier still holds. Most of the time, only a few new games are left, or nothing at all.
            isSearching = searched < searchable || waiting.contains { looks[$0.id] == nil }
            isReady = true
            findGaps()
            updateReviews()
            if round.spot == nil { startNext() }
            // The search takes a while, so a few games come before it.
            await reviewGames(5)
            await lookAtSuspects()
            for games in AppModel.stages {
                await searchHoles(games)
                // All games together can take very long, and the list of games shouldn't wait for that.
                if games == AppModel.listedAfter { await reviewGames(AppModel.reviewedGames) }
            }
            if Task.isCancelled { return }
            isSearching = false
            await reviewGames(AppModel.reviewedGames)
            // Someone who seldom repeats a mistake has the ones from their latest games to train.
            await reviewGames(AppModel.searchedGames)
        }
    }

    // MARK: Holes

    /// The search for holes starts with so many of the latest games, to show the first ones early.
    private static let stages = [10, 30, 100, 400, Int.max]
    private static let listedAfter = 100
    /// So many single mistakes get a longer look when there is no hole.
    private static let singles = 8
    /// So many of them have to be certain before the search goes on.
    private static let certain = 3

    /// Finds the holes in what the engine has seen so far, and returns the moves worth a longer look.
    @discardableResult
    private func findHoles() async -> [OwnMove] {
        let moves = ownMoves, glances = glances, looks = looks, verdicts = verdicts, book = book
        let work = Task.detached(priority: .userInitiated) {
            let suspects = Holes.suspects(moves, glances)
            let holes = Holes.find(moves, suspects: suspects, looks: looks) { book.name(of: $0)?.family ?? "Opening" }
            return (suspects, holes, mistakesOutside(moves, verdicts, holes.filter(\.isConfirmed)))
        }
        let (suspects, found, mistakes) = await work.value
        if Task.isCancelled { return [] }
        let holes = found.filter(\.isConfirmed), twice = found.filter { !$0.isConfirmed && !$0.isClosed }
        if twice != self.twice { self.twice = twice }
        if holes != self.holes { self.holes = holes }
        if mistakes != self.mistakes { self.mistakes = mistakes }
        return suspects
    }

    /// Goes through the latest games: a quick look at every position, then a longer one at what looks bad in several games.
    private func searchHoles(_ games: Int) async {
        if Task.isCancelled { return }
        var seen = Set<String>()
        let latest = ownMoves.map(\.game).filter { seen.insert($0.url).inserted }.sorted { $0.date > $1.date }.prefix(games)
            .filter { !searchedURLs.contains($0.url) }
        // Without new games, one look at the results is enough.
        if latest.isEmpty, games < .max { return }
        let byGame = Dictionary(grouping: ownMoves) { $0.game.url }
        var count = 0
        func glance(_ key: UInt64, _ position: Position) async -> Glance? {
            if let known = glances[key] { return known }
            await letScreensGoFirst()
            if Task.isCancelled { return nil }
            guard let found = await inBackground({ await Engine.shared.glance(position) }) else { return nil }
            glances[key] = found
            count += 1
            if count % 200 == 0 { Store.saveSoon(glances, "glances") }
            return found
        }
        for game in latest {
            for move in byGame[game.url] ?? [] {
                // The best move can't be a mistake.
                if let before = await glance(move.key, move.position), before.best != move.move { _ = await glance(move.afterKey, move.after) }
                if Task.isCancelled { break }
            }
            if Task.isCancelled { break }
            searchedURLs.insert(game.url)
            searched = searchedURLs.count
        }
        // Also when newer games interrupt this.
        if count > 0 { Store.saveSoon(glances, "glances") }
        if Task.isCancelled { return }
        await lookAtSuspects()
        // Without a hole, the costliest single mistakes are what there is to train.
        // What costs most at first sight often turns out fine, so more of them follow until a few are certain.
        var limit = AppModel.singles
        while limit <= AppModel.singles * 3, !holes.contains(where: { !$0.isClosed }), !Task.isCancelled {
            await look(at: Holes.costliest(ownMoves, glances, limit: limit).filter { looks[$0.id] == nil })
            if mistakes.count >= AppModel.certain { break }
            limit += AppModel.singles
        }
        if Task.isCancelled { return }
        updateReviews()
    }

    /// A longer look at what looks bad in several games.
    private func lookAtSuspects() async {
        await look(at: findHoles().filter { looks[$0.id] == nil }.grouped { $0.id }
            .sorted { ($0.items.count, $1.key) > ($1.items.count, $0.key) }.map(\.items[0]))
    }

    /// iOS may end the app at any time once it is in the background, so what the search has found is saved before.
    func saveResults() {
        Store.saveSoon(glances, "glances")
        ProcessInfo.processInfo.performExpiringActivity(withReason: "Saving results") { isExpired in
            if !isExpired { Store.finish() }
        }
    }

    /// A longer look at each of these moves.
    private func look(at waiting: [OwnMove]) async {
        // In groups, because every change redraws the screens.
        for start in stride(from: 0, to: waiting.count, by: 6) {
            for item in waiting[start..<min(start + 6, waiting.count)] {
                await letScreensGoFirst()
                if Task.isCancelled { break }
                guard let look = await inBackground({ await Engine.shared.look(at: item.move, in: item.position) }) else { continue }
                looks[item.id] = look
                verdicts[item.id] = Verdict(best: look.best, bestScore: look.bestScore, playedScore: look.playedScore)
            }
            Store.saveSoon(looks, "looks")
            Store.saveSoon(verdicts, "verdicts")
            if Task.isCancelled { return }
            await findHoles()
        }
    }

    /// What the board shows during the first search: the mistakes found so far, then the latest games.
    var replays: [(id: String, side: Side, opening: String, path: [Move], slip: Move?)] {
        mistakes.map { ($0.id, $0.side, book.name(of: $0.path)?.family ?? "Opening", $0.path, $0.move) }
            + reviews.map { ($0.id, $0.side, $0.opening, $0.path, $0.slip?.move) }
    }

    /// How far the search is, from 0 to 1. The number of games is only known when all are in.
    var searchedShare: Double { isSyncing || searchable == 0 ? 0 : Double(searched) / Double(searchable) }

    /// What to say about a position that isn't part of a hole. Nil where nothing has to be said.
    var standIn: (state: String, position: String)? {
        guard let spot = round.spot else { return nil }
        if twice.contains(where: { hole in hole.side == spot.side && hole.spots.contains { $0.id == spot.id && $0.move == spot.move } }) {
            return ("Happened twice so far", "Once more, and it counts as repeated.")
        }
        if branch != nil || isVisit || holes.contains(where: { !$0.isClosed }) { return nil }
        let state = isSearching ? "Still looking for a mistake that repeats" : !holes.isEmpty ? "No repeated mistake left to fix"
            : !twice.isEmpty ? "No mistake has happened three times yet" : "No mistake repeats yet"
        let position = spot.move == nil ? "This is a position you often get."
            : spot.id == mistakes.first?.id ? "This is your costliest single mistake." : "This is one of your costliest single mistakes."
        return (state, position)
    }

    /// The hole a position belongs to.
    func hole(_ spot: Spot) -> Hole? {
        holes.first { hole in hole.side == spot.side && hole.spots.contains { $0.id == spot.id && $0.move == spot.move } }
    }

    // MARK: Lessons

    func open(_ course: Course?, _ lesson: Lesson? = nil) {
        lessonRound.clear()
        self.course = course
        self.lesson = lesson
        isFull = false
        UserDefaults.standard.set(course?.name, forKey: "course")
        if let course { UserDefaults.standard.set(course.name, forKey: "lastCourse") }
        tab = .openings
    }

    func learn(_ lesson: Lesson) {
        self.lesson = nil
        lessonRound.start(lesson, courses.games(lesson, learning, random: (.random(in: 0..<1), .random(in: 0..<1))))
    }

    /// One game without help, in which any answer may come.
    func playFull(_ course: Course) {
        let lesson = course.drawn(.random(in: 0..<1))
        lessonRound.start(lesson, [LessonGame(lesson: lesson, isGuided: false)], isFull: true)
    }

    func learn(_ path: [Move]) { update { $0.learn(path) } }
    func reach(_ state: Learning.State, in lesson: Lesson) {
        update { $0.reach(state, in: lesson) }
        findGaps()
    }

    private func update(_ change: (inout Learning) -> Void) {
        var new = learning
        change(&new)
        if new == learning { return }
        learning = new
        Store.save(new, "learning")
    }

    private func findGaps() { gaps = trees.mapValues { courses.gaps($0, learning) } }

    /// The open mistake that belongs in a lesson.
    func hole(_ lesson: Lesson, of course: Course) -> Hole? {
        holes.first { hole in !hole.isClosed && hole.side == lesson.side && hole.spots.contains { course.lesson(for: $0) == lesson } }
    }

    func isSuggested(_ course: Course) -> Bool { gaps[course.side]?.contains { $0.course == course } == true }

    /// The lines the player has learned with one color.
    func learned(_ side: Side) -> [[Move]] { courses.learned(side, learning).map(\.line) }

    private var lastCourse: Course? { UserDefaults.standard.string(forKey: "lastCourse").flatMap { courses[$0] } }

    /// What the tree shows as the next thing to learn: the costliest gap and the opening the player was in last. Without games, all
    /// openings are there to choose from.
    func planned(_ side: Side) -> [[Move]] {
        if tree(side).games.isEmpty { return courses.all.filter { $0.side == side }.map(\.start) }
        let last = lastCourse.flatMap { $0.side == side ? $0 : nil }
        return [gaps[side]?.first?.lesson.line, last?.next(learning)?.line].compactMap(\.self)
    }

    /// What the tree says about the position after some moves, and where it leads.
    enum Sign {
        case mistake
        case noAnswer(Courses.Gap)
        /// The player left what they had learned in a lesson.
        case left(Lesson, Course, san: String)
        case learn(Course)
    }

    func sign(_ side: Side, _ path: [Move]) -> Sign? {
        let learned = courses.learned(side, learning), before = Array(path.dropLast())
        if !path.isEmpty, before.count % 2 == side.rawValue, !learned.contains(where: { $0.line.starts(with: path) }),
           let lesson = learned.first(where: { $0.line.count > before.count && $0.line.starts(with: before) }), let course = courses.course(of: lesson) {
            return .left(lesson, course, san: before.position.san(lesson.line[before.count]))
        }
        let gaps = (gaps[side] ?? []).filter { $0.path.starts(with: path) }
        if let gap = gaps.first(where: { $0.path.count == path.count }) { return .noAnswer(gap) }
        if hasHole(side, after: path) { return .mistake }
        if let gap = gaps.first { return .noAnswer(gap) }
        if path.isEmpty { return nil }
        // At the start there are many, and none of them is meant.
        let fits = courses.all.filter { course in course.side == side && (course.start.starts(with: path) || course.lessons.contains { $0.line.starts(with: path) }) }
        let last = lastCourse
        return (fits.first { $0 == last } ?? (fits.count == 1 ? fits[0] : nil) ?? fits.first { path.starts(with: $0.start) }).map(Sign.learn)
    }

    // MARK: Latest games

    private static let reviewedGames = 40
    private static let searchedGames = 100

    private func latestGames(_ count: Int) -> [Game] {
        Array(trees.values.flatMap { $0.games.suffix(count) }.sorted { $0.date > $1.date }.prefix(count))
    }

    private func updateReviews() {
        let latest = latestGames(AppModel.reviewedGames)
        reviews = latest.map {
            GameReview($0, book: book, verdicts: verdicts, tree: tree($0.side), strictness: strictness) ?? GameReview(unchecked: $0, book: book)
        }
        unreviewed = reviews.count { !$0.isChecked }
    }

    /// Judges every move of the latest games.
    private func reviewGames(_ count: Int) async {
        for game in latestGames(count) {
            let waiting = game.ownMoves.filter { verdicts[$0.id] == nil }
            if waiting.isEmpty { continue }
            await judge(waiting.map { ($0.move, $0.position) })
            if Task.isCancelled { return }
            updateReviews()
            await findHoles()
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
        Store.saveSoon(verdicts, "verdicts")
    }

    /// Runs engine work that nobody is waiting for, then rests as long as it took, or longer when the phone is
    /// warm or saving power. When it is hot, the work waits until it has cooled down.
    private func inBackground<Value: Sendable>(_ work: () async -> Value) async -> Value {
        await coolDown()
        // On the first launch, somebody is waiting for it.
        if isStarting { return await work() }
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

    /// What to train in a branch, or without one when the player has no hole: single mistakes, then positions that often go badly.
    private func spots(_ branch: Branch?) -> [Spot] {
        let open = holes.filter { !$0.isClosed }.flatMap { $0.spots.prefix(Queue.count) }
        guard let branch else {
            // What was just trained doesn't come up again at once.
            let all = rested((open + mistakes.prefix(20) + frequent.prefix(20)).unique())
            return all.isEmpty ? latestGames(1).map { Spot(side: $0.side, path: Array($0.moves.prefix(4))) } : all
        }
        let own = ((open + mistakes).filter(branch.contains) + tree(branch.side).frequent(branch.path)).unique()
        return own.isEmpty ? [Spot(side: branch.side, path: branch.path)] : own
    }

    /// The next open hole after the one that was trained, or everything else where there is none.
    private func refill() -> Queue {
        if let branch { return Queue(spots(branch)) }
        let open = holes.filter { !$0.isClosed }
        if open.isEmpty { return Queue(spots(nil)) }
        let last = open.firstIndex { $0.id == queue.hole } ?? -1
        let next = open[(last + 1) % open.count]
        if next.id != queue.hole { return Queue(next) }
        // The only one left doesn't come up twice in a row, so the mistakes trained longest ago go in between.
        let others = (mistakes + frequent).filter { other in !next.spots.contains { $0.id == other.id } }.unique()
        return Queue(Array(rested(others).prefix(Queue.pause) + next.spots.prefix(Queue.count)), hole: next.id)
    }

    /// Those trained longest ago first, and otherwise in the same order.
    private func rested(_ spots: [Spot]) -> [Spot] {
        spots.enumerated().sorted { (trained[$0.element.id] ?? 0, $0.offset) < (trained[$1.element.id] ?? 0, $1.offset) }.map(\.element)
    }

    private func take(_ queue: Queue) {
        self.queue = queue
        if branch == nil { UserDefaults.standard.set(queue.hole, forKey: "hole") }
        guard let spot = queue.spots.first else { return }
        trained[spot.id] = (trained.values.max() ?? 0) + 1
        round.start(spot)
    }

    /// What was on the board the last time comes first.
    private func startNext(isFresh: Bool = false) {
        if isFresh { trained = [:] }
        let last = isFresh ? nil : UserDefaults.standard.string(forKey: "hole")
        if let hole = holes.first(where: { !$0.isClosed && $0.id == last }) { return take(Queue(hole)) }
        queue = Queue()
        take(refill())
    }

    func next() {
        if isVisit { return leaveScope() }
        // Without a hole so far, the search may have found one in the meantime.
        if branch == nil, queue.hole == nil, holes.contains(where: { !$0.isClosed }) { return take(refill()) }
        take(queue.next(isMissed: round.isMissed || round.isAided, refill: refill))
    }

    func train(_ hole: Hole) {
        branch = nil
        isVisit = false
        take(Queue(hole))
        tab = .mistakes
        showsAll = false
    }

    /// From now on, only positions of a branch come up.
    func train(_ branch: Branch) {
        self.branch = branch
        isVisit = false
        take(Queue(spots(branch)))
        tab = .mistakes
        showsAll = false
    }

    /// Trains what happened in a game.
    func visit(_ review: GameReview) {
        isVisit = true
        round.start(review.spot(repeats: repeats(review)))
        tab = .mistakes
        showsAll = false
    }

    /// Back from a single game, or from a branch, to the mix of all openings.
    func leaveScope() {
        if isVisit, !queue.spots.isEmpty {
            isVisit = false
            return take(queue)
        }
        isVisit = false
        branch = nil
        startNext()
    }

    /// The mistakes after some moves, those in open holes first.
    func mistakes(_ side: Side, after path: [Move]) -> [Spot] {
        (holes.filter { !$0.isClosed }.flatMap(\.spots) + mistakes).filter { $0.side == side && $0.path.starts(with: path) }
    }

    /// Whether an open hole lies after some moves.
    func hasHole(_ side: Side, after path: [Move]) -> Bool {
        holes.contains { hole in !hole.isClosed && hole.side == side && hole.spots.contains { $0.path.starts(with: path) } }
    }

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

    /// Looks deeper and deeper into a position for as long as the task runs.
    func deepen(_ position: Position, found: @MainActor ([ScoredMove]) -> Void) async {
        await Engine.shared.deepen(position, count: 3) { moves in
            suggestions[position.epd] = moves
            found(moves)
        }
    }

    /// Whether the opponent threatens `answer` already, so that a move has to stop it.
    func isThreat(_ answer: Move, in position: Position) async -> Bool {
        let turned = position.with(turn: position.turn.other)
        guard !position.isCheck, turned.isLegal(answer), let now = await suggest(for: position).first,
              let passed = await suggest(for: turned).first(where: { $0.move == answer }) else { return false }
        return Verdict.winChance(passed.score) - Verdict.winChance(-now.score) >= Holes.mistake
    }

    /// What the side that has just moved is up to. Nil when that is nothing.
    func threat(in position: Position) async -> Threat? {
        guard !position.isCheck, let now = await suggest(for: position).first,
              let passed = await suggest(for: position.with(turn: position.turn.other)).first else { return nil }
        return Comments.threat(position, now: now.score, passed: passed)
    }

    /// The table of plans, read when it is first needed.
    private static let strategies = Task.detached(priority: .userInitiated) { StrategyBook(tsv: resource("plans", "tsv")) }

    /// What to do next as `side`: what strong players do in this structure, without what loses something here. Where that says
    /// too little, the engine's line fills it up.
    func plan(in position: Position, for side: Side) async -> [Idea] {
        // Taking a check back is not a plan.
        if position.isCheck { return [] }
        let own = position.with(turn: side)
        if own.isCheck || own.legalMoves().isEmpty { return [] }
        let ideas = await soundIdeas(own, side)
        if ideas.count >= StrategyBook.enough { return ideas }
        var line: [Move] = [], now = position
        for _ in 0..<3 {
            guard let next = await suggest(for: now).first else { break }
            line += next.line
            for move in next.line { now = now.after(move) }
        }
        return StrategyBook.fill(ideas, in: position, for: side, with: line)
    }

    private func soundIdeas(_ own: Position, _ side: Side) async -> [Idea] {
        let book = await AppModel.strategies.value
        var sound = Set<Move>(), unsound = Set<Move>()
        for _ in 0..<4 {
            let ideas = book.ideas(in: own, for: side, without: unsound)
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
    private static let queue = DispatchQueue(label: "store", qos: .utility)

    /// Saves in the background, in the order of the calls. For large files.
    static func saveSoon(_ value: some Encodable & Sendable, _ name: String) {
        queue.async { save(value, name) }
    }

    /// Waits until everything is saved.
    static func finish() { queue.sync {} }
}
