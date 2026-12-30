import UIKit
import ImageIO

/// Posters and logos, made as large as they are shown, away from the main thread.
final class Pictures {
    static let all = Pictures()
    private let kept = NSCache<NSString, UIImage>()
    private let session: URLSession = { let c = URLSessionConfiguration.default; c.httpMaximumConnectionsPerHost = 6; c.timeoutIntervalForRequest = 15
        c.urlCache = URLCache(memoryCapacity: 0, diskCapacity: 200 << 20); c.requestCachePolicy = .returnCacheDataElseLoad; return URLSession(configuration: c) }()
    private let work = DispatchQueue(label: "pictures", qos: .userInitiated, attributes: .concurrent)
    private let few = DispatchSemaphore(value: 4)
    init() { kept.totalCostLimit = 160 << 20 }

    private func name(_ a: String, _ s: CGSize) -> NSString { "\(Int(s.width))x\(Int(s.height)) \(a)" as NSString }
    func now(_ a: String, _ s: CGSize) -> UIImage? { kept.object(forKey: name(a, s)) }
    /// `whole`: a logo stays whole on a card; a poster fills it. Returns what calls it off.
    func get(_ a: String, _ s: CGSize, whole: Bool, _ then: @escaping (UIImage?) -> Void) -> () -> Void {
        guard let u = Renewal.link(Renewal.sharper(a)), u.scheme?.hasPrefix("http") == true else { then(nil); return {} }
        let scale = UIScreen.main.scale
        let t = session.dataTask(with: u) { [self] d, _, e in
            if (e as? URLError)?.code == .cancelled { return }
            work.async { [self] in
                few.wait(); defer { few.signal() }
                let i = d.flatMap { Self.make($0, s, scale, whole) }
                if let i { kept.setObject(i, forKey: name(a, s), cost: Int(s.width * s.height * scale * scale) * 4) }
                DispatchQueue.main.async { then(i) }
            }
        }
        t.resume(); return t.cancel
    }
    private static func make(_ d: Data, _ s: CGSize, _ scale: CGFloat, _ whole: Bool) -> UIImage? {
        guard let src = CGImageSourceCreateWithData(d as CFData, [kCGImageSourceShouldCache: false] as CFDictionary), let p = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
              let w = p[kCGImagePropertyPixelWidth] as? CGFloat, let h = p[kCGImagePropertyPixelHeight] as? CGFloat, w > 0, h > 0 else { return nil }
        let room = whole ? CGSize(width: s.width - 44, height: s.height - 36) : s
        let k = whole ? min(room.width / w, room.height / h) : max(room.width / w, room.height / h)
        let o = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceShouldCacheImmediately: true, kCGImageSourceThumbnailMaxPixelSize: min(max(w, h), max(w, h) * k * scale)] as [CFString: Any]
        guard let c = CGImageSourceCreateThumbnailAtIndex(src, 0, o as CFDictionary) else { return nil }
        let f = UIGraphicsImageRendererFormat(); f.scale = scale; f.opaque = true
        return UIGraphicsImageRenderer(size: s, format: f).image { g in
            Look.card.setFill(); g.fill(CGRect(origin: .zero, size: s))
            let z = CGSize(width: w * k, height: h * k); UIImage(cgImage: c).draw(in: CGRect(x: (s.width - z.width) / 2, y: (s.height - z.height) / 2, width: z.width, height: z.height))
        }
    }
}

enum Look {
    static func color(_ x: Int) -> UIColor { UIColor(red: CGFloat(x >> 16 & 255) / 255, green: CGFloat(x >> 8 & 255) / 255, blue: CGFloat(x & 255) / 255, alpha: 1) }
    static let ground = color(0x0F1E27), card = color(0x1C303B), muted = color(0xA9BCC4), amber = color(0xFFB547)
    static let poster = CGSize(width: 220, height: 330), logo = CGSize(width: 320, height: 180)
    static func plain(_ s: CGSize) -> UIImage { UIGraphicsImageRenderer(size: s).image { card.setFill(); $0.fill(CGRect(origin: .zero, size: s)) } }
    static func label(_ size: CGFloat, _ weight: UIFont.Weight = .regular, _ c: UIColor = .white, lines: Int = 1) -> UILabel { let l = UILabel(); l.font = .systemFont(ofSize: size, weight: weight); l.textColor = c; l.numberOfLines = lines; return l }
}
extension UIView {
    /// Adds a view that lays itself out by these constraints.
    func put(_ v: UIView, _ c: [NSLayoutConstraint]) { v.translatesAutoresizingMaskIntoConstraints = false; if v.superview == nil { addSubview(v) }; NSLayoutConstraint.activate(c) }
    func fill(_ v: UIView) { put(v, [v.leadingAnchor.constraint(equalTo: leadingAnchor), v.trailingAnchor.constraint(equalTo: trailingAnchor), v.topAnchor.constraint(equalTo: topAnchor), v.bottomAnchor.constraint(equalTo: bottomAnchor)]) }
}
