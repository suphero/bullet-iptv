import Foundation

enum Kind: UInt32 { case live, film, show }

/// An entry as the screens show it. `own` is what an episode's name says besides its number; `number` is nil without one; places are in seconds.
struct Card {
    let rec: UInt32, kind: Kind, group: UInt32, title: String, own: String, url: Range<UInt64>, logo: Range<UInt64>
    let season: Int, number: Int?, episodes, year, pos, dur: Int, done, mine: Bool
    /// The channel's number, 0 without one.
    let channel: Int
    /// How long a channel's programmes can be watched again.
    var days = 0
    /// The place of the cover of its series, empty without one.
    var cover: Range<UInt64> = 0..<0
    /// Its name in a row, a channel's number before it.
    var label: String { channel > 0 ? "\(channel)  \(title)" : title }
    var begun: Bool { kind != .live && pos >= 60 && dur > 0 && !done }
}

/// An entry with the address of its picture, and of what stands for it on an upright card: the cover of its series when there is one.
struct Tile { let card: Card, logo, poster: String? }

/// What a channel shows, in Unix seconds, and what the present one is about. Without a programme at the moment `title` is empty; without a next one `next` is.
struct OnAir {
    let title: String, from, to: Int64, next: String, nextFrom: Int64; var about = ""
    /// Whether something else is on by now.
    func over(_ now: Int64) -> Bool { now >= (to > 0 ? to : nextFrom) }
}

/// The list part written in Blood. Entries cross as their number in the list; a series is meant by one of its episodes. On one thread only.
final class Core {
    /// Numbered as in tv/lib.blood.
    enum Ask: UInt32 { case groups, items, goingOn, mine, recent, arrived, seasons, episodes, search, plays, about, allGroups, nextUp, group, count, showcase, on, numbered, between, past, newest }
    enum Text: UInt32 { case title, key, listKey, group, episode, keptKeys, playKeys, news, billing, on, next, guideUrls, headers, aboutIt, day, pastUrl, ends }
    private let h: UInt64
    private var file: FileHandle?
    private var numbers = [UInt32](repeating: 0, count: 4096), bytes = [UInt8](repeating: 0, count: 4096)
    /// Blood gave up; nothing more can be asked.
    var broken: Bool { blood_last_trap_code() != 0 }

    init() { _ = blood_thread_enter(); h = tv_open() }

    /// The addresses of the list and of the guide for a server, a user name and a password; nil when they cannot be right.
    static func account(_ f: [String]) -> (list: String, guide: String)? {
        guard blood_thread_enter() == 0 else { return nil }; defer { blood_thread_leave() }
        var text = f.map { $0.replacingOccurrences(of: "\n", with: "") }.joined(separator: "\n"), out = [UInt8](repeating: 0, count: 8192)
        let n = Int(text.withUTF8 { tv_account($0.baseAddress, $0.count, &out, out.count) })
        let two = n <= out.count ? String(decoding: out[..<n], as: UTF8.self).split(separator: "\n").map(String.init) : []
        return two.count == 2 ? (two[0], two[1]) : nil
    }

    /// Where the account behind a list's address says when it ends; empty for any other address. Never logged.
    static func endsUrl(_ address: String) -> String { url(address, tv_ends_url) }
    /// Where the same account tells about its series.
    static func coversUrl(_ address: String) -> String { url(address, liste_covers_url) }
    private static func url(_ address: String, _ what: (UnsafePointer<UInt8>?, Int, UnsafeMutablePointer<UInt8>?, Int) -> UInt32) -> String {
        guard blood_thread_enter() == 0 else { return "" }; defer { blood_thread_leave() }
        var a = address, out = [UInt8](repeating: 0, count: 8192)
        let n = Int(a.withUTF8 { what($0.baseAddress, $0.count, &out, out.count) })
        return blood_last_trap_code() == 0 && n <= out.count ? String(decoding: out[..<n], as: UTF8.self) : ""
    }
    /// Why its answer is none, or nil and the end in seconds, 0 when there is none.
    static func endsIn(_ answer: Data) -> (why: String?, at: Int64) {
        guard !answer.isEmpty, answer.count <= 1 << 16, blood_thread_enter() == 0 else { return ("odd", 0) }; defer { blood_thread_leave() }
        let at = [UInt8](answer).withUnsafeBufferPointer { tv_ends_in($0.baseAddress, $0.count) }
        if blood_last_trap_code() != 0 || at == .max { return ("odd", 0) }
        return at == .max - 1 ? ("refused", 0) : at > UInt64(Int64.max) ? ("odd", 0) : (nil, Int64(at))
    }

    /// Its answer as lines to write behind the list; empty when it is no good.
    static func coverLines(_ answer: Data) -> Data {
        guard !answer.isEmpty, answer.count <= 16 << 20, blood_thread_enter() == 0 else { return Data() }; defer { blood_thread_leave() }
        var out = [UInt8](repeating: 0, count: answer.count) // a line says less than its part of the answer
        let n = answer.withUnsafeBytes { liste_covers($0.bindMemory(to: UInt8.self).baseAddress, $0.count, &out, out.count) }
        return blood_last_trap_code() == 0 && n <= UInt64(out.count) ? Data(out[..<Int(n)]) : Data()
    }

    /// Gives it a whole file, piece by piece. False: it could not be read.
    func read(_ from: URL, house: String) -> Bool {
        guard let d = try? Data(contentsOf: from, options: .alwaysMapped), let f = try? FileHandle(forReadingFrom: from) else { return false }
        let piece = 4 << 20
        d.withUnsafeBytes { (b: UnsafeRawBufferPointer) in
            let p = b.bindMemory(to: UInt8.self); var at = 0, size = piece
            while !broken {
                let n = min(size, p.count - at), last = at + n == p.count
                let used = Int(tv_feed(h, p.baseAddress.map { $0 + at }, n, last))
                if last { break }
                at += used; size = used == 0 ? size * 2 : piece // a line longer than a piece
            }
        }
        file = f
        _ = self.house(house) // what is remembered may be damaged; the list is still good
        return !broken
    }
    func house(_ json: String) -> Bool { var j = json; return j.withUTF8 { tv_house(h, $0.baseAddress, $0.count) } && !broken }

    /// False, and nothing changes, when it is no guide.
    func guide(_ from: URL) -> Bool { guard let d = try? Data(contentsOf: from) else { return false }; return d.withUnsafeBytes { tv_guide(h, $0.bindMemory(to: UInt8.self).baseAddress, d.count) } && !broken }
    /// What the channel with this key shows; nil when the guide does not know.
    func onAir(_ key: String, _ now: Int64) -> OnAir? {
        let a = ask(.on, 0, UInt32(now), key).map(Int64.init); guard a.count >= 4, a[1] > 0 || a[2] > 0 else { return nil }
        return OnAir(title: text(.on), from: a[0], to: a[1], next: text(.next), nextFrom: a[2], about: text(.aboutIt).trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// The programmes of a channel between two moments.
    func day(_ rec: UInt32, _ from: Int64, _ to: Int64) -> [Slot] {
        let a = ask(.between, rec, UInt32(from), "\(to)"); if a.isEmpty { return [] }
        let said = text(.day).split(separator: "\n", omittingEmptySubsequences: false)
        return (0..<a.count / 2).map { i in
            let p = i < said.count ? said[i].split(separator: "\t", maxSplits: 1, omittingEmptySubsequences: false) : []
            return Slot(from: Int64(a[2 * i]), to: Int64(a[2 * i + 1]), title: p.first.map(String.init) ?? "", about: p.count > 1 ? p[1].trimmingCharacters(in: .whitespaces) : "")
        }
    }
    /// Whether any channel of the list can be watched after the hour: only then the guide keeps the past.
    var keepsPast: Bool { let a = ask(.count); return a.count > 2 && a[2] != 0 }
    /// A programme of the channel that is over, to be watched as a film; nil when it is not there any more. `east`: how many minutes the
    /// clock here is ahead of UTC. The key is that of the phones (phone/app/past.blood).
    func again(_ rec: UInt32, _ s: Slot, now: Int64, east: Int) -> Item? {
        guard let x = card(rec), let own = stream(x), !ask(.past, rec, UInt32(s.from), "\(s.to) \(now) \(east) \(own)").isEmpty else { return nil }
        return Item(key: "past:\(s.from)-\(s.to):" + text(.key, rec), title: s.title, sub: x.title, url: text(.pastUrl), live: false)
    }
    func ask(_ what: Ask, _ a: UInt32 = 0, _ b: UInt32 = 0, _ text: String = "") -> [UInt32] {
        var t = text
        return t.withUTF8 { s in
            var n = Int(tv_ask(h, what.rawValue, a, b, s.baseAddress, s.count, &numbers, numbers.count))
            if n > numbers.count { numbers = [UInt32](repeating: 0, count: n); n = min(n, Int(tv_ask(h, what.rawValue, a, b, s.baseAddress, s.count, &numbers, numbers.count))) }
            return Array(numbers[0..<n])
        }
    }
    func text(_ what: Text, _ id: UInt32 = 0) -> String {
        var n = Int(tv_text(h, what.rawValue, id, &bytes, bytes.count))
        if n > bytes.count { bytes = [UInt8](repeating: 0, count: n); n = min(n, Int(tv_text(h, what.rawValue, id, &bytes, bytes.count))) }
        return String(decoding: bytes[0..<n], as: UTF8.self)
    }
    func card(_ rec: UInt32) -> Card? {
        let a = ask(.about, rec); guard a.count >= 14, let kind = Kind(rawValue: a[0]) else { return nil }
        func range(_ i: Int) -> Range<UInt64> { UInt64(a[i])..<UInt64(a[i]) + UInt64(a[i + 1]) }
        return Card(rec: rec, kind: kind, group: a[1], title: text(.title, rec), own: kind == .show ? text(.episode, rec) : "", url: range(2), logo: range(4),
                    season: Int(a[6]), number: a[7] == .max ? nil : Int(a[7]), episodes: Int(a[8]), year: Int(a[9]), pos: Int(a[10]), dur: Int(a[11]), done: a[12] == 1, mine: a[13] == 1, channel: a.count > 14 ? Int(a[14]) : 0, days: a.count > 15 ? Int(a[15]) : 0, cover: a.count > 17 ? range(16) : 0..<0)
    }
    /// What a player opens: the address, and behind a bar what its server wants to be told (core/extra.blood).
    func stream(_ c: Card) -> String? { address(c.url).map { let h = text(.headers, c.rec); return h.isEmpty ? $0 : $0 + "|" + h } }
    /// What the pages show of an entry.
    func tile(_ c: Card) -> Tile { let own = address(c.logo); return Tile(card: c, logo: own, poster: address(c.cover) ?? own) }
    /// A piece of the list file. The addresses hold the subscription: they are never logged.
    func address(_ r: Range<UInt64>) -> String? {
        guard let file, (1...8000).contains(r.count), (try? file.seek(toOffset: r.lowerBound)) != nil, let d = try? file.read(upToCount: r.count), d.count == r.count else { return nil }
        return String(decoding: d, as: UTF8.self)
    }
}
