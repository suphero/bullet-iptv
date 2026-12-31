import TVUIKit
import UIKit

/// Everything there is, joined together. On the main thread.
final class Home {
    static let one = Home()
    let house = House(Defaults(), now: clock), book = Book(), player = Mpv(), session: Session
    private(set) var lists: Lists!
    // Those of the list in use.
    var list: ListFile { lists.now.list }; var renewal: Renewal! { lists.now.renewal }; var guide: Renewal! { lists.now.guide }; var guideFile: GuideFile { lists.now.guideFile }
    /// The addresses that the list names itself; entered ones are not used then.
    var ofList: String { lists.now.own.mine }
    /// Showing hidden groups again, and the PIN itself.
    private(set) lazy var gate = Gate(Lock(Defaults(), now: clock), say: { Said.say($0) }) { [unowned self] in askPin($0, $1, $2, $3) }
    private(set) var size = UserDefaults.standard.object(forKey: "size") as? Int ?? 1
    /// Pages that show the list or what is remembered.
    var pages: [Weak] = []
    final class Weak { weak var page: Page?; init(_ p: Page) { page = p } }

    private init() {
        session = Session(player, house, later: after)
        lists = Lists(Defaults(), playing: { [unowned self] in session.status.item != nil }, free: { (try? Self.caches.resourceValues(forKeys: [.volumeAvailableCapacityKey]))?.volumeAvailableCapacity.map(Int64.init) ?? .max },
            wipe: Self.wipe, later: { _ = after($0, $1) }) { [unowned self] in shelf($0) }
        lists.onChange = { [unowned self] in tell(false, settingsOnly: true) }
        lists.onUse = { [unowned self] in book.other(); showGuide(); read() }
        player.news = session.heard
        session.leave(UserDefaults.standard.object(forKey: "alone") as? Int ?? 3)
        session.onAlone = { UserDefaults.standard.set($0, forKey: "alone") }
        house.onChange = { [unowned self] in stir() }
        book.onNews = { [unowned self] in house.arrivedNow($0) }
        book.onChange = { [unowned self] in tell($0) }
        book.onGuides = { [unowned self] in UserDefaults.standard.set($1, forKey: "past" + Lists.tail(lists.use)); let o = lists.now.own; o.addresses = GuideFile.own($0); o.unread = false; guide.beat() } // the past also counts before the list is read again
    }
    private static var caches: URL { FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0] }
    private static func wipe(_ id: Int) {
        for d in ["list", "guide"] { try? FileManager.default.removeItem(at: caches.appendingPathComponent(d + Lists.tail(id))) }
        for k in ["list", "renewal", "guide-renewal", "ends", "past"] { UserDefaults.standard.removeObject(forKey: k + Lists.tail(id)) }
        for k in ["address", "own-guide"] { Vault().write(k + Lists.tail(id), "") }
    }
    private func shelf(_ id: Int) -> Lists.Shelf {
        let kept = Named(Defaults(), id), list = ListFile(Self.caches.appendingPathComponent("list" + Lists.tail(id)), kept), file = GuideFile(Self.caches.appendingPathComponent("guide" + Lists.tail(id))), own = Lists.Own(Named(Vault(), id))
        let playing = { [unowned self] in session.status.item != nil }, used = { [unowned self] in lists.use == id }
        // One small request more after the list, for the covers of its series.
        var from = ""
        let fetch = Fetch(list.fetched(covers: { Fetch.small(Core.coversUrl(from)) }) { [unowned self] o in if !used() { return }; if o == .taken { read() } else { tell(false); (top as? Page)?.settled(); askShorter() } })
        let renewal = Renewal(kept, vault: Named(Vault(), id), now: clock, playing: playing, missing: { list.current == nil }, wait: { [unowned self] in lists.busyBeside(id, guide: false) }) { [unowned self] a, done in
            from = a; return fetch.start(a) { [unowned self] why in done(why); lists.landed(id, why) } }
        let guides = GuideFetch(file, past: { UserDefaults.standard.bool(forKey: "past" + Lists.tail(id)) ? Hours.day : 0 })
        func get(_ a: String, _ look: Bool, _ done: @escaping (String?) -> Void) -> () -> Void { guides.start(a, look: look) { [unowned self] why in if why == nil, used() { showGuide() }; done(why); lists.beat() } }
        let guide = Renewal(kept, vault: Vault(), name: "guide-", now: clock, playing: playing,
            missing: { [unowned self] in lists.all[id].map { file.current == nil && $0.guide.last > 0 && $0.guide.why.isEmpty } ?? false }, // tvOS throws files away
            good: GuideFile.good, own: { own.mine }, wait: { [unowned self] in own.unread && own.given.isEmpty || lists.busyBeside(id, guide: true) }, look: { get($0, true, $1) }, fetch: { get($0, false, $1) })
        renewal.onChange = { [unowned self] in tell(false, settingsOnly: true); _ = after(0) { [unowned self] in lists.beat() } }
        renewal.onMove = { own.give("") }
        guide.onChange = { [unowned self] in tell(false, settingsOnly: true) }
        let asker = Fetch { _, _ in "odd" }
        let ends = Expiry(kept, url: { [unowned renewal] in renewal.address }, now: clock, playing: playing, wait: { [unowned self] in lists.busyBeside(0, guide: true) }, to: Core.endsUrl) { a, done in
            var at: Int64 = 0
            asker.take = { f, _ in let r = (try? Data(contentsOf: f, options: .mappedIfSafe)).map(Core.endsIn) ?? ("odd", 0); at = r.at; return r.why }
            return asker.start(a) { done($0, at) } }
        ends.onChange = { [unowned self] in tell(false, settingsOnly: true); _ = after(0) { [unowned self] in lists.beat() } }
        return Lists.Shelf(list, renewal, file, guide, own, ends)
    }
    func start() { showGuide(); read(); beat(); Timer.scheduledTimer(withTimeInterval: 300, repeats: true) { [self] _ in beat() } }
    /// The list goes first when both are due.
    func beat() { lists.beat() }
    private func showGuide() { if let f = guideFile.current { book.guide(f) } }
    func read() { book.read(list.current, house: house.json) }

    /// What is remembered changes often while something plays; the pages behind it hear of it once, afterwards.
    private var stirred: (() -> Void)?, late = false
    func rested() { if late { late = false; stir() }; beat() }
    private func stir() { if session.status.item != nil { late = true; return }; stirred?(); stirred = after(150) { [self] in stirred = nil; book.house(house.json) } }
    private func tell(_ newList: Bool, settingsOnly: Bool = false) { pages.removeAll { $0.page == nil }; for p in pages { if let p = p.page, !settingsOnly || p.isSettings { p.refresh(newList) } } }

    // What the pages do

    func play(_ rec: UInt32, from: Int? = nil) {
        book.ask({ c in
            let all = c.ask(.plays, rec), keys = c.text(.playKeys, rec).split(separator: "\n", omittingEmptySubsequences: false).map(String.init); var names: [UInt32: String] = [:]
            var items: [Item] = [], at = 0
            for n in 1..<max(1, all.count) {
                guard n - 1 < keys.count, let x = c.card(all[n]), let u = c.stream(x) else { continue }
                if n - 1 == Int(all[0]) { at = items.count }
                let g = names[x.group] ?? c.text(.group, x.group); names[x.group] = g
                items.append(Item(key: keys[n - 1], title: x.title, sub: x.under(g), url: u, live: x.kind == .live))
            }
            return (items, at)
        }) { [self] items, at in if !items.isEmpty { Watching.show(over: top); session.watch(items, at, from: from) } }
    }
    /// A programme of a channel that is over.
    func again(_ rec: UInt32, _ s: Slot) {
        let now: Int64 = clock() / 1000, east = TimeZone.current.secondsFromGMT() / 60
        book.ask({ $0.again(rec, s, now: now, east: east) }) { [self] i in if let i { Watching.show(over: top); session.watch([i], 0, from: nil) } else { say(Said.say("past_is_gone")) } }
    }
    func mine(_ rec: UInt32, _ on: Bool) { book.ask({ c in on ? [c.text(.listKey, rec)] : c.text(.keptKeys, rec).split(separator: "\n").map(String.init) }) { [self] in house.mine($0, on) } }
    func off(_ rec: UInt32) { book.ask({ $0.text(.key, rec) }) { [self] in house.off($0) } }
    func order(_ newest: Bool) { house.order(newest) }
    func unseen(_ rec: UInt32) { book.ask({ $0.text(.key, rec) }) { [self] in house.unseen($0) } }
    func resize(_ s: Int) { size = s; UserDefaults.standard.set(s, forKey: "size"); player.size(s) }

    var top: UIViewController { var v = (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.keyWindow?.rootViewController ?? UIViewController(); while let p = v.presentedViewController { v = p }; return v }
    /// `added`: it is for another list, not for the one in use, and that one is on its way.
    func askAddress(added: (() -> Void)? = nil) { ask("list_address", "atv.type_help") { [self] in give($0, added) } }
    private func give(_ a: String, _ added: (() -> Void)?, guide: String = "") -> Bool { guard let added else { return renewal.set(a, every: renewal.every) }; let ok = lists.add(a, guide: guide); if ok { added() }; return ok }
    func askGuide() { ask("guide_address", "guide_help") { [self] in GuideFile.addresses($0).map { guide.set($0, every: 24) } ?? false } }
    func askAccount(added: (() -> Void)? = nil) {
        let a = UIAlertController(title: Said.say("sign_in"), message: Said.say("sign_in_long"), preferredStyle: .alert)
        let kinds: [(String, UITextContentType)] = [("server", .URL), ("user_name", .username), ("password", .password)]
        for (name, kind) in kinds { a.addTextField { f in f.placeholder = Said.say(name); f.textContentType = kind; f.keyboardType = kind == .URL ? .URL : .default; f.isSecureTextEntry = kind == .password; f.autocorrectionType = .no; f.autocapitalizationType = .none } }
        a.addAction(UIAlertAction(title: Said.say("save"), style: .default) { [self, unowned a] _ in
            guard let (list, epg) = Core.account((a.textFields ?? []).map { $0.text ?? "" }) else { say(Said.say("check_the_account")); return }
            guard give(list, added, guide: epg), added == nil else { return }
            if lists.use != 1 { lists.now.own.give(epg); lists.beat(); tell(false, settingsOnly: true) } // the guide of a further list is its own
            else if !guide.hasUrl { _ = GuideFile.addresses(epg).map { guide.set($0, every: 24) } }
        })
        a.addAction(UIAlertAction(title: Said.say("cancel"), style: .cancel)); top.present(a, animated: true)
    }
    private func ask(_ title: String, _ help: String, _ take: @escaping (String) -> Bool) {
        let a = UIAlertController(title: Said.say(title), message: Said.say(help), preferredStyle: .alert)
        func save(_ t: String) { if !t.isEmpty, !take(t) { say(Said.say("the_address_must_begin_with_http_or")) } }
        a.addTextField { f in
            f.placeholder = "https://"; f.keyboardType = .URL; f.textContentType = .URL; f.autocorrectionType = .no; f.autocapitalizationType = .none
            // The keyboard's own key saves as well: with a remote, the way from it to the button is long.
            f.addAction(UIAction { [weak a, weak f] _ in let t = f?.text ?? ""; a?.presentingViewController?.dismiss(animated: true) { save(t) } }, for: .primaryActionTriggered)
        }
        a.addAction(UIAlertAction(title: Said.say("save"), style: .default) { [unowned a] _ in save(a.textFields?.first?.text ?? "") })
        a.addAction(UIAlertAction(title: Said.say("cancel"), style: .cancel)); top.present(a, animated: true)
    }
    /// The digits of a PIN. What is asked next while they are there comes in the same place.
    private weak var pin: TVDigitEntryViewController?; private var asks = 0, then: (() -> Void)?
    /// A page that opens while the digits are still going away would lose the focus to the tabs.
    func afterPin(_ act: @escaping () -> Void) { if pin?.presentingViewController != nil { then = act } else { act() } }
    private func askPin(_ title: String, _ note: String, _ waits: @escaping () -> Int, _ take: @escaping (String) -> String?) {
        let old = pin.flatMap { $0.presentingViewController == nil || $0.isBeingDismissed ? nil : $0 }, v = old ?? TVDigitEntryViewController(); asks += 1; let mine = asks
        v.numberOfDigits = 4; v.isSecureDigitEntry = true; v.titleText = title
        func tell(_ t: String) {
            guard mine == asks else { return }
            let w = waits(); v.promptText = w > 0 ? Said.say("tv.pin_wait", "\(w)") : t
            if w > 0, v.presentingViewController != nil { _ = after(1000) { [weak v] in if v != nil { tell("") } } }
        }
        v.entryCompletionHandler = { [weak self, weak v] typed in
            guard let self, let v else { return }
            let no = take(typed); if mine != asks { return }
            if let no { v.clearEntry(animated: true); tell(no) } else { v.presentingViewController?.dismiss(animated: true) { let t = self.then; self.then = nil; t?() } }
        }
        if old == nil { pin = v; then = nil; v.modalPresentationStyle = .fullScreen; top.present(v, animated: true) { tell(note) } } else { v.clearEntry(animated: true) }
        tell(note)
    }
    func say(_ text: String) { let a = UIAlertController(title: text, message: nil, preferredStyle: .alert); a.addAction(UIAlertAction(title: Said.say("close"), style: .cancel)); top.present(a, animated: true) }
    /// A list that became much shorter may have been cut; a person decides.
    func askShorter() {
        guard let n = list.asked, session.status.item == nil else { return }
        let a = UIAlertController(title: Said.say("this_list_is_much_shorter"), message: Said.say("new_list_is_shorter", "\(n)", "\(list.count)"), preferredStyle: .alert)
        a.addAction(UIAlertAction(title: Said.say("use_the_new_list"), style: .default) { [self] _ in if list.accept() { read() } })
        a.addAction(UIAlertAction(title: Said.say("keep_the_old_one"), style: .cancel) { [self] _ in list.discard(); tell(false) }); top.present(a, animated: true)
    }
}
extension Card {
    var episode: String { number.map { own.isEmpty ? Said.say("episode_n", "\($0)") : "\($0). \(own)" } ?? (own.isEmpty ? title : own) }
    /// The second line while it plays, in the words of the phones.
    func under(_ group: String) -> String { kind != .show ? group : season > 0 ? Said.say("season_and", "\(season)", episode) : episode }
}

/// A page hears when the list or what is remembered is another than before.
class Page: UIViewController {
    var isSettings: Bool { false }
    func refresh(_ newList: Bool) {}
    func settled() {}
    override func viewDidLoad() { super.viewDidLoad(); view.backgroundColor = Look.ground; Home.one.pages.append(Home.Weak(self)); refresh(true) }
}

@main final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ a: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool { true }
}
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    func scene(_ s: UIScene, willConnectTo: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let s = s as? UIWindowScene else { return }
        let w = Window(windowScene: s); w.overrideUserInterfaceStyle = .dark; w.tintColor = Look.amber; w.backgroundColor = Look.ground; window = w
        w.rootViewController = Tabs(); w.makeKeyAndVisible(); Home.one.start()
    }
    func sceneDidEnterBackground(_ s: UIScene) { Home.one.session.left(); Home.one.gate.close() }
    func sceneWillEnterForeground(_ s: UIScene) { Home.one.session.here(); Home.one.beat() }
}
/// Every key and every touch of the remote comes by here first. The one that says somebody still watches does nothing else, however long it is held.
final class Window: UIWindow {
    private var answering = false
    override func sendEvent(_ e: UIEvent) {
        let presses = (e as? UIPressesEvent)?.allPresses ?? [], touches = e.allTouches ?? []
        if presses.contains(where: { $0.phase == .began }) || touches.contains(where: { $0.phase == .began }) {
            if Home.one.session.asking { answering = true }
            Home.one.session.here()
        }
        if !answering { return super.sendEvent(e) }
        if presses.allSatisfy({ $0.phase == .ended || $0.phase == .cancelled }), touches.allSatisfy({ $0.phase == .ended || $0.phase == .cancelled }) { answering = false }
    }
}

final class Tabs: UITabBarController {
    override func viewDidLoad() { super.viewDidLoad(); view.backgroundColor = Look.ground; speak() }
    /// The app begins on its page, not on the tabs.
    private var begun = false
    override var preferredFocusEnvironments: [UIFocusEnvironment] { if !begun, let v = selectedViewController { return [v] }; return super.preferredFocusEnvironments }
    override func didUpdateFocus(in x: UIFocusUpdateContext, with a: UIFocusAnimationCoordinator) {
        super.didUpdateFocus(in: x, with: a)
        guard let v = x.nextFocusedView else { return }
        if x.previouslyFocusedView != nil || selectedViewController.map({ v.isDescendant(of: $0.view) }) == true { begun = true }
    }
    /// A page has something to show now; until then the focus could only be on the tabs.
    func ready() { if !begun { setNeedsFocusUpdate(); updateFocusIfNeeded() } }
    /// Makes the pages, again when another language is chosen.
    func speak(_ at: Int = 0) {
        let search = UISearchController(searchResultsController: Found()); search.searchResultsUpdater = search.searchResultsController as? Found
        search.searchBar.placeholder = Said.say("search_films_shows_or_channels")
        let all: [(String, UIViewController)] = [("home", Front()), ("live", Groups(.live)), ("tab_films", Groups(.film)), ("tab_shows", Groups(.show)), ("search", UINavigationController(rootViewController: UISearchContainerViewController(searchController: search))), ("settings", UINavigationController(rootViewController: Settings()))]
        for (k, v) in all { v.tabBarItem = UITabBarItem(title: Said.say(k), image: nil, tag: 0); v.tabBarItem.accessibilityIdentifier = k }
        setViewControllers(all.map(\.1), animated: false); selectedIndex = at
    }
}
