import XCTest

/// Starts the app with a recording instead of the microphone and presses its buttons.
class CaptionTestCase: XCTestCase {
    /// Recognition on a busy CI machine can be slow.
    static let speechTime = 120.0
    static let uiTime = 60.0

    var app: XCUIApplication!

    override func setUp() {
        super.setUp()
        continueAfterFailure = false
        XCUIDevice.shared.orientation = .portrait
    }

    func launch(_ arguments: [String] = [], reset: Bool = true) throws {
        let audio = try XCTUnwrap(ProcessInfo.processInfo.environment["CAPTION_AUDIO"],
                                  "Set TEST_RUNNER_CAPTION_AUDIO to the file made by scripts/make-test-audio.sh")
        app = XCUIApplication()
        app.launchArguments = ["-testAudio", audio, "-testSlow", "YES", "-resetData", reset ? "YES" : "NO"] + arguments
        app.launch()
    }

    func element(_ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    func count(_ id: String) -> Int {
        app.descendants(matching: .any).matching(identifier: id).count
    }

    @discardableResult
    func see(_ id: String, _ time: Double = uiTime, line: UInt = #line) -> XCUIElement {
        let found = element(id)
        XCTAssertTrue(found.waitForExistence(timeout: time), "\(id) is not on the screen", line: line)
        return found
    }

    func press(_ id: String, line: UInt = #line) {
        var button: XCUIElement?
        wait("\(id) can be pressed", line: line) {
            button = self.pressable(id)
            return button != nil
        }
        button?.tap()
    }

    /// Captions move while people speak, so a tap on one may miss.
    func press(_ id: String, toSee next: String, line: UInt = #line) {
        for _ in 1...3 {
            press(id, line: line)
            if element(next).waitForExistence(timeout: 8) { return }
        }
        XCTFail("\(id) does not open \(next)", line: line)
    }

    /// The first one a finger can reach: others may be scrolled away or on the screen beneath.
    /// `isHittable` comes last because it records a failure for an element outside the screen.
    private func pressable(_ id: String) -> XCUIElement? {
        app.descendants(matching: .any).matching(identifier: id).allElementsBoundByIndex.first(where: canReach)
    }

    private func canReach(_ e: XCUIElement) -> Bool {
        e.exists && e.isEnabled && !e.frame.isEmpty && app.frame.contains(e.frame) && e.isHittable
    }

    /// Whether a button with this title can be seen. Rows kept outside the screen are drawn again
    /// only when they come into view, so they do not count.
    func isSeen(_ title: String) -> Bool {
        app.buttons.matching(NSPredicate(format: "label == %@", title)).allElementsBoundByIndex.contains(where: canReach)
    }

    /// A button of a system alert or menu, which has no identifier.
    func pressTitle(_ title: String, line: UInt = #line) {
        let button = app.buttons[title].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: Self.uiTime), "\(title) is missing", line: line)
        button.tap()
    }

    func wait(_ what: String, _ time: Double = uiTime, line: UInt = #line, until isTrue: @escaping () -> Bool) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in isTrue() }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: time), .completed, "Not in time: \(what)", line: line)
    }

    func waitGone(_ id: String, line: UInt = #line) {
        wait("\(id) goes away", line: line) { !self.element(id).exists }
    }

    func waitStatus(_ text: String, _ time: Double = uiTime, line: UInt = #line) {
        wait("status “\(text)”", time, line: line) { self.element("status").label.contains(text) }
    }

    func waitNotice(_ text: String, line: UInt = #line) {
        wait("message “\(text)”", line: line) { self.element("notice").exists && self.element("notice").label.contains(text) }
    }

    func waitSentences(_ n: Int, line: UInt = #line) {
        wait("\(n) sentences", Self.speechTime, line: line) { self.count("sentence") >= n }
    }

    /// Replaces what is in the name field and saves it.
    func enterName(_ name: String, line: UInt = #line) {
        let field = see("nameField", line: line)
        field.tap()
        let old = (field.value as? String) ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count) + name)
        press("saveName", line: line)
        waitGone("nameField", line: line)
    }

    func picture(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
