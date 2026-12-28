import UIKit

/// One film, or one series with its seasons and episodes.
final class Detail: Page, UITableViewDataSource, UITableViewDelegate {
    private let rec: UInt32; private var coming: UInt32, going = false, seasons: [UInt32] = [], season = 0, episodes: [UInt32] = [], cards: [UInt32: Card] = [:], me: Tile?, group = ""
    private let poster = UIImageView(), name = Look.label(60, .bold, lines: 2), facts = Look.label(30, .regular, Look.muted), buttons = UIStackView(), tabs = UIStackView(), scroll = UIScrollView(), table = UITableView(frame: .zero, style: .plain)
    init(_ r: UInt32) { rec = r; coming = r; super.init(nibName: nil, bundle: nil); modalPresentationStyle = .fullScreen }
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        poster.contentMode = .scaleAspectFill; poster.backgroundColor = Look.card; poster.layer.cornerRadius = 14; poster.clipsToBounds = true
        buttons.spacing = 24; tabs.spacing = 16; scroll.clipsToBounds = false
        table.dataSource = self; table.delegate = self; table.backgroundColor = .clear; table.rowHeight = 72; table.remembersLastFocusedIndexPath = true; table.register(UITableViewCell.self, forCellReuseIdentifier: "e")
        let g = view.safeAreaLayoutGuide
        view.put(poster, [poster.leadingAnchor.constraint(equalTo: g.leadingAnchor), poster.topAnchor.constraint(equalTo: g.topAnchor, constant: 20), poster.widthAnchor.constraint(equalToConstant: 460), poster.heightAnchor.constraint(equalToConstant: 690)])
        scroll.put(tabs, [tabs.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor), tabs.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor), tabs.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor), tabs.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor), tabs.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor)])
        let row = UIView() // as wide as the buttons need
        let s = UIStackView(arrangedSubviews: [name, facts, row, scroll, table]); s.axis = .vertical; s.spacing = 18; s.alignment = .fill; s.setCustomSpacing(34, after: facts); s.setCustomSpacing(34, after: row)
        row.put(buttons, [buttons.leadingAnchor.constraint(equalTo: row.leadingAnchor), buttons.topAnchor.constraint(equalTo: row.topAnchor), buttons.bottomAnchor.constraint(equalTo: row.bottomAnchor), buttons.trailingAnchor.constraint(lessThanOrEqualTo: row.trailingAnchor)])
        view.put(s, [s.leadingAnchor.constraint(equalTo: poster.trailingAnchor, constant: 70), s.trailingAnchor.constraint(equalTo: g.trailingAnchor), s.topAnchor.constraint(equalTo: poster.topAnchor), scroll.heightAnchor.constraint(equalToConstant: 70)])
        let end = table.bottomAnchor.constraint(equalTo: view.bottomAnchor); end.priority = .defaultHigh; end.isActive = true
        scroll.isHidden = true; table.isHidden = true
        super.viewDidLoad()
    }
    override var preferredFocusEnvironments: [UIFocusEnvironment] { [buttons] }

    override func refresh(_ newList: Bool) {
        if newList, me != nil { presentingViewController?.dismiss(animated: true); return } // the number means another entry now
        let r = rec, open = seasons.indices.contains(season) ? seasons[season] : nil
        Home.one.book.ask({ k -> (Tile?, UInt32, [UInt32], UInt32, [UInt32], [Card], Bool, String) in
            let n = k.ask(.nextUp, r).first ?? r, c = k.card(r), at = open ?? UInt32(k.card(n)?.season ?? 0), e = k.ask(.episodes, r, at)
            return (c.map { Tile(card: $0, logo: k.address($0.logo)) }, n, k.ask(.seasons, r), at, e, (e + [n]).compactMap(k.card), k.ask(.goingOn).contains(n), c.map { k.text(.group, $0.group) } ?? "")
        }) { [weak self] t, n, s, at, e, c, on, g in
            guard let self else { return }
            let first = me == nil
            me = t; coming = n; seasons = s; season = s.firstIndex(of: at) ?? 0; episodes = e; going = on; group = g; cards = Dictionary(c.map { ($0.rec, $0) }, uniquingKeysWith: { $1 }); draw(first)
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
        scroll.isHidden = seasons.count < 2; table.isHidden = episodes.isEmpty
        if tabs.arrangedSubviews.count != seasons.count {
            tabs.arrangedSubviews.forEach { $0.removeFromSuperview() }
            for (i, s) in seasons.enumerated() { let b = UIButton(configuration: .plain()); b.configuration?.title = Said.say("season_n", "\(s)"); b.addAction(UIAction { [weak self] _ in self?.choose(i) }, for: .primaryActionTriggered); tabs.addArrangedSubview(b) }
        }
        for (i, v) in tabs.arrangedSubviews.enumerated() { (v as! UIButton).configuration?.baseForegroundColor = i == season ? Look.amber : Look.muted }
        table.reloadData()
        if first, let i = episodes.firstIndex(of: coming) { table.scrollToRow(at: IndexPath(row: i, section: 0), at: .top, animated: false) }
        if first { setNeedsFocusUpdate() }
    }
    private func choose(_ i: Int) { season = i; refresh(false); table.setContentOffset(.zero, animated: false) }

    func tableView(_ t: UITableView, numberOfRowsInSection s: Int) -> Int { episodes.count }
    func tableView(_ t: UITableView, cellForRowAt i: IndexPath) -> UITableViewCell {
        let c = t.dequeueReusableCell(withIdentifier: "e", for: i); var x = UIListContentConfiguration.valueCell()
        if let e = cards[episodes[i.row]] { x.text = e.episode; x.secondaryText = e.done ? Said.say("watched") : e.begun ? Said.count("minutes_left", (e.dur - e.pos + 59) / 60) : nil }
        x.textProperties.font = .systemFont(ofSize: 30); x.textProperties.numberOfLines = 1; x.secondaryTextProperties.font = .systemFont(ofSize: 24); c.contentConfiguration = x; return c
    }
    func tableView(_ t: UITableView, didSelectRowAt i: IndexPath) { Home.one.play(episodes[i.row]) }
    func indexPathForPreferredFocusedView(in t: UITableView) -> IndexPath? { episodes.firstIndex(of: coming).map { IndexPath(row: $0, section: 0) } }
}
