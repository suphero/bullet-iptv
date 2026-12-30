import Foundation

/// Fetches a file from its address and gives it to `take` with the length its sender announced, or -1. A reason is one word: errors quote addresses, so none of their text is used.
final class Fetch: NSObject, URLSessionDownloadDelegate {
    var take: (URL, Int64) -> String?
    private var done: ((String?) -> Void)?, stopped = false, look = false
    /// By what its sender tells this file from an older one; empty when it does not say.
    private(set) var mark = ""
    private lazy var session: URLSession = {
        let c = URLSessionConfiguration.ephemeral; c.timeoutIntervalForRequest = 30; c.httpAdditionalHeaders = ["Accept-Encoding": "identity"] // packed, the length would say nothing about the file
        return URLSession(configuration: c, delegate: self, delegateQueue: nil)
    }()
    init(_ take: @escaping (URL, Int64) -> String?) { self.take = take }

    /// With `look` it only asks for the mark.
    func start(_ address: String, look: Bool = false, _ done: @escaping (String?) -> Void) -> () -> Void {
        guard let u = Renewal.link(address) else { done("not_found"); return {} }
        self.done = done; stopped = false; mark = ""; self.look = look
        var ask = URLRequest(url: u); if look { ask.httpMethod = "HEAD" }
        let t = session.downloadTask(with: ask); t.resume()
        return { [weak self] in self?.stopped = true; t.cancel() }
    }
    private func end(_ why: String?) { DispatchQueue.main.async { let d = self.done; self.done = nil; d?(why) } }

    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didWriteData: Int64, totalBytesWritten n: Int64, totalBytesExpectedToWrite all: Int64) { if max(n, all) > ListFile.roof { end("too_big"); t.cancel() } }
    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didFinishDownloadingTo f: URL) {
        let r = t.response as? HTTPURLResponse
        switch r?.statusCode ?? 0 {
        case 200: break
        case 401, 403, 429: return end("refused")
        case 404, 410: return end("not_found")
        default: return end("unavailable")
        }
        mark = r?.value(forHTTPHeaderField: "ETag") ?? r?.value(forHTTPHeaderField: "Last-Modified") ?? ""
        if look { return end(nil) }
        let packed = r?.value(forHTTPHeaderField: "Content-Encoding").map { $0 != "identity" } ?? false
        end(take(f, packed ? -1 : r?.expectedContentLength ?? -1))
    }
    func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError e: Error?) {
        guard let e = e as? URLError else { return }
        end(stopped ? "stopped" : [.notConnectedToInternet, .networkConnectionLost, .cannotFindHost, .dnsLookupFailed].contains(e.code) ? "no_network" : e.code == .timedOut || e.code == .cannotConnectToHost ? "unavailable" : "io")
    }
}
extension Fetch {
    private static let asker = Fetch { _, _ in nil }
    /// The answer to a small request, or nothing when there is none in time. Waits, so never on the main thread; one at a time.
    static func small(_ address: String, seconds: Int = 15) -> Data {
        guard !address.isEmpty, !Thread.isMainThread else { return Data() }
        final class Box { var all = Data() }
        let got = Box(), done = DispatchSemaphore(value: 0); var stop: () -> Void = {}
        DispatchQueue.main.sync {
            asker.take = { f, _ in guard let d = try? Data(contentsOf: f) else { return "io" }; got.all = d; return nil }
            stop = asker.start(address) { _ in done.signal() }
        }
        if done.wait(timeout: .now() + .seconds(seconds)) == .timedOut { stop(); return Data() }
        return got.all
    }
}
extension ListFile {
    /// For `Fetch`: why a file was not taken, in a word.
    /// `covers`: see `take`.
    func fetched(covers: (() -> Data)? = nil, _ changed: @escaping (Outcome) -> Void) -> (URL, Int64) -> String? {
        { [self] f, n in
            let o = take(f, announced: n, covers: covers) { change in DispatchQueue.main.sync(execute: change) } // the pages read it there
            if o == .taken || o == .ask { DispatchQueue.main.async { changed(o) } }
            return [.taken, .same, .ask].contains(o) ? nil : ["notAList": "not_a_list", "tooBig": "too_big"][o.rawValue] ?? o.rawValue
        }
    }
}
extension GuideFetch {
    convenience init(_ file: GuideFile, past: @escaping () -> Int64) {
        let fetch = Fetch { _, _ in nil }
        self.init(file, now: { clock() / 1000 }, past: past, one: { address, to, done in
            fetch.take = { f, _ in (try? FileManager.default.moveItem(at: f, to: to)) == nil ? "io" : nil }
            return fetch.start(address) { done($0) }
        }, mark: { fetch.mark }, look: { address, done in fetch.start(address, look: true) { _ in done(fetch.mark) } }, work: { job, then in DispatchQueue.global(qos: .utility).async { let why = job(); DispatchQueue.main.async { then(why) } } })
    }
}
