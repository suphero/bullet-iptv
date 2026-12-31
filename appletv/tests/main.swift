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

// Whether anybody still watches

let hours3 = 3 * 3_600_000
/// Something plays, and a person began it just now.
func plays(_ all: [Item]) -> Rig { let r = Rig(); r.session.here(); r.session.watch(all, 0); r.say(.playing, 60_000); return r }
test("after three hours without a key the TV asks, and stops two minutes later") { let r = plays([ch1])
    r.clock.pass(hours3 - 1_000); same(r.session.asking, false); r.clock.pass(2_000); same(r.session.asking, true); same(r.session.status.phase, .playing)
    r.clock.pass(117_000); same(r.player.did.last!, "open c1 0"); r.clock.pass(2_000); same(r.player.did.last!, "close"); same(r.session.asking, false); same(r.session.status.item == nil, true)
}
test("a key answers, and the hours begin anew") { let r = plays([ch1])
    r.clock.pass(hours3 + 60_000); r.session.here(); same(r.session.asking, false)
    r.clock.pass(hours3 - 1_000); same(r.session.asking, false); same(r.player.did, ["open c1 0"]); r.clock.pass(2_000); same(r.session.asking, true)
}
test("the picture is told when the question comes and goes") { let r = plays([ch1]); var shown: [Bool] = []; r.session.onState = { shown.append(r.session.asking) }
    r.clock.pass(hours3); same(shown.last, true); r.session.here(); same(shown.last, false); let n = shown.count; r.session.here(); same(shown.count, n)
}
test("episodes that follow by themselves are no answer") { let r = plays([ep1, ep2])
    r.clock.pass(hours3 - 60_000); r.say(.ended, 3_600_000); r.clock.pass(11_000); same(r.player.did.last!, "open e2 0"); r.say(.playing, 0); r.clock.pass(50_000); same(r.session.asking, true)
}
test("the gap before the next episode is asked about too") { let r = plays([ep1, ep2])
    r.clock.pass(hours3 - 5_000); r.say(.ended, 3_600_000); r.clock.pass(6_000); same(r.session.asking, true); r.clock.pass(121_000); same(r.session.status.item == nil, true)
}
test("nothing is asked when nothing plays, nor of what has ended") { let r = plays([ch1])
    r.session.stop(); r.clock.pass(2 * hours3); same(r.session.asking, false); same(r.player.did, ["open c1 0", "close"])
    let q = plays([film]); q.clock.pass(hours3 - 60_000); q.say(.ended, 3_600_000); q.clock.pass(62_000 + 120_000); same(q.session.asking, false)
}
test("leaving ends the question") { let r = plays([ch1]); r.clock.pass(hours3 + 1_000); r.session.stop(); same(r.session.asking, false); let n = r.player.did.count; r.clock.pass(hours3); same(r.player.did.count, n) }
test("a film stopped that way keeps its place") { let r = plays([film]); r.say(.playing, 700_000); r.clock.pass(hours3 + 121_000); same(r.session.status.item == nil, true); same(r.house.resume("f"), 700_000) }
test("the hours can be chosen, and asking turned off") { let r = plays([ch1]); var kept: [Int] = []; r.session.onAlone = { kept.append($0) }
    r.session.leave(1); same(r.session.alone, 1); same(kept, [1]); r.clock.pass(3_599_000); same(r.session.asking, false); r.clock.pass(2_000); same(r.session.asking, true)
    r.session.leave(0); same(r.session.asking, false); r.clock.pass(24 * 3_600_000); r.session.here(); r.clock.pass(24 * 3_600_000); same(r.session.asking, false); same(r.player.did, ["open c1 0"])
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
test("the order of episodes is kept like a place, and never dropped for room") { let c = Clock(), m = Memory(); let h = House(m, now: { c.now }); h.order(true); h.order(false); h.order(true)
    same(h.places.map(\.key), ["-order"]); same(h.places[0].pos, 1); same(h.places[0].at >= c.now + 2, true)
    for i in 0..<6000 { h.save("a rather long name of a film to fill the room \(i)", 90_000, 1_000_000) }; same(h.places.count < 6000, true); same(House(m, now: { 9 }).places.contains { $0.key == "-order" && $0.pos == 1 }, true) }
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

test("the covers of an account go behind its list, and the last ones stay when it does not answer") { let (f, m, d) = lists(); let s = m3u(10)
    func fetch(_ f: ListFile, _ s: String, _ answer: String) -> ListFile.Outcome { f.take(give(s), announced: Int64(s.utf8.count), covers: { Data(answer.utf8) }) }
    func now(_ f: ListFile) -> String { (try? String(contentsOf: f.current!, encoding: .utf8)) ?? "" }
    let answer = #"[{"name":"Dizi","cover":"http:\/\/p\/1.jpg"}]"#, line = "#X-SERIES-COVER:http://p/1.jpg Dizi\n"
    same(fetch(f, s, ""), .taken); same(now(f), s); same(fetch(f, s, answer), .taken); same(now(f), s + line); same(f.count, 10)
    same(fetch(f, s, answer), .same); same(fetch(f, s, "<html>"), .same)
    let g = ListFile(d, m); same(g.current != nil, true); same(fetch(g, m3u(11), ""), .taken); same(now(g), m3u(11) + line)
    let open = String(m3u(12).dropLast()); same(fetch(g, open, answer), .taken); same(now(g), open) }
test("a refused list asks for no covers") { let (f, _, _) = lists(); var asked = 0
    same(f.take(give("<html>"), announced: -1, covers: { asked += 1; return Data() }), .notAList); same(f.take(give(m3u(3)), announced: 999, covers: { asked += 1; return Data() }), .cut); same(asked, 0) }
test("a series is shown with its cover, an episode with its own picture") {
    same(Core.coversUrl("http://h/get.php?username=a&password=b"), "http://h/player_api.php?username=a&password=b&action=get_series"); same(Core.coversUrl("http://h/list.m3u"), "")
    let c = Core(); _ = c.read(give("#EXTM3U\n#EXTINF:-1 tvg-logo=\"http://p/still.jpg\",Dizi S01E01\nhttp://h/series/u/p/1.mkv\n#EXTINF:-1 tvg-logo=\"http://p/film.jpg\",Film\nhttp://h/movie/u/p/2.mkv\n#X-SERIES-COVER:http://p/1.jpg Dizi\n"), house: "")
    let t = c.tile(c.card(0)!), u = c.tile(c.card(1)!); same(t.logo, "http://p/still.jpg"); same(t.poster, "http://p/1.jpg"); same(u.poster, "http://p/film.jpg") }
test("an account can be asked when it ends") {
    same(Core.endsUrl("http://h/get.php?username=a&password=b&type=m3u_plus"), "http://h/player_api.php?username=a&password=b"); same(Core.endsUrl("http://h/list.m3u"), "")
    func ends(_ t: String) -> String { let r = Core.endsIn(Data(t.utf8)); return r.why ?? "\(r.at)" }
    same(ends(#"{"user_info":{"auth":1,"exp_date":"1830000000"}}"#), "1830000000"); same(ends(#"{"user_info":{"auth":1,"exp_date":null}}"#), "0"); same(ends(#"{"user_info":{"auth":0}}"#), "refused"); same(ends("<html>"), "odd"); same(ends(""), "odd") }
test("an account leads to a list and a guide") {
    same(Core.account(["h:80", "ali", "p&s"])?.list, "http://h:80/get.php?username=ali&password=p%26s&type=m3u_plus&output=ts"); same(Core.account(["h:80", "ali", "p&s"])?.guide, "http://h:80/xmltv.php?username=ali&password=p%26s")
    same(Core.account(["", "ali", "x"]) == nil, true); same(Core.account(["h", "ali"]) == nil, true) }

// Expiry

final class Ends { var url = "http://h/get.php?username=a&password=secret", t: Int64 = 1_000_000_000, playing = false, wait = false, asked: [String] = [], done: ((String?, Int64) -> Void)?, stopped = 0
    func make(_ m: Memory) -> Expiry { Expiry(m, url: { self.url }, now: { self.t }, playing: { self.playing }, wait: { self.wait }, to: { $0.contains("get.php") ? "ask " + $0 : "" }) { u, d in self.asked.append(u); self.done = d; return { self.stopped += 1 } } }
    func answer(_ why: String?, _ at: Int64 = 0) { let d = done!; done = nil; d(why, at) } }
test("only a person asks when the subscription ends, once a minute") {
    let m = Memory(), x = Ends(), e = x.make(m); same(e.account, true); e.beat(); same(x.asked.count, 0)
    same(e.ask(), nil); same(e.busy, true); same(e.ask(), nil); same(x.asked.count, 1); x.answer(nil, 1_830_000_000); same(e.known, true); same(e.at, 1_830_000_000); same(e.ask(), "soon")
    x.t += 59_999; same(x.make(m).ask(), "soon"); same(x.make(m).known, true); x.t += 1; same(e.ask(), nil); x.answer("refused"); same(e.why, "refused"); same(e.at, 1_830_000_000); same(e.ask(), "soon") }
test("nobody is asked while something plays or is fetched") {
    let x = Ends(), e = x.make(Memory()); x.playing = true; same(e.ask(), "playing"); x.playing = false; x.wait = true; same(e.ask(), "busy"); x.wait = false
    _ = e.ask(); x.playing = true; e.beat(); same(x.stopped, 1); x.answer("stopped"); same(e.why, ""); x.playing = false; same(e.ask(), nil) }
test("another address knows no end yet, and only an account has one") {
    let m = Memory(), x = Ends(), e = x.make(m); _ = e.ask(); x.url = "http://h/get.php?username=b&password=c"; x.answer(nil, 7); same(e.account, true); same(e.known, false)
    x.url = "http://h/list.m3u"; same(e.account, false); same(e.ask(), "none"); same(m.read("ends").contains("password"), false) }

// Renewal

final class Net { var asked: [String] = []; var done: ((String?) -> Void)?; var stopped = 0; func fetch(_ u: String, _ d: @escaping (String?) -> Void) -> () -> Void { asked.append(u); done = d; return { self.stopped += 1 } } }
func renewal(_ m: Memory = Memory(), _ v: Memory = Memory()) -> (Renewal, Net, Clock, Box) { let n = Net(), c = Clock(), b = Box(); return (Renewal(m, vault: v, now: { c.now }, playing: { b.playing }, missing: { b.missing }, fetch: n.fetch), n, c, b) }
final class Box { var playing = false, missing = false }
test("an address is fetched at once and again after a day") { let (r, n, c, _) = renewal()
    same(r.set("ftp://x", every: 24), false); same(r.set("  http://x/list?a=b|c ", every: 24), true); same(n.asked.count, 1); n.done!(nil)
    c.pass(23 * 3_600_000); r.beat(); same(n.asked.count, 1); c.pass(3_600_000); r.beat(); same(n.asked.count, 2) }
test("nothing is fetched while something plays; a new address is right afterwards") { let (r, n, _, b) = renewal(); b.playing = true; _ = r.set("http://x", every: 24); same(n.asked.count, 0); b.playing = false; r.beat(); same(n.asked.count, 1)
    b.playing = true; r.beat(); n.done!("stopped"); _ = r.set("http://y", every: 24); same(n.asked.count, 1); b.playing = false; r.beat(); same(n.asked, ["http://x", "http://y"]) }
test("a list stopped for a stream waits the usual hour, unless a person asks") { let (r, n, c, b) = renewal(); _ = r.set("http://x", every: 24); b.playing = true; r.beat(); same(n.stopped, 1); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); same(r.why, "")
    c.pass(3_600_000 - 1); r.beat(); same(n.asked.count, 1); c.pass(1); r.beat(); same(n.asked.count, 2); b.playing = true; r.beat(); n.done!("stopped"); b.playing = false; same(r.refresh(), true); same(n.asked.count, 3); same(r.refresh(), true); n.done!(nil); r.beat(); same(n.asked.count, 3) }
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
    return (Renewal(m, vault: v, name: "guide-", now: { c.now }, playing: { b.playing }, missing: { false }, good: GuideFile.good, own: own, wait: wait, fetch: n.fetch), n, c, b) }
test("the guide is fetched once a day, not within an hour of a failure, and not while something plays") { let (r, n, c, b) = guiding()
    same(r.set("http://a\nhttp://b", every: 24), true); same(n.asked, ["http://a\nhttp://b"]); n.done!(nil); c.pass(24 * 3_600_000 - 1); r.beat(); same(n.asked.count, 1); c.pass(1); r.beat(); same(n.asked.count, 2)
    n.done!("io"); r.beat(); same(n.asked.count, 2); c.pass(3_600_000); b.playing = true; r.beat(); same(n.asked.count, 2); b.playing = false; r.beat(); same(n.asked.count, 3) }
test("a guide that did not change is not fetched again") { let g = guideFile(), s = Shelf(); var t = onAt, tag = "1", looked = 0, why: String?
    let f = GuideFetch(g, now: { t }, one: s.one, mark: { tag }, look: { looked += 1; $1(tag); return {} }, work: { $1($0()) })
    func go(_ a: String, look: Bool) -> [String] { s.files = ["a": give(xmltv("a.tr", t)), "b": give(xmltv("b.tr", t))]; s.asked = []; why = "?"; _ = f.start(a, look: look) { why = $0 }; return s.asked }
    same(go("a\nb", look: false), ["a", "b"]); same(looked, 0); t += 6 * 3600; same(go("a\nb", look: true), []); same(why, nil); same(looked, 2)
    same(go("a", look: true), ["a"]); tag = "2"; same(go("a", look: true), ["a"]); same(why, nil); same(go("a", look: true), []); t += 86_400; same(go("a", look: true), ["a"]); same(go("a", look: false), ["a"])
    tag = ""; same(go("a", look: false), ["a"]); same(go("a", look: true), []); same(why, "early"); g.clear(); same(go("a", look: true), ["a"]) }
test("every six hours the guide is looked at, not that of the list, and a stopped look is no reason to fetch it") { let n = Net(), l = Net(), c = Clock(), b = Box(), h = 3_600_000; var own = ""
    let r = Renewal(Memory(), vault: Memory(), name: "guide-", now: { c.now }, playing: { b.playing }, missing: { false }, good: GuideFile.good, own: { own }, look: l.fetch, fetch: n.fetch)
    _ = r.set("http://a", every: 24); n.done!(nil); c.pass(6 * h - 1); r.beat(); same(l.asked.count, 0); c.pass(1); r.beat(); same(l.asked, ["http://a"]); l.done!(nil); same(r.last, c.now)
    let then = r.last; c.pass(6 * h); r.beat(); l.done!("early"); same(r.last, then); same(r.why, ""); r.beat(); same(l.asked.count, 2)
    c.pass(h); r.beat(); same(l.asked.count, 3); b.playing = true; l.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); c.pass(h); r.beat(); same(l.asked.count, 4); same(n.asked.count, 1); l.done!(nil)
    own = "http://l"; r.beat(); n.done!(nil); c.pass(23 * h); r.beat(); same(l.asked.count, 4); same(n.asked.count, 2) }
test("addresses as they are typed") { same(GuideFile.addresses(" http://a  https://b\n"), "http://a\nhttps://b"); for bad in ["", " ", "a", "http://a b", (1...5).map { "http://\($0)" }.joined(separator: " ")] { same(GuideFile.addresses(bad), nil) } }
test("the list's own guide goes before entered ones and is fetched when it is new") { var own = ""; let m = Memory(), v = Memory(); let (r, n, _, _) = guiding(m, v, own: { own }); _ = r.set("http://a", every: 24); n.done!(nil)
    own = "http://l/secret"; r.beat(); same(n.asked.last, own); n.done!(nil); r.beat(); same(n.asked.count, 2); let (r2, n2, _, _) = guiding(m, v, own: { own }); r2.beat(); same(n2.asked.count, 0)
    same(m.all.values.contains { $0.contains("secret") }, false); own = ""; _ = r.refresh(); same(n.asked.last, "http://a") }
test("a guide stopped for the picture waits an hour, and is asked for once") { let (r, n, c, b) = guiding(Memory(), Memory()); _ = r.set("http://a", every: 24); _ = r.refresh(); same(n.asked.count, 1)
    b.playing = true; r.beat(); same(n.stopped, 1); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); same(r.why, "")
    c.pass(3_600_000); r.beat(); same(n.asked.count, 2); b.playing = true; n.done!("io"); b.playing = false; r.beat(); same(n.asked.count, 2); same(r.why, "io") }
test("a guide stopped for the picture waits an hour also when there is none yet") { let m = Memory(), v = Memory(); let c = Clock(), b = Box(); b.missing = true; let n = Net()
    let r = Renewal(m, vault: v, name: "guide-", now: { c.now }, playing: { b.playing }, missing: { b.missing }, good: GuideFile.good, own: { "" }, wait: { false }, fetch: n.fetch)
    _ = r.set("http://a", every: 24); same(n.asked.count, 1); b.playing = true; r.beat(); n.done!("stopped"); b.playing = false; r.beat(); same(n.asked.count, 1); c.pass(3_600_000); r.beat(); same(n.asked.count, 2) }
test("the guide waits for the list, and does not touch its address") { var busy = true; let m = Memory(), v = Memory(); let (l, _, _, _) = renewal(m, v); _ = l.set("http://list", every: 24); let (r, n, _, _) = guiding(m, v, wait: { busy })
    same(r.hasUrl, false); _ = r.set("http://a", every: 24); same(n.asked.count, 0); busy = false; r.beat(); same(n.asked.count, 1); r.forget(); let (l2, _, _, _) = renewal(m, v); same(l2.hasUrl, true) }

// A list packed with gzip

func size(_ f: URL) -> Int64 { Int64((try! Data(contentsOf: f)).count) }
func cut(_ f: URL, _ n: Int) -> URL { let u = give(""); try! Data(contentsOf: f).prefix(n).write(to: u); return u }
test("a packed list is kept unpacked") { let (f, _, _) = lists(); let s = m3u(3000), p = packed(give(s)); same(f.take(cut(p, .max), announced: size(p)), .taken); same(try String(contentsOf: f.current!, encoding: .utf8), s); same(f.count, 3000)
    same(f.take(give(s), announced: Int64(s.utf8.count)), .same); same(f.take(cut(p, .max), announced: -1), .same) }
test("a packed list that ends too early changes nothing") { let (f, _, d) = lists(); _ = f.take(give(m3u(10)), announced: -1); let p = packed(give(m3u(3000))), all = size(p)
    for n in [12, 500, Int(all) - 9, Int(all) - 1] { for told in [Int64(n), all, -1] { same(f.take(cut(p, n), announced: told), .cut) } }
    same(f.take(cut(p, .max), announced: all + 1), .cut); same(f.count, 10); same(try FileManager.default.contentsOfDirectory(atPath: d.path).count, 1) }
test("a packed list may not grow past the roof") { let (f, _, _) = lists(); let u = give(""); let h = try FileHandle(forWritingTo: u); let mb = Data(count: 1 << 20); for _ in 0...100 { h.write(mb) }; try h.close(); let p = packed(u); same(f.take(p, announced: size(p)), .tooBig) }

// The guide by time

let eight: Int64 = 1_800_000_000 - 1_800_000_000 % 86_400 + 20 * 3600
func slot(_ from: Int64, _ to: Int64, _ t: String = "") -> Slot { Slot(from: eight + from * 60, to: eight + to * 60, title: t) }
/// 20:00 news 20:30 film 23:00 late 23:45; the second channel is unknown; the third has a hole; the fourth is not there yet.
let evening = [[slot(0, 30, "news"), slot(30, 180, "film"), slot(180, 225, "late")], [], [slot(-20, 40, "a"), slot(60, 90, "b"), slot(90, 100, "c")]]
func hours(_ min: Int64 = 10, n: Int = 4) -> Hours { let now = eight + min * 60, b = now - now % 1800; return Hours(n, now: now) { $0 < 3 ? Hours.tiled(evening[$0], b, b + Hours.ahead) : nil } }
extension Hours { var on: String { cell().title }; var off: Int64 { (left - eight) / 60 }; func go(_ k: Keys.Key...) { for x in k { _ = press(x) } } }
test("the guide begins at what is on now") { let h = hours(); same(h.on, "news"); same(h.live, true); same(h.off, 0); same(hours(29).off, 0); same(hours(31).off, 30) }
test("right goes to the next programme and follows a long one first; left comes back to now") { let h = hours(); h.go(.right); same(h.on, "film"); same(h.live, false); h.go(.right); same(h.on, "film"); same(h.off, 60); h.go(.right); same(h.on, "late"); same(h.off, 120)
    h.go(.left); same(h.on, "film"); same(h.off, 120); h.go(.left, .left); same(h.off, 0); same(h.on, "film"); same(h.press(.left), true); same(h.on, "news"); same(h.press(.left), false) }
test("up and down stay in the column, and a hole can be stood on") { let h = hours(); h.go(.right, .down); same(h.on, ""); h.go(.down); same(h.on, "a"); h.go(.right); same(h.cell(), slot(40, 60)); h.go(.right); same(h.on, "b"); h.go(.up, .up); same(h.on, "film"); same(h.press(.up), false) }
test("a channel nobody knows anything about can be played and leafed through") { let h = hours(); h.go(.down); same(h.live, true); for _ in 0..<100 { h.go(.right) }; same(h.left, h.end - Hours.span); for _ in 0..<100 { h.go(.left) }; same(h.off, 0); same(h.at, h.now) }
test("the arrows never leave the window") { let h = hours(); var r: UInt64 = 1; let all: [Keys.Key] = [.up, .down, .left, .right]; var bad = 0
    for i in 0..<20_000 { r = r &* 6364136223846793005 &+ 1442695040888963407; h.go(all[Int(r >> 62)]); if i % 2000 == 0 { h.tick(h.now + 60) }; let c = h.cell(); if !(h.left..<h.left + Hours.span ~= h.at) || h.at < h.now || !(c.from..<c.to ~= h.at) { bad += 1 } }; same(bad, 0) }
test("time goes on while the guide is open") { let h = hours(); h.tick(eight + 31 * 60); same(h.on, "film"); same(h.off, 30); same(h.press(.left), false); same(hours(n: 0).press(.down), false) }
test("a day has no holes and no overlaps") { func of(_ a: Slot...) -> [Slot] { Hours.tiled(a, eight, eight + 6000) }
    same(of(), [slot(0, 100)]); same(of(slot(-5, 10, "a")), [slot(-5, 10, "a"), slot(10, 100)]); same(of(slot(5, 10, "a"), slot(8, 20, "b")), [slot(0, 5), slot(5, 10, "a"), slot(10, 20, "b"), slot(20, 100)]); same(of(slot(0, 50, "a"), slot(10, 20, "x"), slot(50, 120, "b")), [slot(0, 50, "a"), slot(50, 120, "b")]) }
test("the core tells a channel's day, what is on is about, and its number") { let c = Core(), g = guideFile(); _ = c.read(give("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" tvg-chno=\"7\" group-title=\"TR\",A\nhttp://h/1\n#EXTINF:-1 group-title=\"TR\",B\nhttp://h/2\n"), house: "{}")
    let x = xmltv("a", onAt).replacingOccurrences(of: "<title>Haber</title>", with: "<title>Haber</title><desc>Neler\noldu</desc>"); same(g.take([give(x)], now: onAt), nil); same(c.guide(g.current!), true)
    same(c.onAir(c.text(.key, 0), onAt)?.about, "Neler oldu"); same(c.day(0, onAt, onAt + Hours.ahead).map(\.title), ["Haber", "Dizi"]); same(c.day(0, onAt, onAt + Hours.ahead)[0], Slot(from: onAt - 600, to: onAt + 600, title: "Haber", about: "Neler oldu")); same(c.day(1, onAt, onAt + Hours.ahead), [])
    same(c.card(0)?.label, "7  A"); same(c.card(1)?.label, "B") }

// What is over

/// 16:00 match 18:00 talk 19:30 news 20:30 film 23:00. The first keeps a week, the second the same and may not be there yet, the third nothing, the fourth is known since 19:00 only.
let old = [slot(-240, -120, "match"), slot(-120, -30, "talk"), slot(-30, 30, "news"), slot(30, 180, "film")]
var there = true
func past(_ min: Int64 = 10) -> Hours { let now = eight + min * 60, b = now - now % 1800, e = b + Hours.ahead
    return Hours(4, now: now, days: { $0 == 2 ? 0 : 7 }) { r in r == 1 && !there ? nil : r == 2 ? Hours.tiled(old, b, e) : Hours.tiled(r == 3 ? [slot(-60, -30, "talk")] + old[2...] : old, b, e, days: 7) } }
test("left of now is what can be played again") { let h = past(); same(h.on, "news"); same(h.live, true); same(h.again(0, h.cell()), false); h.go(.left); same(h.off, -60); same(h.live, true); h.go(.left); same(h.on, "talk"); same(h.live, false); same(h.again(0, h.cell()), true)
    for _ in 0..<9 { h.go(.left) }; same(h.on, "match"); same(h.press(.left), false); same(h.at, eight - 240 * 60); for _ in 0..<9 where !h.live { h.go(.right) }; same(h.on, "news"); same(h.at, h.now); h.go(.right); same(h.on, "film"); same(h.again(0, h.cell()), false) }
test("a channel that keeps nothing begins at now") { let h = past(); h.go(.down, .down); same(h.on, "news"); same(h.press(.left), false); same(h.off, 0); same(h.again(2, old[0]), false)
    let g = past(); for _ in 0..<9 { g.go(.left) }; g.go(.down); same(g.on, "match"); g.go(.down); same(g.on, "news"); same(g.at, g.now); same(g.off, 0) }
test("the guide may know less of the past, or nothing") { let h = past(); h.go(.down, .down, .down); for _ in 0..<9 { h.go(.left) }; same(h.on, "talk"); same(h.at, eight - 3600); same(Hours.tiled([], eight, eight + 6000, days: 7), [slot(0, 100)]) }
test("a channel that is not there yet keeps the column") { there = false; let h = past(); for _ in 0..<9 { h.go(.left) }; let at = h.at; h.go(.down); same(h.at, at); same(h.live, false); there = true; h.settle(); same(h.on, "match"); same(h.at, at) }
test("no further back than a day and than the channel keeps") { let long = (0..<60).map { slot(-60 * (60 - $0), -60 * (59 - $0), "p\($0)") }
    for days in [3, 1] { let h = Hours(1, now: eight + 600, days: { _ in days }) { _ in Hours.tiled(long, eight, eight + Hours.ahead, days: days) }; for _ in 0..<200 { h.go(.left) }; same(h.at, h.now - Hours.day); same(h.again(0, h.cell()), days == 3); h.go(.right); same(h.again(0, h.cell()), true) } }
test("what ends while the guide is open can be played again") { let h = past(), c = h.cell(); h.tick(eight + 31 * 60); same(h.on, "film"); h.go(.left); same(h.on, "news"); same(h.again(0, c), true); for _ in 0..<9 { h.go(.left) }; let at = h.at; h.tick(eight + 32 * 60); same(h.at, at) }
test("the arrows never leave the window with a past") { let h = past(); var r: UInt64 = 1; let all: [Keys.Key] = [.up, .down, .left, .right]; var bad = 0
    for i in 0..<20_000 { r = r &* 6364136223846793005 &+ 1442695040888963407; h.go(r >> 59 == 0 ? .left : all[Int(r >> 62)]); if i % 2000 == 0 { h.tick(h.now + 60) }; let c = h.cell(); if !(h.left..<h.left + Hours.span ~= h.at) || h.at < h.now - Hours.day || h.row == 2 && h.at < h.now || !(c.from..<c.to ~= h.at) { bad += 1 } }; same(bad, 0) }
let keeping = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" catchup=\"shift\" catchup-days=\"2\",A\nhttp://h/1|User-Agent=Me\n#EXTINF:-1 tvg-id=\"b\",B\nhttp://h/2\n"
test("the past is kept only when it is asked for") { let c = Core(); _ = c.read(give(keeping), house: "{}"); same(c.keepsPast, true); same(c.card(0)?.days, 2); same(c.card(1)?.days, 0); let d = Core(); _ = d.read(give(channels), house: "{}"); same(d.keepsPast, false)
    for (keep, titles) in [(Int64(0), ["Dizi"]), (Hours.day, ["Haber", "Dizi"])] { let g = guideFile(); same(g.take([give(xmltv("a", onAt))], now: onAt + 900, past: keep), nil); same(c.guide(g.current!), true); same(c.day(0, onAt - Hours.day, onAt + 1000).map(\.title), titles) }
    let g = guideFile(), s = Shelf(); s.files = ["http://a": give(xmltv("a", onAt))]; var why: String? = "?"; _ = GuideFetch(g, now: { onAt + 900 }, past: { Hours.day }, one: s.one, work: { $1($0()) }).start("http://a") { why = $0 }; same(why, nil); same(c.guide(g.current!), true); same(c.day(0, onAt - Hours.day, onAt).count, 1) }
test("a programme that is over plays as a film of its own") { let c = Core(); _ = c.read(give(keeping), house: "{}"); let s = Slot(from: onAt - 7200, to: onAt - 3600, title: "Maç")
    same(c.again(0, s, now: onAt, east: 180), Item(key: "past:\(onAt - 7200)-\(onAt - 3600):" + c.text(.key, 0), title: "Maç", sub: "A", url: "http://h/1?utc=\(onAt - 7200)&lutc=\(onAt)|User-Agent=Me", live: false))
    same(c.again(0, Slot(from: onAt - 3 * Hours.day, to: onAt - 2 * Hours.day, title: "x"), now: onAt, east: 180), nil); same(c.again(1, s, now: onAt, east: 180), nil); same(c.again(9, s, now: onAt, east: 180), nil); same(c.onAir("past:1-2:" + c.text(.key, 0), onAt) == nil, true) }

// The PIN

func locked(_ m: Memory, _ c: Clock) -> Lock { Lock(m, now: { c.now }) }
test("the PIN opens, also after a restart, and is not kept as it is") { let m = Memory(), c = Clock(), l = locked(m, c); same(l.on, false); l.set("4071"); same(m.read("pin").contains("4071"), false); let one = m.read("pin"); for x in [l, locked(m, c)] { same(x.on, true); same(x.open("4071"), true); same(x.open("4072"), false); same(x.open(""), false) }; l.set("4071"); same(m.read("pin") == one, false) }
test("five wrong tries cost a minute, also across a restart") { let m = Memory(), c = Clock(); locked(m, c).set("4071"); for _ in 0..<4 { _ = locked(m, c).open("0") }; same(locked(m, c).waits(), 0); _ = locked(m, c).open("0"); same(locked(m, c).waits(), 60); same(locked(m, c).open("4071"), false)
    c.pass(59_001); same(locked(m, c).waits(), 1); c.pass(999); same(locked(m, c).open("4071"), true); for _ in 0..<5 { _ = locked(m, c).open("0") }; c.now = 5_000; same(locked(m, c).waits(), 60); c.pass(60_000); same(locked(m, c).open("4071"), true) }
test("the PIN is asked for once for each page, and guards itself") { let m = Memory(), c = Clock(), l = locked(m, c); var asked: [(String) -> String?] = [], done = 0; let g = Gate(l, say: { $0 }) { _, _, _, take in asked.append(take) }
    g.through { done += 1 }; same(done, 1); g.choose { done += 1 }; same(asked.removeFirst()("4071"), nil); same(asked.removeFirst()("4072"), nil); same(l.on, false); same(asked.removeFirst()("4071"), nil); same(asked.removeFirst()("4071"), nil); same(l.on, true); same(done, 2)
    same(g.remove(), false); g.choose {}; same(asked.isEmpty, true); g.through { done += 1 }; same(asked[0]("1111"), "tv.pin_wrong"); same(done, 2); same(asked.removeFirst()("4071"), nil); same(done, 3); g.through { done += 1 }; same(done, 4); g.close(); g.through { done += 1 }; same(done, 4)
    same(asked.removeFirst()("4071"), nil); same(g.remove(), true); same(l.on, false) }

/// Several lists, as on the box (ListsTest.kt).
final class House5 {
    let m = Memory(), v = Memory(), c = Clock(), dir = FileManager.default.temporaryDirectory.appendingPathComponent("lists-\(UUID().uuidString)")
    var playing = false, free = Int64.max, asked: [String] = [], open: [(String, (String?) -> Void)] = [], used: [Int] = [], did = 0, l: Lists!
    func at(_ d: String, _ id: Int) -> URL { dir.appendingPathComponent(d + Lists.tail(id)) }
    func net(_ u: String, _ d: @escaping (String?) -> Void) -> () -> Void { asked.append(u); same(open.count, 0); open.append((u, d)); return { self.end("stopped") } }
    func end(_ why: String?) { if !open.isEmpty { open.removeFirst().1(why) } }
    func start() {
        open = []
        l = Lists(m, playing: { self.playing }, free: { self.free }, wipe: { id in for d in ["list", "guide"] { try? FileManager.default.removeItem(at: self.at(d, id)) }; for n in ["list", "renewal", "guide-renewal"] { self.m.all[n + Lists.tail(id)] = nil }; for n in ["address", "own-guide"] { self.v.all[n + Lists.tail(id)] = nil } }, later: { ms, f in _ = self.c.later(ms, f) }) { id in
            let k = Named(self.m, id), f = ListFile(self.at("list", id), k), g = GuideFile(self.at("guide", id)), own = Lists.Own(Named(self.v, id))
            try? FileManager.default.createDirectory(at: self.at("list", id), withIntermediateDirectories: true)
            let r = Renewal(k, vault: Named(self.v, id), now: { self.c.now }, playing: { self.playing }, missing: { f.current == nil }, wait: { self.l.busyBeside(id, guide: false) }) { u, d in self.net(u) { d($0); self.l.landed(id, $0) } }
            let gr = Renewal(k, vault: self.v, name: "guide-", now: { self.c.now }, playing: { self.playing }, missing: { false }, good: GuideFile.good, own: { own.mine }, wait: { own.unread && own.given.isEmpty || self.l.busyBeside(id, guide: true) }, fetch: self.net)
            r.onMove = { own.give("") }
            return Lists.Shelf(f, r, g, gr, own)
        }
        l.onUse = { self.used.append(self.l.use) }
    }
    func give(_ f: ListFile, _ n: Int, _ salt: String = "") { let u = dir.appendingPathComponent("in"); try! ("#EXTM3U\n" + (1...n).map { "#EXTINF:-1,F\($0)\(salt)\nhttp://h/\($0)\n" }.joined()).write(to: u, atomically: true, encoding: .utf8); same(f.take(u, announced: -1), .taken) }
    func land(_ id: Int, _ n: Int = 10) { give(l.all[id]!.list, n, "of \(id)"); end(nil) }
    var counts: [Int] { l.shown.map(\.count) }
    /// An app as it was before there were several lists.
    static func before() -> House5 {
        let h = House5(); try! FileManager.default.createDirectory(at: h.at("list", 1), withIntermediateDirectories: true); h.give(ListFile(h.at("list", 1), h.m), 100)
        h.v.all["address"] = "http://h/one"; h.m.all["renewal"] = "{\"every\":24,\"last\":\(h.c.now),\"tried\":\(h.c.now),\"why\":\"\"}"; h.start(); return h
    }
}
let anHour = 3_600_000
test("an app that is updated has its list as the first, and nothing moves") { let h = House5.before(); same(h.counts, [100]); h.l.beat(); same(h.asked, []); same(h.m.all["lists"], nil); same(h.l.now.renewal.hasUrl, true) }
test("a new list is in use once it has arrived, one that does not arrive changes nothing") { let h = House5.before()
    same(h.l.add("h/x"), false); same(h.l.add("http://h/two"), true); same(h.asked, ["http://h/two"]); same(h.l.use, 1); same(h.l.shown[1].coming, true); h.land(2); same(h.l.use, 2); same(h.used, [2]); same(h.counts, [100, 10])
    _ = h.l.add("http://h/three"); h.end("refused"); same(h.l.use, 2); same(h.l.shown[2].why, "refused"); h.c.pass(5 * anHour); h.l.beat(); same(h.asked.count, 2); same(h.l.use(3), nil); same(h.asked.count, 3); h.land(3); same(h.l.use, 3); h.start(); same(h.l.use, 3); same(h.counts, [100, 10, 10])
}
test("going back and forth asks nobody") { let h = House5.before(); _ = h.l.add("http://h/two"); h.land(2); h.asked = []
    for i in 0..<6 { same(h.l.use(i % 2 + 1), nil); h.l.beat(); h.c.pass(60_000) }; same(h.asked, [])
    h.c.pass(25 * anHour); h.l.beat(); same(h.asked, ["http://h/two"]); h.end("io"); _ = h.l.use(1); same(h.asked.count, 2); h.end("io"); for i in 0..<6 { _ = h.l.use(i % 2 + 1); h.l.beat() }; same(h.asked.count, 2)
}
test("changing stops what is being fetched, and it does not begin again") { let h = House5.before(); _ = h.l.add("http://h/two"); h.land(2); h.l.now.own.addresses = "http://own/g"; h.l.now.own.unread = false; h.l.now.guide.beat(); same(h.asked.last!, "http://own/g")
    let old = h.l.now; h.asked = []; let d = h.open[0].1; h.open = [("", { _ in h.did += 1 })]; _ = h.l.use(1); same(h.did, 1); old.own.addresses = "http://own/other"; d("stopped"); h.l.beat(); same(h.asked, [])
    _ = h.l.use(2); same(h.l.now.renewal.refresh(), true); same(h.open.count, 1); _ = h.l.use(1); same(h.open.count, 0); h.asked = []; h.l.beat(); same(h.asked, [])
}
test("while something plays the list stays") { let h = House5.before(); _ = h.l.add("http://h/two"); h.land(2); h.playing = true; same(h.l.use(1), "playing"); _ = h.l.add("http://h/three"); same(h.asked.count, 1); h.playing = false; h.l.beat(); same(h.asked.count, 2); h.playing = true; h.land(3); same(h.l.use, 2); h.playing = false; h.l.beat(); same(h.l.use, 3) }
test("a list that is dropped is gone, its number too, and the one in use stays") { let h = House5.before(); _ = h.l.add("http://h/two"); h.land(2); same(h.l.drop(2), "used"); same(h.l.drop(7), "none"); same(h.l.drop(1), nil); same(h.v.all["address"], nil); same(FileManager.default.fileExists(atPath: h.at("list", 1).path), false)
    h.v.all["address"] = "left"; h.start(); same(h.v.all["address"], nil); same(h.counts, [10]); for i in 3...6 { same(h.l.add("http://h/\(i)"), true) }; same(h.l.canAdd, false); same(h.l.add("http://h/7"), false); _ = h.l.drop(4); _ = h.l.add("http://h/8"); same(h.l.shown.map(\.id), [2, 3, 5, 6, 7])
}
test("a new app gets its first list") { let h = House5(); try? FileManager.default.createDirectory(at: h.dir, withIntermediateDirectories: true); h.start(); same(h.l.shown.count, 0); same(h.l.add("http://h/one"), true); same(h.l.shown.count, 1); h.land(1); same(h.l.use, 1); same(h.counts, [10]); same(h.l.shown[0].coming, false) }
test("with little space the lists that wait lose their files, not their addresses") { let h = House5.before(); _ = h.l.add("http://h/two"); h.land(2); h.free = 1000; h.l.beat(); same(h.counts, [0, 10]); h.asked = []; h.c.pass(60_000); same(h.l.use(1), nil); same(h.asked, ["http://h/one"]); same(h.l.use, 2); h.land(1); same(h.l.use, 1) }
test("a guide given with a list is of that list alone, and known before the list is read") { let h = House5.before(); _ = h.l.now.guide.set("http://g/common", every: 24); h.end(nil); h.asked = []
    same(h.l.add("http://h/two", guide: "x"), false); same(h.counts.count, 1); same(h.l.add("http://h/two", guide: "http://g/two"), true); h.land(2); h.l.beat(); same(h.asked, ["http://h/two", "http://g/two"]); h.end(nil); same(h.v.all["guide-address"], "http://g/common")
    h.asked = []; h.l.now.own.addresses = "http://named/by-the-list"; h.l.now.own.unread = false; h.l.beat(); same(h.asked, []); h.start(); h.l.beat(); same(h.asked, []); same(h.l.now.own.mine, "http://g/two")
    _ = h.l.use(1); h.l.now.own.unread = false; h.l.beat(); same(h.l.now.own.mine, ""); same(h.asked, []); _ = h.l.drop(2); same(h.v.all["own-guide-2"], nil)
}
test("a given guide goes with the address it came with") { let h = House5.before(); _ = h.l.add("http://h/n", guide: "http://g/n"); h.land(2); same(h.v.all["own-guide-2"], "http://g/n"); h.l.now.renewal.each(12); _ = h.l.now.renewal.set("http://h/n", every: 12); h.end(nil); same(h.v.all["own-guide-2"], "http://g/n")
    _ = h.l.now.renewal.set("http://h/other", every: 12); h.end(nil); same(h.v.all["own-guide-2"], ""); h.l.now.own.give("http://g/n"); h.l.now.renewal.forget(); same(h.v.all["own-guide-2"], "")
}
test("a list without a file is asked for once a minute") { let h = House5.before(); _ = h.l.add("http://h/two"); h.end("io"); h.asked = []; h.c.now += 10_000
    for _ in 0..<5 { same(h.l.use(2), nil); same(h.l.use(1), nil) }; _ = h.l.use(2); same(h.asked, []); same(h.l.shown[1].coming, true); h.c.pass(49_000); same(h.asked, []); h.c.pass(1_000); same(h.asked, ["http://h/two"]); h.land(2); same(h.l.use, 2)
}
test("that minute counts over a restart and while something plays, and ends when another is chosen") { let h = House5.before(); _ = h.l.add("http://h/two"); h.end("stopped"); h.asked = []; _ = h.l.use(2); h.c.now += 20_000; h.start(); h.l.beat(); same(h.asked, [])
    h.playing = true; h.c.pass(41_000); same(h.asked, []); h.playing = false; h.l.beat(); same(h.asked.count, 1); h.end("io"); _ = h.l.use(2); _ = h.l.use(1); h.c.pass(120_000); h.start(); h.l.beat(); same(h.asked.count, 1)
}
test("an entered guide is of all lists") { let h = House5.before(); _ = h.l.now.guide.set("http://g/a", every: 24); h.end(nil); _ = h.l.add("http://h/two"); h.land(2); h.asked = []; h.l.beat(); same(h.asked, []); h.l.now.own.unread = false; h.l.beat(); same(h.asked, ["http://g/a"]); h.end(nil)
    _ = h.l.now.guide.set("http://g/b", every: 24); h.end(nil); _ = h.l.use(1); h.l.now.own.unread = false; h.asked = []; h.l.beat(); same(h.asked, []); h.c.pass(25 * anHour); h.l.now.guide.beat(); same(h.asked, ["http://g/b"]) }
test("a small picture is asked for larger") { same(Renewal.sharper("http://image.tmdb.org/t/p/w185/a.jpg"), "http://image.tmdb.org/t/p/w500/a.jpg")
    for a in ["http://image.tmdb.org/t/p/w780/a.jpg", "http://image.tmdb.org/t/p/original/a.jpg", "http://image.tmdb.org/t/p/w300_and_h450_bestv2/a.jpg", "http://h/t/p/w185/a.jpg", ""] { same(Renewal.sharper(a), a) } }

print("\(ran) tests, \(failed) failures"); exit(failed == 0 ? 0 : 1)
