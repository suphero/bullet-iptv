import UIKit

/// phone/ios/Own.m, which plays with mpv, as the rules know a player.
final class Mpv: Player {
    let view = UIView(frame: UIScreen.main.bounds)
    var news: (Phase, Int, Int, [Track], [Track], String?) -> Void = { _, _, _, _, _, _ in }
    /// Only sound comes, as from a radio station.
    private(set) var dark = false
    private var turn: UInt32 = 0, begun = false

    private func say(_ o: [String: Any]) {
        if !begun { begun = true; own_start(view) { [unowned self] t, d in heard(t, d) } }
        if let d = try? JSONSerialization.data(withJSONObject: o) { own_order(turn, d) }
    }
    private func heard(_ t: UInt32, _ d: Data?) {
        guard t == turn, let d, let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any], o["t"] as? String == "state" else { return }
        func tracks(_ k: String) -> [Track] { (o[k] as? [[String: Any]] ?? []).map { Track(id: $0["id"] as? Int ?? 0, lang: $0["lang"] as? String ?? "", name: $0["name"] as? String ?? "", on: $0["on"] as? Bool ?? false) } }
        let why = o["why"] as? String; dark = o["sound"] as? Bool ?? false
        news(Phase(rawValue: o["phase"] as? String ?? "") ?? .idle, o["pos"] as? Int ?? 0, o["dur"] as? Int ?? 0, tracks("audio"), tracks("subs"), why?.isEmpty == false ? why : nil)
    }
    func open(_ i: Item, from: Int) { turn += 1; say(["t": "open", "url": i.url, "live": i.live, "from": from, "size": Home.one.size]) }
    func pause() { say(["t": "pause"]) }
    func resume() { say(["t": "resume"]) }
    func seek(_ ms: Int) { say(["t": "seek", "pos": ms]) }
    func audio(_ id: Int) { say(["t": "audio", "id": id]) }
    func subtitle(_ id: Int) { say(["t": "subtitle", "id": id]) }
    func park() { say(["t": "park"]) }
    func close() { if begun { say(["t": "close"]) } }
    func size(_ s: Int) { if begun { say(["t": "subsize", "size": s]) } }
}

/// The picture, and what the remote does with it.
final class Watching: UIViewController, Keys.Hands {
    private static let one = Watching()
    static func show(over v: UIViewController) { if one.presentingViewController == nil { one.modalPresentationStyle = .fullScreen; v.present(one, animated: true) } }

    private let session = Home.one.session, bar = InfoBar()
    private lazy var keys = Keys(self, later: after)
    private var hold: Timer?, aimed: Int?

    override func viewDidLoad() {
        super.viewDidLoad(); view.backgroundColor = .black; view.accessibilityIdentifier = "watching"
        let p = Home.one.player.view; p.frame = view.bounds; p.autoresizingMask = [.flexibleWidth, .flexibleHeight]; view.addSubview(p); view.fill(bar)
        session.onState = { [weak self] in self?.changed() }; bar.onAsk = { [weak self] in self?.air() }; session.onAct = { [weak self] in self?.bar.poke() }
        for (d, k) in [(UISwipeGestureRecognizer.Direction.up, Keys.Key.up), (.down, .down)] { let g = Swipe(k) { [weak self] in if self?.presentedViewController == nil { self?.keys.press($0, 0) } }; g.direction = d; view.addGestureRecognizer(g) }
    }
    private func changed() {
        if session.status.item == nil { if presentingViewController != nil, !isBeingDismissed { presentingViewController?.dismiss(animated: true) }; aimed = nil; Home.one.rested(); return }
        if session.status.item?.key != aired { aired = session.status.item?.key; bar.air = nil; told = false; air() }
        bar.show(session, aimed); tellAir()
    }
    /// The channel whose programme was asked for, and whether the bar has shown it once its picture was there.
    private var aired: String?, told = false
    private func air() { if let i = session.status.item, i.live { Home.one.book.onAir(i.key) { [weak self] a in guard let self, i.key == aired else { return }; bar.air = a; bar.show(session, aimed); tellAir() } } }
    /// While a channel opens the bar has other things to say, and it may be gone before the picture comes.
    private func tellAir() { if !told, bar.air != nil, session.status.phase == .playing { told = true; bar.poke() } }
    override func viewDidAppear(_ a: Bool) { super.viewDidAppear(a); if session.status.item == nil { presentingViewController?.dismiss(animated: false) } } // it ended before it was there

    private static let map: [UIPress.PressType: Keys.Key] = [.select: .ok, .leftArrow: .left, .rightArrow: .right, .upArrow: .up, .downArrow: .down, .menu: .back]
    override func pressesBegan(_ all: Set<UIPress>, with e: UIPressesEvent?) {
        if presentedViewController != nil { super.pressesBegan(all, with: e); return } // they were for the panel and only pass by
        for p in all {
            if p.type == .playPause { session.toggle(); continue }
            guard let k = Self.map[p.type] else { super.pressesBegan([p], with: e); continue }
            keys.press(k, 0)
            guard k == .left || k == .right else { continue }
            hold?.invalidate(); let t0 = Date(); var n = 0
            hold = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in if Date().timeIntervalSince(t0) > 0.45 { n += 1; self?.keys.press(k, n) } }
        }
    }
    override func pressesEnded(_ all: Set<UIPress>, with e: UIPressesEvent?) { release(all) { super.pressesEnded($0, with: e) } }
    override func pressesCancelled(_ all: Set<UIPress>, with e: UIPressesEvent?) { release(all) { super.pressesCancelled($0, with: e) } }
    private func release(_ all: Set<UIPress>, _ rest: (Set<UIPress>) -> Void) { hold?.invalidate(); hold = nil; let o = all.filter { Self.map[$0.type] == nil && $0.type != .playPause }; if !o.isEmpty { rest(o) } }

    // Keys.Hands
    var status: Status { session.status }
    var count: Int { session.items.count }
    func toggle() { session.toggle() }
    func seek(_ ms: Int) { session.seek(ms) }
    func surf(_ by: Int) { session.surf(by) }
    func stop() { session.stop() }
    func poke() { if session.status.phase == .failed { session.toggle() } else { bar.poke() } }
    func aim(_ ms: Int?) { aimed = ms; bar.show(session, ms); bar.poke() }
    func tracks() {
        let s = session.status
        func rows(_ all: [Track], _ sound: Bool) -> [Row] { all.map { t in Row(name: Said.language(t.lang) + (t.name.isEmpty || t.name == t.lang ? "" : "  \(t.name)"), on: t.on) { [session] in session.choose(sound: sound, t.id) } } }
        let subs = s.subs.isEmpty ? [] : [Row(name: Said.say("off"), on: !s.subs.contains(where: \.on)) { [session] in session.choose(sound: false, -1) }] + rows(s.subs, false)
        let all = [(Said.say("sound"), rows(s.audio, true)), (Said.say("subtitles"), subs)].filter { !$0.1.isEmpty }
        if all.isEmpty { bar.poke() } else { present(Panel(all), animated: true) }
    }
    func episodes() { present(Panel([(Said.say("all_episodes"), session.items.enumerated().map { i, x in Row(name: x.sub, on: i == session.index) { [session] in session.jump(i) } })]), animated: true) }
}
private final class Swipe: UISwipeGestureRecognizer {
    private let key: Keys.Key, act: (Keys.Key) -> Void
    init(_ k: Keys.Key, _ a: @escaping (Keys.Key) -> Void) { key = k; act = a; super.init(target: nil, action: nil); addTarget(self, action: #selector(go)) }
    @objc private func go() { act(key) }
}

/// Title, time and trouble along the bottom of the picture. Goes away after four seconds while all is well.
final class InfoBar: UIView {
    /// What the present programme is about.
    private let about = Look.label(28, .regular, UIColor(white: 1, alpha: 0.75), lines: 2)
    private let times = Look.label(30, .regular, UIColor(white: 1, alpha: 0.75)), title = Look.label(48, .bold), sub = Look.label(30, .regular, UIColor(white: 1, alpha: 0.75)), time = Look.label(28, .medium), left = Look.label(28, .medium), word = Look.label(32, .semibold, Look.amber), track = UIView(), done = UIView(), spin = UIActivityIndicatorView(style: .large), shade = CAGradientLayer(), low = UIView()
    /// What the channel shows; `onAsk` is told when that may have changed.
    var air: OnAir? { didSet { asked = false } }
    var onAsk: () -> Void = {}
    private var asked = false
    private static let hours: DateFormatter = { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"; return f }()
    static func times(_ a: Int64, _ b: Int64) -> String { "\(hour(a)) – \(hour(b))" }
    static func hour(_ s: Int64) -> String { hours.string(from: Date(timeIntervalSince1970: TimeInterval(s))) }
    private var width: NSLayoutConstraint!, calm: (() -> Void)?, stays = false
    override init(frame: CGRect) {
        super.init(frame: frame); isUserInteractionEnabled = false; low.alpha = 0
        // Dark before the first line begins: a news channel has its white band right behind it.
        shade.colors = [UIColor.clear, UIColor(white: 0, alpha: 0.75), UIColor(white: 0, alpha: 0.9)].map(\.cgColor); shade.locations = [0, 0.38, 1]; low.layer.addSublayer(shade); track.backgroundColor = UIColor(white: 1, alpha: 0.3); track.layer.cornerRadius = 4; track.clipsToBounds = true; done.backgroundColor = Look.amber
        for l in [time, left] { l.font = .monospacedDigitSystemFont(ofSize: 28, weight: .medium) }; title.accessibilityIdentifier = "title"; word.accessibilityIdentifier = "word"; time.accessibilityIdentifier = "time"
        put(low, [low.leadingAnchor.constraint(equalTo: leadingAnchor), low.trailingAnchor.constraint(equalTo: trailingAnchor), low.bottomAnchor.constraint(equalTo: bottomAnchor), low.heightAnchor.constraint(equalToConstant: 420)])
        let row = UIStackView(arrangedSubviews: [sub, times]); row.spacing = 20; row.alignment = .firstBaseline
        // The times stay whole however long the title is.
        times.setContentCompressionResistancePriority(.required, for: .horizontal); sub.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        let s = UIStackView(arrangedSubviews: [word, title, row, about]); s.axis = .vertical; s.spacing = 6; s.alignment = .leading; s.setCustomSpacing(12, after: row); about.accessibilityIdentifier = "about"
        low.addSubview(s); low.addSubview(track) // each is laid out by the other
        low.put(s, [s.leadingAnchor.constraint(equalTo: low.leadingAnchor, constant: 90), s.trailingAnchor.constraint(equalTo: low.trailingAnchor, constant: -90), s.bottomAnchor.constraint(equalTo: track.topAnchor, constant: -28)])
        low.put(track, [track.leadingAnchor.constraint(equalTo: s.leadingAnchor), track.trailingAnchor.constraint(equalTo: s.trailingAnchor), track.heightAnchor.constraint(equalToConstant: 8), track.bottomAnchor.constraint(equalTo: low.bottomAnchor, constant: -116)])
        width = done.widthAnchor.constraint(equalToConstant: 0); track.put(done, [done.leadingAnchor.constraint(equalTo: track.leadingAnchor), done.topAnchor.constraint(equalTo: track.topAnchor), done.bottomAnchor.constraint(equalTo: track.bottomAnchor), width])
        low.put(time, [time.leadingAnchor.constraint(equalTo: s.leadingAnchor), time.trailingAnchor.constraint(lessThanOrEqualTo: s.trailingAnchor), time.topAnchor.constraint(equalTo: track.bottomAnchor, constant: 14)]); low.put(left, [left.trailingAnchor.constraint(equalTo: s.trailingAnchor), left.topAnchor.constraint(equalTo: time.topAnchor)])
        put(spin, [spin.centerXAnchor.constraint(equalTo: centerXAnchor), spin.centerYAnchor.constraint(equalTo: centerYAnchor)])
    }
    required init?(coder: NSCoder) { fatalError() }
    override func layoutSubviews() { super.layoutSubviews(); CATransaction.begin(); CATransaction.setDisableActions(true); shade.frame = low.bounds; CATransaction.commit() }

    private static func clock(_ ms: Int) -> String { let s = max(0, ms) / 1000; return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60) }
    func show(_ x: Session, _ aim: Int?) {
        let s = x.status; guard let i = s.item else { return }
        let now = Int64(Date().timeIntervalSince1970), a = i.live ? air.flatMap { $0.over(now) ? nil : $0 } : nil, on = a.flatMap { $0.title.isEmpty ? nil : $0 }
        if air != nil, a == nil { again() }
        title.text = i.title; sub.text = on?.title ?? i.sub; sub.isHidden = sub.text?.isEmpty != false
        sub.textColor = on == nil ? UIColor(white: 1, alpha: 0.75) : .white; times.text = on.map { Self.times($0.from, $0.to) }; times.isHidden = on == nil
        let film = !i.live && s.dur > 0, at = aim ?? (s.phase == .ended ? s.dur : s.pos)
        track.isHidden = !film && on == nil; time.isHidden = !film && a?.next.isEmpty != false; left.isHidden = !film
        if film { time.text = Self.clock(at); left.text = "-" + Self.clock(s.dur - at); layoutIfNeeded(); width.constant = track.bounds.width * min(1, CGFloat(at) / CGFloat(s.dur)) }
        else if let a {
            if !a.next.isEmpty { time.text = Said.say("tv.next_at", Self.hour(a.nextFrom), a.next) }
            if let on { layoutIfNeeded(); width.constant = track.bounds.width * min(1, max(0, CGFloat(now - on.from) / CGFloat(max(1, on.to - on.from)))) }
        }
        word.textColor = aim == nil ? Look.amber : .white
        word.text = x.asking ? nil : trouble(x)
        word.isHidden = word.text == nil
        about.text = word.isHidden && !x.asking ? on?.about : nil; about.isHidden = about.text?.isEmpty != false
        if x.asking { title.text = Said.say("tv.still"); sub.text = Said.say("tv.still_help"); sub.isHidden = false; sub.textColor = .white; times.isHidden = true }
        let wait = s.phase == .opening || s.phase == .waiting; if wait { spin.startAnimating() } else { spin.stopAnimating() }
        stays = wait || s.phase == .failed || s.phase == .paused || s.phase == .ended || aim != nil || x.asking || Home.one.player.dark
        if stays { calm?(); calm = nil; fade(1) } else if calm == nil, low.alpha > 0 { poke() }
    }
    private func trouble(_ x: Session) -> String? {
        let s = x.status
        if let c = x.countdown, let n = x.next { return Said.say("tv.next_in", n.sub.isEmpty ? n.title : n.sub, "\(c)") }
        switch s.phase {
        case .opening: return Said.say("tv.opening")
        case .waiting: return Said.say(s.why == nil ? "tv.waiting" : "tv.lost")
        case .paused: return Said.say("paused")
        case .failed:
            let k = ["no_network": "atv.no_network", "refused": "tv.refused", "not_found": "tv.not_found", "unsupported": "atv.unsupported"][s.why ?? ""] ?? "tv.unavailable"
            return Said.say(k) + ". " + Said.say("atv.failed_help")
        default: return nil
        }
    }
    private func again() { if !asked { asked = true; onAsk() } }
    func poke() { if low.alpha == 0 { again() }; calm?(); fade(1); calm = after(4000) { [weak self] in guard let self else { return }; calm = nil; if !stays { fade(0) } } }
    private func fade(_ a: CGFloat) { if low.alpha != a { UIView.animate(withDuration: 0.25, delay: 0, options: .beginFromCurrentState) { self.low.alpha = a } } }
}

/// Choices along the right side of the picture. Back closes it.
final class Panel: UIViewController, UITableViewDataSource, UITableViewDelegate {
    private var parts: [(String, [Row])]; private let table = UITableView(frame: .zero, style: .grouped)
    init(_ p: [(String, [Row])]) { parts = p; super.init(nibName: nil, bundle: nil); modalPresentationStyle = .overFullScreen; modalTransitionStyle = .crossDissolve }
    required init?(coder: NSCoder) { fatalError() }
    override func viewDidLoad() {
        super.viewDidLoad()
        let b = UIVisualEffectView(effect: UIBlurEffect(style: .dark)); b.layer.cornerRadius = 36; b.clipsToBounds = true
        view.put(b, [b.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -60), b.topAnchor.constraint(equalTo: view.topAnchor, constant: 60), b.bottomAnchor.constraint(equalTo: view.bottomAnchor, constant: -60), b.widthAnchor.constraint(equalToConstant: 720)])
        table.dataSource = self; table.delegate = self; table.remembersLastFocusedIndexPath = true; table.rowHeight = 70; table.backgroundColor = .clear; table.register(UITableViewCell.self, forCellReuseIdentifier: "p"); let c = b.contentView
        c.put(table, [table.leadingAnchor.constraint(equalTo: c.leadingAnchor, constant: 40), table.trailingAnchor.constraint(equalTo: c.trailingAnchor, constant: -40), table.topAnchor.constraint(equalTo: c.topAnchor, constant: 20), table.bottomAnchor.constraint(equalTo: c.bottomAnchor)])
        if let r = on(0) { table.scrollToRow(at: r, at: .middle, animated: false) }
    }
    private func on(_ s: Int) -> IndexPath? { parts[s].1.firstIndex(where: \.on).map { IndexPath(row: $0, section: s) } }
    func indexPathForPreferredFocusedView(in t: UITableView) -> IndexPath? { on(0) }
    func numberOfSections(in t: UITableView) -> Int { parts.count }
    func tableView(_ t: UITableView, titleForHeaderInSection s: Int) -> String? { parts[s].0 }
    func tableView(_ t: UITableView, numberOfRowsInSection s: Int) -> Int { parts[s].1.count }
    func tableView(_ t: UITableView, cellForRowAt i: IndexPath) -> UITableViewCell { let c = t.dequeueReusableCell(withIdentifier: "p", for: i); var x = c.defaultContentConfiguration(); x.text = parts[i.section].1[i.row].name; x.textProperties.font = .systemFont(ofSize: 28); x.textProperties.numberOfLines = 1; c.contentConfiguration = x; c.accessoryType = parts[i.section].1[i.row].on ? .checkmark : .none; return c }
    func tableView(_ t: UITableView, didSelectRowAt i: IndexPath) { parts[i.section].1[i.row].act(); dismiss(animated: true) }
}
