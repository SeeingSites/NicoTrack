import XCTest

final class NicoTrackWatchUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    /// A new user starts at zero and can log a dose from the watch.
    func testFreshStartAndLog() {
        let app = XCUIApplication()
        app.launchArguments = ["-uitest"]
        app.launch()

        let level = app.staticTexts["levelValue"]
        XCTAssertTrue(level.waitForExistence(timeout: 60))
        XCTAssertEqual(level.label, "0.0")
        XCTAssertEqual(app.staticTexts["todayTotal"].label, "0 mg today")

        let pouch = app.buttons["quick-pouch"]
        // A long drag runs past the generic pouch into the catalog. Move about one row.
        var tries = 0
        while !pouch.isHittable && tries < 6 {
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.58))
            let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.48))
            start.press(forDuration: 0.05, thenDragTo: end)
            tries += 1
        }
        let visible = app.buttons.allElementsBoundByIndex.prefix(8).map(\.label).joined(separator: ", ")
        XCTAssertTrue(pouch.isHittable, "buttons on screen: \(visible)")
        pouch.tap()

        let total = app.staticTexts["todayTotal"]
        let logged = NSPredicate(format: "label == %@", "2 mg today")
        expectation(for: logged, evaluatedWith: total)
        waitForExpectations(timeout: 10)
        XCTAssertTrue(app.buttons["repeatLast"].waitForExistence(timeout: 5))
    }

    /// With recent doses and a target range, the level and range status are shown.
    func testSeededLevel() {
        let app = XCUIApplication()
        app.launchArguments = ["-uitest", "-uitest-seed"]
        app.launch()

        let level = app.staticTexts["levelValue"]
        XCTAssertTrue(level.waitForExistence(timeout: 60))
        let value = Double(level.label) ?? 0
        print("NICOTRACK_WATCH_LEVEL \(level.label)")
        XCTAssertTrue(value > 5 && value < 60, "level \(level.label)")
        XCTAssertTrue(app.staticTexts["rangeAbove"].exists || app.staticTexts["rangeInside"].exists)

        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = "watch"
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
