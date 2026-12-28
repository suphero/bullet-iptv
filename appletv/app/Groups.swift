import UIKit

/// Groups on the left, what is in the chosen one on the right.
final class Groups: Page, UITableViewDataSource, UITableViewDelegate, UICollectionViewDataSource, UICollectionViewDelegate {
    private let kind: Kind; private var groups: [(id: UInt32, name: String, count: Int)] = [], recs: [UInt32] = [], at = 0
    private let table = UITableView(frame: .zero, style: .plain), nothing = Nothing(); private var grid: UICollectionView!, wait: (() -> Void)?
    init(_ k: Kind) { kind = k; super.init(nibName: nil, bundle: nil) }
    required init?(coder: NSCoder) { fatalError() }
    private var size: CGSize { kind == .live ? Look.logo : Look.poster }

    override func viewDidLoad() {
        let f = UICollectionViewFlowLayout(); f.itemSize = CGSize(width: size.width, height: size.height + 50); f.minimumInteritemSpacing = 40; f.minimumLineSpacing = 50; f.sectionInset = UIEdgeInsets(top: 30, left: 30, bottom: 60, right: 30)
        grid = UICollectionView(frame: .zero, collectionViewLayout: f); grid.backgroundColor = .clear; grid.dataSource = self; grid.delegate = self; grid.remembersLastFocusedIndexPath = true; grid.register(Cell.self, forCellWithReuseIdentifier: Cell.id)
        table.dataSource = self; table.delegate = self; table.remembersLastFocusedIndexPath = true; table.register(UITableViewCell.self, forCellReuseIdentifier: "g"); table.backgroundColor = .clear; table.rowHeight = 68
        let g = view.safeAreaLayoutGuide
        view.put(table, [table.leadingAnchor.constraint(equalTo: g.leadingAnchor), table.widthAnchor.constraint(equalToConstant: 430), table.topAnchor.constraint(equalTo: g.topAnchor), table.bottomAnchor.constraint(equalTo: view.bottomAnchor)])
        view.put(grid, [grid.leadingAnchor.constraint(equalTo: table.trailingAnchor, constant: 10), grid.trailingAnchor.constraint(equalTo: g.trailingAnchor, constant: 30), grid.topAnchor.constraint(equalTo: g.topAnchor), grid.bottomAnchor.constraint(equalTo: view.bottomAnchor)])
        view.fill(nothing); super.viewDidLoad()
    }
    override var preferredFocusEnvironments: [UIFocusEnvironment] { groups.isEmpty ? [nothing] : toGrid ? [grid] : [table] }
    override var isSettings: Bool { Home.one.book.state != .ready }

    override func refresh(_ newList: Bool) {
        let k = kind.rawValue
        if Home.one.book.state != .ready { groups = []; recs = []; table.reloadData(); grid.reloadData(); nothing.show(""); return }
        Home.one.book.ask({ c in c.ask(.groups, k).map { ($0, c.text(.group, $0), Int(c.ask(.group, $0)[1])) } }) { [weak self] g in
            guard let self else { return }
            let was = groups.indices.contains(at) ? groups[at].name : nil, same = g.map(\.1) == groups.map(\.name) && !newList
            groups = g.map { (id: $0.0, name: $0.1, count: $0.2) }; at = groups.firstIndex { $0.name == was } ?? 0
            nothing.show(groups.isEmpty ? Said.say("tv.nothing_here") : nil); table.isHidden = groups.isEmpty; grid.isHidden = groups.isEmpty
            if same { for case let c as Cell in grid.visibleCells { c.show(c.rec, size) } } else { table.reloadData(); recs = []; grid.reloadData(); fill() }
        }
    }
    private func fill() {
        guard groups.indices.contains(at) else { return }
        let g = groups[at].id
        Home.one.book.ask({ $0.ask(.items, g) }) { [weak self] r in guard let self, groups.indices.contains(at), groups[at].id == g else { return }; recs = r; grid.reloadData(); grid.setContentOffset(.zero, animated: false) }
    }

    func tableView(_ t: UITableView, numberOfRowsInSection s: Int) -> Int { groups.count }
    func tableView(_ t: UITableView, cellForRowAt i: IndexPath) -> UITableViewCell {
        let c = t.dequeueReusableCell(withIdentifier: "g", for: i); var x = UIListContentConfiguration.valueCell()
        x.text = groups[i.row].name; x.secondaryText = "\(groups[i.row].count)"; x.textProperties.font = .systemFont(ofSize: 28, weight: i.row == at ? .semibold : .regular); x.textProperties.numberOfLines = 1; x.secondaryTextProperties.font = .systemFont(ofSize: 24); x.prefersSideBySideTextAndSecondaryText = true
        x.textProperties.colorTransformer = nil; c.contentConfiguration = x; mark(c, i.row == at); return c
    }
    /// The groups are only looked through: what is in one appears when the focus rests on it.
    func tableView(_ t: UITableView, didUpdateFocusIn x: UITableViewFocusUpdateContext, with a: UIFocusAnimationCoordinator) {
        guard let i = x.nextFocusedIndexPath?.row, i != at else { return }
        let old = at; at = i; for r in [old, i] { if let c = t.cellForRow(at: IndexPath(row: r, section: 0)) { mark(c, r == at) } }
        wait?(); wait = after(120) { [weak self] in self?.fill() }
    }
    func tableView(_ t: UITableView, didSelectRowAt i: IndexPath) { if !recs.isEmpty { toGrid = true; setNeedsFocusUpdate(); updateFocusIfNeeded(); toGrid = false } }
    private var toGrid = false
    /// The chosen group is seen also while the focus is among its films.
    private func mark(_ c: UITableViewCell, _ on: Bool) { var b = UIBackgroundConfiguration.listPlainCell(); b.backgroundColor = on ? Look.card : .clear; b.cornerRadius = 14; b.backgroundColorTransformer = UIConfigurationColorTransformer { [weak c] x in c?.isFocused == true ? .white : x }; c.backgroundConfiguration = b }
    func indexPathForPreferredFocusedView(in t: UITableView) -> IndexPath? { groups.indices.contains(at) ? IndexPath(row: at, section: 0) : nil }

    func collectionView(_ g: UICollectionView, numberOfItemsInSection s: Int) -> Int { recs.count }
    func collectionView(_ g: UICollectionView, cellForItemAt i: IndexPath) -> UICollectionViewCell { let c = g.dequeueReusableCell(withReuseIdentifier: Cell.id, for: i) as! Cell; c.show(recs[i.item], size); return c }
    func collectionView(_ g: UICollectionView, didSelectItemAt i: IndexPath) { Do.open(recs[i.item], from: self) }
    func collectionView(_ g: UICollectionView, contextMenuConfigurationForItemsAt all: [IndexPath], point: CGPoint) -> UIContextMenuConfiguration? { all.first.flatMap { Do.menu(recs[$0.item], "") } }
}
