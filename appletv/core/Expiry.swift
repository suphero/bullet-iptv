import Foundation

/// When the subscription behind a list ends. Only an account can be asked, and only when a person wants it: nothing here asks
/// by itself, not while something plays, and not twice in a minute. On the main thread. The address stays with `Renewal`.
final class Expiry {
    private struct State: Codable, Equatable { var of = 0, account = false, known = false; var at: Int64 = 0, asked: Int64 = 0; var why = "" }
    private let kept: Kept, name: String, url: () -> String, now: () -> Int64, playing: () -> Bool, wait: () -> Bool, to: (String) -> String
    /// Asks, then says why it did not work, or nil and the end in seconds, 0 when there is none. Returns what stops it.
    private let fetch: (String, @escaping (String?, Int64) -> Void) -> () -> Void
    private var s = State(), stop: (() -> Void)?
    var onChange: () -> Void = {}

    /// `wait`: something else is being fetched. `to`: where the account behind an address is asked; empty for any other address.
    init(_ kept: Kept, name: String = "", url: @escaping () -> String, now: @escaping () -> Int64, playing: @escaping () -> Bool, wait: @escaping () -> Bool, to: @escaping (String) -> String,
         fetch: @escaping (String, @escaping (String?, Int64) -> Void) -> () -> Void) {
        self.kept = kept; self.name = name; self.url = url; self.now = now; self.playing = playing; self.wait = wait; self.to = to; self.fetch = fetch
        if let o = try? JSONDecoder().decode(State.self, from: Data(kept.read(name + "ends").utf8)) { s = o }
    }
    var busy: Bool { stop != nil }
    var known: Bool { s.known }
    var at: Int64 { s.at }
    var asked: Int64 { s.asked }
    var why: String { s.why }

    /// Whether the list in use came from an account.
    var account: Bool {
        let a = url(); if a.isEmpty { return false }
        let of = a.utf8.reduce(5381) { ($0 &* 33 &+ Int($1)) & 0xFFFF_FFFF } // the address cannot be told from it
        if of != s.of { s = State(of: of, account: !to(a).isEmpty); save() }
        return s.account
    }

    /// Nil when it is being asked.
    func ask() -> String? {
        guard account else { return "none" }
        if playing() { return "playing" }
        if busy { return nil }
        if wait() { return "busy" }
        let t = now(); if s.asked != 0, (0..<60_000).contains(t - s.asked) { return "soon" }
        // Kept before the answer: an app that starts again does not ask at once.
        s.asked = t; s.why = ""; save()
        let about = s.of
        stop = {}
        let cancel = fetch(to(url())) { [weak self] why, end in
            guard let self else { return }; stop = nil
            if account, s.of == about {
                if why == nil { s.known = true; s.at = end } else if why == "stopped" { s.asked = 0 } else { s.why = why! }
                save()
            }
            onChange()
        }
        if stop != nil { stop = cancel }
        onChange()
        return nil
    }

    /// Whenever playing began.
    func beat() { if playing() { rest() } }
    func rest() { stop?() }
    private func save() { if let d = try? JSONEncoder().encode(s) { kept.write(name + "ends", String(decoding: d, as: UTF8.self)) } }
}
