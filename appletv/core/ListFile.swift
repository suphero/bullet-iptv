import CryptoKit
import Foundation

/// The list as the provider gave it. A new one takes the place of the old one only when it is whole. The file may vanish:
/// tvOS clears an app's folder when it needs room. The list holds the subscription: nothing of it is ever logged.
final class ListFile {
    enum Outcome: String { case taken, same, ask, empty, notAList, cut, tooBig, io }
    private struct Meta: Codable { var version = 0, count = 0; var size: Int64 = 0; var sha = "" }
    static let roof: Int64 = 100 * 1024 * 1024
    private let dir: URL, kept: Kept
    private var meta = Meta(), next: Meta?
    private var waiting: URL { dir.appendingPathComponent("waiting") }
    private func file(_ m: Meta) -> URL { dir.appendingPathComponent("list-\(m.version).m3u") }

    init(_ dir: URL, _ kept: Kept) {
        self.dir = dir; self.kept = kept
        if let m = try? JSONDecoder().decode(Meta.self, from: Data(kept.read("list").utf8)) { meta = m }
        for f in (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent != file(meta).lastPathComponent { try? FileManager.default.removeItem(at: f) }
    }
    var current: URL? { let f = file(meta); return meta.size > 0 && Self.size(f) == meta.size ? f : nil }
    var count: Int { current == nil ? 0 : meta.count }
    /// How many entries the list has that waits for a person's word.
    var asked: Int? { next?.count }

    /// Judges a file and uses it when it is good; the file is gone afterwards. `announced` is the length its sender gave, or -1.
    /// Reading a long list takes a while and may be done on any thread; `home` runs what looks at the list in use or changes it where its readers are.
    func take(_ f: URL, announced: Int64, home: (() -> Outcome) -> Outcome = { $0() }) -> Outcome {
        defer { try? FileManager.default.removeItem(at: f) }
        var before = 0; _ = home { before = count; return .same }
        let (bad, ask, found, size, sha) = Self.judge(f, announced, before)
        return home {
            discard()
            if let bad { return bad }
            let m = Meta(version: meta.version + 1, count: found, size: size, sha: sha)
            if m.sha == meta.sha && current != nil { return .same }
            if ask {
                guard move(f, waiting) else { return .io }
                next = m; return .ask
            }
            return use(f, m) ? .taken : .io
        }
    }
    /// Why the file cannot be a list, or whether a person has to be asked first, and its entries, length and sum. The rules are the core's.
    private static func judge(_ f: URL, _ announced: Int64, _ before: Int) -> (bad: Outcome?, ask: Bool, count: Int, size: Int64, sha: String) {
        func no(_ o: Outcome) -> (Outcome?, Bool, Int, Int64, String) { (o, false, 0, 0, "") }
        guard let size = size(f) else { return no(.io) }
        if size > roof || announced > roof { return no(.tooBig) }
        guard let d = try? Data(contentsOf: f, options: .alwaysMapped), blood_thread_enter() == 0 else { return no(.io) }
        defer { blood_thread_leave() }
        if announced >= 0 && size != announced { return no(.cut) }
        let h = liste_count_open(); defer { if blood_last_trap_code() == 0 { liste_count_close(h) } }
        _ = d.withUnsafeBytes { liste_count_feed(h, $0.bindMemory(to: UInt8.self).baseAddress, $0.count, true) }
        let n = Int(liste_count_of(h)), v = liste_count_judge(h, UInt64(before), announced >= 0)
        if blood_last_trap_code() != 0 { return no(.io) }
        if v > 1 { return no(v == 2 ? .empty : v == 3 ? .notAList : .cut) }
        return (nil, v == 1, n, size, SHA256.hash(data: d).map { String(format: "%02x", $0) }.joined())
    }
    func accept() -> Bool { guard let m = next else { return false }; next = nil; return use(waiting, m) }
    func discard() { next = nil; try? FileManager.default.removeItem(at: waiting) }

    private func use(_ f: URL, _ m: Meta) -> Bool {
        let old = file(meta)
        guard move(f, file(m)), let d = try? JSONEncoder().encode(m) else { return false }
        meta = m; kept.write("list", String(decoding: d, as: UTF8.self)); try? FileManager.default.removeItem(at: old)
        return true
    }
    private func move(_ a: URL, _ b: URL) -> Bool {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true); try? FileManager.default.removeItem(at: b)
        return (try? FileManager.default.moveItem(at: a, to: b)) != nil
    }
    private static func size(_ f: URL) -> Int64? { ((try? FileManager.default.attributesOfItem(atPath: f.path))?[.size] as? NSNumber)?.int64Value }
}
