import ActivityKit
import Foundation

/// Starts, changes and ends the control on the lock screen.
@objc final class LockActivity: NSObject {
    /// After this long without news the name is taken back.
    static let fresh: TimeInterval = 15 * 60
    private static var shown: RemoteFacts.ContentState?
    private static var shownAt = Date.distantPast
    /// One after the other: an end that overtakes what was shown after it would take the control away.
    private static var last: Task<Void, Never>?
    private static func then(_ work: @escaping () async -> Void) {
        let before = last
        last = Task { await before?.value; await work() }
    }

    @objc static func show(live: Bool, key: String, title: String, sub: String) {
        put(.init(live: live, key: key, title: title, sub: sub))
    }

    @objc static func end() {
        shown = nil
        let all = Activity<RemoteFacts>.activities
        then { for a in all { await a.end(nil, dismissalPolicy: .immediate) } }
    }

    private static func put(_ s: RemoteFacts.ContentState) {
        if s == shown && Date().timeIntervalSince(shownAt) < fresh / 5 { return }
        let content = ActivityContent(state: s, staleDate: Date().addingTimeInterval(fresh))
        if let a = Activity<RemoteFacts>.activities.first(where: { $0.activityState == .active || $0.activityState == .stale }) {
            shown = s
            shownAt = Date()
            then { await a.update(content) }
        } else if (try? Activity.request(attributes: RemoteFacts(words: Dictionary(uniqueKeysWithValues: ["tv_remote", "could_not_reach_the_mi_box", "back_10_seconds", "play_or_pause", "forward_10_seconds", "stop_on_the_tv"].map { ($0, words($0)) })), content: content)) != nil {
            shown = s
            shownAt = Date()
        }
    }

    /// After a press: `lock_news`, or nil when the box did not answer.
    static func heard(_ news: String?) async {
        guard let a = Activity<RemoteFacts>.activities.first else { return }
        guard let news else {
            var s = a.content.state
            s.lost = true
            shown = nil
            await a.update(ActivityContent(state: s, staleDate: Date().addingTimeInterval(fresh)))
            return
        }
        let f = news.components(separatedBy: "\n")
        guard f.count == 4 else { shown = nil; await a.end(nil, dismissalPolicy: .immediate); return }
        shown = nil
        await a.update(ActivityContent(state: .init(live: f[0] == "1", key: f[1], title: f[2], sub: f[3]), staleDate: Date().addingTimeInterval(fresh)))
    }
}
