//
// Copyright 2026 Yantao Digital Intelligence Inc
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
//

import XCTest

/// Smoke tests of the app as a user sees it, on a simulator or a connected iPhone
/// (apps/ios/build.sh uitest | device-test). The stage is Compose Multiplatform; its buttons reach
/// XCUITest through their accessibility labels (the English content descriptions).
final class TaoPlayerUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        // English labels whatever the device language
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
    }

    func testStageShowsThePlaybackControls() throws {
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
        for label in ["Play", "Next", "Library"] {
            XCTAssertTrue(
                app.descendants(matching: .any)[label].firstMatch.waitForExistence(timeout: 15),
                "No control labelled \(label)"
            )
        }
    }

    func testPlayWithAnEmptyLibraryKeepsTheAppRunning() throws {
        let play = app.descendants(matching: .any)["Play"].firstMatch
        XCTAssertTrue(play.waitForExistence(timeout: 15))
        play.tap()
        // Nothing to play in a fresh install: the app must stay up and keep its controls
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["Library"].firstMatch.exists)
    }

    func testAppComesBackFromTheBackground() throws {
        XCTAssertTrue(app.descendants(matching: .any)["Play"].firstMatch.waitForExistence(timeout: 15))
        XCUIDevice.shared.press(.home)
        app.activate()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
        XCTAssertTrue(app.descendants(matching: .any)["Play"].firstMatch.waitForExistence(timeout: 10))
    }
}
