import Foundation

/// An entry with the address of its picture.
struct Tile { let card: Card, logo: String? }

/// The list on the TV. Blood works on a thread of its own; everything else, and every answer, is on the main one.
/// While a new list is read the old one can still be used; answers about an old list never arrive.
final class Book {
    enum State { case none, reading, ready, broken }
    private(set) var state = State.none
    /// The keys of what a new list brought.
    var onNews: ([String]) -> Void = { _ in }
    /// The guide addresses that a list names itself, by line, which may hold the subscription, and whether channels of it can be watched after the hour.
    var onGuides: (String, _ past: Bool) -> Void = { _, _ in }
    /// When the subscription ends by the list's own word, in seconds; 0 when it does not say.
    private(set) var ends: Int64 = 0
    /// Another list is there, or what is remembered changed: ask again.
    var onChange: (_ newList: Bool) -> Void = { _ in }
    private var turn = 0
    /// Grows with `other`: what was read before is not heard any more.
    private var era = 0
    /// There is a programme guide to show.
    private(set) var guided = false
    private var core: Core?, guide: URL?, shown = false // only on the thread
    private var tiles: [UInt32: Tile] = [:], waiting: [UInt32: [(Tile) -> Void]] = [:]

    private var jobs: [() -> Void] = []; private let lock = NSCondition()
    init() {
        let t = Thread { [unowned self] in while true { autoreleasepool { lock.lock(); while jobs.isEmpty { lock.wait() }; let j = jobs.removeFirst(); lock.unlock(); j() } } }
        t.stackSize = 8 << 20; t.qualityOfService = .userInitiated; t.name = "list"; t.start()
    }
    private func own(_ j: @escaping () -> Void) { lock.lock(); jobs.append(j); lock.signal(); lock.unlock() }

    /// Another list comes into use; `read` follows. The old one goes first: that needs less memory, nothing counts as new, and its guide belongs to it.
    func other() {
        era += 1; turn += 1; tiles = [:]; waiting = [:]; guided = false; state = .reading
        own { [self] in core = nil; guide = nil; shown = false }
        onChange(true)
    }
    /// nil when there is no list.
    func read(_ from: URL?, house: String) {
        if state != .ready { state = from == nil ? .none : .reading; onChange(true) }
        let e0 = era
        own { [self] in
            let t0 = DispatchTime.now().uptimeNanoseconds
            var ok = false, news = "", guides = "", past = false, said: Int64 = 0
            if let from { let c = core ?? Core(); core = c; ok = c.read(from, house: house); if ok { if let guide, c.guide(guide) { shown = true }; news = c.text(.news); guides = c.text(.guideUrls); said = Int64(c.text(.ends)) ?? 0; past = c.keepsPast; note("list ready in \((DispatchTime.now().uptimeNanoseconds - t0) / 1_000_000) ms, \(c.ask(.count).first ?? 0) entries") } else { note("list broken") } }
            let has = ok && shown
            DispatchQueue.main.async { [self] in
                if e0 != era { return }
                guided = has; ends = said; turn += 1; tiles = [:]; waiting = [:]; state = ok ? .ready : from == nil ? .none : .broken
                if !news.isEmpty { onNews(news.split(separator: "\n").map(String.init)) }
                if ok { onGuides(guides, past) }
                onChange(true)
            }
        }
    }
    /// Another programme guide.
    func guide(_ from: URL) { let e0 = era; own { [self] in guide = from; if let c = core, !c.broken, c.guide(from) { shown = true }; let has = shown; DispatchQueue.main.async { [self] in if e0 == era, state == .ready { guided = has; onChange(false) } } } }
    /// What the channel with this key shows; nil when the guide does not know.
    func onAir(_ key: String, _ then: @escaping (OnAir?) -> Void) { ask({ $0.onAir(key, clock() / 1000) }, then) }
    func house(_ json: String) {
        guard state == .ready else { return }
        let t = turn
        own { [self] in _ = core?.house(json); DispatchQueue.main.async { [self] in if t == turn { tiles = [:]; onChange(false) } } }
    }
    func ask<T>(_ work: @escaping (Core) -> T, _ then: @escaping (T) -> Void) {
        guard state == .ready else { return }
        let t = turn
        own { [self] in guard let c = core, !c.broken else { return }; let r = work(c); DispatchQueue.main.async { if t == self.turn { then(r) } } }
    }
    /// Tells what is known of an entry, at once when it is. Ask only for what is in sight.
    func tile(_ rec: UInt32, _ then: @escaping (Tile) -> Void) {
        if let t = tiles[rec] { then(t); return }
        if tiles.count > 6000 { tiles = [:] }
        if waiting.isEmpty { DispatchQueue.main.async { self.fetch() } }
        waiting[rec, default: []].append(then)
    }
    func known(_ rec: UInt32) -> Tile? { tiles[rec] }
    private func fetch() {
        let now = waiting; waiting = [:]; let recs = Array(now.keys)
        ask({ c in recs.compactMap { r in c.card(r).map { Tile(card: $0, logo: c.address($0.logo)) } } }) { [self] got in for t in got { tiles[t.card.rec] = t; now[t.card.rec]?.forEach { $0(t) } } }
    }
}
