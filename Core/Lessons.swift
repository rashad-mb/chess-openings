import Foundation

/// One answer by the opponent, learned in a small game from the first move.
struct Lesson: Identifiable, Hashable, Sendable {
    /// What the player does in one position.
    struct Step: Hashable, Sendable {
        /// Said before the move, without giving it away.
        let goal: String
        /// Said after it, with arrows for what it does.
        let reason: String
        let arrows: [Move]
        /// Said about another good move here, where the usual words don't fit.
        let other: String?
    }

    let side: Side
    /// The opponent's move this is about, and what happens with it.
    let name: String
    let title: String
    /// So many of 100 players rated 400 to 1000 play it. Nil where too few games reach the position.
    let share: Int?
    /// The opponent's move stands after so many others.
    let ply: Int
    let line: [Move]
    /// What comes after the line.
    let plan: [Move]
    let planText: String

    var id: String { Lesson.id(line) }

    /// The name of a position on the way, under which a step is known.
    static func id(_ path: [Move]) -> String { path.map(\.uci).joined(separator: " ") }
}

/// An opening to learn, in chapters of lessons.
struct Course: Identifiable, Hashable, Sendable {
    struct Chapter: Hashable, Sendable {
        let name: String
        let title: String
        let lessons: [Lesson]
    }

    let name: String
    let side: Side
    /// The moves that make the opening.
    let start: [Move]
    let chapters: [Chapter]

    var id: String { name }
    var lessons: [Lesson] { chapters.flatMap(\.lessons) }

    /// The next one to learn or to repeat without help, or nil when all are done.
    func next(_ learning: Learning) -> Lesson? { lessons.first { learning.state($0) != .known } }

    /// How much of the opening is the player's own, from 0 to 1: half a share for a lesson learned, a full one for a lesson done
    /// without help.
    func share(_ learning: Learning) -> Double {
        lessons.reduce(0) { $0 + [0, 0.5, 1][learning.state($1).rawValue] } / Double(max(1, lessons.count))
    }

    /// The answers, each as often as real players give it.
    func drawn(_ random: Double) -> Lesson {
        let weights = lessons.map { Double($0.share ?? 5) + 1 }
        var left = random * weights.reduce(0, +)
        for (lesson, weight) in zip(lessons, weights) {
            left -= weight
            if left <= 0 { return lesson }
        }
        return lessons[lessons.count - 1]
    }
}

/// What the player has learned.
struct Learning: Codable, Hashable, Sendable {
    enum State: Int, Codable, Sendable { case new, learned, known }

    private var lessons: [String: State] = [:]
    /// The moves the player has found without help, by the way to them.
    private var steps: Set<String> = []

    func state(_ lesson: Lesson) -> State { lessons[lesson.id] ?? .new }
    func knows(_ path: [Move]) -> Bool { steps.contains(Lesson.id(path)) }

    mutating func reach(_ state: State, in lesson: Lesson) {
        if state.rawValue > self.state(lesson).rawValue { lessons[lesson.id] = state }
    }
    mutating func learn(_ path: [Move]) { steps.insert(Lesson.id(path)) }
}

/// One of the small games a lesson consists of.
struct LessonGame: Hashable, Sendable {
    let lesson: Lesson
    /// With a goal before every new move. Otherwise the player finds all moves alone.
    let isGuided: Bool
}

/// All openings to learn. Resources/lessons.tsv has them in a form that is easy to read and change:
///   opening  name  side  its moves
///   chapter  name  title
///   lesson   name  title  share  ply  line  plan  plan in words
///   move     line up to it  goal  reason  arrows  about other good moves
struct Courses: Sendable {
    let all: [Course]
    private let steps: [String: Lesson.Step]

    init(tsv: String) {
        struct Draft { var name = "", title = "", lessons: [Lesson] = [] }
        var all: [Course] = [], steps: [String: Lesson.Step] = [:]
        var name = "", side = Side.white, start: [Move] = [], chapters: [Draft] = []
        func close() {
            if name.isEmpty { return }
            all.append(Course(
                name: name, side: side, start: start,
                chapters: chapters.map { Course.Chapter(name: $0.name, title: $0.title, lessons: $0.lessons) }))
        }
        func moves(_ text: String) -> [Move] {
            var position = Position.start
            return text.split(separator: " ").compactMap { san in
                guard let move = position.move(san: String(san)) else { return nil }
                position = position.after(move)
                return move
            }
        }
        func squares(_ text: String) -> [Move] { text.split(separator: " ").compactMap { Move(uci: String($0)) } }
        for line in tsv.split(separator: "\n") {
            let f = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            switch f[0] {
            case "opening":
                close()
                (name, side, start, chapters) = (f[1], f[2] == "White" ? .white : .black, moves(f[3]), [])
            case "chapter": chapters.append(Draft(name: f[1], title: f[2]))
            case "lesson":
                chapters[chapters.count - 1].lessons.append(Lesson(
                    side: side, name: f[1], title: f[2], share: Int(f[3]).flatMap { $0 > 0 ? $0 : nil }, ply: Int(f[4])!, line: moves(f[5]),
                    plan: squares(f[6]), planText: f[7]))
            case "move":
                steps[Lesson.id(moves(f[1]))] = Lesson.Step(goal: f[2], reason: f[3], arrows: f.count > 4 ? squares(f[4]) : [], other: f.count > 5 ? f[5] : nil)
            default: break
            }
        }
        close()
        self.all = all
        self.steps = steps
    }

    subscript(name: String) -> Course? { all.first { $0.name == name } }

    /// `path` ends with the player's move.
    func step(_ path: [Move]) -> Lesson.Step? { steps[Lesson.id(path)] }

    func course(of lesson: Lesson) -> Course? { all.first { $0.lessons.contains(lesson) } }

    /// The games of a lesson. First one in which the player learns the answer, then others without help, in which an answer
    /// learned earlier may come as well. `random` are two numbers from 0 to 1.
    func games(_ lesson: Lesson, _ learning: Learning, random: (Double, Double)) -> [LessonGame] {
        let course = course(of: lesson)
        let old = course?.lessons.filter { $0 != lesson && learning.state($0) != .new } ?? []
        // Answers from the same chapter look alike, so they come first.
        let near = old.filter { item in course?.chapters.contains { $0.lessons.contains(item) && $0.lessons.contains(lesson) } ?? false }
        let pool = near.isEmpty ? old : near
        var games = [LessonGame(lesson: lesson, isGuided: false)]
        if !pool.isEmpty {
            games.insert(LessonGame(lesson: pool[min(pool.count - 1, Int(random.0 * Double(pool.count)))], isGuided: false), at: random.1 < 0.5 ? 0 : 1)
        }
        return learning.state(lesson) == .new ? [LessonGame(lesson: lesson, isGuided: true)] + games : games
    }

    /// What the player has learned with one color.
    func learned(_ side: Side, _ learning: Learning) -> [Lesson] { all.filter { $0.side == side }.flatMap(\.lessons).filter { learning.state($0) != .new } }

    // MARK: Gaps

    /// A position early in the game that the player gets often, does badly in and has no steady answer to.
    struct Gap: Hashable, Sendable {
        let path: [Move]
        let tally: Tally
        /// What fills it, and the lesson to begin with.
        let course: Course
        let lesson: Lesson
        /// How its move has done for the player so far. Nil if they have hardly played it.
        let tried: Tally?
    }

    /// Whoever plays one move so often has an answer.
    private static let steady = 0.6
    private static let many = 8
    private static let latest = 7

    /// The gaps with one color, those that cost the most points first.
    func gaps(_ tree: GameTree, _ learning: Learning) -> [Gap] {
        let learned = learned(tree.side, learning)
        return tree.nodes.values.compactMap { node -> Gap? in
            let tally = node.tally
            guard node.ply % 2 == tree.side.rawValue, (1...Courses.latest).contains(node.ply), tally.total >= Courses.many, tally.score < 0.5,
                  Double(node.branches.first?.tally.total ?? 0) < Courses.steady * Double(tally.total) else { return nil }
            let path = tree.path(to: node)
            if learned.contains(where: { $0.line.count > path.count && $0.line.starts(with: path) }) { return nil }
            func tried(_ course: Course) -> Tally? {
                guard let line = course.lessons.first(where: { $0.line.count > path.count && $0.line.starts(with: path) })?.line else { return nil }
                return node.branches.first { $0.move == line[path.count] }?.tally
            }
            let fits = all.filter { $0.side == tree.side }.compactMap { course -> (course: Course, lesson: Lesson, tried: Tally?)? in
                guard let lesson = course.lessons.first(where: { learning.state($0) == .new && $0.line.count > path.count && $0.line.starts(with: path) })
                else { return nil }
                return (course, lesson, tried(course).flatMap { $0.total > 2 ? $0 : nil })
            }
            // Without games to go by, an opening that is tried out does worse than one that works.
            var best = fits.first
            for fit in fits where (fit.tried?.score ?? 0.2) > (best?.tried?.score ?? 0.2) { best = fit }
            return best.map { Gap(path: path, tally: tally, course: $0.course, lesson: $0.lesson, tried: $0.tried) }
        }.sorted { a, b in
            let lost = (a: Double(a.tally.total) * (1 - a.tally.score), b: Double(b.tally.total) * (1 - b.tally.score))
            return lost.a == lost.b ? Lesson.id(a.path) < Lesson.id(b.path) : lost.a > lost.b
        }
    }
}

extension Lesson {
    /// Whether a position in which the player goes wrong is on the way of this lesson.
    func covers(_ spot: Spot) -> Bool { spot.side == side && spot.path.count < line.count && line.starts(with: spot.path) }
}

extension Course {
    /// The lesson in which a mistake belongs: the first one that gets to its position.
    func lesson(for spot: Spot) -> Lesson? { lessons.first { $0.covers(spot) && spot.path.count > $0.ply } ?? lessons.first { $0.covers(spot) } }
}
