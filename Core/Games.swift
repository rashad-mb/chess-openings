import Foundation

enum Outcome: Int, Codable, Sendable { case win, draw, loss }

/// One chess.com game, reduced to what the opening tools need.
struct Game: Codable, Identifiable, Sendable {
    /// How many plies of each game are kept.
    static let plies = 30

    var id: String { url }
    let url: String
    let date: Date
    let timeClass: String
    let side: Side
    let outcome: Outcome
    let opponent: String
    let moves: [Move]
    /// Thinking time for each of the player's own moves, as a share of the time they started the game with.
    /// Nil when the clock is unknown, or days long.
    var thinking: [Double]?
    /// Seconds each player started with.
    var baseTime: Double?
}

/// The chess.com "games by month" response.
struct MonthlyArchive: Decodable {
    struct Player: Decodable {
        let username: String
        let result: String
    }
    struct Entry: Decodable {
        let url: String
        let pgn: String?
        let end_time: Double
        let time_class: String
        /// "180", "180+2", or "1/86400" for daily games.
        let time_control: String?
        let rules: String
        let white: Player
        let black: Player
    }
    let games: [Entry]
}

extension Game {
    /// Nil for variants, games from a set-up position and games without moves.
    init?(_ entry: MonthlyArchive.Entry, username: String) {
        guard entry.rules == "chess", let pgn = entry.pgn, !pgn.contains("[FEN ") else { return nil }
        let isWhite = entry.white.username.lowercased() == username.lowercased()
        let me = isWhite ? entry.white : entry.black
        let them = isWhite ? entry.black : entry.white
        let moves = parseMoves(pgn: pgn, limit: Game.plies)
        guard !moves.isEmpty else { return nil }
        self.init(
            url: entry.url,
            date: Date(timeIntervalSince1970: entry.end_time),
            timeClass: entry.time_class,
            side: isWhite ? .white : .black,
            outcome: me.result == "win" ? .win : them.result == "win" ? .loss : .draw,
            opponent: them.username,
            moves: moves)
        let clock = (entry.time_control ?? "").split(separator: "+").map { Double($0) }
        if let first = clock.first, let base = first, base > 0 {
            baseTime = base
            thinking = thinkingTimes(pgn: pgn, side: side, base: base, increment: clock.count > 1 ? clock[1] ?? 0 : 0, count: moves.count)
                .map { $0.map { $0 / base } }
        }
    }
}

/// Seconds spent on each of one side's moves, from the clock comments of a PGN: "{[%clk 0:02:59.9]}".
/// Nil unless every one of the first `count` moves has a clock.
func thinkingTimes(pgn: String, side: Side, base: Double, increment: Double, count: Int) -> [Double]? {
    var clocks: [Double] = []
    for part in pgn.components(separatedBy: "[%clk ").dropFirst().prefix(count) {
        let units = part.prefix { $0 != "]" }.split(separator: ":").map { Double($0) }
        guard !units.isEmpty, !units.contains(nil) else { return nil }
        clocks.append(units.reduce(0) { $0 * 60 + $1! })
    }
    guard clocks.count == count else { return nil }
    var left = base
    return stride(from: side.rawValue, to: count, by: 2).map { ply in
        defer { left = clocks[ply] }
        return max(0, left + increment - clocks[ply])
    }
}

/// Reads the main line of a PGN from the starting position, stopping at `limit` plies or at the first unreadable move.
func parseMoves(pgn: String, limit: Int) -> [Move] {
    var moves: [Move] = []
    var position = Position.start
    var token: [UInt8] = []
    var closers: [UInt8] = [] // open tags, comments and variations

    /// Returns false when reading should stop.
    func finish() -> Bool {
        defer { token.removeAll(keepingCapacity: true) }
        // "12.e4" and "12." both start with the move number.
        var text = token[...]
        if let dot = text.lastIndex(of: UInt8(ascii: ".")) { text = text[(dot + 1)...] }
        guard let first = text.first, first != UInt8(ascii: "$") else { return true }
        guard let move = position.move(san: String(decoding: text, as: UTF8.self)) else { return false }
        moves.append(move)
        position = position.after(move)
        return moves.count < limit
    }

    for byte in pgn.utf8 {
        if let closer = closers.last {
            if byte == closer {
                closers.removeLast()
            } else if closer == UInt8(ascii: ")") {
                if byte == UInt8(ascii: "(") { closers.append(closer) }
                if byte == UInt8(ascii: "{") { closers.append(UInt8(ascii: "}")) }
            }
            continue
        }
        switch byte {
        case UInt8(ascii: "["), UInt8(ascii: "{"), UInt8(ascii: "("):
            if !finish() { return moves }
            closers.append(byte == UInt8(ascii: "[") ? UInt8(ascii: "]") : byte == UInt8(ascii: "{") ? UInt8(ascii: "}") : UInt8(ascii: ")"))
        case UInt8(ascii: " "), UInt8(ascii: "\n"), UInt8(ascii: "\r"), UInt8(ascii: "\t"):
            if !finish() { return moves }
        default:
            token.append(byte)
        }
    }
    _ = finish()
    return moves
}

/// Opening names by position.
struct OpeningBook: Sendable {
    struct Entry: Hashable, Sendable {
        let eco: String
        let name: String
        /// "Sicilian Defense" for "Sicilian Defense: Najdorf Variation".
        var family: String { String(name.prefix { $0 != ":" }) }
    }

    private var entries: [UInt64: Entry] = [:]

    init(tsv: String) {
        for line in tsv.split(separator: "\n") {
            let parts = line.split(separator: "\t")
            guard parts.count == 3, let position = Position(fen: String(parts[0])) else { continue }
            entries[position.key] = Entry(eco: String(parts[1]), name: String(parts[2]))
        }
    }

    subscript(key: UInt64) -> Entry? { entries[key] }

    /// The last named position on the way.
    func name(of moves: [Move]) -> Entry? {
        var position = Position.start
        var found: Entry?
        for move in moves {
            position = position.after(move)
            found = entries[position.key] ?? found
        }
        return found
    }
}
