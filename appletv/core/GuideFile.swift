import Foundation

/// The programme guide: a small file made out of the downloaded ones (core/native/guide_store.c), which takes the old one's
/// place only when it is good.
final class GuideFile {
    private let dir: URL
    /// Why one of the files was left out of a guide that was taken.
    private(set) var partly = ""
    init(_ dir: URL) {
        self.dir = dir; try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        for f in (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent != file.lastPathComponent { try? FileManager.default.removeItem(at: f) }
    }
    private var file: URL { dir.appendingPathComponent("guide.bin") }
    var current: URL? { FileManager.default.fileExists(atPath: file.path) ? file : nil }
    func clear() { try? FileManager.default.removeItem(at: file) }
    /// Where the next download goes.
    func part(_ n: Int) -> URL { let f = dir.appendingPathComponent("part-\(n)"); try? FileManager.default.removeItem(at: f); return f }

    /// nil when there is a new guide, otherwise the reason in a word. `reasons`: why others of its files did not come.
    /// What ended in the last `past` seconds is kept too.
    func take(_ files: [URL], now: Int64, past: Int64 = 0, reasons: [String] = []) -> String? {
        defer { for f in files where f.deletingLastPathComponent().path == dir.path { try? FileManager.default.removeItem(at: f) } }
        guard !files.isEmpty else { return reasons.first ?? "io" }
        let paths = files.map { strdup($0.path) }; defer { paths.forEach { free($0) } }
        let v = paths.map { UnsafePointer($0) }.withUnsafeBufferPointer { guide_make($0.baseAddress, $0.count, UInt64(now), UInt64(past), file.path) }
        switch v {
        case GUIDE_OK: partly = reasons.first ?? ""; return nil
        case GUIDE_NOT_A_GUIDE: return "not_a_guide"
        case GUIDE_CUT: return "cut"
        case GUIDE_TOO_BIG: return "too_big"
        default: return "io"
        }
    }

    /// Up to four addresses, one a line.
    static func good(_ a: String) -> Bool { let l = a.split(separator: "\n", omittingEmptySubsequences: false); return l.count <= 4 && l.allSatisfy { Renewal.good(String($0)) } }
    /// As a person types them, apart from each other by spaces; nil when one is no address.
    static func addresses(_ typed: String) -> String? { let a = typed.split(whereSeparator: \.isWhitespace).joined(separator: "\n"); return good(a) ? a : nil }
    /// Of those that a list names, the ones that can be fetched.
    static func own(_ named: String) -> String { named.split(separator: "\n").map(String.init).filter(Renewal.good).prefix(4).joined(separator: "\n") }
}

/// Fetches the files of a guide, one after the other. On the main thread.
final class GuideFetch {
    typealias One = (_ address: String, _ to: URL, _ done: @escaping (String?) -> Void) -> () -> Void
    private let file: GuideFile, now: () -> Int64, past: () -> Int64, one: One, work: (@escaping () -> String?, @escaping (String?) -> Void) -> Void
    init(_ file: GuideFile, now: @escaping () -> Int64, past: @escaping () -> Int64 = { 0 }, one: @escaping One, work: @escaping (@escaping () -> String?, @escaping (String?) -> Void) -> Void) { self.file = file; self.now = now; self.past = past; self.one = one; self.work = work }

    func start(_ addresses: String, _ done: @escaping (String?) -> Void) -> () -> Void {
        let all = addresses.split(separator: "\n").map(String.init); var got: [URL] = [], reasons: [String] = [], stopped = false, stop: () -> Void = {}
        func next(_ i: Int) {
            if stopped { return done("stopped") }
            guard i < all.count else { let t = now(), p = past(); return work({ [file] in file.take(got, now: t, past: p, reasons: reasons) }, done) }
            let to = file.part(i)
            let cancel = one(all[i], to) { why in if let why { reasons.append(why) } else { got.append(to) }; next(i + 1) }
            if got.count + reasons.count <= i { stop = cancel }
        }
        next(0)
        return { stopped = true; stop() }
    }
}
