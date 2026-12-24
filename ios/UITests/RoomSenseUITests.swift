import XCTest

/// The simulator has no ARKit, so this covers the manual flow and everything after a scan.
final class RoomSenseUITests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        // A real TCP measurement against a listener inside the demo app, so no internet is needed.
        app.launchArguments = ["-scan_mode", "TCP_LOCAL", "-local_host", "127.0.0.1", "-local_port", "18080", "-demo"]
        app.launch()
    }

    private func shot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func savePoint(x: String, z: String) {
        for (name, value) in [("X (m)", x), ("Z (m)", z)] {
            let field = app.textFields[name]
            field.tap()
            let old = (field.value as? String) ?? ""
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count) + value)
        }
        app.buttons["Selesai mengetik"].tap()
        tapSave()
    }

    private func tapSave() {
        let save = app.buttons["savePoint"]
        XCTAssertTrue(save.waitForExistence(timeout: 5))
        let enabled = expectation(for: NSPredicate(format: "isEnabled == true"), evaluatedWith: save)
        wait(for: [enabled], timeout: 15)
        save.tap()
    }

    func testManualScanIsStoredInHistory() {
        XCTAssertTrue(app.buttons["Mulai scan"].waitForExistence(timeout: 15))
        shot("1-mulai")
        app.buttons["Mulai scan"].tap()
        XCTAssertTrue(app.textFields["X (m)"].waitForExistence(timeout: 10))
        savePoint(x: "0", z: "0")
        savePoint(x: "1.5", z: "0.5")
        // A third point placed by touching the map instead of typing.
        app.descendants(matching: .any)["manualMap"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertEqual(app.textFields["X (m)"].value as? String, "2.5")
        XCTAssertEqual(app.textFields["Z (m)"].value as? String, "2.0")
        tapSave()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'X 2.50, Z 2.00 m'")).firstMatch.waitForExistence(timeout: 5))
        shot("2-manual")
        app.buttons["Akhiri scan"].tap()
        app.buttons["Riwayat sesi"].tap()
        // The scan screen behind the sheet shows the same name.
        let row = app.cells.staticTexts["Scan 3"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        XCTAssertTrue(app.staticTexts["3 titik terukur"].waitForExistence(timeout: 5) || app.staticTexts["3 TITIK TERUKUR"].exists)
        shot("3-detail")
        app.buttons["Tinjauan spasial"].tap()
        XCTAssertTrue(app.buttons["Lihat latensi tertinggi"].waitForExistence(timeout: 5))
        shot("3b-tinjauan-manual")
    }

    func testReviewAndComparisonOfImportedWifiSessions() {
        XCTAssertTrue(app.buttons["Riwayat sesi"].waitForExistence(timeout: 15))
        app.buttons["Riwayat sesi"].tap()
        let row = app.staticTexts["Setelah router dipindah"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        shot("4-riwayat")
        row.tap()
        app.buttons["Tinjauan spasial"].tap()
        XCTAssertTrue(app.buttons["Lihat sinyal terlemah"].waitForExistence(timeout: 5))
        shot("5-tinjauan")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["Bandingkan dengan sesi lain"].tap()
        let other = app.staticTexts["Sebelum router dipindah"]
        XCTAssertTrue(other.waitForExistence(timeout: 5))
        other.tap()
        XCTAssertTrue(app.staticTexts["Rata-rata membaik"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["+14.0 dB"].exists)
        shot("6-bandingkan")
    }
}
