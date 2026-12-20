import XCTest

final class CaptionScreenTests: CaptionTestCase {

    func testStartsAtOnceAndEveryButtonWorks() throws {
        try launch()
        picture("01-start")
        waitStatus("Đang nghe")
        see("live", Self.speechTime)
        picture("02-live")
        waitSentences(2)
        picture("03-sentences")

        press("pause")
        waitStatus("Đã tạm dừng")
        waitGone("live")
        picture("04-paused")
        press("resume")
        waitStatus("Đang nghe")

        press("larger")
        picture("05-larger")
        press("smaller")
        press("smaller")
        picture("06-smaller")
        press("larger")

        press("copyAll")
        waitNotice("Đã sao chép toàn bộ")

        press("name")
        picture("07-name")
        press("cancelName")
        waitGone("nameField")
        press("name")
        enterName("Di dao")
        waitNotice("Đã lưu với tên: Di dao")
    }

    func testTextSizeIsRemembered() throws {
        try launch()
        change("smaller")
        XCTAssertTrue(see("larger").isEnabled)
        change("larger")
        waitSentences(1)
        picture("10-largest")
        app.terminate()
        try launch(reset: false)
        XCTAssertFalse(see("larger").isEnabled)
        XCTAssertTrue(see("smaller").isEnabled)
    }

    /// Until the button has no further size.
    private func change(_ id: String) {
        for _ in 0..<10 where see(id).isEnabled { press(id) }
        XCTAssertFalse(element(id).isEnabled)
    }

    func testTwoPeopleAndRename() throws {
        try launch()
        wait("a second person", Self.speechTime) { self.app.buttons["Người 2"].exists }
        picture("11-two-people")
        press("speaker", toSee: "nameField")
        press("cancelName")
        waitGone("nameField")
        press("speaker", toSee: "nameField")
        let isFirst = app.staticTexts["Đổi tên “Người 1”"].exists
        let old = isFirst ? "Người 1" : "Người 2", other = isFirst ? "Người 2" : "Người 1"
        enterName("Lan")
        waitNotice("Lan")
        wait("the new name") { self.app.buttons["Lan"].exists }
        press("pause")
        waitStatus("Đã tạm dừng")
        wait("the old name is gone") { !self.isSeen(old) }
        var isOtherSeen = isSeen(other)
        for _ in 0..<4 {
            element("captions").swipeDown()
            XCTAssertFalse(isSeen(old))
            isOtherSeen = isOtherSeen || isSeen(other)
        }
        XCTAssertTrue(isOtherSeen, "The other person keeps their name")
        picture("12-renamed")
    }

    func testReadingBackAndNewest() throws {
        try launch()
        press("larger")
        press("larger")
        waitSentences(3)
        XCTAssertFalse(element("toNewest").exists)
        wait("scrolling up stops following") {
            self.element("captions").swipeDown()
            return self.element("toNewest").exists
        }
        picture("13-reading-back")
        press("toNewest")
        waitGone("toNewest")
    }

    func testLandscape() throws {
        try launch()
        waitSentences(1)
        XCUIDevice.shared.orientation = .landscapeLeft
        wait("landscape") { self.app.frame.width > self.app.frame.height }
        for id in ["pause", "new", "saved", "name", "edit", "copyAll"] { see(id) }
        picture("14-landscape")
        press("pause")
        waitStatus("Đã tạm dừng")
        XCUIDevice.shared.orientation = .portrait
        wait("portrait") { self.app.frame.width < self.app.frame.height }
        press("resume")
        waitStatus("Đang nghe")
    }

    func testEditing() throws {
        try launch()
        waitSentences(1)
        press("pause")
        waitStatus("Đã tạm dừng")

        press("edit")
        let editor = see("editor")
        picture("15-editing")
        editor.typeText(" bo di")
        press("editCancel")
        waitGone("editor")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'bo di'")).firstMatch.exists)

        press("edit")
        see("editor").typeText(" them chu")
        press("editDone")
        waitNotice("Đã lưu phần sửa")
        wait("the edited sentence") {
            self.app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'them chu'")).firstMatch.exists
        }

        press("edit")
        press("editAll")
        press("editCopy")
        waitNotice("Đã sao chép")
        press("editDelete")
        wait("an empty editor") { (self.element("editor").value as? String ?? "").isEmpty }
        press("editPaste")
        allowPaste()
        wait("the pasted text") { (self.element("editor").value as? String ?? "").contains("them chu") }
        press("editDone")
        waitGone("editor")

        // Holding a sentence opens it for editing
        see("sentence").press(forDuration: 1.2)
        see("editor")
        press("editCancel")
    }

    /// iOS may ask before an app reads what was copied.
    private func allowPaste() {
        let alert = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
        if alert.waitForExistence(timeout: 2) { alert.buttons.element(boundBy: alert.buttons.count - 1).tap() }
    }

    func testInterruptionSaysSoAndListensAgain() throws {
        try launch(["-testInterrupted", "YES"])
        waitStatus("không cho nghe micro")
        see("author")
        picture("16-interrupted")
        press("listenAgain")
        waitStatus("Đang nghe")
        waitSentences(1)
    }

    func testMessagesDoNotMoveButtons() throws {
        try launch(["-testInterrupted", "YES"])
        let ids = ["new", "saved", "name", "copyAll"]
        let before = ids.map { see($0).frame }
        press("new")
        waitNotice("còn trống")
        let message = element("notice").frame
        picture("18-message")
        XCTAssertEqual(ids.map { element($0).frame }, before)
        for frame in before { XCTAssertFalse(frame.intersects(message)) }
        waitGone("notice")
        XCTAssertEqual(ids.map { element($0).frame }, before)
    }

    func testMicrophoneNotAllowed() throws {
        try launch(["-testDenied", "YES"])
        waitStatus("chưa được phép dùng micro")
        picture("17-denied")
        press("openSettings")
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
        XCTAssertTrue(settings.wait(for: .runningForeground, timeout: Self.uiTime))
        settings.terminate()
    }
}
