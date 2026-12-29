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
        let (bad, count, size, sha) = Self.judge(f, announced)
        return home {
            discard()
            if let bad { return bad }
            let m = Meta(version: meta.version + 1, count: count, size: size, sha: sha)
            if m.sha == meta.sha && current != nil { return .same }
            if current != nil && (m.count * 2 < meta.count || announced < 0 && m.count * 100 < meta.count * 95) {
                guard move(f, waiting) else { return .io }
                next = m; return .ask
            }
            return use(f, m) ? .taken : .io
        }
    }
    /// What the file is by itself, whatever list is in use: why it cannot be one, or its entries, length and sum.
    private static func judge(_ f: URL, _ announced: Int64) -> (bad: Outcome?, count: Int, size: Int64, sha: String) {
        func no(_ o: Outcome) -> (Outcome?, Int, Int64, String) { (o, 0, 0, "") }
        guard let size = size(f) else { return no(.io) }
        if size > roof || announced > roof { return no(.tooBig) }
        guard let d = try? Data(contentsOf: f, options: .alwaysMapped) else { return no(.io) }
        let l = lines(d)
        if announced >= 0 && size != announced { return no(.cut) }
        if l.count == 0 { return no(size > 0 && !l.isList ? .notAList : .empty) }
        if l.open { return no(.cut) }
        return (nil, l.count, size, SHA256.hash(data: d).map { String(format: "%02x", $0) }.joined())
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

    /// Counts the entries, and looks at the first line and at whether the last entry has its address.
    private static func lines(_ d: Data) -> (count: Int, isList: Bool, open: Bool) {
        let mark = Array("#EXTINF".utf8), web = Array("://".utf8)
        var head = String(decoding: d.prefix(64), as: UTF8.self); if head.hasPrefix("\u{FEFF}") { head.removeFirst() }
        var count = 0, open = false
        d.withUnsafeBytes { (b: UnsafeRawBufferPointer) in
            guard var p = b.baseAddress else { return }
            let end = p + b.count
            while p < end {
                let stop = memchr(p, 10, end - p).map { UnsafeRawPointer($0) } ?? end; let n = stop - p
                if n > 0, p.load(as: UInt8.self) == 35 { if n >= mark.count, memcmp(p, mark, mark.count) == 0 { count += 1; open = true } }
                else if open, n > 3, memmem(p, n, web, 3) != nil { open = false }
                p = stop + 1
            }
        }
        return (count, head.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("#EXTM3U"), open)
    }
}
