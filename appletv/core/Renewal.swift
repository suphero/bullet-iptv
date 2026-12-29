import Foundation

/// When the list is fetched from its address again. On the main thread. The address holds the subscription: it stays in the
/// vault, is never shown again, and no reason ever quotes it.
final class Renewal {
    private struct State: Codable { var every = 24; var last: Int64 = 0, tried: Int64 = 0; var why = ""; var of: Int? }
    static let choices = [12, 24, 168, 0]
    private let kept: Kept, vault: Kept, now: () -> Int64, playing: () -> Bool, missing: () -> Bool
    /// `good`: whether an address can be used. `own`: addresses that go before the kept one. `wait`: something else has to be fetched first.
    private let name: String, good: (String) -> Bool, own: () -> String, wait: () -> Bool
    /// What was stopped for a stream is fetched as soon as that is over; otherwise after the usual hour.
    private let insist: Bool
    private var halted = false
    /// Fetches, then says why it did not work, or nil. Returns what stops it.
    private let fetch: (String, @escaping (String?) -> Void) -> () -> Void
    private var s = State(), url: String, stop: (() -> Void)?, wanted = false
    var onChange: () -> Void = {}

    init(_ kept: Kept, vault: Kept, name: String = "", now: @escaping () -> Int64, playing: @escaping () -> Bool, missing: @escaping () -> Bool,
         good: @escaping (String) -> Bool = Renewal.good, own: @escaping () -> String = { "" }, wait: @escaping () -> Bool = { false }, insist: Bool = true, fetch: @escaping (String, @escaping (String?) -> Void) -> () -> Void) {
        self.kept = kept; self.vault = vault; self.now = now; self.playing = playing; self.missing = missing; self.fetch = fetch
        self.name = name; self.good = good; self.own = own; self.wait = wait; self.insist = insist
        url = vault.read(name + "address")
        if let o = try? JSONDecoder().decode(State.self, from: Data(kept.read(name + "renewal").utf8)) { s = o }
    }
    var hasUrl: Bool { !target.isEmpty }
    private var target: String { let o = own(); return o.isEmpty ? url : o }
    var busy: Bool { stop != nil }
    var every: Int { s.every }
    /// When it last worked.
    var last: Int64 { s.last }
    var why: String { s.why }

    /// False when it is no address.
    func set(_ address: String, every: Int) -> Bool {
        let a = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard good(a) else { return false }
        url = a; vault.write(name + "address", a); s = State(every: every, of: s.of); wanted = true; save(); beat()
        return true
    }
    func each(_ hours: Int) { s.every = hours; save(); beat() }
    func forget() { url = ""; vault.write(name + "address", ""); s.why = ""; wanted = false; stop?(); save() }
    /// False while something plays: the subscription may have one connection only.
    func refresh() -> Bool { if playing() { return false }; if busy && !insist { return true }; wanted = true; beat(); return true }

    /// Every few minutes, and whenever playing began or ended.
    func beat() {
        if playing() { stop?(); return }
        guard hasUrl, !busy, !wait() else { return }
        let hour: Int64 = 3_600_000, t = now()
        func since(_ then: Int64) -> Int64 { then == 0 || then > t ? .max : t - then } // a clock that jumped back must not put it off for years
        let gone = missing() // without a list there is nothing to look at
        let due = gone || halted || s.every > 0 && since(s.last) >= Int64(s.every) * hour
        // What was thrown away after it came is fetched at once; after a failure the provider has an hour of peace, list or not.
        // Which of `own` was fetched last; the address cannot be told from it.
        let o = own(), of = o.isEmpty ? s.of : o.utf8.reduce(5381) { ($0 &* 33 &+ Int($1)) & 0xFFFF_FFFF }
        guard wanted || of != s.of || due && since(s.tried) >= (gone && !halted && s.why.isEmpty ? 0 : hour) else { return }
        wanted = false; halted = false; s.tried = t; s.of = of; let asked = target
        stop = {}
        let cancel = fetch(asked) { [weak self] why in guard let self else { return }; stop = nil; ended(why, asked) }
        if stop != nil { stop = cancel }
        save()
    }
    private func ended(_ why: String?, _ asked: String) {
        if asked != target { wanted = hasUrl } // another address was given meanwhile
        else if why == nil { s.last = now(); s.why = "" }
        else if why == "stopped" && !insist { halted = true }
        else if insist && (why == "stopped" || playing()) { wanted = true } // for the picture's sake
        else { s.why = why! }
        save(); if wanted { beat() }
    }
    private func save() { if let d = try? JSONEncoder().encode(s) { kept.write(name + "renewal", String(decoding: d, as: UTF8.self)) }; onChange() }

    static func link(_ a: String) -> URL? { URL(string: a) ?? URL(string: a.replacingOccurrences(of: "|", with: "%7C").replacingOccurrences(of: " ", with: "%20")) }
    static func good(_ a: String) -> Bool { guard a.count <= 2000, let u = link(a), let s = u.scheme?.lowercased() else { return false }; return (s == "http" || s == "https") && !(u.host ?? "").isEmpty }
}
