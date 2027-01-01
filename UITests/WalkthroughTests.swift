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
    private var comment: XCUIElement { app.descendants(matching: .any)["note"].firstMatch }

    /// Waits until the player is to move.
    private func waitForTurn(_ seconds: Int = 60) {
        for _ in 0..<seconds where !(hint.exists && hint.isEnabled) { sleep(1) }
        XCTAssertTrue(hint.exists && hint.isEnabled, "it never was the player's turn")
    }

    private func signIn() throws {
        continueAfterFailure = false
        app.launch()
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        snap("1-start")
        field.tap()
        field.typeText(try XCTUnwrap(ProcessInfo.processInfo.environment["CHESS_USERNAME"]) + "\n")
        // chess.com sometimes turns GitHub's machines away for a while.
        sleep(4)
        snap("1-searching")
        for _ in 0..<30 where !hint.exists {
            let start = app.buttons["Find my mistakes"]
            if start.exists, start.isEnabled { start.tap() }
            _ = hint.waitForExistence(timeout: 20)
        }
        waitForTurn()
    }

    private func checkBoard(_ stage: String) {
        waitForTurn()
        XCTAssertFalse(comment.label.isEmpty, "nothing is said")
        snap("\(stage)-task")
        hint.tap()
        sleep(3)
        snap("\(stage)-hint-piece")
        hint.tap()
        sleep(3)
        XCTAssertFalse(hint.isEnabled, "there is no third hint")
        snap("\(stage)-hint-move")
        app.buttons["Back a move"].tap()
        app.buttons["Forward a move"].tap()
        app.buttons["Engine"].tap()
        let line = app.buttons.matching(identifier: "line").firstMatch
        XCTAssertTrue(line.waitForExistence(timeout: 20), "no engine lines")
        snap("\(stage)-engine")
        app.buttons["Engine"].tap()
        app.buttons["Next"].tap()
        // The mistake plays itself first.
        for second in 1...6 {
            sleep(1)
            snap("\(stage)-mistake-\(second)")
        }
        waitForTurn()
        snap("\(stage)-next")
    }

    private func checkHoles() {
        app.buttons["All mistakes"].tap()
        let hole = app.buttons.matching(identifier: "hole").firstMatch
        XCTAssertTrue(hole.waitForExistence(timeout: 600), "no holes found")
        snap("4-holes")
        hole.tap()
        waitForTurn()
        snap("4-hole")
    }

    private func checkGames() {
        tab("Tree")
        app.buttons["My games"].tap()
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
        tab("Tree")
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

    /// The start of a lesson, and the way back.
    private func checkLesson() {
        tab("Openings")
        snap("14-openings")
        app.buttons.matching(identifier: "opening").firstMatch.tap()
        sleep(1)
        snap("15-opening")
        app.buttons["begin"].tap()
        waitForTurn()
        XCTAssertFalse(comment.label.isEmpty, "no goal")
        snap("16-goal")
        hint.tap()
        sleep(2)
        hint.tap()
        sleep(2)
        snap("17-lesson-hint")
        app.buttons["Engine"].tap()
        sleep(3)
        snap("18-lesson-engine")
        app.buttons["Engine"].tap()
        app.buttons["Back"].tap()
        tab("Openings")
        XCTAssertTrue(app.buttons.matching(identifier: "opening").firstMatch.waitForExistence(timeout: 5), "a second tap leads to the list")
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
        snap("12-fix-walnut")
        tab("Tree")
        snap("13-lines-walnut")
    }

    /// Only what works within a few minutes of signing in, for a quick answer.
    func testQuick() throws {
        try signIn()
        checkBoard("2")
        checkGames()
        checkLines()
        checkLesson()
        checkProfile()
    }

    /// With the mistakes, which take a while to find.
    func testWalkthrough() throws {
        try signIn()
        tab("Tree")
        app.buttons["My games"].tap()
        app.buttons["Went wrong"].tap()
        XCTAssertTrue(app.buttons.matching(identifier: "game").firstMatch.waitForExistence(timeout: 900), "no mistakes in the latest games")
        tab("Mistakes")
        app.buttons["Next"].tap()
        checkHoles()
        checkBoard("3")
        checkGames()
        checkLines()
        checkLesson()
        checkProfile()
    }
}
