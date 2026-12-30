import Foundation

/// A few small texts that stay. On the Apple TV these are the user defaults: an app has no files there that are sure to stay.
protocol Kept: AnyObject { func read(_ name: String) -> String; func write(_ name: String, _ text: String) }

/// What the Apple TV remembers of the people: their list, groups shown or hidden on purpose, the last channels, and how far
/// films were watched. Things are named by the keys of tv/lib.blood.
final class House {
    struct Place: Codable { var key: String; var pos, dur: Int; var at: Int64 }
    struct Wish: Codable { var kind: Int; var name: String; var on: Bool }
    private struct All: Codable { var fav: [String] = [], recent: [String] = [], arrived: [String] = [], hidden: [Wish] = []; var places: [Place] = [] }
    private var all = All()
    private var at: [String: Int] = [:] // where each place is
    private let kept: Kept, now: () -> Int64
    var onChange: () -> Void = {}
    /// tvOS ends an app whose defaults grow past a megabyte.
    private static let room = 380_000
    /// As many as the phones and the Mi Box keep.
    private static let favs = 2000

    init(_ kept: Kept, now: @escaping () -> Int64) {
        self.kept = kept; self.now = now
        if let a = try? JSONDecoder().decode(All.self, from: Data(kept.read("house").utf8)) { all = a; index() }
    }

    /// The newest first.
    var fav: [String] { all.fav }
    var recent: [String] { all.recent }
    var places: [Place] { all.places }
    var json: String { String(decoding: (try? JSONEncoder().encode(all)) ?? Data("{}".utf8), as: UTF8.self) }

    func mine(_ keys: [String], _ on: Bool) { for k in keys where !k.isEmpty { all.fav.removeAll { $0 == k }; if on { all.fav.insert(k, at: 0) } }; all.fav = Array(all.fav.prefix(Self.favs)); save() }
    func hide(_ kind: Int, _ names: [String], _ on: Bool) { let s = Set(names); all.hidden.removeAll { $0.kind == kind && s.contains($0.name) }; all.hidden += names.map { Wish(kind: kind, name: $0, on: on) }; save() }
    func seen(_ key: String) { if all.recent.first == key { return }; all.recent.removeAll { $0 == key }; all.recent.insert(key, at: 0); all.recent = Array(all.recent.prefix(50)); save() }
    /// Without a key, all of them.
    func unseen(_ key: String?) { all.recent.removeAll { key == nil || $0 == key }; save() }
    func arrivedNow(_ keys: [String]) { all.arrived = Array(keys.prefix(60)); save() }

    func save(_ key: String, _ pos: Int, _ dur: Int) { put(Place(key: key, pos: pos, dur: dur, at: later(than: key))) }
    /// Off the row of what was begun, the way the other devices say it: a place under "-" and its key, later than any other. "-" alone means all.
    func off(_ key: String) { put(Place(key: "-" + key, pos: 0, dur: 0, at: later(than: key))) }
    /// How every series shows its episodes, kept as a place like `off`: 1 for the newest first.
    func order(_ newest: Bool) { put(Place(key: Self.newest, pos: newest ? 1 : 0, dur: 0, at: later(than: Self.newest))) }
    private static let newest = "-order"
    func offAll() { put(Place(key: "-", pos: 0, dur: 0, at: max(now(), (all.places.map(\.at).max() ?? 0) + 1))) }
    /// The beginning after a mere glance, or when it was watched to the end.
    func resume(_ key: String) -> Int { guard let i = at[key] else { return 0 }; let p = all.places[i]; return p.pos >= 60_000 && !(p.dur > 0 && p.pos * 100 >= p.dur * 95) ? p.pos : 0 }

    private func later(than key: String) -> Int64 { max(now(), (at[key].map { all.places[$0].at } ?? 0) + 1) }
    private func put(_ p: Place) { if let i = at[p.key] { all.places[i] = p } else { at[p.key] = all.places.count; all.places.append(p) }; save() }
    private func index() { at = Dictionary(all.places.enumerated().map { ($1.key, $0) }, uniquingKeysWith: { $1 }) }
    private func save() {
        var text = json
        while text.utf8.count > Self.room, !all.places.isEmpty || !all.fav.isEmpty { // the oldest go, places before favourites
            if all.places.isEmpty { all.fav.removeLast((all.fav.count + 9) / 10) } else { all.places.sort { ($0.key == Self.newest ? .max : $0.at) < ($1.key == Self.newest ? .max : $1.at) }; all.places.removeFirst((all.places.count + 9) / 10); index() }
            text = json
        }
        kept.write("house", text); onChange()
    }
}
