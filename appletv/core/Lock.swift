import CommonCrypto
import Foundation

/// The PIN for hidden groups, on this Apple TV alone. Kept is only a salted hash; four digits are soon tried through all the
/// same, so five wrong tries cost a minute, and neither they nor the minute are forgotten by a restart. It is never logged.
final class Lock {
    private struct State: Codable { var salt = Data(), hash = Data(); var wrong = 0; var until: Int64 = 0 }
    private static let tries = 5, minute: Int64 = 60_000
    private var s = State(); private let kept: Kept, now: () -> Int64
    init(_ kept: Kept, now: @escaping () -> Int64) { self.kept = kept; self.now = now; if let o = try? JSONDecoder().decode(State.self, from: Data(kept.read("pin").utf8)) { s = o } }
    /// Whether there is a PIN.
    var on: Bool { !s.hash.isEmpty }

    /// Seconds until it may be tried again.
    func waits() -> Int {
        let left = s.until - now()
        if left <= 0 { return 0 }
        if left > Self.minute { s.until = now() + Self.minute; save(); return 60 } // the clock was set back
        return Int((left + 999) / 1000)
    }
    /// False also while it has to wait.
    func open(_ pin: String) -> Bool {
        if !on || waits() > 0 { return false }
        if Self.hash(pin, s.salt) == s.hash { if s.wrong > 0 { s.wrong = 0; save() }; return true }
        s.wrong += 1
        if s.wrong >= Self.tries { s.wrong = 0; s.until = now() + Self.minute }
        save(); return false
    }
    /// The caller has asked for the old one.
    func set(_ pin: String) { let salt = Data((0..<16).map { _ in UInt8.random(in: 0...255) }); s = State(salt: salt, hash: Self.hash(pin, salt)); save() }
    func remove() { s = State(); save() }

    private func save() { if let d = try? JSONEncoder().encode(s) { kept.write("pin", String(decoding: d, as: UTF8.self)) } }
    private static func hash(_ pin: String, _ salt: Data) -> Data {
        var out = [UInt8](repeating: 0, count: 32)
        let r = CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), pin, pin.utf8.count, [UInt8](salt), salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), 10_000, &out, out.count)
        return r == kCCSuccess ? Data(out) : Data()
    }
}

/// Who may do what the PIN guards. `ask` shows the keys for one: a title, a note, for how many seconds none is taken, and what is wrong with the one entered, nil when it is good.
final class Gate {
    typealias Ask = (_ title: String, _ note: String, _ waits: @escaping () -> Int, _ take: @escaping (String) -> String?) -> Void
    private let lock: Lock, ask: Ask, say: (String) -> String
    /// The PIN was entered on the settings page that is open.
    private(set) var passed = false
    init(_ lock: Lock, say: @escaping (String) -> String, ask: @escaping Ask) { self.lock = lock; self.say = say; self.ask = ask }
    var on: Bool { lock.on }
    func close() { passed = false }

    /// With a PIN, `act` waits for it; without one it is done at once.
    func through(_ act: @escaping () -> Void) {
        if !lock.on || passed { act(); return }
        ask(say("tv.pin_enter"), "", lock.waits) { [self] in if !lock.open($0) { return say("tv.pin_wrong") }; passed = true; act(); return nil }
    }
    /// Entered twice: a slip would lock out the one who chose it.
    func choose(_ note: String = "", _ done: @escaping () -> Void) {
        if lock.on && !passed { return }
        ask(say("tv.pin_new"), note, { 0 }) { [self] first in
            ask(say("tv.pin_again"), "", { 0 }) { [self] in if first != $0 { choose(say("tv.pin_differs"), done) } else { lock.set(first); done() }; return nil }
            return nil
        }
    }
    func remove() -> Bool { if lock.on && !passed { return false }; lock.remove(); passed = false; return true }
}
