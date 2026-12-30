import CryptoKit
import Foundation
import zlib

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
        for f in (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [] where ![file(meta).lastPathComponent, "covers"].contains(f.lastPathComponent) { try? FileManager.default.removeItem(at: f) }
    }
    var current: URL? { let f = file(meta); return meta.size > 0 && Self.size(f) == meta.size ? f : nil }
    var count: Int { current == nil ? 0 : meta.count }
    /// How many entries the list has that waits for a person's word.
    var asked: Int? { next?.count }

    /// Judges a file and uses it when it is good; the file is gone afterwards. `announced` is the length its sender gave, or -1.
    /// A list packed with gzip is kept unpacked.
    /// `covers` asks the account of the list about its series once the list is here; nil for a list from elsewhere. It may give nothing, and then the last ones stay.
    /// Reading a long list takes a while and may be done on any thread; `home` runs what looks at the list in use or changes it where its readers are.
    func take(_ f: URL, announced: Int64, covers: (() -> Data)? = nil, home: (() -> Outcome) -> Outcome = { $0() }) -> Outcome {
        let open = f.appendingPathExtension("open"), packed = Self.packed(f), all = Self.size(f)
        defer { for x in [f, open] { try? FileManager.default.removeItem(at: x) } }
        if packed, announced >= 0, all != announced { return home { discard(); return .cut } }
        if packed, let bad = Self.unpack(f, to: open) { return home { discard(); return bad } }
        let f = packed ? open : f, announced = packed ? Self.size(f) ?? -1 : announced // gzip knows its own end
        var before = 0; _ = home { before = count; return .same }
        let seen = Self.judge(f, announced, before); var (bad, size, sha) = (seen.bad, seen.size, seen.sha)
        if bad == nil, let covers { if let n = cover(f, covers()) { (size, sha) = n } else { bad = .io } }
        let why = bad, m = Meta(version: 0, count: seen.count, size: size, sha: sha)
        return home {
            discard()
            if let why { return why }
            var m = m; m.version = meta.version + 1
            if m.sha == meta.sha && current != nil { return .same }
            if seen.ask {
                guard move(f, waiting) else { return .io }
                next = m; return .ask
            }
            return use(f, m) ? .taken : .io
        }
    }
    private static func packed(_ f: URL) -> Bool { (try? FileHandle(forReadingFrom: f).read(upToCount: 2)) == Data([0x1f, 0x8b]) }
    /// nil when all of it is there.
    private static func unpack(_ f: URL, to: URL) -> Outcome? {
        guard FileManager.default.createFile(atPath: to.path, contents: nil), let out = try? FileHandle(forWritingTo: to), let g = gzopen(f.path, "rb") else { return .io }
        gzbuffer(g, 128 << 10); defer { try? out.close() }
        var part = [UInt8](repeating: 0, count: 1 << 20), sum: Int64 = 0, bad: Outcome?
        while bad == nil {
            let n = Int(gzread(g, &part, UInt32(part.count)))
            if n < 0 { var why: Int32 = 0; gzerror(g, &why); bad = why == Z_ERRNO ? .io : .cut }
            if n <= 0 { break }
            sum += Int64(n)
            if sum > roof { bad = .tooBig } else if (try? out.write(contentsOf: part[..<n])) == nil { bad = .io }
        }
        return gzclose_r(g) == Z_OK || bad != nil ? bad : .cut // zlib says only here that the file stops too early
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
        return (nil, v == 1, n, size, sum(d))
    }
    private static func sum(_ d: Data) -> String { SHA256.hash(data: d).map { String(format: "%02x", $0) }.joined() }
    /// Writes the covers behind a list, but only behind a whole line. Its length and sum then; nil when it could not be written.
    private func cover(_ f: URL, _ answer: Data) -> (Int64, String)? {
        let last = dir.appendingPathComponent("covers"); var lines = Core.coverLines(answer)
        if lines.isEmpty { lines = (try? Data(contentsOf: last)) ?? Data() }
        else { try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true); try? lines.write(to: last, options: .atomic) }
        guard let h = try? FileHandle(forUpdating: f), let end = try? h.seekToEnd() else { return nil }
        defer { try? h.close() }
        if end > 0, !lines.isEmpty, Int64(end) + Int64(lines.count) <= Self.roof, (try? h.seek(toOffset: end - 1)) != nil, (try? h.read(upToCount: 1)) == Data([10]) {
            guard (try? h.write(contentsOf: lines)) != nil else { return nil }
        }
        guard let d = try? Data(contentsOf: f, options: .alwaysMapped) else { return nil }
        return (Int64(d.count), Self.sum(d))
    }
    func accept() -> Bool { guard let m = next else { return false }; next = nil; return use(waiting, m) }
    /// Its file goes to make room; what comes next is judged like a first one.
    func clear() { discard(); try? FileManager.default.removeItem(at: file(meta)) }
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
