import UIKit

/// The channels of a group below each other, the time from left to right; `Hours` has the arithmetic. Only the rows in sight
/// are asked for, one question at a time, however fast the arrows run.
final class Guide: Page {
    private static let names: CGFloat = 400, row: CGFloat = 82, px = (1740 - names) / CGFloat(Hours.span)
    private let recs: [UInt32]; private var hours: Hours!, days: [Int: (slots: [Slot], days: Int, turn: Int)] = [:], turn = 0, asking = false, old = false
    private let channel = Look.label(30, .semibold, Look.amber), what = Look.label(46, .bold), times = Look.label(30, .regular, Look.muted), about = Look.label(28, .regular, Look.muted, lines: 2), day = Look.label(26, .regular, Look.muted)
    private let scale = UIView(), area = UIView(); private var marks: [Int64: UILabel] = [:], rows: [Int: Band] = [:], hold: Timer?, clock: Timer?, moved = CGPoint.zero

    init(_ r: [UInt32]) { recs = r; super.init(nibName: nil, bundle: nil); modalPresentationStyle = .fullScreen; hours = Hours(r.count, now: Self.now, days: { [unowned self] in days[$0]?.days ?? 0 }) { [unowned self] in days[$0]?.slots } }
    required init?(coder: NSCoder) { fatalError() }
    private static var now: Int64 { Int64(Date().timeIntervalSince1970) }

    override func viewDidLoad() {
        super.viewDidLoad(); view.accessibilityIdentifier = "guide"
        let g = view!
        g.put(channel, [channel.leadingAnchor.constraint(equalTo: g.leadingAnchor, constant: 90), channel.trailingAnchor.constraint(equalTo: g.trailingAnchor, constant: -90), channel.topAnchor.constraint(equalTo: g.topAnchor, constant: 50)])
        g.put(what, [what.leadingAnchor.constraint(equalTo: channel.leadingAnchor), what.topAnchor.constraint(equalTo: channel.bottomAnchor, constant: 4)])
        g.put(times, [times.trailingAnchor.constraint(equalTo: channel.trailingAnchor), times.firstBaselineAnchor.constraint(equalTo: what.firstBaselineAnchor), times.leadingAnchor.constraint(greaterThanOrEqualTo: what.trailingAnchor, constant: 30)])
        times.setContentCompressionResistancePriority(.required, for: .horizontal); what.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        g.put(about, [about.leadingAnchor.constraint(equalTo: channel.leadingAnchor), about.trailingAnchor.constraint(equalTo: channel.trailingAnchor), about.topAnchor.constraint(equalTo: what.bottomAnchor, constant: 8)])
        day.frame = CGRect(x: 90, y: 258, width: Self.names - 20, height: 36); g.addSubview(day)
        scale.frame = CGRect(x: 90 + Self.names, y: 258, width: 1740 - Self.names, height: 36); scale.clipsToBounds = true; g.addSubview(scale)
        area.frame = CGRect(x: 90, y: 304, width: 1740, height: 776); area.clipsToBounds = true; g.addSubview(area)
        let p = UIPanGestureRecognizer(target: self, action: #selector(pan)); p.allowedTouchTypes = [NSNumber(value: UITouch.TouchType.indirect.rawValue)]; g.addGestureRecognizer(p)
        show(false)
    }
    override func viewWillAppear(_ a: Bool) { super.viewWillAppear(a); tick(); clock = Timer.scheduledTimer(withTimeInterval: 20, repeats: true) { [weak self] _ in self?.tick() } }
    override func viewDidAppear(_ a: Bool) { super.viewDidAppear(a); if old { leave() } }
    override func viewWillDisappear(_ a: Bool) { super.viewWillDisappear(a); clock?.invalidate(); hold?.invalidate() }
    private func tick() { hours.tick(Self.now); show(true) }
    private func leave() { presentingViewController?.dismiss(animated: true) }

    /// With another list the numbers of the channels mean something else.
    override func refresh(_ newList: Bool) {
        turn += 1
        if newList, turn > 1 { if presentedViewController == nil { leave() } else { old = true } } else if isViewLoaded, turn > 1 { show(false) }
    }
    private func ask(_ r: [Int]) {
        asking = true; let t = turn, a = hours.begin, b = hours.end, recs = r.map { self.recs[$0] }
        Home.one.book.ask({ c in recs.map { r in let back = c.card(r)?.days ?? 0; return (Hours.tiled(c.day(r, back > 0 ? a - Hours.day : a, b), a, b, days: back), back) } }) { [weak self] all in
            guard let self else { return }
            asking = false; if days.count > 80 { days = [:] }
            for (i, x) in zip(r, all) { days[i] = (x.0, x.1, t) }; hours.settle(); show(false)
        }
    }

    /// Lays out what is in sight now, and what is on its way in or out.
    private func show(_ slowly: Bool) {
        let high = area.bounds.height, y = min(max(0, (CGFloat(hours.row) + 0.5) * Self.row - high / 2), max(0, CGFloat(recs.count) * Self.row + 20 - high))
        let from = min(y, area.bounds.minY), to = max(y, area.bounds.minY) + high, seen = max(0, Int(y / Self.row))...max(0, min(recs.count - 1, Int((y + high) / Self.row)))
        let missing = recs.isEmpty ? [] : seen.filter { days[$0]?.turn != turn }
        if !asking, !missing.isEmpty { ask(missing) }
        if !recs.isEmpty, to - from < 4 * high { for i in max(0, Int(from / Self.row))...min(recs.count - 1, Int(to / Self.row)) where rows[i] == nil {
            let b = Band(frame: CGRect(x: 0, y: CGFloat(i) * Self.row, width: area.bounds.width, height: Self.row - 8), names: Self.names, px: Self.px)
            Home.one.book.tile(recs[i]) { [weak self, weak b] t in b?.name.text = t.card.label; if self?.hours.row == i { self?.channel.text = t.card.label } }
            b.show(hours, i, known: days[i] != nil); rows[i] = b; area.addSubview(b)
        } }
        let c = hours.cell(), known = days[hours.row] != nil
        channel.text = rec.flatMap(Home.one.book.known)?.card.label; what.text = !c.title.isEmpty ? c.title : known ? Said.say("tv.no_programme") : ""
        times.text = c.title.isEmpty ? "" : InfoBar.times(c.from, c.to); about.text = c.about; day.text = Self.day(hours.left)
        var t = hours.left; while t < hours.left + Hours.span { if marks[t] == nil { let l = Look.label(26, .regular, Look.muted); l.text = InfoBar.hour(t); l.frame = CGRect(x: scale.bounds.width, y: 0, width: 120, height: 36); marks[t] = l; scale.addSubview(l) }; t += Hours.half }
        let act = { [self] in
            area.bounds.origin.y = y
            for (i, b) in rows { b.show(hours, i, known: days[i] != nil) }
            for (t, l) in marks { l.frame.origin.x = CGFloat(t - hours.left) * Self.px }
        }
        let after = { [self] in
            for (i, b) in rows where !b.frame.intersects(area.bounds) { b.removeFromSuperview(); rows[i] = nil }
            for (t, l) in marks where t < hours.left || t >= hours.left + Hours.span { l.removeFromSuperview(); marks[t] = nil }
            for b in rows.values { b.tidy() }
        }
        if slowly { UIView.animate(withDuration: 0.18, delay: 0, options: [.beginFromCurrentState, .curveEaseOut, .allowUserInteraction], animations: act) { if $0 { after() } } } else { UIView.performWithoutAnimation(act); after() }
    }
    private var rec: UInt32? { recs.indices.contains(hours.row) ? recs[hours.row] : nil }
    private static func day(_ s: Int64) -> String { let f = DateFormatter(); f.locale = Locale(identifier: Said.lang); f.dateFormat = "EEEE"; return f.string(from: Date(timeIntervalSince1970: TimeInterval(s))).capitalized(with: f.locale) }

    private func press(_ k: Keys.Key) { if hours.press(k) { show(true) } }
    private func open() {
        let c = hours.cell()
        if hours.live { if let rec { Home.one.play(rec) } }
        else if c.to <= Self.now { if let rec, !c.title.isEmpty { Home.one.again(rec, c) } }
        else if !c.title.isEmpty {
            let a = UIAlertController(title: c.title, message: "\(Self.day(c.from))  \(InfoBar.times(c.from, c.to))" + (c.about.isEmpty ? "" : "\n\n" + c.about), preferredStyle: .alert)
            a.addAction(UIAlertAction(title: Said.say("close"), style: .cancel)); present(a, animated: true)
        }
    }
    private static let map: [UIPress.PressType: Keys.Key] = [.leftArrow: .left, .rightArrow: .right, .upArrow: .up, .downArrow: .down]
    override func pressesBegan(_ all: Set<UIPress>, with e: UIPressesEvent?) {
        for p in all {
            if p.type == .select { open(); continue }; if p.type == .menu { leave(); continue }
            guard let k = Self.map[p.type] else { super.pressesBegan([p], with: e); continue }
            press(k); hold?.invalidate(); let t0 = Date()
            hold = Timer.scheduledTimer(withTimeInterval: 0.09, repeats: true) { [weak self] _ in if Date().timeIntervalSince(t0) > 0.45 { self?.press(k) } }
        }
    }
    override func pressesEnded(_ all: Set<UIPress>, with e: UIPressesEvent?) { hold?.invalidate(); let o = all.filter { Self.map[$0.type] == nil && $0.type != .select && $0.type != .menu }; if !o.isEmpty { super.pressesEnded(o, with: e) } }
    override func pressesCancelled(_ all: Set<UIPress>, with e: UIPressesEvent?) { hold?.invalidate(); super.pressesCancelled(all, with: e) }
    /// A finger on the remote: a step for each stretch of its way.
    @objc private func pan(_ g: UIPanGestureRecognizer) {
        if g.state == .began { moved = .zero }; guard g.state == .changed, hold?.isValid != true else { return }
        let t = g.translation(in: view), x = t.x - moved.x, y = t.y - moved.y
        if abs(x) > 260, abs(x) > abs(y) { moved = t; press(x > 0 ? .right : .left) } else if abs(y) > 160, abs(y) > abs(x) { moved = t; press(y > 0 ? .down : .up) }
    }
}

/// One channel of the guide: its name, and its programmes as wide as they are long.
private final class Band: UIView {
    let name = Look.label(27, .regular, Look.muted); private let strip = UIView(), px: CGFloat; private var cells: [Int64: Programme] = [:], left: Int64?
    init(frame f: CGRect, names: CGFloat, px: CGFloat) {
        self.px = px; super.init(frame: f)
        name.frame = CGRect(x: 0, y: 0, width: names - 24, height: f.height); strip.frame = CGRect(x: names, y: 0, width: f.width - names, height: f.height); strip.clipsToBounds = true
        addSubview(name); addSubview(strip)
    }
    required init?(coder: NSCoder) { fatalError() }

    func show(_ h: Hours, _ i: Int, known: Bool) {
        let mine = i == h.row, focus = mine ? h.cell() : nil, was = left ?? h.left; left = h.left
        name.textColor = mine ? .white : Look.muted; name.font = .systemFont(ofSize: 27, weight: mine ? .semibold : .regular)
        var t = min(was, h.left), new = Set<Int64>(); let end = max(was, h.left) + Hours.span
        while t < end {
            let s = h.cell(i, t); if s.to <= t { break }
            let c = cells[s.from] ?? { let c = Programme(); strip.addSubview(c); cells[s.from] = c; UIView.performWithoutAnimation { place(c, s, was, h.now) }; return c }()
            c.show(s, known: known, now: h.now, here: focus?.from == s.from, again: h.again(i, s)); place(c, s, h.left, h.now); new.insert(s.from); t = s.to
        }
        for (k, c) in cells where !new.contains(k) { c.removeFromSuperview(); cells[k] = nil }
    }
    /// The words of what began before the window stay in sight.
    private func place(_ c: Programme, _ s: Slot, _ left: Int64, _ now: Int64) {
        let a = CGFloat(s.from - left) * px, b = CGFloat(s.to - left) * px, x = b > 0 ? max(0, a) : a
        c.frame = CGRect(x: x, y: 0, width: max(2, min(b, x + strip.bounds.width) - x - 5), height: strip.bounds.height)
        c.again.isHidden = !c.replays || c.frame.width < 110; let m: CGFloat = c.again.isHidden ? 0 : 38
        c.again.frame = CGRect(x: 16, y: (c.frame.height - 28) / 2, width: 28, height: 28)
        c.name.frame = CGRect(x: 16 + m, y: 0, width: max(0, c.frame.width - 28 - m), height: c.frame.height); c.name.isHidden = c.frame.width < 60
        c.line.frame = CGRect(x: CGFloat(now - left) * px - x - 1.5, y: 0, width: 3, height: c.frame.height)
    }
    func tidy() { for (k, c) in cells where !c.frame.intersects(strip.bounds) { c.removeFromSuperview(); cells[k] = nil } }
}
private final class Programme: UIView {
    let name = Look.label(27), line = UIView()
    /// An arrow that goes round: this can be played again.
    let again = UIImageView(image: UIImage(systemName: "arrow.counterclockwise", withConfiguration: UIImage.SymbolConfiguration(pointSize: 23, weight: .semibold))); private(set) var replays = false
    init() { super.init(frame: .zero); layer.cornerRadius = 10; clipsToBounds = true; line.backgroundColor = Look.amber; again.contentMode = .center; addSubview(line); addSubview(name); addSubview(again) }
    required init?(coder: NSCoder) { fatalError() }
    func show(_ s: Slot, known: Bool, now: Int64, here: Bool, again r: Bool) {
        replays = r; let gone = s.to <= now && !r, none = s.title.isEmpty, on = now >= s.from && now < s.to
        name.text = none ? known && s.to - s.from >= Hours.half ? Said.say("tv.no_programme") : "" : s.title
        name.textColor = here ? Look.ground : none || gone ? Look.muted : .white; again.tintColor = name.textColor; line.isHidden = !on
        backgroundColor = here ? .white : none || gone ? Look.color(0x15272F) : on ? Look.color(0x2B4957) : Look.card
    }
}
