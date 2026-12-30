import UIKit

/// One film, or one series with its seasons and episodes.
final class Detail: Page, UITableViewDataSource, UITableViewDelegate {
    private let rec: UInt32; private var coming: UInt32, going = false, seasons: [UInt32] = [], season = 0, episodes: [UInt32] = [], cards: [UInt32: Card] = [:], stills = false, me: Tile?, group = "", newest = false
    private let poster = UIImageView(), name = Look.label(60, .bold, lines: 2), facts = Look.label(30, .regular, Look.muted), buttons = UIStackView(), tabs = UIStackView(), scroll = UIScrollView(), turn = UIButton(configuration: .gray()), line = UIStackView(), table = UITableView(frame: .zero, style: .plain)
    init(_ r: UInt32) { rec = r; coming = r; super.init(nibName: nil, bundle: nil); modalPresentationStyle = .fullScreen }
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        poster.contentMode = .scaleAspectFill; poster.backgroundColor = Look.card; poster.layer.cornerRadius = 14; poster.clipsToBounds = true
        buttons.spacing = 24; tabs.spacing = 16; line.spacing = 24; line.alignment = .center
        turn.setContentHuggingPriority(.required, for: .horizontal); turn.setContentCompressionResistancePriority(.required, for: .horizontal)
        turn.addAction(UIAction { [weak self] _ in if let self { Home.one.order(!newest) } }, for: .primaryActionTriggered)
        table.dataSource = self; table.delegate = self; table.backgroundColor = .clear; table.rowHeight = 148; table.remembersLastFocusedIndexPath = true; table.register(Line.self, forCellReuseIdentifier: "e")
        let g = view.safeAreaLayoutGuide
        view.put(poster, [poster.leadingAnchor.constraint(equalTo: g.leadingAnchor), poster.topAnchor.constraint(equalTo: g.topAnchor, constant: 20), poster.widthAnchor.constraint(equalToConstant: 460), poster.heightAnchor.constraint(equalToConstant: 690)])
        scroll.put(tabs, [tabs.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor, constant: 8), tabs.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor), tabs.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor, constant: 12), tabs.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor, constant: -12), tabs.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor, constant: -24)])
        line.addArrangedSubview(scroll); line.addArrangedSubview(turn)
        let row = UIView() // as wide as the buttons need
        let s = UIStackView(arrangedSubviews: [name, facts, row, line, table]); s.axis = .vertical; s.spacing = 18; s.alignment = .fill; s.setCustomSpacing(34, after: facts); s.setCustomSpacing(22, after: row); s.setCustomSpacing(6, after: line)
        row.put(buttons, [buttons.leadingAnchor.constraint(equalTo: row.leadingAnchor), buttons.topAnchor.constraint(equalTo: row.topAnchor), buttons.bottomAnchor.constraint(equalTo: row.bottomAnchor), buttons.trailingAnchor.constraint(lessThanOrEqualTo: row.trailingAnchor)])
        view.put(s, [s.leadingAnchor.constraint(equalTo: poster.trailingAnchor, constant: 70), s.trailingAnchor.constraint(equalTo: g.trailingAnchor), s.topAnchor.constraint(equalTo: poster.topAnchor), scroll.heightAnchor.constraint(equalToConstant: 94)])
        let end = table.bottomAnchor.constraint(equalTo: view.bottomAnchor); end.priority = .defaultHigh; end.isActive = true
        line.isHidden = true; table.isHidden = true
        super.viewDidLoad()
    }
    override var preferredFocusEnvironments: [UIFocusEnvironment] { [buttons] }

    override func refresh(_ newList: Bool) {
        if newList, me != nil { presentingViewController?.dismiss(animated: true); return } // the number means another entry now
        let r = rec, open = seasons.indices.contains(season) ? seasons[season] : nil
        Home.one.book.ask({ k -> (Tile?, UInt32, [UInt32], UInt32, [UInt32], [Card], Bool, String, Bool, Bool) in
            let n = k.ask(.nextUp, r).first ?? r, c = k.card(r), at = open ?? UInt32(k.card(n)?.season ?? 0), e = k.ask(.episodes, r, at)
            // Many lists give every episode the poster of the series: the same picture again and again says nothing.
            let own = Set((e.count > 1 ? Array(e.prefix(12)) : e + [r]).compactMap { k.card($0).flatMap { k.address($0.logo) } }).count > 1
            return (c.map { Tile(card: $0, logo: k.address($0.logo)) }, n, k.ask(.seasons, r), at, e, (e + [n]).compactMap(k.card), k.ask(.goingOn).contains(n), c.map { k.text(.group, $0.group) } ?? "", k.ask(.newest).first == 1, own)
        }) { [weak self] t, n, s, at, e, c, on, g, order, own in
            guard let self else { return }
            let first = me == nil, turned = order != newest
            me = t; coming = n; seasons = s; season = s.firstIndex(of: at) ?? 0; episodes = e; stills = own; going = on; group = g; newest = order; cards = Dictionary(c.map { ($0.rec, $0) }, uniquingKeysWith: { $1 }); draw(first)
            if turned, !first { scroll.setContentOffset(.zero, animated: false); toNext() }
        }
    }
    private func draw(_ first: Bool) {
        guard let c = me?.card else { return }
        name.text = c.title
        var f = c.year > 0 ? ["\(c.year)"] : []; if !group.isEmpty { f.append(group) }; if c.kind == .show { f.append(Said.count("episodes", c.episodes)) } else if c.begun { f.append(Said.count("minutes_left", (c.dur - c.pos + 59) / 60)) }
        facts.text = f.joined(separator: ", ")
        if first, let l = me?.logo { _ = Pictures.all.get(l, CGSize(width: 460, height: 690), whole: false) { [weak self] in self?.poster.image = $0 } }
        let n = cards[coming] ?? c, rec = rec, coming = coming
        var all: [(String, () -> Void)] = [(c.kind == .show ? Said.say(n.begun ? "continue_episode" : "play_episode", n.number.map(String.init) ?? "").trimmingCharacters(in: .whitespaces) : Said.say(n.begun ? "continue" : "play"), { Home.one.play(coming) })]
        if n.begun { all.append((Said.say("from_the_start"), { Home.one.play(coming, from: 0) })) }
        all.append((Said.say(c.mine ? "remove_from_my_list" : "add_to_my_list"), { Home.one.mine(rec, !c.mine) }))
        if going { all.append((Said.say("atv.remove_continue"), { Home.one.off(coming) })) }
        // The buttons stay the same ones, so that the focus stays where it is.
        while buttons.arrangedSubviews.count > all.count { buttons.arrangedSubviews.last?.removeFromSuperview() }
        for (i, (t, act)) in all.enumerated() {
            let b = i < buttons.arrangedSubviews.count ? buttons.arrangedSubviews[i] as! UIButton : { let b = UIButton(configuration: .gray()); buttons.addArrangedSubview(b); return b }()
            b.configuration?.title = t; b.configuration?.titleLineBreakMode = .byTruncatingTail; b.removeAction(identifiedBy: .init("do"), for: .primaryActionTriggered); b.addAction(UIAction(identifier: .init("do")) { _ in act() }, for: .primaryActionTriggered)
        }
        line.isHidden = seasons.count < 2 && episodes.count < 2; tabs.isHidden = seasons.count < 2; turn.configuration?.title = Said.say(newest ? "oldest_first" : "newest_first"); table.isHidden = episodes.isEmpty
        if tabs.arrangedSubviews.count != seasons.count {
            tabs.arrangedSubviews.forEach { $0.removeFromSuperview() }
            for i in seasons.indices { let b = UIButton(configuration: .plain()); b.addAction(UIAction { [weak self] _ in self?.choose(i) }, for: .primaryActionTriggered); tabs.addArrangedSubview(b) }
        }
        for (i, v) in tabs.arrangedSubviews.enumerated() { let b = v as! UIButton; b.configuration?.title = Said.say("season_n", "\(seasons[i])"); b.configuration?.baseForegroundColor = i == season ? Look.amber : Look.muted }
        table.reloadData()
        if first { toNext(); setNeedsFocusUpdate() }
    }
    /// In the middle: tvOS fades what touches the upper edge, and the one before it, watched, stays in sight.
    private func toNext() { if let i = episodes.firstIndex(of: coming) { view.layoutIfNeeded(); table.scrollToRow(at: IndexPath(row: i, section: 0), at: .middle, animated: false) } }
    private func choose(_ i: Int) { season = i; refresh(false); table.setContentOffset(.zero, animated: false) }

    func tableView(_ t: UITableView, numberOfRowsInSection s: Int) -> Int { episodes.count }
    func tableView(_ t: UITableView, cellForRowAt i: IndexPath) -> UITableViewCell {
        let c = t.dequeueReusableCell(withIdentifier: "e", for: i) as! Line
        if let e = cards[episodes[i.row]] { c.show(e, still: stills) }
        return c
    }
    func tableView(_ t: UITableView, didSelectRowAt i: IndexPath) { Home.one.play(episodes[i.row]) }
    func indexPathForPreferredFocusedView(in t: UITableView) -> IndexPath? { episodes.firstIndex(of: coming).map { IndexPath(row: $0, section: 0) } }
}

/// An episode: its picture or its number, its name, and how far it was watched. One that was watched to the end steps back.
private final class Line: UITableViewCell {
    private static let size = CGSize(width: 214, height: 120)
    private let still = UIImageView(), number = Look.label(56, .bold), veil = UIView(), check = UIImageView(image: UIImage(systemName: "checkmark.circle.fill", withConfiguration: UIImage.SymbolConfiguration(paletteColors: [Look.ground, Look.amber]))), bar = UIView(), part = UIView(), name = Look.label(32, .semibold), note = Look.label(25, .regular, Look.muted)
    private var cancel: (() -> Void)?, width: NSLayoutConstraint!, rec: UInt32 = .max, done = false

    override init(style: UITableViewCell.CellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear; still.backgroundColor = Look.card; still.contentMode = .scaleAspectFill; still.layer.cornerRadius = 10; still.clipsToBounds = true
        veil.backgroundColor = UIColor(white: 0, alpha: 0.6); bar.backgroundColor = veil.backgroundColor; part.backgroundColor = Look.amber
        let v = contentView, words = UIStackView(arrangedSubviews: [name, note]); words.axis = .vertical; words.spacing = 8
        v.put(still, [still.leadingAnchor.constraint(equalTo: v.leadingAnchor, constant: 14), still.centerYAnchor.constraint(equalTo: v.centerYAnchor), still.widthAnchor.constraint(equalToConstant: Self.size.width), still.heightAnchor.constraint(equalToConstant: Self.size.height)])
        still.put(number, [number.centerXAnchor.constraint(equalTo: still.centerXAnchor), number.centerYAnchor.constraint(equalTo: still.centerYAnchor)])
        still.fill(veil)
        still.put(check, [check.trailingAnchor.constraint(equalTo: still.trailingAnchor, constant: -8), check.bottomAnchor.constraint(equalTo: still.bottomAnchor, constant: -8), check.widthAnchor.constraint(equalToConstant: 36), check.heightAnchor.constraint(equalToConstant: 36)])
        still.put(bar, [bar.leadingAnchor.constraint(equalTo: still.leadingAnchor), bar.trailingAnchor.constraint(equalTo: still.trailingAnchor), bar.bottomAnchor.constraint(equalTo: still.bottomAnchor), bar.heightAnchor.constraint(equalToConstant: 8)])
        width = part.widthAnchor.constraint(equalToConstant: 0)
        bar.put(part, [part.leadingAnchor.constraint(equalTo: bar.leadingAnchor), part.topAnchor.constraint(equalTo: bar.topAnchor), part.bottomAnchor.constraint(equalTo: bar.bottomAnchor), width])
        v.put(words, [words.leadingAnchor.constraint(equalTo: still.trailingAnchor, constant: 30), words.trailingAnchor.constraint(equalTo: v.trailingAnchor, constant: -24), words.centerYAnchor.constraint(equalTo: v.centerYAnchor)])
    }
    required init?(coder: NSCoder) { fatalError() }
    override func prepareForReuse() { super.prepareForReuse(); cancel?(); cancel = nil; rec = .max; still.image = nil }

    func show(_ e: Card, still own: Bool) {
        cancel?(); cancel = nil; rec = e.rec; done = e.done
        name.text = e.episode; name.font = .systemFont(ofSize: 32, weight: e.done ? .regular : .semibold)
        note.text = e.done ? Said.say("watched") : e.begun ? Said.count("minutes_left", (e.dur - e.pos + 59) / 60) : nil; note.isHidden = note.text == nil
        veil.isHidden = !e.done; check.isHidden = !e.done; bar.isHidden = !e.begun
        if e.begun { width.constant = Self.size.width * max(0.02, min(1, CGFloat(e.pos) / CGFloat(e.dur))) }
        still.image = nil; number.text = e.number.map(String.init); number.isHidden = false; colors()
        let r = e.rec; accessibilityLabel = [e.episode, note.text].compactMap { $0 }.joined(separator: ", ")
        if own { Home.one.book.tile(r) { [weak self] t in guard let self, rec == r, let l = t.logo else { return }
            if let i = Pictures.all.now(l, Self.size) { still.image = i; number.isHidden = true; return }
            cancel = Pictures.all.get(l, Self.size, whole: false) { [weak self] i in guard let self, rec == r, let i else { return }; still.image = i; number.isHidden = true }
        } }
    }
    /// The row under the focus is white.
    private func colors() { name.textColor = isFocused ? Look.ground : done ? Look.muted : .white; note.textColor = isFocused ? Look.ground : Look.muted }
    override func didUpdateFocus(in x: UIFocusUpdateContext, with a: UIFocusAnimationCoordinator) { super.didUpdateFocus(in: x, with: a); a.addCoordinatedAnimations { self.colors() } }
}
