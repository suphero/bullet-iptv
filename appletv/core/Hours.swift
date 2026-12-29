import Foundation

/// One programme of a channel, in Unix seconds. Without a title nothing is known of that time.
struct Slot: Equatable { var from, to: Int64; var title = "", about = "" }

/// The arithmetic of the guide: `n` channels below each other, time from left to right, all in Unix seconds. The arrows go from
/// programme to programme; `at` is the moment they are at, so up and down stay in one column. `left` is the first second in sight.
/// `known` gives what `tiled` made of a channel, nil while it is not there yet. The same rules as on the Mi Box (box/.../ui/Hours.kt).
final class Hours {
    static let half: Int64 = 1800, hour: Int64 = 3600
    /// How much time is in sight, and how far ahead the guide knows anything.
    static let span = 2 * hour, ahead = 48 * hour
    let n: Int, begin: Int64, end: Int64; private let known: (Int) -> [Slot]?
    private(set) var now: Int64, row = 0, at: Int64, left: Int64
    init(_ n: Int, now: Int64, known: @escaping (Int) -> [Slot]?) { self.n = n; self.now = now; self.known = known; at = now; begin = Self.floor(now); left = begin; end = begin + Self.ahead }

    /// What a channel shows at a moment; without a title when that is not known.
    func cell(_ r: Int? = nil, _ t: Int64? = nil) -> Slot { let t = t ?? at; return known(r ?? row).flatMap { a in a.first { t < $0.to } ?? a.last } ?? Slot(from: begin, to: end) }
    /// Whether the arrows are on what is on now.
    var live: Bool { let c = cell(); return now >= c.from && now < c.to }

    /// Time goes on while the guide is open: what is over cannot be reached any more.
    func tick(_ to: Int64) { now = to; at = max(at, to); move(left) }

    /// False when the key leads out of the guide.
    func press(_ k: Keys.Key) -> Bool {
        if n == 0 { return false }
        let c = cell()
        switch k {
        case .up: if row == 0 { return false }; row -= 1
        case .down: if row < n - 1 { row += 1 }
        case .right: // what goes on beyond the edge is first followed there, an hour at a time
            if c.to > left + Self.span { move(left + Self.hour); at = max(at, left) }
            else if c.to < end { at = c.to; let to = cell().to; show(at, min(to, at + Self.span / 2)) }
        case .left:
            if c.from < left, left > Self.floor(now) { move(left - Self.hour); at = max(c.from, left, now) }
            else if c.from <= now { return false }
            else { let p = cell(nil, c.from - 1); show(max(p.from, p.to - Self.span / 2), p.to); at = max(p.from, left, now) }
        default: return false
        }
        return true
    }

    /// Moves the window only as far as it must.
    private func show(_ from: Int64, _ to: Int64) {
        if to > left + Self.span { move(Self.floor(to - Self.span + Self.half - 1)) }
        if from < left { move(Self.floor(from)) }
    }
    private func move(_ to: Int64) { left = max(min(to, end - Self.span), Self.floor(now)) }
    private static func floor(_ t: Int64) -> Int64 { t - t % half }

    /// The programmes of a channel without holes and without overlaps, so that every moment has one.
    static func tiled(_ all: [Slot], _ begin: Int64, _ end: Int64) -> [Slot] {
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
