import Foundation

/// One programme of a channel, in Unix seconds. Without a title nothing is known of that time.
struct Slot: Equatable { var from, to: Int64; var title = "", about = "" }

/// The arithmetic of the guide: `n` channels below each other, time from left to right, all in Unix seconds. The arrows go from
/// programme to programme; `at` is the moment they are at, so up and down stay in one column. `left` is the first second in sight.
/// `known` gives what `tiled` made of a channel, nil while it is not there yet; `days` how long what is over can be played again there:
/// only in such a channel one can go left of now, a day at most. The same rules as on the Mi Box (box/.../ui/Hours.kt).
final class Hours {
    static let half: Int64 = 1800, hour: Int64 = 3600, day: Int64 = 86_400
    /// How much time is in sight, and how far ahead the guide knows anything.
    static let span = 2 * hour, ahead = 48 * hour
    let n: Int, begin: Int64, end: Int64; private let known: (Int) -> [Slot]?, days: (Int) -> Int
    private(set) var now: Int64, row = 0, at: Int64, left: Int64
    init(_ n: Int, now: Int64, days: @escaping (Int) -> Int = { _ in 0 }, known: @escaping (Int) -> [Slot]?) { self.n = n; self.now = now; self.known = known; self.days = days; at = now; begin = Self.floor(now); left = begin; end = begin + Self.ahead }

    /// What a channel shows at a moment; without a title when that is not known.
    func cell(_ r: Int? = nil, _ t: Int64? = nil) -> Slot { let t = t ?? at; return known(r ?? row).flatMap { a in a.first { t < $0.to } ?? a.last } ?? Slot(from: t < begin ? begin - Self.day : begin, to: end) }
    /// Whether the arrows are on what is on now.
    var live: Bool { on(cell()) && (at >= now || known(row) != nil) }
    private func on(_ s: Slot) -> Bool { now >= s.from && now < s.to }
    /// Whether a programme of channel `r` is over and can be played again.
    func again(_ r: Int, _ s: Slot) -> Bool { let d = Int64(days(r)); return !s.title.isEmpty && s.to <= now && d > 0 && s.from >= now - d * Self.day }
    /// The first moment that can be reached in the channel. One that is not there yet leaves the arrows where they are.
    private var first: Int64 {
        guard let a = known(row) else { return at < now ? now - Self.day : now }
        return days(row) == 0 ? now : min(now, max(a[0].from, now - Self.day))
    }
    /// What a channel shows arrived.
    func settle() { at = max(at, first); move(left) }

    /// Time goes on while the guide is open: what is over can be reached only where it can be played again.
    func tick(_ to: Int64) { let was = now; now = to; if at >= was { at = max(at, to) }; settle() }

    /// False when the key leads out of the guide.
    func press(_ k: Keys.Key) -> Bool {
        if n == 0 { return false }
        let c = cell()
        switch k {
        case .up: if row == 0 { return false }; row -= 1; settle()
        case .down: if row < n - 1 { row += 1; settle() }
        case .right: // what goes on beyond the edge is first followed there, an hour at a time
            if c.to > left + Self.span { move(left + Self.hour); stand(max(at, left)) }
            else if c.to < end { at = c.to; let to = cell().to; show(at, min(to, at + Self.span / 2)); stand(at) }
        case .left:
            if c.from < left, left > Self.floor(first) { move(left - Self.hour); stand(max(c.from, left, first)) }
            else if c.from <= first { return false }
            else { let p = cell(nil, c.from - 1); show(max(p.from, p.to - Self.span / 2), p.to); stand(max(p.from, left, first)) }
        default: return false
        }
        return true
    }

    /// On what is on now the arrows are at now, so that up and down find what is on elsewhere.
    private func stand(_ t: Int64) { at = t; if t < now, now < left + Self.span, on(cell()) { at = now } }
    /// Moves the window only as far as it must.
    private func show(_ from: Int64, _ to: Int64) {
        if to > left + Self.span { move(Self.floor(to - Self.span + Self.half - 1)) }
        if from < left { move(Self.floor(from)) }
    }
    private func move(_ to: Int64) { left = max(min(to, end - Self.span), Self.floor(first)) }
    private static func floor(_ t: Int64) -> Int64 { t - t % half }

    /// The programmes of a channel without holes and without overlaps, so that every moment has one. With `days` those of the day before `begin` too, from the first that is known.
    static func tiled(_ all: [Slot], _ begin: Int64, _ end: Int64, days: Int = 0) -> [Slot] {
        if days > 0 {
            let out = tiled(all, begin - day, end), f = out[0]
            return !f.title.isEmpty ? out : (f.to <= begin ? [] : [Slot(from: begin, to: f.to)]) + out.dropFirst()
        }
        var out: [Slot] = [], t = begin
        for s in all {
            if s.from >= end { break }
            if s.to <= t { continue }
            if s.from > t { out.append(Slot(from: t, to: s.from)) }
            out.append(s.from < t && !out.isEmpty ? Slot(from: t, to: s.to, title: s.title, about: s.about) : s); t = s.to
        }
        if t < end { out.append(Slot(from: t, to: end)) }
        return out
    }
}
