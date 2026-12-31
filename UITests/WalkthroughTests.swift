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

    private func tab(_ name: String) {
        app.tabBars.buttons[name].tap()
        sleep(1)
    }

    private var hint: XCUIElement { app.buttons["Hint"] }
    private var comment: XCUIElement { app.staticTexts["comment"] }

    /// Waits until the player is to move.
    private func waitForTurn(_ seconds: Int = 60) {
        for _ in 0..<seconds where !(hint.exists && hint.isEnabled) { sleep(1) }
        XCTAssertTrue(hint.exists && hint.isEnabled, "it never was the player's turn")
    }

    private func signIn() throws {
        continueAfterFailure = false
        app.launch()
        let field = app.textFields["Username"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        snap("1-sign-in")
        field.tap()
        field.typeText(try XCTUnwrap(ProcessInfo.processInfo.environment["CHESS_USERNAME"]) + "\n")
        // chess.com sometimes turns GitHub's machines away for a while.
        for _ in 0..<30 where !hint.exists {
            if app.buttons["Try again"].exists { app.buttons["Try again"].tap() }
            _ = hint.waitForExistence(timeout: 20)
        }
        waitForTurn()
    }

    private func checkBoard(_ stage: String) {
        waitForTurn()
        XCTAssertFalse(comment.label.isEmpty, "nothing is said")
        snap("\(stage)-board")
        app.buttons["Plan"].tap()
        sleep(6)
        snap("\(stage)-plan")
        hint.tap()
        sleep(3)
        snap("\(stage)-hint-piece")
        hint.tap()
        sleep(3)
        XCTAssertFalse(hint.isEnabled, "there is no third hint")
        snap("\(stage)-hint-move")
        app.buttons["Engine"].tap()
        // Moves of a pawn on the edge, one of which is usually legal.
        let board = app.otherElements["board"].firstMatch
        func tapSquare(_ x: Double, _ y: Double) { board.coordinate(withNormalizedOffset: CGVector(dx: (x + 0.5) / 8, dy: (y + 0.5) / 8)).tap() }
        let before = comment.label
        for x in [0.0, 7, 1, 6] where comment.label == before {
            tapSquare(x, 6)
            tapSquare(x, 5)
            sleep(2)
        }
        XCTAssertNotEqual(comment.label, before, "no move was played")
        snap("\(stage)-played")
        waitForTurn()
        snap("\(stage)-engine")
        app.buttons["Engine"].tap()
        app.buttons["Next game"].tap()
        waitForTurn()
        snap("\(stage)-next")
    }

    private func checkGames() {
        tab("My games")
        let game = app.buttons.matching(identifier: "game").firstMatch
        XCTAssertTrue(game.waitForExistence(timeout: 300), "no games reviewed")
        snap("4-games")
        app.buttons["Strictness"].tap()
        sleep(1)
        snap("5-strictness")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)).tap()
        sleep(1)
        game.tap()
        waitForTurn()
        snap("6-from-my-games")
        app.buttons["From My games"].tap()
        waitForTurn()
        XCTAssertFalse(app.buttons["From My games"].exists, "it is still the game from the list")
    }

    private func checkLines() {
        tab("Lines")
        let next = app.buttons.matching(identifier: "depth 1").firstMatch
        XCTAssertTrue(next.waitForExistence(timeout: 10), "no lines")
        snap("7-lines")
        for step in 1...3 {
            next.tap()
            sleep(2)
            snap("7-lines-\(step)")
        }
        app.buttons["Black"].firstMatch.tap()
        sleep(1)
        next.tap()
        sleep(2)
        snap("8-lines-black")
        app.buttons["Train"].tap()
        waitForTurn()
        snap("9-branch")
    }

    private func checkProfile() {
        app.buttons["Profile"].firstMatch.tap()
        sleep(1)
        snap("10-profile")
        for _ in 0..<3 where !app.buttons["Walnut"].isHittable { app.swipeUp() }
        app.buttons["Walnut"].tap()
        sleep(1)
        snap("11-profile-walnut")
        app.buttons["Done"].tap()
        sleep(1)
        snap("12-board-walnut")
        tab("Lines")
        snap("13-lines-walnut")
    }

    /// Only what works within a few minutes of signing in, for a quick answer.
    func testQuick() throws {
        try signIn()
        checkBoard("2")
        checkGames()
        checkLines()
        checkProfile()
    }

    /// With the mistakes, which take a while to find.
    func testWalkthrough() throws {
        try signIn()
        tab("My games")
        app.buttons["Mistakes"].firstMatch.tap()
        XCTAssertTrue(app.buttons.matching(identifier: "game").firstMatch.waitForExistence(timeout: 900), "no mistakes in the latest games")
        tab("Board")
        app.buttons["Next game"].tap()
        checkBoard("3")
        checkGames()
        checkLines()
        checkProfile()
    }
}
