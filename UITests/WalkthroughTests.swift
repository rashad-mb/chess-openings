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

    private func close() {
        app.buttons["Close"].tap()
        sleep(1)
    }

    private func back() {
        app.navigationBars.buttons.element(boundBy: 0).tap()
        sleep(1)
    }

    /// A button by part of what it says.
    private func button(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    /// Waits for the first opening. chess.com sometimes turns GitHub's machines away for a while.
    private func waitForOpenings() {
        let next = app.staticTexts["Work on this next"]
        for _ in 0..<30 where !next.exists {
            if app.buttons["Try again"].exists { app.buttons["Try again"].tap() }
            _ = next.waitForExistence(timeout: 20)
        }
        XCTAssertTrue(next.exists, "nothing to work on")
    }

    /// The suggested opening: its page, one mistake, and playing on.
    private func checkOpening() {
        snap("2-openings")
        button("the most points here").tap()
        XCTAssertTrue(button("Fix your mistakes").waitForExistence(timeout: 10), "the opening did not open")
        sleep(1)
        snap("3-opening")
        button("Fix your mistakes").tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 10), "the first step did not start")
        sleep(1)
        snap("4a-fix")
        solvePuzzle("4b")
        sleep(8)
        snap("4c-solved")
        app.buttons["Next"].tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 10), "a missed position must come back")
        close()
        if !button("Needs a few more games").exists {
            button("Play on").tap()
            checkPlayOn("5")
        }
    }

    private func checkGames() {
        app.tabBars.buttons["Games"].tap()
        let game = app.cells.element(boundBy: 1)
        XCTAssertTrue(game.waitForExistence(timeout: 300), "no games reviewed")
        sleep(1)
        snap("6a-games")
        app.buttons["Clean"].firstMatch.tap()
        sleep(1)
        snap("6b-clean")
        app.buttons["All"].firstMatch.tap()
        game.tap()
        XCTAssertTrue(app.buttons["Back one move"].waitForExistence(timeout: 10), "the game did not open")
        app.buttons["Back one move"].tap()
        sleep(3)
        snap("6c-game")
        back()
    }

    /// Mistakes in the latest games take longer to find.
    private func checkGameMistakes() {
        app.tabBars.buttons["Games"].tap()
        app.buttons["Mistakes"].firstMatch.tap()
        let game = app.cells.element(boundBy: 1)
        XCTAssertTrue(game.waitForExistence(timeout: 600), "no mistakes in the latest games")
        sleep(1)
        snap("13a-games-mistakes")
        game.tap()
        sleep(8)
        snap("13b-game")
        app.buttons["Back one move"].tap()
        sleep(3)
        snap("13c-game-before")
        app.buttons["Fix it"].tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 10))
        snap("13d-fix-it")
        close()
        back()
    }

    private func checkPuzzles() {
        app.tabBars.buttons["Puzzles"].tap()
        let start = app.buttons.matching(identifier: "Start")
        XCTAssertTrue(start.element(boundBy: 1).waitForExistence(timeout: 10))
        sleep(1)
        snap("7a-puzzles")
        start.element(boundBy: 0).tap()
        for number in 1...2 {
            XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 20), "no puzzle")
            sleep(1)
            snap("7b-puzzle-\(number)")
            solvePuzzle("7b-puzzle-\(number)")
            app.buttons["Next"].tap()
        }
        close()
        start.element(boundBy: 1).tap()
        checkPlayOn("7c")
    }

    /// Has every move of a puzzle shown.
    private func solvePuzzle(_ stage: String) {
        let next = app.buttons["Next"], hint = app.buttons["Hint"], show = app.buttons["Show me"]
        for move in 1...3 {
            for _ in 0..<30 where !hint.exists && !next.exists { sleep(1) }
            if next.exists { return }
            hint.tap()
            XCTAssertTrue(show.waitForExistence(timeout: 30), "no hint")
            show.tap()
            sleep(2)
            snap("\(stage)-move-\(move)")
        }
        XCTAssertTrue(next.waitForExistence(timeout: 30), "the puzzle did not end")
    }

    /// The plan comes first where there is one.
    private func passPlan(_ stage: String) {
        let play = app.buttons["Play it"], hint = app.buttons["Hint"]
        for _ in 0..<60 where !play.exists && !hint.exists { sleep(1) }
        guard play.exists else { return }
        let theirs = app.buttons["Their plan"]
        snap("\(stage)-plan")
        if theirs.waitForExistence(timeout: 20) {
            theirs.tap()
            sleep(1)
            snap("\(stage)-plan-theirs")
        }
        play.tap()
    }

    /// Plays pawn moves until the engine objects to one or all eight are done.
    private func checkPlayOn(_ stage: String) {
        passPlan(stage)
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 30), "playing on did not start")
        sleep(1)
        snap("\(stage)-play-on")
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
        snap("\(stage)-play-on-later")
        if again.exists {
            again.tap()
            XCTAssertTrue(hint.waitForExistence(timeout: 10), "the mistake was not taken back")
        }
        sleep(1)
        snap("\(stage)-play-on-again")
        app.buttons["Close"].tap()
        sleep(1)
    }

    /// Plays short games to the end until one had something to improve, then goes on to the next position.
    func testPlayOn() throws {
        app.launchArguments = ["-playOnMoves", "2"]
        try signIn()
        waitForOpenings()
        app.tabBars.buttons["Puzzles"].tap()
        app.buttons.matching(identifier: "Start").element(boundBy: 1).tap()
        let hint = app.buttons["Hint"], next = app.buttons["Next position"], keepGoing = app.buttons["Keep going"]
        for round in 1...8 {
            passPlan("playon-\(round)")
            game: for file in ["a", "h", "b", "g", "c", "f"] {
                for (from, to) in [("2", "3"), ("3", "4"), ("4", "5"), ("5", "6")] {
                    for _ in 0..<30 where !hint.exists && !next.exists {
                        if keepGoing.exists { keepGoing.tap() }
                        sleep(1)
                    }
                    if next.exists { break game }
                    tapSquare(file + from)
                    tapSquare(file + to)
                    sleep(2)
                }
            }
            XCTAssertTrue(next.waitForExistence(timeout: 30), "the game did not end")
            snap("playon-\(round)-summary")
            let hadList = app.staticTexts["What was better"].exists
            next.tap()
            sleep(2)
            XCTAssertEqual(app.state, .runningForeground, "the app crashed")
            for _ in 0..<60 where !hint.exists && !app.buttons["Play it"].exists { sleep(1) }
            XCTAssertTrue(hint.exists || app.buttons["Play it"].exists, "the next position did not start")
            snap("playon-\(round)-next")
            if hadList { return }
        }
        XCTFail("no game had anything to improve")
    }

    /// Only what works within a few minutes of signing in, for a quick answer.
    func testQuick() throws {
        try signIn()
        waitForOpenings()
        // Until the older games are in too.
        sleep(30)
        checkOpening()
        back()
        checkGames()
        checkPuzzles()
        checkTree()
    }

    private func checkTree() {
        app.tabBars.buttons["Tree"].tap()
        sleep(3)
        tapSquare("e2")
        tapSquare("e4")
        sleep(3)
        snap("8-tree-after-e4")
        XCTAssertTrue(app.buttons["1. e4"].exists, "the board did not play the move")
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

    /// What needs all moves to be checked, which takes long.
    func testWalkthrough() throws {
        try signIn()
        waitForOpenings()
        // The older games bring more moves to check.
        sleep(60)
        let checking = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Checking'")).firstMatch
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: checking)
        waitForExpectations(timeout: 1200)
        snap("9-openings-checked")
        button("the most points here").tap()
        XCTAssertTrue(button("Fix your mistakes").waitForExistence(timeout: 10))
        button("Play your line").tap()
        XCTAssertTrue(app.buttons["Hint"].waitForExistence(timeout: 60), "the line did not start")
        app.buttons["Hint"].tap()
        sleep(1)
        snap("10-line")
        close()

        app.buttons["More"].firstMatch.tap()
        app.buttons["Edit lines"].tap()
        // Lines are carried on to move 12 first.
        let extending = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Extending'")).firstMatch
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: extending)
        waitForExpectations(timeout: 600)
        XCTAssertTrue(app.staticTexts["Your lines"].waitForExistence(timeout: 10))
        snap("11-lines")
        button("Browse and add moves").tap()
        XCTAssertTrue(app.buttons["Play on from here"].waitForExistence(timeout: 10), "the board to add moves on did not open")
        back()
        back()
        back()
        checkGameMistakes()
        app.tabBars.buttons["Openings"].tap()

        // Backup
        app.buttons["Account"].firstMatch.tap()
        sleep(1)
        snap("12a-account")
        // The sheet opens at half height, with the backup below the fold.
        for _ in 0..<5 where !app.buttons["Import repertoire"].exists { app.swipeUp() }
        XCTAssertTrue(app.buttons["Export repertoire"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Import repertoire"].exists)
        snap("12b-backup")
    }
}
