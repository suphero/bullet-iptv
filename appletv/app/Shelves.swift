import UIKit

struct Shelf { let key, title: String; let recs: [UInt32]; let wide: Bool }

/// Rows under each other, each moving sideways by itself.
class Shelves: Page, UICollectionViewDelegate {
    private struct Id: Hashable { let shelf: String, rec: UInt32 }
    private var shelves: [Shelf] = []
    private var grid: UICollectionView!, data: UICollectionViewDiffableDataSource<String, Id>!
    private let nothing = Nothing()

    override func viewDidLoad() {
        grid = UICollectionView(frame: .zero, collectionViewLayout: UICollectionViewCompositionalLayout { [unowned self] i, _ in
            let wide = i < shelves.count && shelves[i].wide, s = wide ? Look.logo : Look.poster, size = NSCollectionLayoutSize(widthDimension: .absolute(s.width), heightDimension: .absolute(s.height + 50))
            let g = NSCollectionLayoutGroup.horizontal(layoutSize: size, subitems: [NSCollectionLayoutItem(layoutSize: NSCollectionLayoutSize(widthDimension: .fractionalWidth(1), heightDimension: .fractionalHeight(1)))])
            let x = NSCollectionLayoutSection(group: g); x.interGroupSpacing = 44; x.orthogonalScrollingBehavior = .continuous; x.contentInsets = .init(top: 24, leading: 0, bottom: 44, trailing: 0)
            x.boundarySupplementaryItems = [NSCollectionLayoutBoundarySupplementaryItem(layoutSize: .init(widthDimension: .fractionalWidth(1), heightDimension: .absolute(46)), elementKind: "head", alignment: .top)]
            return x
        })
        grid.backgroundColor = .clear; grid.clipsToBounds = false; grid.remembersLastFocusedIndexPath = true; grid.delegate = self; grid.register(Cell.self, forCellWithReuseIdentifier: Cell.id)
        let head = UICollectionView.SupplementaryRegistration<Head>(elementKind: "head") { [unowned self] v, _, i in v.text.text = i.section < shelves.count ? shelves[i.section].title : "" }
        data = UICollectionViewDiffableDataSource(collectionView: grid) { [unowned self] g, i, id in let c = g.dequeueReusableCell(withReuseIdentifier: Cell.id, for: i) as! Cell; c.show(id.rec, i.section < shelves.count && shelves[i.section].wide ? Look.logo : Look.poster); return c }
        data.supplementaryViewProvider = { g, _, i in g.dequeueConfiguredReusableSupplementary(using: head, for: i) }
        view.fill(grid); let g = view.safeAreaLayoutGuide // below the tabs, and below the keyboard of the search
        view.put(nothing, [nothing.leadingAnchor.constraint(equalTo: g.leadingAnchor), nothing.trailingAnchor.constraint(equalTo: g.trailingAnchor), nothing.topAnchor.constraint(equalTo: g.topAnchor), nothing.bottomAnchor.constraint(equalTo: g.bottomAnchor)]); setContentScrollView(grid)
        super.viewDidLoad()
    }
    override var preferredFocusEnvironments: [UIFocusEnvironment] { shelves.isEmpty ? [nothing] : [grid] }

    func put(_ all: [Shelf], empty: String? = nil) {
        let old = shelves; shelves = all.compactMap { s in var had = Set<UInt32>(); let r = s.recs.filter { had.insert($0).inserted }; return r.isEmpty ? nil : Shelf(key: s.key, title: s.title, recs: r, wide: s.wide) }
        nothing.show(shelves.isEmpty ? empty : nil); grid.isHidden = shelves.isEmpty
        if old.count == shelves.count, zip(old, shelves).allSatisfy({ $0.key == $1.key && $0.recs == $1.recs && $0.title == $1.title }) { // only a mark, or how far it was watched
            for case let c as Cell in grid.visibleCells { if let i = grid.indexPath(for: c) { c.show(c.rec, shelves[i.section].wide ? Look.logo : Look.poster) } }
            return
        }
        var s = NSDiffableDataSourceSnapshot<String, Id>()
        s.appendSections(shelves.map(\.key)); for x in shelves { s.appendItems(x.recs.map { Id(shelf: x.key, rec: $0) }, toSection: x.key) }
        let same = Set(data.snapshot().itemIdentifiers)
        s.reconfigureItems(grid.indexPathsForVisibleItems.compactMap(data.itemIdentifier).filter { same.contains($0) && s.indexOfItem($0) != nil }) // a favourite's mark, how far it was watched
        data.apply(s, animatingDifferences: !old.isEmpty && old.count < 60 && view.window != nil)
        if old.isEmpty != shelves.isEmpty { setNeedsFocusUpdate(); DispatchQueue.main.async { [weak self] in (self?.tabBarController as? Tabs)?.ready() } }
    }
    func again() { data.applySnapshotUsingReloadData(NSDiffableDataSourceSnapshot()) }
    func collectionView(_ g: UICollectionView, didSelectItemAt i: IndexPath) { if let id = data.itemIdentifier(for: i) { Do.open(id.rec, from: self) } }
    func collectionView(_ g: UICollectionView, contextMenuConfigurationForItemsAt all: [IndexPath], point: CGPoint) -> UIContextMenuConfiguration? { all.first.flatMap(data.itemIdentifier).flatMap { Do.menu($0.rec, $0.shelf) } }
}
final class Head: UICollectionReusableView {
    let text = Look.label(34, .semibold)
    override init(frame: CGRect) { super.init(frame: frame); fill(text) }
    required init?(coder: NSCoder) { fatalError() }
}

/// In place of a page that has nothing to show: why, and what to do about it.
final class Nothing: UIView {
    private let mark = UIImageView(image: UIImage(named: "Mark")), text = Look.label(36, .regular, Look.muted, lines: 0), button = UIButton(configuration: .filled())
    override init(frame: CGRect) {
        super.init(frame: frame)
        text.textAlignment = .center; mark.contentMode = .scaleAspectFit
        button.addAction(UIAction { _ in if Home.one.renewal.hasUrl { _ = Home.one.renewal.refresh() } else { Home.one.askAddress() } }, for: .primaryActionTriggered); button.accessibilityIdentifier = "add"; button.configuration?.baseForegroundColor = Look.ground
        let s = UIStackView(arrangedSubviews: [mark, text, button]); s.axis = .vertical; s.alignment = .center; s.spacing = 48
        put(s, [s.centerXAnchor.constraint(equalTo: centerXAnchor), s.centerYAnchor.constraint(equalTo: centerYAnchor), text.widthAnchor.constraint(lessThanOrEqualToConstant: 1100), mark.heightAnchor.constraint(equalToConstant: 200)])
    }
    required init?(coder: NSCoder) { fatalError() }
    override var preferredFocusEnvironments: [UIFocusEnvironment] { [button] }
    /// nil: there is something to show.
    func show(_ t: String?) {
        let b = Home.one.book.state, first = b == .none && !Home.one.renewal.busy
        isHidden = t == nil; text.text = b == .ready ? t : b == .reading ? Said.say("preparing_the_list") : Home.one.renewal.busy ? Said.say("getting_the_list") : b == .broken ? Said.say("tv.list_broken") : Home.one.renewal.hasUrl && !Home.one.renewal.why.isEmpty ? lately() : Said.say("atv.no_list")
        button.isHidden = !first; button.configuration?.title = Said.say(Home.one.renewal.hasUrl ? "refresh_now" : "add_your_channel_list"); mark.isHidden = b == .ready
    }
}

final class Front: Shelves {
    override func refresh(_ newList: Bool) {
        if Home.one.book.state != .ready { put([], empty: ""); return }
        Home.one.book.ask({ k -> [Shelf] in
            let own: [(String, Core.Ask, Bool)] = [("continue", .goingOn, false), ("my_list", .mine, false), ("recent_channels", .recent, true), ("new_arrivals", .arrived, false)]
            return own.map { Shelf(key: $0.0, title: "", recs: k.ask($0.1), wide: $0.2) }
                + [1, 2].flatMap { kind in k.ask(.groups, kind).map { g in Shelf(key: "\(kind):\(g)", title: k.text(.group, g), recs: Array(k.ask(.items, g).prefix(30)), wide: false) } }
        }) { [weak self] all in self?.put(all.map { $0.title.isEmpty && !$0.key.contains(":") ? Shelf(key: $0.key, title: Said.say($0.key), recs: $0.recs, wide: $0.wide) : $0 }, empty: Said.say("tv.nothing_here")) }
    }
    override var isSettings: Bool { Home.one.book.state != .ready } // it tells how the download goes
}

/// What a search found.
final class Found: Shelves, UISearchResultsUpdating {
    private var query = ""
    func updateSearchResults(for s: UISearchController) { let q = (s.searchBar.text ?? "").trimmingCharacters(in: .whitespaces); if q != query { query = q; refresh(false) } }
    override func refresh(_ newList: Bool) {
        let q = query
        if q.isEmpty || Home.one.book.state != .ready { put([], empty: Said.say("type_the_name_of_a_film_show")); return }
        Home.one.book.ask({ k in [("channels", 0, true), ("films", 1, false), ("shows", 2, false)].map { Shelf(key: $0.0, title: "", recs: Array(k.ask(.search, UInt32($0.1), 0, q).prefix(200)), wide: $0.2) } }) { [weak self] all in
            guard let self, q == query else { return }
            put(all.map { Shelf(key: $0.key, title: Said.say($0.key), recs: $0.recs, wide: $0.wide) }, empty: Said.say("nothing_has_this_name_hidden_groups_are"))
        }
    }
}
