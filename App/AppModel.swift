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

enum AppTab: String { case mistakes, tree, repertoire, train }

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

    private(set) var archive: GameArchive
    private(set) var isSyncing = false
    private(set) var syncStatus = ""
    var syncError: String?

    private(set) var trees: [Side: GameTree] = [.white: GameTree(side: .white), .black: GameTree(side: .black)]
    private(set) var mistakes: [Mistake] = []
    private(set) var weakOpenings: [OpeningResult] = []
    /// Moves still waiting for the engine.
    private(set) var unchecked = 0
    /// False until saved games have been read into the trees.
    private(set) var isReady = false

    private(set) var repertoires: [Side: Repertoire]

    let book: OpeningBook
    private var habits: [Side: [Habit]] = [:]
    private var verdicts: [String: Verdict]
    private var suggestions: [String: [EngineMove]] = [:]
    /// Engine questions from the screens that are still being answered.
    @ObservationIgnored private var openRequests = 0
    @ObservationIgnored private var refreshTask: Task<Void, Never>?
    @ObservationIgnored private var syncTask: Task<Void, Never>?

    init() {
        let defaults = UserDefaults.standard
        username = defaults.string(forKey: "username") ?? ""
        range = GameRange(rawValue: defaults.string(forKey: "range") ?? "") ?? .year
        timeClass = defaults.string(forKey: "timeClass")
        tab = AppTab(rawValue: defaults.string(forKey: "tab") ?? "") ?? .mistakes
        archive = Store.load("games") ?? GameArchive()
        verdicts = Store.load("verdicts") ?? [:]
        repertoires = [
            .white: Store.load("repertoire-white") ?? Repertoire(side: .white),
            .black: Store.load("repertoire-black") ?? Repertoire(side: .black),
        ]
        let url = Bundle.main.url(forResource: "openings", withExtension: "tsv")
        book = OpeningBook(tsv: url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "")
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
            } catch {
                // A newer sync has taken over.
                if Task.isCancelled { return }
                refresh()
                syncError = (error as? ChessCom.Failure)?.message ?? "Couldn't reach chess.com. Check your connection and try again."
            }
            Store.save(archive, "games")
            isSyncing = false
        }
    }

    private func download() async throws {
        let name = username
        let months = try await ChessCom.months(of: name).filter { $0.end > range.start && !archive.isComplete($0) }
        for (index, month) in months.enumerated() {
            syncStatus = "Loading \(month.title)"
            let games = try await ChessCom.games(of: name, in: month)
            try Task.checkCancellation()
            archive.replace(month, with: games)
            // Show the newest games at once, and the rest when everything is in.
            if index == 0 || index == months.count - 1 { refresh() }
        }
    }

    // MARK: Trees and mistakes

    private func refresh() {
        refreshTask?.cancel()
        let games = archive.games, start = range.start, timeClass = timeClass, book = book
        refreshTask = Task {
            let work = Task.detached(priority: .userInitiated) {
                let shown = games.filter { $0.date >= start && (timeClass == nil || $0.timeClass == timeClass) }
                var trees: [Side: GameTree] = [:]
                var habits: [Side: [Habit]] = [:]
                var weak: [OpeningResult] = []
                for side in Side.allCases {
                    let tree = GameTree(side: side, games: shown)
                    trees[side] = tree
                    // With few games, a single occurrence is all there is to go on.
                    habits[side] = Array(tree.habits(minimum: tree.games.count < 30 ? 1 : 2).prefix(300))
                    weak += tree.weakOpenings(book: book, minimum: tree.games.count < 30 ? 2 : 5)
                }
                return (trees, habits, weak.sorted { $0.pointsLost > $1.pointsLost })
            }
            let result = await work.value
            if Task.isCancelled { return }
            (trees, habits, weakOpenings) = result
            isReady = true
            updateMistakes()
            await checkHabits()
        }
    }

    private func updateMistakes() {
        mistakes = Side.allCases
            .flatMap { tree($0).mistakes(habits: habits[$0] ?? [], verdicts: verdicts, repertoire: repertoire($0)) }
            .sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }
    }

    /// Asks the engine about the most played moves first.
    private func checkHabits() async {
        let waiting = habits.values.flatMap { $0 }
            .filter { verdicts[$0.id] == nil }
            .sorted { $0.tally.total > $1.tally.total }
        unchecked = waiting.count
        for (index, habit) in waiting.enumerated() {
            // Someone is waiting for the engine on another screen, so let them go first.
            while openRequests > 0, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(100)) }
            let verdict = await Engine.shared.judge(habit.move, in: habit.position)
            if Task.isCancelled { return }
            verdicts[habit.id] = verdict
            unchecked = waiting.count - index - 1
            if index % 10 == 9 || unchecked == 0 {
                updateMistakes()
                Store.save(verdicts, "verdicts")
            }
        }
    }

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
        openRequests += 1
        defer { openRequests -= 1 }
        return await Engine.shared.follow(move, in: position)
    }

    /// What the engine said about a move while looking for mistakes.
    func score(of move: Move, in position: Position) -> Int? {
        verdicts["\(position.epd)|\(move.uci)"]?.playedScore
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
    }

    /// Repertoire lines by opening family, the largest first.
    func openings(_ side: Side) -> [Opening] {
        Dictionary(grouping: repertoire(side).lines()) { book.name(of: $0)?.family ?? "Other" }
            .map { Opening(side: side, name: $0.key, lines: $0.value) }
            .sorted { ($0.lines.count, $1.name) > ($1.lines.count, $0.name) }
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
