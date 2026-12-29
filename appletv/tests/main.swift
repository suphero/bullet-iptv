// The rules of the Apple TV app, run on the Mac: appletv/test.sh. They are those of the Mi Box (box/app/src/test).
import Foundation

var failed = 0, ran = 0
func test(_ name: String, _ body: () throws -> Void) {
    ran += 1; let before = failed
    do { try body() } catch { failed += 1; print("  threw \(error)") }
    print(failed == before ? "ok   \(name)" : "FAIL \(name)")
}
func same<T: Equatable>(_ a: T, _ b: T, line: Int = #line) { if a != b { failed += 1; print("  line \(line): \(a) is not \(b)") } }

/// Time that moves only when told.
final class Clock {
    var now: Int64 = 1_000_000_000_000
    private var all: [(at: Int64, id: Int, run: () -> Void)] = []; private var n = 0
    func later(_ ms: Int, _ run: @escaping () -> Void) -> () -> Void {
        n += 1; let id = n; all.append((now + Int64(ms), id, run)); return { self.all.removeAll { $0.id == id } }
    }
    func pass(_ ms: Int) {
        let end = now + Int64(ms)
        while let next = all.filter({ $0.at <= end }).min(by: { ($0.at, $0.id) < ($1.at, $1.id) }) { all.removeAll { $0.id == next.id }; now = next.at; next.run() }
        now = end
    }
}
final class Memory: Kept { var all: [String: String] = [:]; func read(_ n: String) -> String { all[n] ?? "" }; func write(_ n: String, _ t: String) { all[n] = t } }
final class FakePlayer: Player {
    var did: [String] = []; var tell: (Status) -> Void = { _ in }
    func open(_ i: Item, from: Int) { did.append("open \(i.key) \(from)") }
    func pause() { did.append("pause") }; func resume() { did.append("resume") }; func seek(_ ms: Int) { did.append("seek \(ms)") }
    func audio(_ id: Int) { did.append("audio \(id)") }; func subtitle(_ id: Int) { did.append("subtitle \(id)") }
    func park() { did.append("park") }; func close() { did.append("close") }; func size(_ s: Int) { did.append("size \(s)") }
}
let film = Item(key: "f", title: "Film", sub: "", url: "http://x/f", live: false)
let ep1 = Item(key: "e1", title: "Show", sub: "1", url: "http://x/1", live: false), ep2 = Item(key: "e2", title: "Show", sub: "2", url: "http://x/2", live: false)
let ch1 = Item(key: "c1", title: "One", sub: "", url: "http://x/c1", live: true), ch2 = Item(key: "c2", title: "Two", sub: "", url: "http://x/c2", live: true)
struct Rig { let clock = Clock(), memory = Memory(), player = FakePlayer(); let house: House, session: Session
    init() { let c = clock, m = memory; house = House(m, now: { c.now }); session = Session(player, house, later: c.later) }
    func say(_ p: Phase, _ pos: Int = 0, _ dur: Int = 3_600_000, why: String? = nil) { session.heard(phase: p, pos: pos, dur: dur, audio: [], subs: [], why: why) }
}

// Watching

test("a film goes on where it was left") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 0); r.say(.playing, 600_000); r.session.stop()
    r.session.watch([film], 0)
    same(r.player.did, ["open f 0", "close", "open f 600000"])
}
test("a glance is not remembered as a place to go on from, and from the start means from the start") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 30_000); r.session.stop(); same(r.house.resume("f"), 0)
    r.session.watch([film], 0); r.say(.playing, 900_000); r.session.stop(); r.session.watch([film], 0, from: 0); same(r.player.did.last!, "open f 0")
}
test("a film whose picture never came keeps its old place") { let r = Rig()
    r.house.save("f", 700_000, 3_600_000); r.session.watch([film], 0); r.say(.failed, 0, why: "refused"); r.session.stop()
    same(r.house.resume("f"), 700_000)
}
test("a film watched to the end begins anew") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 3_500_000); r.say(.ended, 3_600_000); r.session.stop(); same(r.house.resume("f"), 0)
}
test("the next episode comes after ten seconds, unless it is stopped") { let r = Rig()
    r.session.watch([ep1, ep2], 0); r.say(.playing, 60_000); r.say(.ended, 3_600_000)
    same(r.session.countdown, 10); r.clock.pass(9_000); same(r.session.countdown, 1); r.clock.pass(1_000)
    same(r.player.did.last!, "open e2 0"); same(r.session.countdown, nil)
    r.say(.playing, 1); r.say(.ended, 3_600_000); same(r.session.countdown, nil) // the last one
}
test("back during the countdown leaves, and OK takes the next one at once") { let r = Rig()
    r.session.watch([ep1, ep2], 0); r.say(.playing, 60_000); r.say(.ended, 3_600_000); r.session.toggle(); same(r.player.did.last!, "open e2 0")
    let q = Rig(); q.session.watch([ep1, ep2], 0); q.say(.playing, 60_000); q.say(.ended, 3_600_000); q.session.stop(); q.clock.pass(60_000); same(q.player.did.last!, "close")
}
test("the place is kept every ten seconds while it plays") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 100_000); r.clock.pass(5_000); r.say(.playing, 105_000); r.clock.pass(5_100); same(r.house.resume("f"), 105_000)
}
test("a long pause gives the connection back, and a longer one leaves") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 100_000); r.say(.paused, 100_000)
    r.clock.pass(5 * 60_000); same(r.player.did.contains("park"), true); same(r.session.status.item?.key, "f")
    r.clock.pass(60 * 60_000); same(r.player.did.last!, "close"); same(r.session.status.item == nil, true)
}
test("a channel that played is among the recent ones, a failed one is not") { let r = Rig()
    r.session.watch([ch1, ch2], 0); r.say(.failed, why: "refused"); same(r.house.recent, [])
    r.session.surf(1); r.clock.pass(500); r.say(.playing); same(r.house.recent, ["c2"]); r.session.surf(1); same(r.session.index, 1)
}
test("swiping through channels names each at once and opens only the one where it stops") { let r = Rig(); let all = (1...6).map { Item(key: "c\($0)", title: "\($0)", sub: "", url: "http://x/\($0)", live: true) }
    r.session.watch(all, 0); r.say(.playing); same(r.player.did, ["open c1 0"])
    for i in 2...6 { r.session.surf(1); same(r.session.status.item?.key, "c\(i)"); same(r.session.status.phase, .opening); r.clock.pass(200) }
    same(r.player.did, ["open c1 0", "park"]) // the old stream is over before the new one begins
    r.clock.pass(299); same(r.player.did.count, 2); r.clock.pass(1); same(r.player.did, ["open c1 0", "park", "open c6 0"]); r.clock.pass(5_000); same(r.player.did.count, 3)
}
test("what the old channel still says is not said of the new one") { let r = Rig()
    r.session.watch([ch1, ch2], 0); r.say(.playing); r.session.surf(1); r.say(.playing); r.say(.paused); same(r.session.status.phase, .opening); same(r.house.recent, ["c1"])
    r.clock.pass(500); r.say(.playing); same(r.session.status.phase, .playing); same(r.house.recent, ["c2", "c1"])
}
test("leaving while swiping opens nothing afterwards, and a title chosen meanwhile opens once and at once") { let r = Rig()
    r.session.watch([ch1, ch2], 0); r.session.surf(1); r.session.stop(); r.clock.pass(2_000); same(r.player.did, ["open c1 0", "park", "close"])
    let q = Rig(); q.session.watch([ch1, ch2], 0); q.session.surf(1); q.session.watch([film], 0); same(q.player.did.last!, "open f 0"); q.clock.pass(2_000); same(q.player.did, ["open c1 0", "park", "open f 0"])
}
test("an episode opens without a wait") { let r = Rig(); r.session.watch([ep1, ep2], 0); r.session.jump(1); same(r.player.did, ["open e1 0", "open e2 0"]) }
test("news of an entry that is no longer open changes nothing") { let r = Rig()
    r.say(.playing, 5); same(r.session.status.item == nil, true); same(r.session.status.phase, .idle)
}
test("the app is left: a film rests, a channel ends") { let r = Rig()
    r.session.watch([film], 0); r.say(.playing, 100_000); r.session.left(); same(r.house.resume("f"), 100_000); same(r.session.status.item?.key, "f")
    let q = Rig(); q.session.watch([ch1], 0); q.say(.playing); q.session.left(); same(q.session.status.item == nil, true)
}

// Keys

final class Told: Keys.Hands { var did: [String] = []; var s = Status(); var n = 1
    var status: Status { s }; var count: Int { n }
    func toggle() { did.append("toggle") }; func seek(_ ms: Int) { did.append("seek \(ms)") }; func surf(_ by: Int) { did.append("surf \(by)") }
    func stop() { did.append("stop") }; func poke() { did.append("poke") }; func aim(_ ms: Int?) { did.append("aim \(ms.map(String.init) ?? "-")") }
    func tracks() { did.append("tracks") }; func episodes() { did.append("episodes") } }
func keys(_ i: Item, pos: Int = 100_000, dur: Int = 3_600_000) -> (Told, Keys, Clock) { let t = Told(); t.s = Status(item: i, phase: .playing, pos: pos, dur: dur); let c = Clock(); return (t, Keys(t, later: c.later), c) }
test("presses to the side are one jump, once they stop") { let (t, k, c) = keys(film)
    k.press(.right, 0); c.pass(300); k.press(.right, 0); c.pass(300); k.press(.left, 0); c.pass(700); same(t.did, ["aim 110000", "aim 120000", "aim 110000", "seek 110000", "aim -"])
}
test("a jump stays inside the film") { let (t, k, c) = keys(film, pos: 4_000)
    k.press(.left, 0); c.pass(700); same(t.did[0], "aim 0"); t.s.pos = 3_599_000; k.press(.right, 0); same(t.did.last!, "aim 3595000")
}
test("held down it goes faster") { let (t, k, _) = keys(film); for i in 0...6 { k.press(.right, i) }; same(t.did.last!, "aim 190000") }
test("OK lands a jump and back drops it") { let (t, k, c) = keys(film)
    k.press(.right, 0); k.press(.ok, 0); same(t.did, ["aim 110000", "seek 110000", "aim -"]); t.did = []; k.press(.right, 0); k.press(.back, 0); c.pass(2000); same(t.did, ["aim 110000", "aim -"])
}
test("the keys of a film") { let (t, k, _) = keys(film); k.press(.ok, 0); k.press(.up, 0); k.press(.down, 0); t.n = 3; k.press(.down, 0); k.press(.back, 0); same(t.did, ["toggle", "tracks", "poke", "episodes", "stop"]) }
test("the keys of a channel") { let (t, k, _) = keys(ch1); k.press(.ok, 0); k.press(.up, 0); k.press(.down, 0); k.press(.left, 0); k.press(.back, 0); same(t.did, ["poke", "surf 1", "surf -1", "poke", "stop"]) }

// What is remembered

test("the house survives a new start") { let m = Memory(); var h = House(m, now: { 5 })
    h.mine(["a", "b"], true); h.hide(1, ["G"], true); h.seen("c"); h.save("f", 90_000, 100_000_0); h.arrivedNow(["x"])
    h = House(m, now: { 9 }); same(h.fav, ["b", "a"]); same(h.recent, ["c"]); same(h.resume("f"), 90_000)
    let o = try JSONSerialization.jsonObject(with: Data(h.json.utf8)) as! [String: Any]
    same(o["arrived"] as! [String], ["x"]); same((o["hidden"] as! [[String: Any]])[0]["name"] as! String, "G"); same((o["places"] as! [[String: Any]]).count, 1)
}
test("the recent channels are the last fifty, each once") { let h = House(Memory(), now: { 1 }); for i in 0..<60 { h.seen("\(i)") }; h.seen("30"); same(h.recent.count, 50); same(h.recent[0], "30"); same(h.recent[1], "59")
    h.unseen(nil); same(h.recent, []) }
test("two thousand things fit on the list of the household, as on the other devices") { let h = House(Memory(), now: { 1 }); h.mine((0..<2100).map { "1:\($0):0:4:FilmA title of the usual length" }, true); same(h.fav.count, 2000); same(h.fav[0].hasPrefix("1:2099:"), true) }
test("off the row stays off until it is watched again") { let c = Clock(); let h = House(Memory(), now: { c.now }); h.save("f", 90_000, 1_000_000); h.off("f")
    let p = h.places; same(p.map(\.key).sorted(), ["-f", "f"]); same(p.first { $0.key == "-f" }!.at > p.first { $0.key == "f" }!.at, true); same(h.resume("f"), 90_000) }
test("what is remembered never outgrows what tvOS lets an app keep") { let m = Memory(); let c = Clock(); let h = House(m, now: { c.now })
    for i in 0..<4000 { c.now += 1; h.save(String(repeating: "k", count: 200) + "\(i)", 90_000, 1_000_000) }
    same(m.all.values.reduce(0) { $0 + $1.utf8.count } < 400_000, true); same(h.resume(String(repeating: "k", count: 200) + "3999"), 90_000)
    h.mine((0..<2000).map { String(repeating: "k", count: 300) + "\($0)" }, true); same(m.all.values.reduce(0) { $0 + $1.utf8.count } < 400_000, true); same(h.fav[0].hasSuffix("k1999"), true) }

// The list file

func lists() -> (ListFile, Memory, URL) { let d = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString); let m = Memory(); return (ListFile(d, m), m, d) }
func give(_ s: String) -> URL { let u = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString); try! Data(s.utf8).write(to: u); return u }
func m3u(_ n: Int, _ salt: String = "") -> String { "#EXTM3U\n" + (0..<n).map { "#EXTINF:-1,N\($0)\(salt)\nhttp://x/\($0)\n" }.joined() }
test("a good list is taken, and is still there after a new start") { let (f, m, d) = lists(); let s = m3u(10)
    same(f.take(give(s), announced: Int64(s.utf8.count)), .taken); same(f.count, 10); same(ListFile(d, m).current != nil, true) }
test("the same list again is no change") { let (f, _, _) = lists(); same(f.take(give(m3u(3)), announced: -1), .taken); same(f.take(give(m3u(3)), announced: -1), .same) }
test("what is no list, is empty or was cut does not replace the list") { let (f, _, _) = lists(); _ = f.take(give(m3u(3)), announced: -1)
    same(f.take(give("<html>no</html>"), announced: -1), .notAList); same(f.take(give("#EXTM3U\n"), announced: -1), .empty); same(f.take(give(m3u(9)), announced: 99_999), .cut)
    same(f.take(give(m3u(9) + "#EXTINF:-1,Last\nhtt"), announced: -1), .cut); same(f.count, 3) }
test("a much shorter list waits for a person's word") { let (f, _, _) = lists(); _ = f.take(give(m3u(100)), announced: -1); let s = m3u(40)
    same(f.take(give(s), announced: Int64(s.utf8.count)), .ask); same(f.count, 100); same(f.asked, 40); same(f.accept(), true); same(f.count, 40); same(f.asked, nil)
    same(f.take(give(m3u(38, "b")), announced: -1), .taken); same(f.take(give(m3u(30, "b")), announced: -1), .ask); f.discard(); same(f.count, 38) }
test("a file is judged where it came, but the list changes only where its readers are") { let (f, _, _) = lists(); var seen: [Int?] = []
    func home(_ change: () -> ListFile.Outcome) -> ListFile.Outcome { seen += [f.count, f.asked]; let o = change(); seen += [f.count, f.asked]; return o }
    same(f.take(give(m3u(100)), announced: -1, home: home), .taken); same(f.take(give(m3u(9)), announced: -1, home: home), .ask); same(f.take(give("no"), announced: -1, home: home), .notAList)
    // Each time once to look how long the list in use is, and once to change it.
    same(seen, [0, nil, 0, nil, 0, nil, 100, nil, 100, nil, 100, nil, 100, nil, 100, 9, 100, 9, 100, 9, 100, 9, 100, nil]) }
test("a list of nothing but addresses is one, and a last address that is cut is asked about") { let (f, _, _) = lists()
    same(f.take(give("http://x/1.ts\nhttp://x/2.ts\n"), announced: -1), .taken); same(f.count, 2)
    let s = (1...30).map { "#EXTINF:-1,N\($0)\nhttp://x/live/u/p/\($0).ts\n" }.joined()
    same(f.take(give(s + "#EXTINF:-1,Last\nhttp://x/li"), announced: -1), .ask) }
test("a list that tvOS threw away is missed") { let (f, m, d) = lists(); _ = f.take(give(m3u(5)), announced: -1); try FileManager.default.removeItem(at: f.current!); same(f.current == nil, true); same(ListFile(d, m).current == nil, true) }

test("an account leads to a list and a guide") {
    same(Core.account(["h:80", "ali", "p&s"])?.list, "http://h:80/get.php?username=ali&password=p%26s&type=m3u_plus&output=ts"); same(Core.account(["h:80", "ali", "p&s"])?.guide, "http://h:80/xmltv.php?username=ali&password=p%26s")
    same(Core.account(["", "ali", "x"]) == nil, true); same(Core.account(["h", "ali"]) == nil, true) }

// Renewal

final class Net { var asked: [String] = []; var done: ((String?) -> Void)?; var stopped = 0; func fetch(_ u: String, _ d: @escaping (String?) -> Void) -> () -> Void { asked.append(u); done = d; return { self.stopped += 1 } } }
func renewal(_ m: Memory = Memory(), _ v: Memory = Memory()) -> (Renewal, Net, Clock, Box) { let n = Net(), c = Clock(), b = Box(); return (Renewal(m, vault: v, now: { c.now }, playing: { b.playing }, missing: { b.missing }, fetch: n.fetch), n, c, b) }
final class Box { var playing = false, missing = false }
test("an address is fetched at once and again after a day") { let (r, n, c, _) = renewal()
    same(r.set("ftp://x", every: 24), false); same(r.set("  http://x/list?a=b|c ", every: 24), true); same(n.asked.count, 1); n.done!(nil)
    c.pass(23 * 3_600_000); r.beat(); same(n.asked.count, 1); c.pass(3_600_000); r.beat(); same(n.asked.count, 2) }
test("nothing is fetched while something plays; it is made up for") { let (r, n, _, b) = renewal(); b.playing = true; _ = r.set("http://x", every: 24); same(n.asked.count, 0); b.playing = false; r.beat(); same(n.asked.count, 1)
    b.playing = true; r.beat(); same(n.stopped, 1); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 2) }
test("a failure says why and is tried again after an hour") { let (r, n, c, _) = renewal(); _ = r.set("http://x", every: 24); n.done!("refused"); same(r.why, "refused"); r.beat(); same(n.asked.count, 1); c.pass(3_600_000); r.beat(); same(n.asked.count, 2) }
test("a list that tvOS threw away is fetched again, also when it is refreshed only by hand") { let (r, n, c, b) = renewal(); _ = r.set("http://x", every: 0); n.done!(nil); c.pass(100 * 3_600_000); r.beat(); same(n.asked.count, 1); b.missing = true; r.beat(); same(n.asked.count, 2) }
test("a list that tvOS threw away right after it came is fetched at once; after a failure it waits an hour like any other") { let (r, n, c, b) = renewal(); _ = r.set("http://x", every: 24); n.done!(nil)
    c.pass(60_000); b.missing = true; r.beat(); same(n.asked.count, 2); n.done!("refused"); for _ in 0..<11 { c.pass(300_000); r.beat() }; same(n.asked.count, 2); c.pass(300_000); r.beat(); same(n.asked.count, 3) }
test("without any list the first fetch and one from another address start at once, whatever failed before") { let m = Memory(), v = Memory(); let (r, n, c, b) = renewal(m, v); b.missing = true
    _ = r.set("http://x", every: 24); same(n.asked, ["http://x"]); n.done!("not_found"); r.beat(); same(n.asked.count, 1)
    let (q, k, _, o) = renewal(m, v); o.missing = true; q.beat(); same(k.asked, []) // a new start of the app is no reason either
    _ = r.set("http://y", every: 24); same(n.asked, ["http://x", "http://y"]); _ = r.set("http://z", every: 24); n.done!("refused"); same(n.asked.last!, "http://z")
    n.done!("refused"); c.pass(300_000); same(r.refresh(), true); same(n.asked.count, 4) } // a person asks
test("the address is only in the vault") { let m = Memory(), v = Memory(); let (r, n, _, _) = renewal(m, v); _ = r.set("http://secret.example/x", every: 12); n.done!("io"); same(m.all.values.contains { $0.contains("secret") }, false); same(v.all.values.contains { $0.contains("secret") }, true)
    r.forget(); same(r.hasUrl, false); same(v.all.values.contains { $0.contains("secret") }, false) }

// The list part in Blood

test("Blood reads the demo list, and gives titles, groups and addresses") {
    let u = URL(fileURLWithPath: CommandLine.arguments[1]); let c = Core(); same(c.read(u, house: House(Memory(), now: { 1 }).json), true)
    let films = c.ask(.groups, 1); same(films.isEmpty, false); let g = c.ask(.items, films[0]); same(g.isEmpty, false)
    let card = c.card(g[0])!; same(card.kind, .film); same(card.title.isEmpty, false); same(c.address(card.url)!.hasPrefix("http"), true); same(c.address(card.logo)!.hasPrefix("http"), true)
    same(c.card(9_999_999) == nil, true); same(c.ask(.search, 1, 0, card.title).contains(g[0]), true)
    let show = c.ask(.items, c.ask(.groups, 2)[0])[0]; same(c.ask(.episodes, show, UInt32(c.ask(.seasons, show)[0])).count > 1, true)
}
test("Blood knows what was begun and what is on the list") { let u = URL(fileURLWithPath: CommandLine.arguments[1]); let c = Core(), h = House(Memory(), now: { 1 }); _ = c.read(u, house: h.json)
    let f = c.ask(.items, c.ask(.groups, 1)[0])[0]; h.save(c.text(.key, f), 120_000, 600_000); h.mine([c.text(.listKey, f)], true); same(c.house(h.json), true)
    same(c.ask(.goingOn), [f]); same(c.ask(.mine), [f]); same(c.card(f)!.mine, true); same(c.card(f)!.pos, 120) }
test("a list of a hundred thousand is read in pieces") { let u = give(m3u(100_000)); let c = Core(); same(c.read(u, house: "{}"), true); same(c.ask(.count)[0], 100_000) }

// The programme guide

/// Two programmes, the first of which is on at `at`.
func xmltv(_ id: String, _ at: Int64) -> String {
    let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC"); f.dateFormat = "yyyyMMddHHmmss"
    func t(_ s: Int64) -> String { f.string(from: Date(timeIntervalSince1970: TimeInterval(s))) + " +0000" }
    return "<?xml version=\"1.0\"?><tv><channel id=\"\(id)\"><display-name>\(id)</display-name></channel>\n<programme start=\"\(t(at - 600))\" stop=\"\(t(at + 600))\" channel=\"\(id)\"><title>Haber</title></programme>\n<programme start=\"\(t(at + 600))\" stop=\"\(t(at + 1200))\" channel=\"\(id)\"><title>Dizi</title></programme></tv>\n"
}
func packed(_ f: URL) -> URL { let p = Process(); p.executableURL = URL(fileURLWithPath: "/usr/bin/gzip"); p.arguments = ["-k", f.path]; try! p.run(); p.waitUntilExit(); return f.appendingPathExtension("gz") }
let onAt: Int64 = 1_798_560_000
let channels = "#EXTM3U url-tvg=\"http://l/own.xml\"\n#EXTINF:-1 tvg-id=\"a.tr\" tvg-name=\"A\" group-title=\"TR\",A\nhttp://h/1\n#EXTINF:-1 tvg-name=\"B\" group-title=\"TR\",B\nhttp://h/2\n#EXTINF:-1 tvg-name=\"F (2020)\" group-title=\"FILM\",F (2020)\nhttp://h/movie/u/p/3.mkv\n"
func guideFile() -> GuideFile { GuideFile(give("").deletingLastPathComponent().appendingPathComponent("guide-\(UUID().uuidString)")) }
/// What a core says is on, with a guide and a list.
func shows(_ g: GuideFile, _ rec: UInt32, _ at: Int64 = onAt) -> OnAir? { let c = Core(); _ = c.read(give(channels), house: "{}"); if let f = g.current { same(c.guide(f), true) }; return c.onAir(c.text(.key, rec), at) }

test("a guide is taken plain and packed, and tells what is on") { let g = guideFile(), x = give(xmltv("a.tr", onAt))
    same(g.take([x], now: onAt), nil); let a = shows(g, 0)
    same(a?.title, "Haber"); same(a?.from, onAt - 600); same(a?.to, onAt + 600); same(a?.next, "Dizi"); same(a?.nextFrom, onAt + 600); same(a?.over(onAt + 599), false); same(a?.over(onAt + 600), true)
    let p = guideFile(); same(p.take([packed(x)], now: onAt), nil); same(shows(p, 0)?.title, "Haber") }
test("nothing is on for a film, for a channel without a programme and without a guide") { let g = guideFile(); same(shows(g, 0) == nil, true); _ = g.take([give(xmltv("a.tr", onAt))], now: onAt); same(shows(g, 1) == nil, true); same(shows(g, 2) == nil, true) }
test("a page and a cut guide leave the old one in use") { let g = guideFile(), x = xmltv("a.tr", onAt); _ = g.take([give(x)], now: onAt)
    same(g.take([give("<html></html>")], now: onAt), "not_a_guide"); same(g.take([give(String(x.prefix(200)))], now: onAt), "cut"); same(shows(g, 0)?.title, "Haber") }
test("a list names its own guides") { let c = Core(); _ = c.read(give(channels), house: "{}"); same(c.text(.guideUrls), "http://l/own.xml\n") }

/// Downloads that only copy files.
final class Shelf { var files: [String: URL] = [:]; var asked: [String] = []; var held: (() -> Void)?; var hold = false
    func one(_ a: String, _ to: URL, _ done: @escaping (String?) -> Void) -> () -> Void {
        asked.append(a); let run = { if let f = self.files[a] { try! FileManager.default.copyItem(at: f, to: to); done(nil) } else { done("not_found") } }
        if hold { held = run; return { self.held = nil; done("stopped") } }; run(); return {} } }
func fetching(_ g: GuideFile, _ s: Shelf) -> GuideFetch { GuideFetch(g, now: { onAt }, one: s.one, work: { $1($0()) }) }
test("of two addresses one may fail, and it is told") { let g = guideFile(), s = Shelf(); s.files = ["b": give(xmltv("a.tr", onAt))]; var why: String?? = nil
    _ = fetching(g, s).start("a\nb") { why = $0 }; same(why == .some(nil), true); same(s.asked, ["a", "b"]); same(g.partly, "not_found"); same(shows(g, 0)?.title, "Haber")
    _ = fetching(g, s).start("a\nc") { why = $0 }; same(why, "not_found"); same(shows(g, 0)?.title, "Haber") }
test("a stopped guide asks for nothing more") { let g = guideFile(), s = Shelf(); s.hold = true; var why: String?; let stop = fetching(g, s).start("a\nb") { why = $0 }; stop(); same(why, "stopped"); same(s.asked, ["a"]); same(g.current == nil, true) }

func guiding(_ m: Memory = Memory(), _ v: Memory = Memory(), own: @escaping () -> String = { "" }, wait: @escaping () -> Bool = { false }) -> (Renewal, Net, Clock, Box) { let n = Net(), c = Clock(), b = Box()
    return (Renewal(m, vault: v, name: "guide-", now: { c.now }, playing: { b.playing }, missing: { false }, good: GuideFile.good, own: own, wait: wait, insist: false, fetch: n.fetch), n, c, b) }
test("the guide is fetched once a day, not within an hour of a failure, and not while something plays") { let (r, n, c, b) = guiding()
    same(r.set("http://a\nhttp://b", every: 24), true); same(n.asked, ["http://a\nhttp://b"]); n.done!(nil); c.pass(24 * 3_600_000 - 1); r.beat(); same(n.asked.count, 1); c.pass(1); r.beat(); same(n.asked.count, 2)
    n.done!("io"); r.beat(); same(n.asked.count, 2); c.pass(3_600_000); b.playing = true; r.beat(); same(n.asked.count, 2); b.playing = false; r.beat(); same(n.asked.count, 3) }
test("addresses as they are typed") { same(GuideFile.addresses(" http://a  https://b\n"), "http://a\nhttps://b"); for bad in ["", " ", "a", "http://a b", (1...5).map { "http://\($0)" }.joined(separator: " ")] { same(GuideFile.addresses(bad), nil) } }
test("the list's own guide goes before entered ones and is fetched when it is new") { var own = ""; let m = Memory(), v = Memory(); let (r, n, _, _) = guiding(m, v, own: { own }); _ = r.set("http://a", every: 24); n.done!(nil)
    own = "http://l/secret"; r.beat(); same(n.asked.last, own); n.done!(nil); r.beat(); same(n.asked.count, 2); let (r2, n2, _, _) = guiding(m, v, own: { own }); r2.beat(); same(n2.asked.count, 0)
    same(m.all.values.contains { $0.contains("secret") }, false); own = ""; _ = r.refresh(); same(n.asked.last, "http://a") }
test("a guide stopped for the picture waits an hour, and is asked for once") { let (r, n, c, b) = guiding(Memory(), Memory()); _ = r.set("http://a", every: 24); _ = r.refresh(); same(n.asked.count, 1)
    b.playing = true; r.beat(); same(n.stopped, 1); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); same(r.why, "")
    c.pass(3_600_000); r.beat(); same(n.asked.count, 2); b.playing = true; n.done!("io"); b.playing = false; r.beat(); same(n.asked.count, 2); same(r.why, "io") }
test("a guide stopped for the picture waits an hour also when there is none yet") { let m = Memory(), v = Memory(); let c = Clock(), b = Box(); b.missing = true; let n = Net()
    let r = Renewal(m, vault: v, name: "guide-", now: { c.now }, playing: { b.playing }, missing: { b.missing }, good: GuideFile.good, own: { "" }, wait: { false }, insist: false, fetch: n.fetch)
    _ = r.set("http://a", every: 24); same(n.asked.count, 1); b.playing = true; r.beat(); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); c.pass(3_600_000); r.beat(); same(n.asked.count, 2) }
test("the guide waits for the list, and does not touch its address") { var busy = true; let m = Memory(), v = Memory(); let (l, _, _, _) = renewal(m, v); _ = l.set("http://list", every: 24); let (r, n, _, _) = guiding(m, v, wait: { busy })
    same(r.hasUrl, false); _ = r.set("http://a", every: 24); same(n.asked.count, 0); busy = false; r.beat(); same(n.asked.count, 1); r.forget(); let (l2, _, _, _) = renewal(m, v); same(l2.hasUrl, true) }

print("\(ran) tests, \(failed) failures"); exit(failed == 0 ? 0 : 1)
