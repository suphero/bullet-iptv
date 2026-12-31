import UIKit

struct Row { let name: String; var value = ""; var on = false; var act: () -> Void = {} }

/// How the last download went, in one line.
func ago(_ then: Int64) -> String {
    let m = Int((clock() - then) / 60_000)
    return m < 2 ? Said.say("just_now") : m < 60 ? Said.count("minutes_ago", m) : m < 48 * 60 ? Said.count("hours_ago", m / 60) : Said.count("days_ago", m / 1440)
}
func day(_ s: Int64) -> String {
    let d = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: Double(s)))
    return Said.say("date_n", String(format: "%02d", d.day!), String(format: "%02d", d.month!), "\(d.year!)")
}
func lately() -> String { let r = Home.one.renewal!; return r.busy ? Said.say("getting_the_list") : lately(r.why, r.last) }
func lately(_ why: String, _ last: Int64) -> String {
    switch why {
    case "": break
    case "refused": return Said.say("the_provider_refused_check_the_address")
    case "not_found": return Said.say("there_is_no_list_at_this_address")
    case "no_network": return Said.say("no_internet_connection")
    case "unavailable": return Said.say("the_provider_does_not_answer_right_now")
    case "not_a_list", "empty": return Said.say("the_address_did_not_give_a_channel")
    case "too_big": return Said.say("the_list_is_larger_than_100_mb")
    default: return Said.say("the_download_was_cut_off_it_will")
    }
    if last == 0 { return Said.say("not_refreshed_yet") }
    return Said.say("refreshed", ago(last))
}

/// Rows, and pages of rows behind them.
class Settings: Page, UITableViewDataSource, UITableViewDelegate {
    private let table = UITableView(frame: .zero, style: .grouped); private var rows: [Row] = []; private let head: String, make: (Settings) -> [Row]
    init(_ head: String = "", _ make: @escaping (Settings) -> [Row] = { $0.root() }) { self.head = head; self.make = make; super.init(nibName: nil, bundle: nil) }
    required init?(coder: NSCoder) { fatalError() }
    override var isSettings: Bool { true }
    private var groups: [[(name: String, hidden: Bool)]] = [[], [], []]

    override func viewDidLoad() {
        table.dataSource = self; table.delegate = self; table.rowHeight = 76; table.remembersLastFocusedIndexPath = true; table.register(UITableViewCell.self, forCellReuseIdentifier: "r"); table.backgroundColor = .clear
        let t = Look.label(48, .bold); t.text = head; let g = view.safeAreaLayoutGuide
        view.put(t, [t.topAnchor.constraint(equalTo: g.topAnchor), t.centerXAnchor.constraint(equalTo: view.centerXAnchor)])
        view.put(table, [table.topAnchor.constraint(equalTo: head.isEmpty ? g.topAnchor : t.bottomAnchor, constant: 10), table.bottomAnchor.constraint(equalTo: view.bottomAnchor), table.centerXAnchor.constraint(equalTo: view.centerXAnchor), table.widthAnchor.constraint(equalToConstant: 1300)])
        super.viewDidLoad()
    }
    override func refresh(_ newList: Bool) {
        again()
        Home.one.book.ask({ k in (0..<3).map { kind in k.ask(.allGroups, UInt32(kind)).map { (k.text(.group, $0), k.ask(.group, $0)[2] == 1) } } }) { [weak self] in self?.groups = $0.map { $0.map { (name: $0.0, hidden: $0.1) } }; self?.again() }
    }
    override func viewWillAppear(_ a: Bool) { super.viewWillAppear(a); refresh(false) }
    /// The PIN counts for the page it was entered on or that it opened, until that is left.
    override func viewWillDisappear(_ a: Bool) { super.viewWillDisappear(a); if !head.isEmpty, presentedViewController == nil { Home.one.gate.close() } }
    /// Rows change in place, so that the focus stays where it is.
    func again() {
        let old = rows.count; rows = make(self)
        if rows.count != old { table.reloadData() } else { for i in table.indexPathsForVisibleRows ?? [] { if let c = table.cellForRow(at: i) { fill(c, rows[i.row]) } } }
    }
    private func go(_ head: String, _ rows: @escaping (Settings) -> [Row]) { navigationController?.pushViewController(Settings(head, rows), animated: true) }
    private func pick(_ name: String, _ on: Bool, _ act: @escaping () -> Void) -> Row { Row(name: name, on: on) { [weak self] in act(); self?.navigationController?.popViewController(animated: true) } }

    private func root() -> [Row] {
        let h = Home.one, sizes = ["small", "medium", "large"].map { Said.say($0) }
        var all: [Row] = []
        if h.list.asked != nil { all.append(Row(name: Said.say("this_list_is_much_shorter")) { h.askShorter() }) }
        let used = h.lists.shown.count > 1 ? h.lists.shown.first(where: \.used) : nil
        all.append(Row(name: Said.say("list"), value: used.map { Said.say("tv.list_n", "\($0.id)") } ?? (h.renewal.hasUrl ? lately() : h.list.count > 0 ? Said.say("tv.entries", "\(h.list.count)") : "")) { [unowned self] in go(Said.say("list")) { $0.listRows() } })
        if !h.ofList.isEmpty { all.append(Row(name: Said.say("tv.guide"), value: Said.say("guide_from_list"))) }
        else if !h.guide.hasUrl { all.append(Row(name: Said.say("tv.guide"), value: Said.say("guide_none")) { h.askGuide() }) }
        else { all.append(Row(name: Said.say("tv.guide"), value: guideLately()) { [unowned self] in go(Said.say("tv.guide")) { $0.guideRows() } }) }
        all.append(Row(name: Said.say("groups_and_pin"), value: shown(groups.flatMap { $0 })) { [unowned self] in go(Said.say("groups_and_pin")) { $0.groupRows() } })
        all.append(Row(name: Said.say("subtitle_size"), value: sizes[h.size]) { [unowned self] in go(Said.say("subtitle_size")) { s in sizes.enumerated().map { i, n in s.pick(n, i == h.size) { h.resize(i) } } } })
        func after(_ hours: Int) -> String { hours == 0 ? Said.say("off") : Said.count("tv.alone_after", hours) }
        all.append(Row(name: Said.say("tv.alone"), value: after(h.session.alone)) { [unowned self] in go(Said.say("tv.alone")) { s in [1, 2, 3, 4, 6, 0].map { n in s.pick(after(n), n == h.session.alone) { h.session.leave(n) } } } })
        all.append(Row(name: Said.say("app_language"), value: Said.all.first { $0.code == Said.lang }?.name ?? "") { [unowned self] in go(Said.say("app_language")) { s in Said.all.map { l in Row(name: l.name, on: l.code == Said.lang) { Said.speak(l.code); (s.tabBarController as? Tabs)?.speak(5) } } } })
        all.append(Row(name: Said.say("atv.clear_history")) { [unowned self] in go(Said.say("atv.clear_history")) { s in [
            Row(name: Said.say("atv.continue_cleared")) { [unowned s] in s.sure { h.house.offAll() } },
            Row(name: Said.say("atv.recent_cleared")) { [unowned s] in s.sure { h.house.unseen(nil) } }] } })
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        all.append(Row(name: Said.say("about"), value: version) { [unowned self] in go(Said.say("about")) { _ in [
            Row(name: Said.say("privacy"), value: "github.com/suphero/bullet-iptv/PRIVACY.md"), // the Apple TV has no browser
            Row(name: Said.say("licences"), value: "github.com/suphero/bullet-iptv"),
            Row(name: Said.say("version"), value: version)] } })
        return all
    }
    private func shown(_ g: [(name: String, hidden: Bool)]) -> String { let hidden = g.filter(\.hidden).count; return g.isEmpty ? "" : Said.say("shown_hidden", "\(g.count - hidden)", "\(hidden)") }
    private func groupRows() -> [Row] {
        let h = Home.one; var all: [Row] = []
        for (kind, k) in ["live_groups", "film_groups", "show_groups"].enumerated() where !groups[kind].isEmpty {
            all.append(Row(name: Said.say(k), value: shown(groups[kind])) { [unowned self] in go(Said.say(k)) { $0.toggles(kind) } })
        }
        all.append(Row(name: Said.say("tv.pin"), value: Said.say(h.gate.on ? "tv.pin_on" : "tv.pin_off")) { [unowned self] in
            if h.gate.on { h.gate.through { h.afterPin { self.go(Said.say("tv.pin")) { $0.pinRows() } } } } else { h.gate.choose { [weak self] in self?.again() } }
        })
        return all
    }
    private func sure(_ act: @escaping () -> Void) {
        let a = UIAlertController(title: Said.say("clear_them_all"), message: nil, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: Said.say("clear_all"), style: .destructive) { _ in act() }); a.addAction(UIAlertAction(title: Said.say("cancel"), style: .cancel)); present(a, animated: true)
    }
    private func toggles(_ kind: Int) -> [Row] {
        let g = groups[kind], any = g.contains { !$0.hidden }
        func put(_ names: Set<String>, _ hide: Bool) { groups[kind] = g.map { (name: $0.name, hidden: names.contains($0.name) ? hide : $0.hidden) }; again(); Home.one.house.hide(kind, Array(names), hide) }
        func set(_ names: Set<String>, _ hide: Bool) { if hide { put(names, true) } else { Home.one.gate.through { put(names, false) } } }
        return g.isEmpty ? [] : [Row(name: Said.say(any ? "hide_all" : "show_all")) { set(Set(g.map(\.name)), any) }] + g.map { x in Row(name: x.name, on: !x.hidden) { set([x.name], !x.hidden) } }
    }
    private func pinRows() -> [Row] {
        let g = Home.one.gate
        func leave() { navigationController?.popViewController(animated: true) }
        return [Row(name: Said.say("tv.pin_change")) { if g.passed { g.choose {} } else { leave() } }, Row(name: Said.say("tv.pin_remove")) { _ = g.remove(); leave() }]
    }
    private func guideRows() -> [Row] {
        let h = Home.one; guard h.guide.hasUrl else { return [Row(name: Said.say("guide_address"), value: Said.say("guide_none")) { h.askGuide() }] }
        return [Row(name: Said.say("guide_address"), value: Said.say("atv.saved")) { h.askGuide() },
                Row(name: Said.say("refresh_now"), value: guideLately()) { _ = h.guide.refresh() },
                Row(name: Said.say("forget_the_address")) { [unowned self] in askForget(nil) { h.guide.forget() } }]
    }
    /// An address cannot be read again anywhere, so one press is not enough.
    private func askForget(_ note: String?, _ act: @escaping () -> Void) {
        let a = UIAlertController(title: Said.say("forget_the_address"), message: note, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: Said.say("forget_the_address"), style: .destructive) { _ in act() }); a.addAction(UIAlertAction(title: Said.say("cancel"), style: .cancel)); present(a, animated: true)
    }
    private func guideLately() -> String {
        let r = Home.one.guide!, why = r.why.isEmpty ? Home.one.guideFile.partly : r.why
        return r.busy ? Said.say("guide_getting") : ["not_a_guide", "not_found", "too_big"].contains(why) ? Said.say("guide_not_a_guide") : lately(why, r.last)
    }
    private func listsRows() -> [Row] {
        let h = Home.one, l = h.lists!
        func state(_ x: Lists.Shown) -> String { x.coming ? Said.say("getting_the_list") : x.count > 0 ? Said.say("tv.entries", "\(x.count)") : x.why.isEmpty ? "" : lately(x.why, 0) }
        var all = l.shown.map { x in Row(name: Said.say("tv.list_n", "\(x.id)"), value: state(x), on: x.used) { if let no = l.use(x.id) { h.say(Said.say(no == "playing" ? "close_the_stream_first_your_subscription_plays" : "tv.list_empty")) } } }
        if l.canAdd { all.append(Row(name: Said.say("tv.add_list")) { [unowned self] in go(Said.say("tv.add_list")) { s in let back = { [weak s] in _ = s?.navigationController?.popViewController(animated: true) }; return [
            Row(name: Said.say("list_address"), value: Said.say("paste_the_address_from_your_provider")) { h.askAddress(added: back) },
            Row(name: Said.say("sign_in"), value: Said.say("sign_in_help")) { h.askAccount(added: back) }] } }) }
        if l.shown.count > 1 { all.append(Row(name: Said.say("tv.remove_list")) { [unowned self] in go(Said.say("tv.remove_list")) { $0.removeRows() } }) }
        return all
    }
    private func removeRows() -> [Row] {
        Home.one.lists.shown.filter { !$0.used }.map { x in let name = Said.say("tv.list_n", "\(x.id)"); return Row(name: name, value: x.count > 0 ? Said.say("tv.entries", "\(x.count)") : "") { [unowned self] in
            let a = UIAlertController(title: Said.say("tv.remove_ask", name), message: nil, preferredStyle: .alert)
            a.addAction(UIAlertAction(title: Said.say("tv.remove"), style: .destructive) { [weak self] _ in _ = Home.one.lists.drop(x.id); if Home.one.lists.shown.count < 2 { self?.navigationController?.popViewController(animated: true) } })
            a.addAction(UIAlertAction(title: Said.say("cancel"), style: .cancel)); present(a, animated: true)
        } }
    }
    private func listRows() -> [Row] {
        let h = Home.one, r = h.renewal!; var all: [Row] = []
        all.append(Row(name: Said.say("list_address"), value: Said.say(r.hasUrl ? "atv.saved" : "paste_the_address_from_your_provider")) { h.askAddress() })
        if !r.hasUrl { all.append(Row(name: Said.say("sign_in"), value: Said.say("sign_in_help")) { h.askAccount() }) }
        if r.hasUrl {
            all.append(Row(name: Said.say("refresh_now"), value: lately()) { _ = r.refresh() })
            func often(_ x: Int) -> String { Said.say([12: "every_12_hours", 24: "every_day", 168: "every_week"][x] ?? "only_by_hand") }
            all.append(Row(name: Said.say("how_often_to_refresh"), value: often(r.every)) { [unowned self] in go(Said.say("how_often_to_refresh")) { s in Renewal.choices.map { x in s.pick(often(x), x == r.every) { r.each(x) } } } })
        }
        if let e = endsRow() { all.append(e) }
        if let u = h.lists.shown.first(where: \.used) { all.append(Row(name: Said.say("tv.lists"), value: Said.say("tv.list_n", "\(u.id)")) { [unowned self] in go(Said.say("tv.lists")) { $0.listsRows() } }) }
        // What cannot be brought back stands last.
        if r.hasUrl { all.append(Row(name: Said.say("forget_the_address")) { [unowned self] in askForget(Said.say("the_current_list_stays_and_is_not")) { r.forget() } }) }
        return all
    }
    /// When the subscription ends: by the list itself, or asked for once by who presses it.
    private func endsRow() -> Row? {
        let h = Home.one, name = Said.say("ends")
        if h.book.ends > 0 { return Row(name: name, value: Said.say("ends_in_list", day(h.book.ends))) }
        guard let e = h.lists.now.ends, e.account else { return nil }
        let about: String
        switch e.why {
        case _ where e.busy: about = Said.say("ends_asking")
        case "": about = !e.known ? Said.say("ends_ask") : e.at == 0 ? Said.say("ends_never", ago(e.asked)) : Said.say(e.at * 1000 < clock() ? "ends_over" : "ends_date", day(e.at), ago(e.asked))
        case "refused": about = Said.say("the_provider_refused_check_the_address")
        case "no_network": about = Said.say("no_internet_connection")
        case "odd", "not_found": about = Said.say("ends_odd")
        default: about = Said.say("the_provider_does_not_answer_right_now")
        }
        return Row(name: name, value: about) { [unowned self] in
            guard let why = e.ask(), let text = ["playing": "close_the_stream_first_your_subscription_plays", "soon": "ends_soon", "busy": "ends_busy"][why] else { return }
            let a = UIAlertController(title: Said.say(text), message: nil, preferredStyle: .alert); a.addAction(UIAlertAction(title: "OK", style: .cancel)); present(a, animated: true)
        }
    }

    func tableView(_ t: UITableView, numberOfRowsInSection s: Int) -> Int { rows.count }
    func tableView(_ t: UITableView, cellForRowAt i: IndexPath) -> UITableViewCell { let c = t.dequeueReusableCell(withIdentifier: "r", for: i); fill(c, rows[i.row]); return c }
    private func fill(_ c: UITableViewCell, _ r: Row) {
        var x = UIListContentConfiguration.valueCell(); x.text = r.name; x.secondaryText = r.value; x.textProperties.font = .systemFont(ofSize: 32); x.secondaryTextProperties.font = .systemFont(ofSize: 28); x.textProperties.numberOfLines = 1; x.secondaryTextProperties.numberOfLines = 1
        c.contentConfiguration = x; c.accessoryType = r.on ? .checkmark : .none
    }
    func tableView(_ t: UITableView, didSelectRowAt i: IndexPath) { rows[i.row].act(); if view.window != nil { again() } }
}
