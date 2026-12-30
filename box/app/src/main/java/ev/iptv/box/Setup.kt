package ev.iptv.box

import android.content.Context
import ev.iptv.box.data.Lists
import ev.iptv.box.data.Lock
import ev.iptv.box.link.Phones
import ev.iptv.box.list.accountOf
import ev.iptv.box.list.Ask
import ev.iptv.box.list.Book
import ev.iptv.box.list.Text
import ev.iptv.box.ui.Menu
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** The settings on the TV: rows, and rows behind them. In a row's text a tab stands between the name and the value. */
class Setup(private val context: Context, private val remote: Remote, private val lists: Lists, private val phones: Phones, private val book: Book, lock: Lock) {
    /** What only the screen can do. */
    interface Screen { fun pair(); fun askAddress(); fun askAccount(); fun askGuide(); fun toast(text: String); fun again()
        /** [waits]: for how many seconds none is taken. [take] tells what is wrong with the one entered, null when it is good. */
        fun askPin(title: String, note: String, waits: () -> Int, take: (String) -> String?) }
    lateinit var screen: Screen
    private val list get() = lists.now.list; private val renewal get() = lists.now.renewal; private val guide get() = lists.now.guide

    private val open = ArrayList<() -> List<Menu.Row>>()
    val depth get() = open.size
    private class Group(val name: String, val hidden: Boolean)
    private val groups = arrayOfNulls<List<Group>>(3)
    private var sure: String? = null
    private val languages by lazy { (context.assets.list("") ?: emptyArray()).filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sortedBy { if (it == "en") "" else it }.map { it to name(it) } }
    private fun name(code: String) = context.assets.open("$code.json").bufferedReader().use { JSONObject(it.readText()).optString("language", code) }

    fun rows(): List<Menu.Row> = (open.lastOrNull() ?: ::root)()
    /** Showing hidden groups again, and the PIN itself; open until the page is left. */
    private val gate = Gate(lock) { title, note, waits, take -> screen.askPin(title, note, waits, take) }
    private fun asking(act: () -> Unit) = gate.through { act(); screen.again() }
    fun back(): Boolean { sure = null; gate.close(); if (open.isEmpty()) return false; open.removeAt(open.size - 1); return true }
    fun close() { open.clear(); sure = null; gate.close() }
    /** The settings are out of sight. */
    fun away() { if (gate.passed) { gate.close(); screen.again() } }
    private fun go(rows: () -> List<Menu.Row>) { open += rows }
    private fun row(name: String, value: String = "", on: Boolean = false, act: () -> Unit) = Menu.Row(if (value.isEmpty()) name else "$name\t$value", on, act)
    private fun pick(name: String, on: Boolean, act: () -> Unit) = Menu.Row(name + if (on) "\t✓" else "", on) { act(); back() }

    /** The groups may have changed; the answer comes a moment later. */
    fun learn() = book.ask({ k -> List(3) { kind -> k.ask(Ask.ALL_GROUPS, kind).map { Group(k.text(Text.GROUP, it), k.ask(Ask.GROUP, it)[2] == 1) } } }) { all -> all.forEachIndexed { i, g -> groups[i] = g }; screen.again() }

    /** A line for each part, with how it stands now. */
    private fun root(): List<Menu.Row> {
        val shown = lists.shown(); val known = groups.filterNotNull().flatten()
        return asked() + listOf(
            if (phones.all().isEmpty()) row(Said.say("tv.pair")) { screen.pair() } else row(Said.say("tv.paired_devices"), "${phones.all().size}") { go(::phoneRows) },
            row(Said.say("list"), (if (shown.size > 1) shown.find { it.used }?.name else null) ?: if (renewal.hasUrl) lately() else if (list.there) Said.say("tv.entries", "${list.meta.count}") else "") { go(::listRows) },
            if (guide.ofList) row(Said.say("tv.guide"), Said.say("guide_from_list")) {}
            else if (!guide.hasUrl) row(Said.say("tv.guide"), Said.say("guide_none")) { screen.askGuide() }
            else row(Said.say("tv.guide"), guideLately()) { go(::guideRows) },
            row(Said.say("groups_and_pin"), if (known.isEmpty()) "" else Said.say("shown_hidden", "${known.count { !it.hidden }}", "${known.count { it.hidden }}")) { go(::groupRows) },
            row(Said.say("subtitle_size"), sizes()[remote.size]) { go { sizes().mapIndexed { i, s -> pick(s, i == remote.size) { remote.resize(i) } } } },
            row(Said.say("tv.alone"), after(remote.alone)) { go { listOf(1, 2, 3, 4, 6, 0).map { h -> pick(after(h), h == remote.alone) { remote.leave(h) } } } },
            row(Said.say("app_language"), languages.find { it.first == Said.lang }?.second ?: Said.lang) { go { languages.map { (code, name) -> pick(name, code == Said.lang) { remote.speak(code) } } } },
            row(Said.say("about"), version()) { go(::aboutRows) },
        )
    }
    private fun version() = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    private fun aboutRows() = listOf(
        row(Said.say("privacy"), "github.com/suphero/bullet-iptv/PRIVACY.md") {}, // a TV has no browser to open it in
        row(Said.say("licences"), "github.com/suphero/bullet-iptv") {},
        row(Said.say("version"), version()) {},
    )
    private fun groupRows(): List<Menu.Row> = listOf("live_groups", "film_groups", "show_groups").mapIndexedNotNull { kind, name -> groups[kind]?.takeIf { it.isNotEmpty() }?.let { g ->
        row(Said.say(name), Said.say("shown_hidden", "${g.count { !it.hidden }}", "${g.count { it.hidden }}")) { go { toggles(kind) } } } } +
        row(Said.say("tv.pin"), Said.say(if (gate.on) "tv.pin_on" else "tv.pin_off")) { if (gate.on) asking { go(::pinRows) } else gate.choose { saved() } }
    /** A list much shorter than the one in use waits for a word; it stands first. */
    private fun asked(): List<Menu.Row> = list.asked?.let { n -> listOf(
        row(Said.say("use_the_new_list"), Said.say("new_list_is_shorter", "$n", "${list.meta.count}")) { remote.desk("list_accept") },
        row(Said.say("keep_the_old_one")) { remote.desk("list_discard") },
    ) } ?: emptyList()
    private fun after(hours: Int) = if (hours == 0) Said.say("off") else Said.count("tv.alone_after", hours)
    private fun sizes() = listOf(Said.say("small"), Said.say("medium"), Said.say("large"))

    private fun toggles(kind: Int): List<Menu.Row> {
        val g = groups[kind].orEmpty(); val any = g.any { !it.hidden }
        fun put(names: List<String>, hide: Boolean) { groups[kind] = g.map { if (it.name in names) Group(it.name, hide) else it }; remote.hide(kind, names, hide) }
        fun set(names: List<String>, hide: Boolean) = if (hide) put(names, true) else asking { put(names, false) }
        return listOf(Menu.Row(Said.say(if (any) "hide_all" else "show_all")) { set(g.map { it.name }, any) }) + g.map { x -> Menu.Row(x.name + "\t" + if (x.hidden) "" else "✓") { set(listOf(x.name), !x.hidden) } }
    }

    private fun pinRows(): List<Menu.Row> = if (!gate.on || !gate.passed) { back(); rows() } else listOf(
        row(Said.say("tv.pin_change")) { gate.choose { saved() } },
        row(Said.say("tv.pin_remove")) { if (gate.remove()) { back(); screen.toast(Said.say("tv.pin_removed")) } },
    )
    private fun saved() { screen.again(); screen.toast(Said.say("tv.pin_saved")) }

    private fun listRows(): List<Menu.Row> {
        val out = ArrayList<Menu.Row>()
        out += row(Said.say("list_address"), Said.say(if (renewal.hasUrl) "saved_and_kept_hidden_tap_to_change" else "paste_the_address_from_your_provider")) { adding = false; screen.askAddress() }
        if (!renewal.hasUrl) out += row(Said.say("sign_in"), Said.say("sign_in_help")) { adding = false; screen.askAccount() }
        if (renewal.hasUrl) {
            out += row(Said.say("refresh_now"), lately()) { if (renewal.refresh() != null) screen.toast(Said.say("close_the_stream_first_your_subscription_plays")) }
            out += row(Said.say("how_often_to_refresh"), often(renewal.every)) { go { listOf(12, 24, 168, 0).map { h -> pick(often(h), h == renewal.every) { renewal.set(null, h) } } } }
        }
        endsRow()?.let { out += it }
        val all = lists.shown()
        if (all.isNotEmpty()) out += row(Said.say("tv.lists"), all.find { it.used }?.name ?: "") { go(::listsRows) }
        // What cannot be brought back stands last.
        if (renewal.hasUrl) out += row(if (sure == "forget") Said.say("tap_again_to_remove") else Said.say("forget_the_address"), Said.say("the_current_list_stays_and_is_not")) { twice("forget") { renewal.forget() } }
        return out
    }
    /** What is typed is for another list, not for the one in use. */
    private var adding = false
    private fun listsRows(): List<Menu.Row> {
        val all = lists.shown()
        return all.map { x -> row(x.name, if (x.used) "✓" else if (x.coming) Said.say("getting_the_list") else if (x.count > 0) Said.say("tv.entries", "${x.count}") else if (x.why.isEmpty()) "" else lately(x.why, 0), x.used) { use(x.id) } } +
            (if (lists.room) listOf(row(Said.say("tv.add_list")) { go(::addRows) }) else emptyList()) +
            (if (all.size > 1) listOf(row(Said.say("tv.remove_list")) { go(::removeRows) }) else emptyList())
    }
    private fun use(id: Int) { when (lists.use(id)) { "playing" -> screen.toast(Said.say("close_the_stream_first_your_subscription_plays")); "none" -> screen.toast(Said.say("tv.list_empty")) } }
    private fun addRows() = listOf(
        row(Said.say("list_address"), Said.say("paste_the_address_from_your_provider")) { adding = true; screen.askAddress() },
        row(Said.say("sign_in"), Said.say("sign_in_help")) { adding = true; screen.askAccount() },
    )
    private fun removeRows(): List<Menu.Row> = lists.shown().filter { !it.used }.let { all -> if (all.isEmpty()) { back(); rows() } else all.map { x ->
        row(x.name, if (sure == "list ${x.id}") Said.say("tap_again_to_remove") else "") { twice("list ${x.id}") { lists.drop(x.id) } } } }

    fun address(text: String, epg: String = ""): Boolean {
        val why = if (adding) lists.add(null, text, epg).second else renewal.set(text, renewal.every)
        if (why == null && adding) back()
        if (why != null) screen.toast(Said.say("the_address_must_begin_with_http_or"))
        return why == null
    }

    fun account(server: String, user: String, password: String) {
        val (list, epg) = accountOf(server, user, password) ?: return screen.toast(Said.say("check_the_account"))
        if (adding) address(list, epg)
        else if (!address(list)) return
        else if (lists.use != 1) { guide.give(epg); guide.tell(); lists.beat() } // the guide of a further list is its own
        else if (!guide.hasUrl) guide(epg)
    }

    private fun guideRows(): List<Menu.Row> = if (!guide.hasUrl || guide.ofList) { back(); rows() } else listOf(
        row(Said.say("guide_address"), Said.say("saved_and_kept_hidden_tap_to_change")) { screen.askGuide() },
        row(Said.say("refresh_now"), guideLately()) { if (guide.refresh() != null) screen.toast(Said.say("close_the_stream_first_your_subscription_plays")) },
        row(if (sure == "guide") Said.say("tap_again_to_remove") else Said.say("forget_the_address")) { twice("guide") { guide.forget() } },
    )
    fun guide(text: String) { if (guide.enter(text) != null) screen.toast(Said.say("the_address_must_begin_with_http_or")) }

    private fun phoneRows() = phones.all().map { p -> row(p.name, if (sure == p.id) Said.say("tap_again_to_remove") else "") { twice(p.id) { remote.unpair(p.id); if (phones.all().isEmpty()) back() } } } +
        row(Said.say("tv.pair")) { screen.pair() }
    /** The first press asks, the second does it. */
    private fun twice(what: String, act: () -> Unit) { if (sure == what) { sure = null; act() } else sure = what }

    private fun often(h: Int) = when (h) { 12 -> Said.say("every_12_hours"); 24 -> Said.say("every_day"); 168 -> Said.say("every_week"); else -> Said.say("only_by_hand") }
    private fun guideLately() = if (guide.busy) Said.say("guide_getting") else when (guide.why) {
        "not_a_guide", "not_found", "too_big" -> Said.say("guide_not_a_guide")
        else -> lately(guide.why, guide.last)
    }
    /** When the subscription ends: by the list itself, or asked for once by who presses it. */
    private fun endsRow(): Menu.Row? {
        val said = book.ends; val e = lists.now.ends
        if (said > 0) return row(Said.say("ends"), Said.say("ends_in_list", day(said))) {}
        if (e == null || !e.account) return null
        val about = if (e.busy) Said.say("ends_asking") else when (e.why) {
            "" -> if (!e.known) Said.say("ends_ask") else if (e.at == 0L) Said.say("ends_never", ago(e.asked)) else Said.say(if (e.at * 1000 < System.currentTimeMillis()) "ends_over" else "ends_date", day(e.at), ago(e.asked))
            "refused" -> Said.say("the_provider_refused_check_the_address")
            "no_network" -> Said.say("no_internet_connection")
            "odd", "not_found" -> Said.say("ends_odd")
            else -> Said.say("the_provider_does_not_answer_right_now")
        }
        return row(Said.say("ends"), about) { when (e.ask()) { "playing" -> screen.toast(Said.say("close_the_stream_first_your_subscription_plays")); "soon" -> screen.toast(Said.say("ends_soon")); "busy" -> screen.toast(Said.say("ends_busy")) } }
    }
    private fun day(s: Long) = Calendar.getInstance().run { timeInMillis = s * 1000; Said.say("date_n", "%02d".format(Locale.ROOT, get(Calendar.DAY_OF_MONTH)), "%02d".format(Locale.ROOT, get(Calendar.MONTH) + 1), "${get(Calendar.YEAR)}") }
    private fun ago(then: Long): String {
        val m = ((System.currentTimeMillis() - then) / 60_000).toInt()
        return if (m < 2) Said.say("just_now") else if (m < 60) Said.count("minutes_ago", m) else if (m < 48 * 60) Said.count("hours_ago", m / 60) else Said.count("days_ago", m / 1440)
    }
    private fun lately() = if (renewal.busy) Said.say("getting_the_list") else lately(renewal.why, renewal.last)
    private fun lately(why: String, last: Long): String {
        when (why) {
            "" -> {}
            "refused" -> return Said.say("the_provider_refused_check_the_address")
            "not_found" -> return Said.say("there_is_no_list_at_this_address")
            "no_network" -> return Said.say("no_internet_connection")
            "unavailable" -> return Said.say("the_provider_does_not_answer_right_now")
            "not_a_list", "empty" -> return Said.say("the_address_did_not_give_a_channel")
            "too_big" -> return Said.say("the_list_is_larger_than_100_mb")
            "asks" -> return Said.say("this_list_is_much_shorter")
            else -> return Said.say("the_download_was_cut_off_it_will")
        }
        if (last == 0L) return Said.say("not_refreshed_yet")
        return Said.say("refreshed", ago(last))
    }
}
