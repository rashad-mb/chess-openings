import Foundation

/// Evaluations that Lichess has already worked out, so that the phone doesn't have to. Free, and needs no account.
/// https://lichess.org/api#tag/Analysis/operation/apiCloudEval
actor Lichess {
    static let shared = Lichess()

    private struct Request: Hashable {
        let position: String
        let count: Int
    }
    /// Nil for positions that Lichess doesn't have.
    private var known: [Request: [EngineMove]?] = [:]
    /// Lichess allows one request at a time, so each waits for the one before it.
    private var last: Task<Void, Never>?
    /// No requests until then, because Lichess asked for a break or can't be reached.
    private var pausedUntil = Date.distantPast
    private var breaks = 0
    /// Positions asked for since the app started, and how many of them Lichess had.
    var usage: (asked: Int, found: Int) { (known.count, known.values.filter { $0 != nil }.count) }
    /// Why no more positions are asked for at the moment.
    var problem: String? { pausedUntil > .now ? reason : nil }
    private var reason = ""

    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        // The engine on the phone is quicker than a slow connection.
        configuration.timeoutIntervalForRequest = 4
        configuration.httpAdditionalHeaders = ["User-Agent": "ChessOpeningLearner/1.0 (iOS)", "Accept": "application/json"]
        return URLSession(configuration: configuration)
    }()

    /// The best `count` moves, or nil when the phone has to work them out itself.
    func evaluate(_ position: Position, count: Int) async -> [EngineMove]? {
        let request = Request(position: position.epd, count: count)
        let previous = last
        let task = Task {
            await previous?.value
            if known[request] == nil, pausedUntil < .now { await fetch(request, position) }
        }
        last = task
        await task.value
        return known[request] ?? nil
    }

    private func fetch(_ request: Request, _ position: Position) async {
        var url = URLComponents(string: "https://lichess.org/api/cloud-eval")!
        url.queryItems = [URLQueryItem(name: "fen", value: position.fen), URLQueryItem(name: "multiPv", value: "\(request.count)")]
        guard let (data, response) = try? await Lichess.session.data(from: url.url!) else {
            pausedUntil = .now + 60
            reason = "Lichess can't be reached at the moment."
            return
        }
        switch (response as? HTTPURLResponse)?.statusCode {
        case 200:
            breaks = 0
            let found = (try? JSONDecoder().decode(CloudEvaluation.self, from: data))?.moves(in: position) ?? []
            let isComplete = found.count >= min(request.count, position.legalMoves().count) && !found.isEmpty
            known[request] = .some(isComplete ? found.prefix(request.count).map { EngineMove(move: $0.move, score: $0.score, line: $0.line) } : nil)
        case 400, 404:
            breaks = 0
            known[request] = .some(nil)
        default:
            // Too many requests, or trouble on their side: a minute, then longer and longer.
            breaks += 1
            pausedUntil = .now + 60 * pow(2, Double(min(breaks, 6) - 1))
            reason = "Lichess has asked for a break (\((response as? HTTPURLResponse)?.statusCode ?? 0))."
        }
    }
}
