import Foundation

/// Fetches the list from its address. A reason is one word: errors quote addresses, so none of their text is used.
final class Fetch: NSObject, URLSessionDownloadDelegate {
    private let list: ListFile, changed: (ListFile.Outcome) -> Void
    private var done: ((String?) -> Void)?, stopped = false
    private lazy var session: URLSession = {
        let c = URLSessionConfiguration.ephemeral; c.timeoutIntervalForRequest = 30; c.httpAdditionalHeaders = ["Accept-Encoding": "identity"] // packed, the length would say nothing about the list
        return URLSession(configuration: c, delegate: self, delegateQueue: nil)
    }()
    init(_ list: ListFile, changed: @escaping (ListFile.Outcome) -> Void) { self.list = list; self.changed = changed }

    func start(_ address: String, _ done: @escaping (String?) -> Void) -> () -> Void {
        guard let u = Renewal.link(address) else { done("not_found"); return {} }
        self.done = done; stopped = false
        let t = session.downloadTask(with: u); t.resume()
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
        let packed = r?.value(forHTTPHeaderField: "Content-Encoding").map { $0 != "identity" } ?? false
        let o = list.take(f, announced: packed ? -1 : r?.expectedContentLength ?? -1)
        if o == .taken || o == .ask { DispatchQueue.main.async { self.changed(o) } }
        end([.taken, .same, .ask].contains(o) ? nil : ["notAList": "not_a_list", "tooBig": "too_big"][o.rawValue] ?? o.rawValue)
    }
    func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError e: Error?) {
        guard let e = e as? URLError else { return }
        end(stopped ? "stopped" : [.notConnectedToInternet, .networkConnectionLost, .cannotFindHost, .dnsLookupFailed].contains(e.code) ? "no_network" : e.code == .timedOut || e.code == .cannotConnectToHost ? "unavailable" : "io")
    }
}
