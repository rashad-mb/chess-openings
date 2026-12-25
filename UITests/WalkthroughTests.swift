import XCTest

/// Goes through every screen with a public chess.com account, and keeps a screenshot of each.
final class WalkthroughTests: XCTestCase {
    private let app = XCUIApplication()

    private func snap(_ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    private func tapSquare(_ name: String, whiteBelow: Bool = true) {
        let c = Array(name.utf8)
        var x = Double(c[0] - 97), y = Double(56 - c[1])
        if !whiteBelow { (x, y) = (7 - x, 7 - y) }
        app.otherElements["board"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: (x + 0.5) / 8, dy: (y + 0.5) / 8)).tap()
    }

    private func checkMistakes() {
        sleep(5)
        snap("2-mistakes")
        let practise = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Practise'")).firstMatch
        // A new mistake can push the row away from under the finger.
        var opened = false
        for _ in 0..<3 where !opened {
            app.cells.element(boundBy: 1).tap()
            opened = practise.waitForExistence(timeout: 10)
        }
        snap("3-mistake")
        XCTAssertTrue(opened, app.debugDescription)
        app.segmentedControls.buttons.element(boundBy: 1).tap()
        XCTAssertTrue(app.buttons["Play again"].waitForExistence(timeout: 60), "no continuation")
        sleep(11)
        snap("3b-what-goes-wrong")
        app.segmentedControls.buttons.element(boundBy: 2).tap()
        XCTAssertTrue(app.buttons["Play again"].waitForExistence(timeout: 60))
        sleep(4)
        snap("3c-better")
        app.swipeUp()
        sleep(1)
        snap("3d-explanation")
        practise.tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 10), "practice did not start")
        sleep(1)
        snap("3e-practise")
        app.buttons["Close"].tap()
        sleep(1)
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    /// The lists that need the moves of whole games. They fill up in the background.
    private func checkFindings(_ stage: String) {
        app.buttons["Games"].firstMatch.tap()
        let game = app.cells.element(boundBy: 1)
        XCTAssertTrue(game.waitForExistence(timeout: 300), "no games reviewed")
        sleep(1)
        snap("\(stage)-7a-games")
        let slip = app.cells.containing(.image, identifier: "arrow.right").firstMatch
        (slip.exists ? slip : game).tap()
        sleep(6)
        snap("\(stage)-7b-game")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["Moves"].firstMatch.tap()
        for title in ["Missed chances", "Weak openings"] {
            let row = app.staticTexts[title].firstMatch
            for _ in 0..<25 where !(row.exists && row.isHittable) { app.swipeUp() }
            snap("\(stage)-7c-\(title)-row")
            guard row.exists, row.isHittable else { continue }
            row.tap()
            sleep(1)
            sleep(1)
            snap("\(stage)-7d-\(title)")
            app.cells.element(boundBy: 1).tap()
            sleep(6)
            snap("\(stage)-7e-\(title)-detail")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            sleep(1)
            app.navigationBars.buttons.element(boundBy: 0).tap()
            sleep(1)
        }
        for _ in 0..<25 where !app.tabBars.buttons["Tree"].isHittable { app.swipeDown() }
    }

    /// Plays pawn moves until the engine objects to one or all eight are done.
    private func checkPlayOn(_ stage: String) {
        app.buttons.containing(.staticText, identifier: "Play on").firstMatch.tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 30), "playing on did not start")
        sleep(1)
        snap("\(stage)-10a-play-on")
        let hint = app.buttons["Hint"], again = app.buttons["Try again"], done = app.buttons["Next position"]
        search: for file in ["a", "h", "b", "g", "c", "f"] {
            for (from, to) in [("2", "3"), ("3", "4"), ("4", "5"), ("5", "6")] {
                guard hint.waitForExistence(timeout: 30) else { break search }
                tapSquare(file + from)
                tapSquare(file + to)
                sleep(3)
                if again.exists || done.exists { break search }
            }
        }
        sleep(6)
        snap("\(stage)-10b-play-on-later")
        if again.exists {
            again.tap()
            XCTAssertTrue(hint.waitForExistence(timeout: 10), "the mistake was not taken back")
        }
        sleep(1)
        snap("\(stage)-10c-play-on-again")
        app.buttons["Close"].tap()
        sleep(1)
    }

    /// Plays short games to the end until one had something to improve, then goes on to the next position.
    func testPlayOn() throws {
        app.launchArguments = ["-playOnMoves", "2"]
        try signIn()
        XCTAssertTrue(app.staticTexts["Also in your games"].waitForExistence(timeout: 120))
        app.tabBars.buttons["Train"].tap()
        app.buttons.containing(.staticText, identifier: "Play on").firstMatch.tap()
        let hint = app.buttons["Hint"], again = app.buttons["Try again"], next = app.buttons["Next position"]
        for round in 1...8 {
            game: for file in ["a", "h", "b", "g", "c", "f"] {
                for (from, to) in [("2", "3"), ("3", "4"), ("4", "5"), ("5", "6")] {
                    for _ in 0..<30 where !hint.exists && !again.exists && !next.exists { sleep(1) }
                    if again.exists {
                        again.tap()
                        XCTAssertTrue(hint.waitForExistence(timeout: 10), "the mistake was not taken back")
                    }
                    if next.exists { break game }
                    tapSquare(file + from)
                    tapSquare(file + to)
                    sleep(2)
                }
            }
            XCTAssertTrue(next.waitForExistence(timeout: 30), "the game did not end")
            snap("playon-\(round)-summary")
            let hadList = app.staticTexts["What went wrong"].exists || app.staticTexts["What was playable, but not best"].exists
            next.tap()
            XCTAssertTrue(hint.waitForExistence(timeout: 30), "the next position did not start")
            snap("playon-\(round)-next")
            if hadList { return }
        }
        XCTFail("no game had anything to improve")
    }

    /// Only what works within a few minutes of signing in, for a quick answer.
    func testQuick() throws {
        try signIn()
        XCTAssertTrue(app.staticTexts["Also in your games"].waitForExistence(timeout: 120))
        // Until the older games are in too.
        sleep(30)
        snap("early-2-mistakes")
        app.tabBars.buttons["Train"].tap()
        sleep(1)
        snap("early-10-train")
        checkPlayOn("early")
        app.tabBars.buttons["Mistakes"].tap()
        checkFindings("early")
        app.tabBars.buttons["Tree"].tap()
        app.buttons["Account"].firstMatch.tap()
        sleep(1)
        snap("early-16a-lichess")
    }

    private func signIn() throws {
        continueAfterFailure = false
        app.launch()

        let field = app.textFields["Username"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        snap("1-sign-in")
        field.tap()
        field.typeText(try XCTUnwrap(ProcessInfo.processInfo.environment["CHESS_USERNAME"]) + "\n")
    }

    func testWalkthrough() throws {
        try signIn()

        // Mistakes
        // The first cell is the section header. chess.com sometimes turns GitHub's machines away for a while.
        let first = app.cells.containing(.image, identifier: "arrow.right").firstMatch, none = app.staticTexts["No repeated mistakes"]
        for _ in 0..<30 where !first.exists && !none.exists {
            if app.buttons["Try again"].exists { app.buttons["Try again"].tap() }
            _ = first.waitForExistence(timeout: 20)
        }
        XCTAssertTrue(first.exists || none.exists || app.staticTexts["Also in your games"].exists, "no games after syncing")
        // Small accounts may not have any.
        if first.exists { checkMistakes() }

        // Tree
        app.tabBars.buttons["Tree"].tap()
        sleep(3)
        snap("5-tree")
        tapSquare("e2")
        tapSquare("e4")
        sleep(3)
        snap("6-tree-after-e4")
        XCTAssertTrue(app.buttons["1. e4"].exists, "the board did not play the move")

        // Repertoire
        app.tabBars.buttons["Repertoire"].tap()
        app.buttons["Black"].firstMatch.tap()
        let build = app.buttons["Build from my games"]
        XCTAssertTrue(build.waitForExistence(timeout: 5))
        snap("8-repertoire-empty")
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: build)
        waitForExpectations(timeout: 1200)
        // A tap can get lost while the button is just being enabled.
        for _ in 0..<3 where build.exists {
            sleep(1)
            build.tap()
            sleep(2)
        }
        snap("9-repertoire-black")
        // Lines are carried on to move 12 first.
        let extending = app.staticTexts["Extending your Black lines to move 12"]
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: extending)
        waitForExpectations(timeout: 600)
        sleep(1)
        snap("9a-extended")
        if app.staticTexts["Replies you have no answer to"].exists {
            app.cells.element(boundBy: 2).tap()
            sleep(3)
            snap("9b-answer-a-reply")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            sleep(1)
        }
        app.swipeUp()
        app.swipeUp()
        sleep(1)
        snap("9c-lines")
        // Scrolling back to the top brings the tab bar back.
        for _ in 0..<15 where !app.tabBars.buttons["Mistakes"].isHittable { app.swipeDown() }

        // Every move is checked by now.
        app.tabBars.buttons["Mistakes"].tap()
        app.buttons["Moves"].firstMatch.tap()
        sleep(2)
        snap("7-all-mistakes")
        checkFindings("late")

        app.tabBars.buttons["Tree"].tap()
        app.buttons["Add line"].tap()
        XCTAssertFalse(app.buttons["Add line"].exists)

        // Train: the only White move is e4.
        app.tabBars.buttons["Train"].tap()
        sleep(1)
        snap("10-train-white")
        checkPlayOn("late")
        let puzzles = app.buttons.containing(.staticText, identifier: "Puzzles").firstMatch
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: puzzles)
        waitForExpectations(timeout: 600)
        puzzles.tap()
        for number in 1...4 {
            XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 20), "no puzzle")
            sleep(1)
            snap("11-puzzle-\(number)")
            // Any legal move will do: try pawns and knights until the engine is asked or an answer appears.
            let next = app.buttons["Next"]
            search: for (from, to) in [("a2", "a3"), ("h2", "h3"), ("a2", "a4"), ("h2", "h4"), ("a3", "a4"), ("h3", "h4"), ("g2", "g3"), ("b2", "b3"), ("a4", "a5"), ("h4", "h5")] {
                tapSquare(from)
                tapSquare(to)
                if next.waitForExistence(timeout: 2) { break search }
            }
            XCTAssertTrue(next.waitForExistence(timeout: 30), "no answer")
            sleep(4)
            snap("11-puzzle-\(number)-answer")
            next.tap()
        }
        app.buttons["Close"].tap()
        sleep(1)
        app.staticTexts["All White openings"].tap()
        XCTAssertTrue(app.staticTexts["Your move"].waitForExistence(timeout: 5))
        tapSquare("d2")
        tapSquare("d4")
        sleep(1)
        snap("12-wrong")
        XCTAssertTrue(app.staticTexts["d4 isn't your move here. Play e4."].exists)
        tapSquare("e2")
        tapSquare("e4")
        XCTAssertTrue(app.staticTexts["Your move"].waitForExistence(timeout: 5), "the missed move was not asked again")
        tapSquare("e2")
        tapSquare("e4")
        XCTAssertTrue(app.buttons["Finish"].waitForExistence(timeout: 5))
        snap("13-done")
        app.buttons["Finish"].tap()
        XCTAssertTrue(app.staticTexts["1 of 1 move known, 1 line"].firstMatch.waitForExistence(timeout: 5))

        app.buttons["Black"].firstMatch.tap()
        sleep(1)
        snap("14-train-black")
        app.staticTexts["All Black openings"].tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 10))
        app.buttons["Hint"].tap()
        sleep(1)
        snap("15-hint")
        app.buttons["Close"].tap()

        // Backup
        app.buttons["Account"].firstMatch.exists ? () : app.tabBars.buttons["Tree"].tap()
        app.buttons["Account"].firstMatch.tap()
        sleep(1)
        snap("16a-lichess")
        // The sheet opens at half height, with the backup below the fold.
        for _ in 0..<5 where !app.buttons["Import repertoire"].exists { app.swipeUp() }
        XCTAssertTrue(app.buttons["Export repertoire"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Import repertoire"].exists)
        snap("16-account")
        app.buttons["Export repertoire"].tap()
        sleep(3)
        snap("17-export")
    }
}
