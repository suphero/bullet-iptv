import Foundation

/// When the list is fetched from its address again. On the main thread. The address holds the subscription: it stays in the
/// vault, is never shown again, and no reason ever quotes it.
final class Renewal {
    private struct State: Codable { var every = 24; var last: Int64 = 0, tried: Int64 = 0; var why = ""; var of: Int?; /// Wanted once the minute after the last try is over.
        var soon: Bool? }
    static let choices = [12, 24, 168, 0]
    private let kept: Kept, vault: Kept, now: () -> Int64, playing: () -> Bool, missing: () -> Bool
    /// `good`: whether an address can be used. `own`: addresses that go before the kept one. `wait`: something else has to be fetched first.
    private let name: String, good: (String) -> Bool, own: () -> String, wait: () -> Bool
    /// Stopped for a stream: due again after the usual hour, or channel after channel would fetch it anew.
    private var halted = false
    /// Stopped because another list came into use.
    private var resting = false
    /// Fetches, then says why it did not work, or nil. Returns what stops it.
    private let fetch: (String, @escaping (String?) -> Void) -> () -> Void
    /// Like `fetch`, but only when it changed; "early" when nobody can say. Every six hours, and not for `own`: that may lie with the provider.
    private let peek: ((String, @escaping (String?) -> Void) -> () -> Void)?
    /// What runs only looks whether there is something new.
    private var light = false
    private var s = State(), url: String, stop: (() -> Void)?, wanted = false
    var onChange: () -> Void = {}
    /// The address is another one, or gone.
    var onMove: () -> Void = {}

    init(_ kept: Kept, vault: Kept, name: String = "", now: @escaping () -> Int64, playing: @escaping () -> Bool, missing: @escaping () -> Bool,
         good: @escaping (String) -> Bool = Renewal.good, own: @escaping () -> String = { "" }, wait: @escaping () -> Bool = { false }, look: ((String, @escaping (String?) -> Void) -> () -> Void)? = nil, fetch: @escaping (String, @escaping (String?) -> Void) -> () -> Void) {
        self.kept = kept; self.vault = vault; self.now = now; self.playing = playing; self.missing = missing; self.fetch = fetch
        self.name = name; self.good = good; self.own = own; self.wait = wait; self.peek = look
        url = vault.read(name + "address")
        if let o = try? JSONDecoder().decode(State.self, from: Data(kept.read(name + "renewal").utf8)) { s = o }
    }
    var hasUrl: Bool { !target.isEmpty }
    /// Only for `Expiry`.
    var address: String { url }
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
        if !url.isEmpty, a != url { onMove() }
        url = a; vault.write(name + "address", a); s = State(every: every, of: s.of); wanted = true; save(); beat()
        return true
    }
    func each(_ hours: Int) { s.every = hours; save(); beat() }
    func forget() { url = ""; vault.write(name + "address", ""); s.why = ""; s.soon = nil; wanted = false; stop?(); onMove(); save() }
    /// Another list comes into use: nothing more is fetched here until somebody asks again.
    func rest() { wanted = false; if s.soon != nil { s.soon = nil; save() }; if busy { resting = true; stop?() } }
    /// Wanted as soon as the minute after the last try is over, however often it is asked for; also over a restart.
    func seek() { if !busy { s.soon = true; save(); beat() } }
    /// For how many milliseconds `seek` has to wait yet; nil when nothing waits.
    var left: Int? { s.soon == nil || busy ? nil : Int(max(0, Self.minute - since(s.tried))) }
    private static let minute: Int64 = 60_000
    /// A clock that jumped back must not put it off for years.
    private func since(_ then: Int64) -> Int64 { let t = now(); return then == 0 || then > t ? .max : t - then }
    /// The address may have been changed by another that keeps it in the same place.
    func look() { url = vault.read(name + "address") }
    /// False while something plays: the subscription may have one connection only.
    func refresh() -> Bool { if playing() { return false }; if busy { return true }; wanted = true; beat(); return true }

    /// Every few minutes, and whenever playing began or ended.
    func beat() {
        if playing() { stop?(); return }
        guard hasUrl, !busy, !wait() else { return }
        let hour: Int64 = 3_600_000, t = now()
        let gone = missing() // without a list there is nothing to look at
        let due = gone || halted || s.every > 0 && since(s.last) >= Int64(s.every) * hour
        // What was thrown away after it came is fetched at once, but no address is asked twice in a minute; after a failure the provider has an hour of peace, list or not.
        // Which of `own` was fetched last; the address cannot be told from it.
        let o = own(), of = o.isEmpty ? s.of : o.utf8.reduce(5381) { ($0 &* 33 &+ Int($1)) & 0xFFFF_FFFF }
        let whole = wanted || of != s.of || s.soon != nil && since(s.tried) >= Self.minute || due && since(s.tried) >= (gone && !halted && s.why.isEmpty ? Self.minute : hour)
        light = !whole && peek != nil && o.isEmpty && s.every > 0 && s.why.isEmpty && since(s.last) >= 6 * hour && since(s.tried) >= hour
        guard whole || light else { return }
        wanted = false; halted = false; s.soon = nil; s.tried = t; s.of = of; let asked = target
        stop = {}
        let cancel = (light ? peek! : fetch)(asked) { [weak self] why in guard let self else { return }; stop = nil; ended(why, asked) }
        if stop != nil { stop = cancel }
        save()
    }
    private func ended(_ why: String?, _ asked: String) {
        if resting { resting = false; halted = !light; if why == nil { s.last = now(); s.why = "" } }
        else if asked != target { wanted = hasUrl } // another address was given meanwhile
        else if why == nil { s.last = now(); s.why = "" }
        else if why == "early" {}
        else if why == "stopped" { halted = !light }
        else { s.why = why! }
        save(); if wanted { beat() }
    }
    private func save() { if let d = try? JSONEncoder().encode(s) { kept.write(name + "renewal", String(decoding: d, as: UTF8.self)) }; onChange() }

    /// Lists name TMDB's pictures in sizes down to 92 points wide. The same picture is there with 500; larger ones stay.
    static func sharper(_ a: String) -> String {
        guard let r = a.range(of: "(?<=://image\\.tmdb\\.org/t/p/w)[0-9]+(?=/)", options: .regularExpression), let w = Int(a[r]), w < 500 else { return a }
        return a.replacingCharacters(in: r, with: "500")
    }
    static func link(_ a: String) -> URL? { URL(string: a) ?? URL(string: a.replacingOccurrences(of: "|", with: "%7C").replacingOccurrences(of: " ", with: "%20")) }
    static func good(_ a: String) -> Bool { guard a.count <= 2000, let u = link(a), let s = u.scheme?.lowercased() else { return false }; return (s == "http" || s == "https") && !(u.host ?? "").isEmpty }
}
