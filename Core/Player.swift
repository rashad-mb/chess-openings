import Foundation

/// What chess.com tells about the player. It is kept on the phone, to fit the app to them.
struct Player: Codable, Hashable, Sendable {
    struct Rating: Codable, Hashable, Sendable {
        let now: Int
        let best: Int?
        let win: Int
        let draw: Int
        let loss: Int

        var games: Int { win + draw + loss }
    }
    enum Level: Sendable { case beginner, intermediate, advanced, expert }

    let name: String
    var joined: Date?
    var status: String?
    var league: String?
    /// By time control, such as "blitz".
    var ratings: [String: Rating] = [:]
    /// The best puzzle rating.
    var puzzles: Int?
    /// Games by month and time control, such as "2026-12" and "blitz", as far as they were loaded.
    var activity: [String: [String: Int]] = [:]

    /// The time control with the most games, not counting daily chess unless there is nothing else.
    var favorite: String? {
        ratings.max { ($0.key != "daily" ? 1 : 0, $0.value.games, $0.key) < ($1.key != "daily" ? 1 : 0, $1.value.games, $1.key) }?.key
    }

    /// By the best of the current ratings.
    var level: Level? {
        ratings.values.map(\.now).max().map { $0 < 1000 ? .beginner : $0 < 1500 ? .intermediate : $0 < 2000 ? .advanced : .expert }
    }

    private static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        return calendar
    }()

    var since: Int? { joined.map { Player.calendar.component(.year, from: $0) } }

    func with(_ games: [Game]) -> Player {
        var player = self
        player.activity = [:]
        for game in games {
            let date = Player.calendar.dateComponents([.year, .month], from: game.date)
            let month = "\(date.year!)-\(date.month! < 10 ? "0" : "")\(date.month!)"
            player.activity[month, default: [:]][game.timeClass, default: 0] += 1
        }
        return player
    }

    private struct Profile: Decodable {
        let joined: Double?
        let status: String?
        let league: String?
    }
    private struct Points: Decodable { let rating: Int? }
    private struct Results: Decodable { let win, draw, loss: Int? }
    private struct Stats: Decodable {
        let last: Points?
        let best: Points?
        let record: Results?
    }
    private struct Tactics: Decodable { let highest: Points? }
    private struct All: Decodable {
        let chess_bullet, chess_blitz, chess_rapid, chess_daily: Stats?
        let tactics: Tactics?
    }

    init(name: String) { self.name = name }

    /// From the "player" and "stats" responses of chess.com.
    init(name: String, profile: Data, stats: Data) throws {
        let about = try JSONDecoder().decode(Profile.self, from: profile), all = try JSONDecoder().decode(All.self, from: stats)
        self.name = name
        joined = about.joined.map(Date.init(timeIntervalSince1970:))
        status = about.status
        league = about.league
        for (kind, stats) in [("bullet", all.chess_bullet), ("blitz", all.chess_blitz), ("rapid", all.chess_rapid), ("daily", all.chess_daily)] {
            guard let stats, let now = stats.last?.rating else { continue }
            let record = stats.record
            ratings[kind] = Rating(now: now, best: stats.best?.rating, win: record?.win ?? 0, draw: record?.draw ?? 0, loss: record?.loss ?? 0)
        }
        puzzles = all.tactics?.highest?.rating
    }
}
