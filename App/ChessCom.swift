import Foundation

struct Month: Hashable, Codable, Sendable {
    let year: Int
    let month: Int

    var path: String { "\(year)/\(month < 10 ? "0" : "")\(month)" }

    /// Archives run on UTC months.
    private static let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = .gmt
        return c
    }()
    var start: Date { Month.calendar.date(from: DateComponents(year: year, month: month))! }
    var end: Date { Month.calendar.date(byAdding: .month, value: 1, to: start)! }
    var title: String { start.formatted(Date.FormatStyle(timeZone: .gmt).month(.wide).year()) }
}

/// All downloaded games, and when each month was fetched.
struct GameArchive: Codable, Sendable {
    private var months: [String: [Game]] = [:]
    private var fetched: [String: Date] = [:]
    var synced: Date?
    /// Raised when games keep more than before, so that they are downloaded again.
    private static let currentFormat = 2
    private var format: Int?

    init() { format = GameArchive.currentFormat }

    /// Games from an older version stay until they have been downloaded again.
    mutating func upgrade() {
        guard format != GameArchive.currentFormat else { return }
        format = GameArchive.currentFormat
        fetched = [:]
        synced = nil
    }

    var games: [Game] { months.values.flatMap { $0 } }

    /// A month is complete once it was fetched after it ended, with a day to spare for games still being filed.
    func isComplete(_ month: Month) -> Bool {
        (fetched[month.path] ?? .distantPast) > month.end.addingTimeInterval(86_400)
    }

    /// Returns whether the month has changed.
    mutating func replace(_ month: Month, with games: [Game]) -> Bool {
        let old = months[month.path]
        let hasChanged = old?.map(\.id) != games.map(\.id) || old?.map(\.thinking) != games.map(\.thinking)
        months[month.path] = games
        fetched[month.path] = .now
        return hasChanged
    }
}

/// The public chess.com API. It needs no account, only a username.
enum ChessCom {
    enum Failure: Error {
        case unknownPlayer(String), busy, unavailable
        var message: String {
            switch self {
            case .unknownPlayer(let name): "chess.com has no player called “\(name)”."
            case .busy: "chess.com is busy. Try again in a minute."
            case .unavailable: "chess.com isn't responding properly. Try again later."
            }
        }
    }

    private static func fetch(_ path: String, player: String) async throws -> Data {
        let name = player.lowercased().addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(.init(charactersIn: "-_"))) ?? ""
        var request = URLRequest(url: URL(string: "https://api.chess.com/pub/player/\(name)/games/\(path)")!)
        request.setValue("ChessOpeningLearner/1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        request.cachePolicy = .reloadRevalidatingCacheData
        for attempt in 0..<3 {
            let (data, response) = try await URLSession.shared.data(for: request)
            switch (response as? HTTPURLResponse)?.statusCode {
            case 200: return data
            case 404: throw Failure.unknownPlayer(player)
            case 429: try await Task.sleep(for: .seconds(5 * (attempt + 1)))
            default: throw Failure.unavailable
            }
        }
        throw Failure.busy
    }

    /// Months with games, newest first.
    static func months(of player: String) async throws -> [Month] {
        struct Response: Decodable { let archives: [String] }
        let response = try JSONDecoder().decode(Response.self, from: await fetch("archives", player: player))
        return response.archives.reversed().compactMap { url in
            let parts = url.split(separator: "/").suffix(2).compactMap { Int($0) }
            return parts.count == 2 ? Month(year: parts[0], month: parts[1]) : nil
        }
    }

    static func games(of player: String, in month: Month) async throws -> [Game] {
        let data = try await fetch(month.path, player: player)
        return try await Task.detached(priority: .userInitiated) {
            try JSONDecoder().decode(MonthlyArchive.self, from: data).games.compactMap { Game($0, username: player) }
        }.value
    }
}
