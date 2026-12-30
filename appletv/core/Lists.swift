import Foundation

/// The keys of one list. The first one has those of the time when there was only one, so an update has nothing to move.
final class Named: Kept {
    private let all: Kept, tail: String
    init(_ all: Kept, _ id: Int) { self.all = all; tail = Lists.tail(id) }
    func read(_ name: String) -> String { all.read(name + tail) }
    func write(_ name: String, _ text: String) { all.write(name + tail, text) }
}

/// The lists of the Apple TV, of which one is in use; the rules are those of the box (docs/protocol.md, "Several lists").
/// The others keep their address, last file and small guide, so that changing asks no provider; only the one in use, or `next`
/// on its way to it, is ever fetched. On the main thread.
final class Lists {
    /// What belongs to one list. Entered guide addresses are common to all, those a list names itself go with it.
    final class Shelf {
        let list: ListFile, renewal: Renewal, guideFile: GuideFile, guide: Renewal, own: Own, ends: Expiry?
        init(_ list: ListFile, _ renewal: Renewal, _ guideFile: GuideFile, _ guide: Renewal, _ own: Own, _ ends: Expiry? = nil) { self.ends = ends; self.list = list; self.renewal = renewal; self.guideFile = guideFile; self.guide = guide; self.own = own }
        var there: Bool { list.current != nil }
    }
    /// The guide addresses that the list names; not known before it is read, and until then nothing is fetched for one that just came into use.
    final class Own {
        var addresses = "", unread = false
        /// The address of a guide that came with the list, as an account has one. It goes first: it is known before the list is read, so a start never goes from one to the other.
        private(set) var given: String
        private let vault: Kept
        init(_ vault: Kept) { self.vault = vault; given = vault.read("own-guide") }
        /// Empty removes it.
        func give(_ a: String) { if a != given { given = a; vault.write("own-guide", a) } }
        var mine: String { given.isEmpty ? addresses : given }
    }
    struct Shown { let id: Int, count: Int, used: Bool, coming: Bool, why: String }
    private struct State: Codable { var lists: [Int] = [1]; var use = 1, next = 0, ids = 1 }
    static let most = 5, space: Int64 = 300 << 20
    static func tail(_ id: Int) -> String { id == 1 ? "" : "-\(id)" }

    private let kept: Kept, playing: () -> Bool, free: () -> Int64, wipe: (Int) -> Void, later: (Int, @escaping () -> Void) -> Void, make: (Int) -> Shelf
    private var s = State()
    private(set) var all: [Int: Shelf] = [:]
    /// Something about the lists is another than before.
    var onChange: () -> Void = {}
    /// Another list is in use.
    var onUse: () -> Void = {}

    /// `wipe` deletes all that is kept of a list.
    init(_ kept: Kept, playing: @escaping () -> Bool, free: @escaping () -> Int64, wipe: @escaping (Int) -> Void, later: @escaping (Int, @escaping () -> Void) -> Void, make: @escaping (Int) -> Shelf) {
        self.kept = kept; self.playing = playing; self.free = free; self.wipe = wipe; self.later = later; self.make = make
        if let o = try? JSONDecoder().decode(State.self, from: Data(kept.read("lists").utf8)), o.lists.contains(o.use) { s = o }
        for id in s.lists { all[id] = make(id) }
        for id in 1...max(1, s.ids) where all[id] == nil { wipe(id) } // the app may have ended while one was dropped
    }
    var use: Int { s.use }
    var now: Shelf { all[s.use]! }
    private func save() { if let d = try? JSONEncoder().encode(s) { kept.write("lists", String(decoding: d, as: UTF8.self)) } }
    /// A new app has room for its first list, which is none yet.
    private var blank: Bool { s.next != s.use && !now.there && !now.renewal.hasUrl }

    /// One connection and one list at a time: whether something else than this list, or its guide, is being fetched.
    func busyBeside(_ id: Int, guide: Bool) -> Bool { all.contains { $1.renewal.busy && (guide || $0 != id) || $1.guide.busy && (!guide || $0 != id) || $1.ends?.busy == true } }

    /// Every few minutes, and whenever playing began or ended.
    func beat() {
        if playing() { for x in all.values { x.renewal.beat(); x.guide.beat(); x.ends?.beat() }; return }
        settle(); room()
        if s.next != 0 { all[s.next]?.renewal.beat() }
        now.renewal.beat(); now.guide.beat()
        guard !timed, let ms = all[s.next]?.renewal.left else { return }
        timed = true; later(max(ms, 1000)) { [weak self] in self?.timed = false; self?.beat() }
    }
    private var timed = false
    /// A download of the list `id` ended.
    func landed(_ id: Int, _ why: String?) {
        if id == s.next { if why == nil { settle() } else if why != "stopped" { s.next = 0; save() } }
        onChange()
    }
    private func settle() {
        guard let x = all[s.next], !playing(), x.there else { return }
        if s.next == s.use { s.next = 0; save(); onChange() } else { change(s.next) }
    }
    private func change(_ id: Int) {
        let was = now; s.use = id; s.next = 0; save()
        was.renewal.rest(); was.guide.rest(); was.ends?.rest()
        now.own.unread = true; now.guide.look()
        room(); onUse(); onChange(); now.renewal.beat()
    }
    /// Little space: the files that wait go, the one longest without a refresh first. Their addresses stay.
    private func room() {
        while free() < Self.space, let x = all.filter({ $0.key != s.use && $0.key != s.next && $0.value.there }).min(by: { $0.value.renewal.last < $1.value.renewal.last })?.value {
            x.list.clear(); x.guideFile.clear(); onChange()
            if x.there { return }
        }
    }

    var canAdd: Bool { blank || s.lists.count < Self.most }
    /// `guide`: the address of one that belongs to this list alone. False when it is no address, or there are enough lists. It is in use from the moment it has arrived.
    func add(_ address: String, guide: String = "") -> Bool {
        guard canAdd, Renewal.good(address.trimmingCharacters(in: .whitespacesAndNewlines)), guide.isEmpty || Renewal.good(guide) else { return false }
        let old = s.next, id = blank ? s.use : s.ids + 1
        if all[id] == nil { wipe(id); all[id] = make(id); s.lists.append(id); s.ids = id }
        s.next = id; save(); if old != id, old != s.use { all[old]?.renewal.rest() }
        all[id]!.own.give(guide); _ = all[id]!.renewal.set(address, every: all[id]!.renewal.every); onChange()
        return true
    }
    /// Why not, or nil.
    func use(_ id: Int) -> String? {
        guard let x = all[id] else { return "none" }
        if playing() { return "playing" }
        if id != s.next, s.next != s.use { all[s.next]?.renewal.rest() }
        if x.there { if id == s.use { s.next = 0; save(); onChange() } else { change(id) }; return nil }
        guard x.renewal.hasUrl else { return "none" }
        s.next = id; save(); x.renewal.seek(); beat(); onChange()
        return nil
    }
    func drop(_ id: Int) -> String? {
        guard let x = all[id] else { return "none" }
        if id == s.use { return "used" }
        s.lists.removeAll { $0 == id }; all[id] = nil; if s.next == id { s.next = 0 }
        save(); x.renewal.rest(); x.guide.rest(); x.ends?.rest(); wipe(id); onChange()
        return nil
    }
    var shown: [Shown] { blank && s.lists.count == 1 ? [] : s.lists.filter { $0 != s.use || !blank }.map { let x = all[$0]!; return Shown(id: $0, count: x.list.count, used: $0 == s.use, coming: $0 == s.next, why: x.renewal.why) } }
}
