import XCTest

/// Presses the buttons that TRY names, one after another: up down left right ok back play home, "open" for the app again, "ok!" held for a second, a number of
/// seconds to wait, "pic NAME" for a picture, "type TEXT", "new" for a start without anything remembered.
final class Remote: XCTestCase {
    func testKeys() throws {
        let app = XCUIApplication(), env = ProcessInfo.processInfo.environment, out = URL(fileURLWithPath: env["TRY_OUT"] ?? NSTemporaryDirectory())
        app.launchArguments = (env["TRY_ARGS"] ?? "").split(separator: " ").map(String.init)
        app.launch(); let r = XCUIRemote.shared
        let keys: [String: XCUIRemote.Button] = ["up": .up, "down": .down, "left": .left, "right": .right, "ok": .select, "back": .menu, "play": .playPause]
        for w in (env["TRY"] ?? "").components(separatedBy: ",") {
            if let k = keys[w] { r.press(k); usleep(350_000) }
            else if w.hasSuffix("!"), let k = keys[String(w.dropLast())] { r.press(k, forDuration: 1.2); usleep(350_000) }
            else if w == "home" { r.press(.home) } else if w == "open" { app.activate() }
            else if let s = Double(w) { usleep(UInt32(s * 1_000_000)) }
            else if w.hasPrefix("pic ") { try XCUIScreen.main.screenshot().pngRepresentation.write(to: out.appendingPathComponent(w.dropFirst(4) + ".png")) }
            else if w.hasPrefix("type ") { app.typeText(String(w.dropFirst(5))) }
        }
        print("TRY state \(app.state.rawValue)")
    }
}
