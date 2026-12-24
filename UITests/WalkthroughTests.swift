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

    func testWalkthrough() throws {
        continueAfterFailure = false
        app.launch()

        let field = app.textFields["Username"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        snap("1-sign-in")
        field.tap()
        field.typeText(try XCTUnwrap(ProcessInfo.processInfo.environment["CHESS_USERNAME"]) + "\n")

        // Mistakes
        XCTAssertTrue(app.cells.firstMatch.waitForExistence(timeout: 120), "no mistakes after syncing")
        sleep(20)
        snap("2-mistakes")
        app.cells.element(boundBy: 1).tap() // the first cell is the section header
        let practise = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Practise'")).firstMatch
        let opened = practise.waitForExistence(timeout: 10)
        snap("3-mistake")
        XCTAssertTrue(opened, app.debugDescription)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["Openings"].firstMatch.tap()
        sleep(1)
        snap("4-weak-openings")

        // Tree
        app.tabBars.buttons["Tree"].tap()
        sleep(3)
        snap("5-tree")
        tapSquare("e2")
        tapSquare("e4")
        sleep(3)
        snap("6-tree-after-e4")
        XCTAssertTrue(app.staticTexts["1. e4"].exists, "the board did not play the move")
        app.buttons["Add line"].tap()
        XCTAssertFalse(app.buttons["Add line"].exists)

        // Repertoire
        app.tabBars.buttons["Repertoire"].tap()
        sleep(1)
        snap("7-repertoire-white")
        app.buttons["Black"].firstMatch.tap()
        let build = app.buttons["Build from my games"]
        XCTAssertTrue(build.waitForExistence(timeout: 5))
        snap("8-repertoire-empty")
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: build)
        waitForExpectations(timeout: 1200)
        build.tap()
        sleep(2)
        snap("9-repertoire-black")

        // Train: the only White move is e4.
        app.tabBars.buttons["Train"].tap()
        sleep(1)
        snap("10-train")
        app.buttons["Start"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Your move"].waitForExistence(timeout: 5))
        snap("11-question")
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
        XCTAssertTrue(app.navigationBars["Black"].waitForExistence(timeout: 5))
        sleep(2)
        snap("13-black")
        app.buttons["Close"].tap()

        // Every move is checked by now.
        app.tabBars.buttons["Mistakes"].tap()
        app.buttons["Moves"].firstMatch.tap()
        XCUIDevice.shared.appearance = .dark
        sleep(2)
        snap("14-all-mistakes")
        app.cells.element(boundBy: 1).tap()
        XCTAssertTrue(practise.waitForExistence(timeout: 5))
        practise.tap()
        XCTAssertTrue(app.staticTexts["Your move"].waitForExistence(timeout: 20))
        snap("15-practise")
    }
}
