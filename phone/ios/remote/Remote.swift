import ActivityKit
import AppIntents

/// What the control on the lock screen knows. No place and no "paused": both would be old while the app sleeps.
struct RemoteFacts: ActivityAttributes {
    /// The texts, by their keys: the control cannot see which language the app speaks.
    var words: [String: String] = [:]
    struct ContentState: Codable, Hashable {
        var live: Bool
        var key: String
        var title: String
        var sub: String
        /// The last press did not reach the box.
        var lost = false
    }
}

/// Runs in the app, also when the app was asleep or gone.
struct RemotePress: LiveActivityIntent {
    static var title: LocalizedStringResource = "TV remote"
    static var isDiscoverable = false
    @Parameter(title: "Button") var what: String
    @Parameter(title: "Stream") var key: String
    init() {}
    init(_ what: String, _ key: String) { self.what = what; self.key = key }

    func perform() async throws -> some IntentResult {
        #if !REMOTE_VIEW
        let news: String? = await withCheckedContinuation { (c: CheckedContinuation<String?, Never>) in
            DispatchQueue.main.async { lock_press(what, key) { c.resume(returning: $0) } }
        }
        await LockActivity.heard(news)
        #endif
        return .result()
    }
}
