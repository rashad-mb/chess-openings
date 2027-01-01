import SwiftUI

/// The openings to learn: the one the player is in, or all of them.
struct OpeningsTab: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let course = model.course {
            if model.lessonRound.lesson != nil { LessonBoard(course: course) } else { OpeningScreen(course: course).id(course.id) }
        } else {
            OpeningsList()
        }
    }
}

private extension AppModel {
    /// The drawing of an opening.
    func place(_ course: Course) -> PlaceDrawing? { places.of([course.name.contains("Sicilian") ? "Sicilian" : course.name]) }
}

private struct OpeningsList: View {
    private enum Filter: String, CaseIterable {
        case all = "All", white = "White", black = "Black"
        func fits(_ side: Side) -> Bool { self == .all || (self == .white) == (side == .white) }
    }

    @Environment(AppModel.self) private var model
    @State private var filter = Filter.all

    var body: some View {
        VStack(spacing: 0) {
            TopRow { Segments(options: Filter.allCases.map { ($0, $0.rawValue) }, selection: $filter) }
            GeometryReader { space in
                // All ten fit on the screen of most phones.
                let picture = min(112, max(84, (space.size.height - 20) / 5 - 51))
                ScrollView {
                    LazyVGrid(columns: [GridItem(spacing: 12), GridItem()], spacing: 12) {
                        ForEach(model.courses.all.filter { filter.fits($0.side) }) { course in
                            Button { model.open(course) } label: { card(course, picture) }
                                .buttonStyle(PressStyle())
                                .accessibilityIdentifier("opening")
                        }
                    }
                    .padding(EdgeInsets(top: 6, leading: 14, bottom: 14, trailing: 14))
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
    }

    private func card(_ course: Course, _ height: CGFloat) -> some View {
        let theme = Palette.theme, isWhite = course.side == .white
        return VStack(alignment: .leading, spacing: 0) {
            Color.clear
                .frame(height: height)
                .overlay { if let place = model.place(course) { SceneView(drawing: place, share: course.share(model.learning)) } }
                .clipped()
                .overlay(alignment: .topTrailing) {
                    if model.isSuggested(course) {
                        Text("For you")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(theme.ink)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(theme.accent, in: .rect(cornerRadius: 9))
                            .padding(8)
                    }
                }
                // The color the player has.
                .overlay(alignment: .bottomTrailing) {
                    Circle()
                        .fill(isWhite ? theme.whitePiece : theme.blackPiece)
                        .strokeBorder(isWhite ? theme.whiteLine : theme.blackLine, lineWidth: 1.5)
                        .frame(width: 15, height: 15)
                        .padding(9)
                        .accessibilityLabel(course.side.name)
                }
            Text(course.name)
                .font(.system(size: 15, weight: .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .padding(.horizontal, 12)
                .frame(height: 39)
        }
        .background(theme.panel)
        .clipShape(.rect(cornerRadius: 18))
        .contentShape(.rect)
    }
}

/// One opening: its picture, the way through it, and one thing to start.
private struct OpeningScreen: View {
    @Environment(AppModel.self) private var model
    let course: Course
    /// How many windows are lit. What was just learned lights more of them, one by one.
    @State private var lit: Double?
    /// What was lit when each opening was last seen.
    @MainActor private static var seen: [String: Double] = [:]

    private var lesson: Lesson { model.lesson ?? course.next(model.learning) ?? course.lessons.last! }
    private var isFull: Bool { model.isFull || model.lesson == nil && course.next(model.learning) == nil }
    private var chapter: Course.Chapter { course.chapters.first { $0.lessons.contains(lesson) }! }

    private func hasMistake(_ lessons: [Lesson]) -> Bool { lessons.contains { model.hole($0, of: course) != nil } }

    var body: some View {
        let share = course.share(model.learning)
        GeometryReader { space in
            let picture = space.size.height * 0.22
            VStack(spacing: 0) {
                Color.clear
                    .frame(height: picture)
                    .background {
                        if let place = model.place(course) { SceneView(drawing: place, share: lit ?? OpeningScreen.seen[course.id] ?? share, isWide: true).ignoresSafeArea(edges: .top) }
                    }
                    .overlay(alignment: .topLeading) { back }
                HStack(spacing: 10) {
                    Text(course.name).font(.system(size: 20, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.8)
                    Spacer(minLength: 0)
                    Text("You are \(course.side.name)").font(.system(size: 15, weight: .semibold)).foregroundStyle(Palette.theme.dim).lineLimit(1).fixedSize()
                }
                .padding(.horizontal, 18)
                .frame(height: 46)
                way.frame(height: 54).padding(.horizontal, 12)
                answers.frame(height: 46)
                board.frame(width: max(100, min(space.size.width - 60, space.size.height - picture - 286)))
                words.frame(height: 62).padding(.horizontal, 18)
                buttons.frame(height: 64).padding(.horizontal, 18)
                Spacer(minLength: 0)
            }
        }
        .task(id: share) {
            let from = min(OpeningScreen.seen[course.id] ?? share, share)
            OpeningScreen.seen[course.id] = share
            lit = from
            if share <= from { return lit = share }
            try? await Task.sleep(for: .milliseconds(350))
            for i in 1...8 {
                lit = from + (share - from) * Double(i) / 8
                try? await Task.sleep(for: .milliseconds(110))
            }
            lit = share
        }
    }

    private var back: some View {
        Button { model.open(nil) } label: {
            Image(systemName: "chevron.left")
                .font(.system(size: 17, weight: .semibold))
                .frame(width: 42, height: 42)
                .background(Palette.theme.background.opacity(0.72), in: .circle)
                .contentShape(.circle)
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel("All openings")
        .padding(.leading, 12)
        .padding(.top, 4)
    }

    /// A stop for each chapter, and a whole game at the end.
    private var way: some View {
        let learning = model.learning
        return HStack(spacing: 6) {
            ForEach(course.chapters, id: \.name) { item in
                stop(
                    item.name, isPicked: !isFull && item == chapter, isDone: item.lessons.allSatisfy { learning.state($0) == .known },
                    isBegun: item.lessons.contains { learning.state($0) != .new }, hasMistake: hasMistake(item.lessons)
                ) {
                    model.isFull = false
                    model.lesson = item.lessons.first { learning.state($0) != .known } ?? item.lessons.first
                }
            }
            stop("Game", isPicked: isFull, isDone: false, isBegun: false, hasMistake: false) { model.isFull = true }
        }
        .background { Palette.theme.outline.frame(height: 3).padding(.horizontal, 20) }
    }

    private func stop(_ text: String, isPicked: Bool, isDone: Bool, isBegun: Bool, hasMistake: Bool, action: @escaping () -> Void) -> some View {
        let theme = Palette.theme
        return Button(action: action) {
            Text(text)
                .font(.system(size: 13, weight: .bold))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .foregroundStyle(isDone ? theme.ink : theme.text)
                .frame(maxWidth: .infinity)
                .frame(height: 38)
                .background(isDone ? theme.accent : isPicked ? theme.selected : theme.raised, in: .capsule)
                .overlay { if isPicked || isBegun, !(isDone && !isPicked) { Capsule().strokeBorder(isDone ? theme.text : theme.accent, lineWidth: 2) } }
                .overlay(alignment: .topTrailing) { if hasMistake { Mark().offset(y: -3) } }
                .frame(height: 54)
                .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(isPicked ? .isSelected : [])
    }

    private var answers: some View {
        let theme = Palette.theme
        return HStack(spacing: 7) {
            if !isFull, chapter.lessons.count > 1 {
                ForEach(chapter.lessons) { item in
                    let isPicked = item == lesson
                    Button { model.lesson = item } label: {
                        HStack(spacing: 6) {
                            Text(item.name)
                                .font(.system(size: 14, weight: .semibold))
                                .lineLimit(1)
                                .foregroundStyle(model.learning.state(item) == .known ? theme.accent : isPicked ? theme.text : theme.dim)
                            if hasMistake([item]) { Mark() }
                        }
                        .padding(.horizontal, 10)
                        .frame(height: 36)
                        .background(isPicked ? theme.selected : theme.panel, in: .rect(cornerRadius: 12))
                        .contentShape(.rect)
                    }
                    .buttonStyle(PressStyle())
                    .accessibilityAddTraits(isPicked ? .isSelected : [])
                }
            }
        }
    }

    private var board: some View {
        let before = isFull ? course.start : Array(lesson.line.prefix(lesson.ply))
        return BoardView(
            position: before.position, side: course.side, lastMove: isFull ? before.last : nil,
            arrows: isFull ? [] : [Arrow(move: lesson.line[lesson.ply], color: Palette.theme.accent)], corners: 12)
            .id(course.id)
    }

    private var words: some View {
        VStack(spacing: 2) {
            Text(isFull ? "A whole game against any answer" : lesson.title).font(.system(size: 17, weight: .semibold))
            if !isFull, let share = lesson.share {
                Text("\(share) in 100 players choose \(Array(lesson.line.prefix(lesson.ply)).position.san(lesson.line[lesson.ply]))")
                    .font(.system(size: 15))
                    .foregroundStyle(Palette.theme.dim)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.8)
    }

    private var buttons: some View {
        let hole = isFull ? nil : model.hole(lesson, of: course), state = model.learning.state(lesson)
        return HStack(spacing: 10) {
            if let hole {
                Button { model.train(hole) } label: { Text("Fix your mistake").frame(maxWidth: .infinity) }.buttonStyle(KeyStyle())
            }
            Button { if isFull { model.playFull(course) } else { model.learn(lesson) } } label: {
                Text(isFull ? "Play" : state == .new ? "Learn it" : state == .learned ? "Do it without help" : "Play again").frame(maxWidth: .infinity)
            }
            .buttonStyle(KeyStyle(isQuiet: hole != nil))
            .accessibilityIdentifier("begin")
        }
    }
}

/// A mistake the player repeats lies here.
private struct Mark: View {
    var body: some View {
        Circle().fill(Palette.theme.bad).frame(width: 7, height: 7).padding(2).background(Palette.theme.background, in: .circle)
            .accessibilityLabel("A mistake you repeat")
    }
}

/// A lesson, on the same board as the mistakes.
private struct LessonBoard: View {
    @Environment(AppModel.self) private var model
    let course: Course

    var body: some View {
        let round = model.lessonRound, isOver = round.phase == .ended
        VStack(spacing: 0) {
            TopRow(back: done) {
                HStack(spacing: 10) {
                    Text(course.name).font(.system(size: 17, weight: .semibold)).lineLimit(1)
                    Spacer(minLength: 0)
                    EngineSwitch()
                }
                .frame(maxWidth: .infinity)
            }
            BoardScreen(round: round) { isSmall in
                VStack(alignment: .leading, spacing: isSmall ? 8 : 12) {
                    Text(round.isFull ? "A whole game" : round.lesson?.title ?? "").font(.system(size: 17, weight: .semibold)).lineLimit(1)
                    if !round.isFull { games(round, isOver) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(EdgeInsets(top: isSmall ? 8 : 14, leading: 18, bottom: 0, trailing: 18))
            } buttons: {
                if isOver, !round.isFree {
                    Spacer(minLength: 0)
                    Button("Play on") { round.playOn() }.buttonStyle(KeyStyle(isQuiet: true))
                    Button("Done", action: done).buttonStyle(KeyStyle())
                } else {
                    HintButton(round: round)
                    Spacer(minLength: 0)
                    if round.isFree { Button("Done", action: done).buttonStyle(KeyStyle(isQuiet: !isOver)) }
                }
            }
        }
    }

    /// One piece for each small game.
    private func games(_ round: Round, _ isOver: Bool) -> some View {
        let theme = Palette.theme
        return HStack(spacing: 6) {
            ForEach(round.games.indices, id: \.self) { i in
                Capsule().fill(i < round.game || isOver || round.isFree ? theme.accent : i == round.game ? theme.branch : theme.raised).frame(height: 6)
            }
        }
        .accessibilityHidden(true)
    }

    private func done() {
        model.isFull = false
        model.lessonRound.clear()
    }
}
