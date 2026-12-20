import XCTest

final class SavedScreenTests: CaptionTestCase {

    private func openSaved() {
        press("saved")
        see("closeSaved")
    }

    /// Two people have spoken and the app is paused.
    private func recordTalk() throws {
        try launch()
        wait("a second person", Self.speechTime) { self.app.buttons["Người 2"].exists }
        waitSentences(3)
        press("pause")
        waitStatus("Đã tạm dừng")
    }

    func testEmptyListThenNewFile() throws {
        try launch(["-testInterrupted", "YES"])
        openSaved()
        see("emptySaved")
        picture("20-nothing-saved")
        press("closeSaved")
        waitGone("closeSaved")

        press("new")
        waitNotice("còn trống")
        press("listenAgain")
        waitSentences(1)
        press("new")
        waitNotice("Đã lưu")
        waitSentences(1)
        press("pause")
        openSaved()
        wait("two files") { self.count("session") >= 2 }
        picture("21-two-files")
    }

    func testListMenu() throws {
        try launch()
        waitSentences(1)
        press("pause")
        openSaved()
        see("session")
        see("authorSaved")

        press("sessionMenu")
        picture("22-menu")
        pressTitle("Đổi tên")
        press("cancelName")
        waitGone("nameField")
        press("sessionMenu")
        pressTitle("Đổi tên")
        enterName("Di cho")
        wait("the new name") { self.element("session").label.contains("Di cho") }
        press("undo")
        wait("the old name") { !self.element("session").label.contains("Di cho") }

        press("sessionMenu")
        pressTitle("Chia sẻ")
        press("cancelShare")
        waitGone("cancelShare")
        for (way, name) in [("shareFile", "23-share-file"), ("shareText", "24-share-text")] {
            press("sessionMenu")
            pressTitle("Chia sẻ")
            press(way)
            wait("the share sheet") { self.shareSheet.exists }
            picture(name)
            closeShareSheet()
        }

        press("sessionMenu")
        pressTitle("Xoá")
        pressTitle("Huỷ")
        XCTAssertTrue(element("session").exists)
        press("sessionMenu")
        pressTitle("Xoá")
        app.alerts.buttons["Xoá"].tap()
        see("emptySaved")
        press("closeSaved")
    }

    private var shareSheet: XCUIElement { element("ActivityListView") }

    private func closeShareSheet() {
        let close = app.buttons["header.closeButton"].firstMatch
        if close.exists && close.isHittable { close.tap() } else {
            shareSheet.coordinate(withNormalizedOffset: CGVector(dx: 1, dy: 0))
                .withOffset(CGVector(dx: -45, dy: 37)).tap() // the round X
        }
        wait("the share sheet closes") { !self.shareSheet.exists }
        wait("the list can be used again") { self.element("sessionMenu").isHittable }
    }

    func testPeopleOfSavedTalk() throws {
        try recordTalk()
        openSaved()
        press("session")
        see("savedLine")
        picture("25-detail")

        press("people")
        picture("26-people")
        press("cancelPeople")
        waitGone("cancelPeople")
        press("people")
        press("person")
        enterName("Hoa")
        wait("the name on the lines") { self.app.buttons["Hoa"].exists }
        press("undo")
        wait("the old name") { !self.app.buttons["Hoa"].exists }

        press("speaker")
        picture("27-line")
        press("cancelLine")
        waitGone("cancelLine")
        press("speaker")
        press("renameAll")
        enterName("Hoa")
        wait("the name on the lines") { self.app.buttons["Hoa"].exists }

        press("speaker")
        press("isNew")
        enterName("Minh")
        answerSimilar("onlyThis")
        wait("the new person") { self.app.buttons["Minh"].exists }
        picture("28-new-person")
        press("undo")
        wait("the new person is gone") { !self.app.buttons["Minh"].exists }

        press("speaker")
        press("isOther")
        answerSimilar("moveSimilar")
        see("undo")
        picture("29-moved")
    }

    /// Asked only when other lines sound the same.
    private func answerSimilar(_ id: String) {
        wait("the correction is saved") { self.element(id).exists || self.element("undo").exists }
        if element(id).exists { press(id) }
    }

    func testDetailButtons() throws {
        try launch()
        waitSentences(1)
        press("pause")
        openSaved()
        press("session")
        see("savedLine")
        press("renameSession")
        enterName("Cau chuyen")
        wait("the new title") { self.app.navigationBars["Cau chuyen"].exists }
        press("share")
        press("cancelShare")
        waitGone("cancelShare")
        press("delete")
        pressTitle("Huỷ")
        press("delete")
        app.alerts.buttons["Xoá"].tap()
        see("emptySaved")
    }

    func testRememberedVoices() throws {
        try recordTalk()
        press("speaker")
        enterName("Lan")
        waitNotice("Lan")
        openSaved()
        press("voices")
        let toggle = app.switches["voicesOn"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.uiTime))
        picture("30-voices")
        let before = toggle.value as? String
        toggle.switches.firstMatch.tap()
        wait("voices change") { toggle.value as? String != before }
        toggle.switches.firstMatch.tap()
        wait("voices change back") { toggle.value as? String == before }

        see("voice")
        press("renameVoice")
        enterName("Mai")
        wait("the new name") { self.element("voice").label == "Mai" }
        press("forgetVoice")
        pressTitle("Huỷ")
        XCTAssertTrue(element("voice").exists)
        press("forgetAll")
        pressTitle("Huỷ")
        press("forgetVoice")
        app.alerts.buttons["Quên"].tap()
        see("noVoices")
        press("closeVoices")
        press("closeSaved")
    }

    func testSavedTalkIsStillThereAfterRestart() throws {
        try launch()
        waitSentences(1)
        let said = element("sentence").label
        app.terminate()
        try launch(["-testInterrupted", "YES"], reset: false)
        openSaved()
        press("session")
        XCTAssertTrue(see("savedLine").label.contains(said))
    }
}
