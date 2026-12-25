import XCTest

final class NicoTrackUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    private func screenshot(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func element(_ app: XCUIApplication, containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch
    }

    /// In a form the switch itself is a child of the row that carries the identifier.
    private func flip(_ row: XCUIElement) {
        let knob = row.switches.firstMatch
        if knob.exists { knob.tap() } else { row.tap() }
    }

    /// A new user starts at zero, can log a dose, and sees it listed.
    func testFreshStartAndQuickLog() {
        let app = XCUIApplication()
        app.launchArguments = ["-uitest"]
        app.launch()

        let level = app.staticTexts["levelValue"]
        XCTAssertTrue(level.waitForExistence(timeout: 30))
        XCTAssertEqual(level.label, "0.0")
        XCTAssertFalse(app.buttons["repeatLastButton"].exists)

        app.buttons["quickLogButton"].tap()
        let salt = app.buttons["quick-vape-50-mg-ml-salt"]
        XCTAssertTrue(salt.waitForExistence(timeout: 10))
        let pouch = app.buttons["quick-pouch"]
        for _ in 0..<12 where !pouch.isHittable { app.swipeUp() }
        XCTAssertTrue(pouch.isHittable)
        pouch.tap()
        let prediction = app.staticTexts["quickPrediction"]
        for _ in 0..<8 where !prediction.exists { app.swipeDown() }
        XCTAssertTrue(prediction.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["quickPrediction"].label.hasPrefix("If taken now: peak ~"))
        screenshot(app, "quick-log")
        app.buttons["quickSave"].tap()

        XCTAssertTrue(app.buttons["repeatLastButton"].waitForExistence(timeout: 10))
        XCTAssertTrue(element(app, containing: "1 entry").waitForExistence(timeout: 10))
        XCTAssertTrue(element(app, containing: "Pouch × 1").exists)
        app.buttons["repeatLastButton"].tap()
        XCTAssertTrue(element(app, containing: "2 entries").waitForExistence(timeout: 10))
        screenshot(app, "after-logging")
    }

    /// With a realistic history, every screen renders and shows sensible numbers.
    func testSeededScreens() {
        let app = XCUIApplication()
        app.launchArguments = ["-uitest", "-uitest-seed"]
        app.launch()

        let level = app.staticTexts["levelValue"]
        XCTAssertTrue(level.waitForExistence(timeout: 30))
        let value = Double(level.label) ?? 0
        print("NICOTRACK_LEVEL \(level.label)")
        XCTAssertTrue(value > 5 && value < 60, "level \(level.label)")
        screenshot(app, "today")

        app.tabBars.buttons["History"].tap()
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 10))
        screenshot(app, "history")

        app.tabBars.buttons["Stats"].tap()
        XCTAssertTrue(app.navigationBars["Stats"].waitForExistence(timeout: 10))
        screenshot(app, "stats")
        // The insights are below the charts and only load once scrolled into view.
        let insight = element(app, containing: "Average daily peak")
        for _ in 0..<8 where !insight.exists { app.swipeUp() }
        XCTAssertTrue(insight.waitForExistence(timeout: 5))
        screenshot(app, "stats-insights")

        app.tabBars.buttons["Settings"].tap()
        XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 10))
        // The Lock Screen countdown is off until asked for, and stays on once it is.
        let countdown = app.switches["liveActivity"]
        for _ in 0..<8 where !(countdown.exists && countdown.isHittable) { app.swipeUp() }
        XCTAssertTrue(countdown.waitForExistence(timeout: 5))
        XCTAssertEqual(countdown.value as? String, "0")
        flip(countdown)
        screenshot(app, "live-activity-setting")
        XCTAssertEqual(countdown.value as? String, "1")
        flip(countdown)

        let exportCSV = app.buttons["exportCSV"]
        let importCSV = app.buttons["importCSV"]
        // Export can enter the tree a row before Import. Keep going until Import is there.
        for _ in 0..<12 where !importCSV.exists { app.swipeUp() }
        XCTAssertTrue(exportCSV.waitForExistence(timeout: 5))
        XCTAssertTrue(importCSV.waitForExistence(timeout: 5))
        screenshot(app, "settings")
    }
}
