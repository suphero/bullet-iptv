import UIKit

/// A poster or a channel's logo with its name below.
final class Cell: UICollectionViewCell {
    static let id = "cell"
    private let image = UIImageView(), name = Look.label(26, .medium, Look.muted), plain = Look.label(28, .semibold, lines: 5), bar = UIView(), done = UIView(), dot = UIView()
    private var cancel: (() -> Void)?, width: NSLayoutConstraint!
    private(set) var rec: UInt32 = .max

    override init(frame: CGRect) {
        super.init(frame: frame)
        image.adjustsImageWhenAncestorFocused = true; image.clipsToBounds = false
        plain.textAlignment = .center; bar.backgroundColor = UIColor(white: 0, alpha: 0.6); done.backgroundColor = Look.amber; dot.backgroundColor = Look.amber; dot.layer.cornerRadius = 8; name.textAlignment = .center
        contentView.put(image, [image.leadingAnchor.constraint(equalTo: contentView.leadingAnchor), image.trailingAnchor.constraint(equalTo: contentView.trailingAnchor), image.topAnchor.constraint(equalTo: contentView.topAnchor), image.bottomAnchor.constraint(equalTo: contentView.bottomAnchor, constant: -50)])
        contentView.put(name, [name.leadingAnchor.constraint(equalTo: contentView.leadingAnchor), name.trailingAnchor.constraint(equalTo: contentView.trailingAnchor), name.topAnchor.constraint(greaterThanOrEqualTo: image.bottomAnchor, constant: 10), name.topAnchor.constraint(greaterThanOrEqualTo: image.focusedFrameGuide.bottomAnchor, constant: 6), name.heightAnchor.constraint(equalToConstant: 34)])
        let low = name.topAnchor.constraint(equalTo: image.bottomAnchor, constant: 10); low.priority = .defaultLow; low.isActive = true
        let o = image.overlayContentView
        o.put(plain, [plain.leadingAnchor.constraint(equalTo: o.leadingAnchor, constant: 14), plain.trailingAnchor.constraint(equalTo: o.trailingAnchor, constant: -14), plain.centerYAnchor.constraint(equalTo: o.centerYAnchor)])
        o.put(bar, [bar.leadingAnchor.constraint(equalTo: o.leadingAnchor, constant: 12), bar.trailingAnchor.constraint(equalTo: o.trailingAnchor, constant: -12), bar.bottomAnchor.constraint(equalTo: o.bottomAnchor, constant: -12), bar.heightAnchor.constraint(equalToConstant: 8)])
        width = done.widthAnchor.constraint(equalTo: bar.widthAnchor, multiplier: 0.001)
        bar.put(done, [done.leadingAnchor.constraint(equalTo: bar.leadingAnchor), done.topAnchor.constraint(equalTo: bar.topAnchor), done.bottomAnchor.constraint(equalTo: bar.bottomAnchor), width]); bar.layer.cornerRadius = 4; bar.clipsToBounds = true
        o.put(dot, [dot.trailingAnchor.constraint(equalTo: o.trailingAnchor, constant: -12), dot.topAnchor.constraint(equalTo: o.topAnchor, constant: 12), dot.widthAnchor.constraint(equalToConstant: 16), dot.heightAnchor.constraint(equalToConstant: 16)])
        isAccessibilityElement = true
    }
    required init?(coder: NSCoder) { fatalError() }
    override func prepareForReuse() { super.prepareForReuse(); cancel?(); cancel = nil; rec = .max }

    func show(_ r: UInt32, _ size: CGSize) {
        cancel?(); cancel = nil
        if rec != r { rec = r; image.image = Self.empty(size); name.text = ""; plain.text = ""; bar.isHidden = true; dot.isHidden = true }
        Home.one.book.tile(r) { [weak self] t in guard let self, rec == r else { return }; fill(t, size) }
    }
    private static var empties: [CGFloat: UIImage] = [:]
    private static func empty(_ s: CGSize) -> UIImage { let i = empties[s.width * 10_000 + s.height] ?? Look.plain(s); empties[s.width * 10_000 + s.height] = i; return i }
    private func fill(_ t: Tile, _ size: CGSize) {
        let c = t.card
        name.text = c.label; accessibilityLabel = c.title; dot.isHidden = !c.mine; bar.isHidden = !c.begun
        if c.begun { width.isActive = false; width = done.widthAnchor.constraint(equalTo: bar.widthAnchor, multiplier: max(0.02, min(1, CGFloat(c.pos) / CGFloat(c.dur)))); width.isActive = true }
        guard let l = t.poster else { plain.text = c.title; return }
        if let i = Pictures.all.now(l, size) { image.image = i; plain.text = ""; return }
        plain.text = c.title
        let r = rec
        cancel = Pictures.all.get(l, size, whole: c.kind == .live) { [weak self] i in guard let self, rec == r, let i else { return }; image.image = i; plain.text = "" }
    }
    override func didUpdateFocus(in x: UIFocusUpdateContext, with a: UIFocusAnimationCoordinator) { super.didUpdateFocus(in: x, with: a); a.addCoordinatedAnimations { self.name.textColor = self.isFocused ? .white : Look.muted; self.layer.zPosition = self.isFocused ? 1 : 0 } }
}

/// What OK does with an entry, and what holding it down offers.
enum Do {
    static func open(_ rec: UInt32, from v: UIViewController) { Home.one.book.tile(rec) { t in if t.card.kind == .live { Home.one.play(rec) } else { v.present(Detail(rec), animated: true) } } }
    static func menu(_ rec: UInt32, _ shelf: String) -> UIContextMenuConfiguration? {
        guard let c = Home.one.book.known(rec)?.card else { return nil }
        return UIContextMenuConfiguration(actionProvider: { _ in
            var all = [UIAction(title: Said.say(c.mine ? "remove_from_my_list" : "add_to_my_list")) { _ in Home.one.mine(rec, !c.mine) }]
            if shelf == "continue" { all.append(UIAction(title: Said.say("atv.remove_continue")) { _ in Home.one.off(rec) }) }
            if shelf == "recent_channels" { all.append(UIAction(title: Said.say("atv.remove_channel")) { _ in Home.one.unseen(rec) }) }
            return UIMenu(children: all)
        })
    }
}
