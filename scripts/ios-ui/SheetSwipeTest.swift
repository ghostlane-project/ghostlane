import XCTest

/// A sheet goes away by the swipes people make: short ones, from its title and from its rows.
///
/// On the app itself, installed beforehand (scripts/test-ios-sheets.sh), with the touches the system makes. It is the
/// one place this can be seen: a finger's speed is measured by code of Compose that only the iPhone runs, and a
/// desktop test of the same sheet passes whatever that code does.
final class SheetSwipeTest: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: "org.proofkit.app")

    /// How far down, and how fast, in points and points a second.
    private let closing: [(way: CGFloat, speed: CGFloat)] = [
        (70, 400), (90, 700), (120, 300), (120, 1000), (180, 500), (250, 1500)
    ]

    func testAShortSwipeClosesASheet() {
        continueAfterFailure = true
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        if ProcessInfo.processInfo.environment["AS_BEFORE"] != nil { app.launchEnvironment = ["GL_DRAGS_AS_BEFORE": "1"] }
        app.launch()
        for part in ["title", "row"] {
            for swipe in closing {
                guard let sheet = openSheet() else { return }
                pull(part == "title" ? sheet.title : sheet.row, by: swipe.way, speed: swipe.speed)
                let closed = isGone()
                say("\(part) \(Int(swipe.way)) points at \(Int(swipe.speed)): \(closed ? "closed" : "stayed")")
                XCTAssertTrue(closed, "a swipe of \(swipe.way) points at \(swipe.speed) from the \(part) left the sheet open")
            }
        }
        keep("end")
        // A touch that is no swipe moves the sheet and lets it back.
        guard let sheet = openSheet() else { return }
        pull(sheet.title, by: 30, speed: 60)
        let closed = isGone()
        say("title 30 points at 60: \(closed ? "closed" : "stayed")")
        XCTAssertFalse(closed, "a touch of 30 points closed the sheet")
    }

    private func named(_ word: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", word)).firstMatch
    }

    private var aRow: XCUIElement { named("Paste a link") }

    /// The sheet "Add connection", open and at rest: a point of its title and one of a row in its middle.
    private func openSheet() -> (title: CGPoint, row: CGPoint)? {
        if !aRow.exists {
            let button = named("Add server list")
            guard button.waitForExistence(timeout: 30) else {
                keep("no-button")
                say("TREE \(app.debugDescription)")
                XCTFail("no button that opens the sheet")
                return nil
            }
            button.tap()
        }
        guard aRow.waitForExistence(timeout: 10) else {
            keep("no-sheet")
            XCTFail("the sheet did not open")
            return nil
        }
        Thread.sleep(forTimeInterval: 1)
        let row = aRow.frame
        let title = named("From a provider's list").frame
        return (CGPoint(x: app.frame.midX, y: title.midY), CGPoint(x: app.frame.midX, y: row.midY))
    }

    private func pull(_ from: CGPoint, by way: CGFloat, speed: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: from.x, dy: from.y))
        start.press(
            forDuration: 0.01,
            thenDragTo: start.withOffset(CGVector(dx: 0, dy: way)),
            withVelocity: XCUIGestureVelocity(speed),
            thenHoldForDuration: 0
        )
    }

    private func isGone() -> Bool {
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: aRow)
        return XCTWaiter().wait(for: [gone], timeout: 2) == .completed
    }

    private func say(_ line: String) {
        print("SWIPE \(line)")
        guard let out = ProcessInfo.processInfo.environment["OUT"] else { return }
        let file = URL(fileURLWithPath: out).appendingPathComponent("swipes.txt")
        let before = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
        try? (before + line + "\n").write(to: file, atomically: true, encoding: .utf8)
    }

    private func keep(_ name: String) {
        guard let out = ProcessInfo.processInfo.environment["OUT"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation
            .write(to: URL(fileURLWithPath: out).appendingPathComponent("\(name).png"))
    }
}
