import Foundation

struct Item: Equatable { var key, title, sub, url: String; var live: Bool }
enum Phase: String { case idle, opening, playing, waiting, paused, ended, failed }
struct Track: Equatable { var id: Int; var lang, name: String; var on: Bool }
/// Places are in milliseconds.
struct Status { var item: Item?; var phase = Phase.idle; var pos = 0, dur = 0; var audio: [Track] = [], subs: [Track] = []; var why: String? }

/// Runs something after so many milliseconds; what it returns calls it off.
typealias Later = (_ ms: Int, _ run: @escaping () -> Void) -> () -> Void

protocol Player: AnyObject {
    func open(_ i: Item, from: Int); func pause(); func resume(); func seek(_ ms: Int); func audio(_ id: Int); func subtitle(_ id: Int)
    /// Paused without a connection.
    func park()
    func close(); func size(_ s: Int)
}

/// What is being watched: the entries around it, the countdown to the next episode, and where each film was left. On the main thread.
final class Session {
    private let player: Player, house: House, later: Later
    /// After every change.
    var onState: () -> Void = {}
    /// A person did something: the title and the time show for a moment.
    var onAct: () -> Void = {}
    private(set) var status = Status()
    private(set) var items: [Item] = [], index = 0
    private(set) var countdown: Int?
    private var tick, beat, rest: (() -> Void)?
    private var beats = 0
    /// Opens the channel where the swipes stop; until then no stream is open.
    private var due: (() -> Void)?
    var next: Item? { items.indices.contains(index + 1) ? items[index + 1] : nil }

    static let park = 5 * 60_000, leave = 60 * 60_000, settle = 500, hour = 3_600_000, answer = 2 * 60_000
    init(_ player: Player, _ house: House, later: @escaping Later) { self.player = player; self.house = house; self.later = later }

    /// Plays one of `all`; without `from` a film goes on where it was left.
    func watch(_ all: [Item], _ i: Int, from: Int? = nil) { calm(); keep(); items = all; index = i; start(from) }
    /// The next or the previous of the list; at its end only the title shows. A channel is named at once, but opened only when
    /// no other swipe follows: each stream is a connection at the provider. The old one is given back first, so that it is gone by then.
    func surf(_ by: Int) {
        guard items.indices.contains(index + by) else { onAct(); return }
        calm(); keep(); index += by
        guard items[index].live else { start(nil); return }
        rested(); if due == nil { player.park() }; due?()
        status = Status(item: items[index], phase: .opening)
        due = later(Self.settle) { [weak self] in self?.start(nil) }; onAct(); onState()
    }
    func jump(_ i: Int) { if items.indices.contains(i), i != index { surf(i - index) } }
    private func start(_ from: Int?) {
        due?(); due = nil; rested(); let i = items[index]
        status = Status(item: i, phase: .opening)
        player.open(i, from: i.live ? 0 : from ?? house.resume(i.key)); onAct(); onState()
    }

    /// During the countdown it means the next episode.
    func toggle() {
        guard let i = status.item else { return }
        if countdown != nil { surf(1); return }
        switch status.phase {
        case .playing, .waiting, .opening: player.pause()
        case .ended: start(0)
        case .failed: start(i.live ? 0 : nil)
        default: player.resume()
        }
        onAct()
    }
    func seek(_ ms: Int) { if let i = status.item, !i.live { calm(); status.pos = max(0, ms); player.seek(status.pos); onAct(); onState() } }
    func choose(sound: Bool, _ id: Int) { if status.item != nil { if sound { player.audio(id) } else { player.subtitle(id) } } }
    func stop() { due?(); due = nil; calm(); trust(); keep(); rested(); beat?(); beat = nil; items = []; index = 0; status = Status(); player.close(); onState() }

    /// The TV asks whether anybody still watches: a channel would hold the subscription's only connection all night, the TV switched off.
    private(set) var asking = false
    /// After so many hours without a key; 0 is never.
    private(set) var alone = 3
    var onAlone: (Int) -> Void = { _ in }
    private var doubt: (() -> Void)?
    private var busy: Bool { status.item != nil && (countdown != nil || ![.idle, .ended, .failed].contains(status.phase)) }

    /// A person is there and touched the remote. What goes on by itself, like the next episode, does not count.
    func here() {
        let asked = asking
        trust()
        if alone > 0 { doubt = later(alone * Self.hour) { [weak self] in guard let self else { return }; doubt = nil; if busy { asking = true; doubt = later(Self.answer) { [weak self] in self?.stop() }; onState() } } }
        if asked { onState() }
    }
    private func trust() { doubt?(); doubt = nil; asking = false }
    func leave(_ hours: Int) { alone = hours; onAlone(hours); here() }

    /// The app is behind another one. The player lets go of the stream by itself.
    func left() { guard let i = status.item else { return }; if i.live || countdown != nil { stop() } else { keep() } }

    /// The player's news. Between two channels it is still about the old one.
    func heard(phase: Phase, pos: Int, dur: Int, audio: [Track], subs: [Track], why: String?) {
        guard due == nil, let i = status.item else { return }
        let before = status.phase
        status = Status(item: i, phase: phase, pos: pos, dur: dur, audio: audio, subs: subs, why: why)
        if phase != before {
            rested()
            if phase == .ended { keep(); if next != nil { count(10) } }
            if phase == .paused { keep(); rest = later(Self.park) { [weak self] in guard let self else { return }; player.park(); rest = later(Self.leave - Self.park) { [weak self] in self?.stop() } } }
            if phase == .ended && next == nil || phase == .failed { rest = later(Self.leave) { [weak self] in self?.stop() } }
        }
        if phase == .playing { if i.live { house.seen(i.key) }; if beat == nil { beats = 0; pulse() } } else { beat?(); beat = nil }
        onState()
    }

    private func count(_ left: Int) {
        countdown = left
        tick = later(1000) { [weak self] in guard let self else { return }; if left > 1 { count(left - 1); onState() } else { calm(); if next != nil { surf(1) } } }
    }
    private func calm() { tick?(); tick = nil; countdown = nil }
    private func rested() { rest?(); rest = nil }
    /// The place goes to the house every ten seconds.
    private func pulse() { beat = later(5000) { [weak self] in guard let self else { return }; beats += 1; if beats % 2 == 0 { keep() }; pulse() } }

    /// Remembers the place, but not that of a film whose picture never came.
    private func keep() {
        guard let i = status.item, !i.live, ![.opening, .failed, .idle].contains(status.phase) else { return }
        house.save(i.key, status.phase == .ended && status.dur > 0 ? status.dur : status.pos, status.dur)
    }
}

/// What the remote means while something plays. To the sides only a mark moves; the film jumps once,
/// when the presses stop, because every jump makes the provider send the film anew.
final class Keys {
    enum Key { case ok, left, right, up, down, back }
    protocol Hands: AnyObject {
        var status: Status { get }
        var count: Int { get }
        func toggle(); func seek(_ ms: Int); func surf(_ by: Int); func stop(); func poke()
        /// Where a jump would land, or nil when there is none.
        func aim(_ ms: Int?)
        func tracks(); func episodes()
    }
    private unowned let hands: Hands; private let later: Later
    private var to: Int?, of: String?, wait: (() -> Void)?
    init(_ hands: Hands, later: @escaping Later) { self.hands = hands; self.later = later }

    /// `held` counts up while the key is held.
    func press(_ k: Key, _ held: Int) {
        let s = hands.status; guard let i = s.item else { return }
        if k == .left || k == .right {
            if i.live || s.dur <= 0 || s.phase == .ended { if held == 0 { hands.poke() }; return }
            let by = held < 6 ? 10_000 : held < 25 ? 30_000 : 60_000
            move(to: (of == i.key ? to ?? s.pos : s.pos) + (k == .left ? -by : by), of: i.key, s.dur); return
        }
        if held > 0 { return }
        let jumping = to != nil
        switch k {
        case .ok: if jumping { land() } else if i.live { hands.poke() } else { hands.toggle() }
        case .back: if jumping { drop() } else { hands.stop() }
        case .up: drop(); if i.live { hands.surf(1) } else { hands.tracks() }
        default: drop(); if i.live { hands.surf(-1) } else if hands.count > 1 { hands.episodes() } else { hands.poke() }
        }
    }
    private func move(to ms: Int, of key: String, _ dur: Int) {
        to = min(max(0, ms), max(0, dur - 5_000)); of = key; hands.aim(to)
        wait?(); wait = later(600) { [weak self] in self?.land() }
    }
    private func land() { if let t = to, of == hands.status.item?.key { hands.seek(t) }; drop() }
    private func drop() { wait?(); wait = nil; of = nil; if to != nil { to = nil; hands.aim(nil) } }
}
