package ev.iptv.box.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.view.View
import ev.iptv.box.Key
import ev.iptv.box.Said
import ev.iptv.box.list.Ask
import ev.iptv.box.list.Book
import ev.iptv.box.list.Card
import ev.iptv.box.list.Core
import ev.iptv.box.list.FILM
import ev.iptv.box.list.LIVE
import ev.iptv.box.list.SHOW
import ev.iptv.box.list.Slot
import ev.iptv.box.list.Text
import ev.iptv.box.list.day

/** What the pages ask of the rest of the app. */
interface Hands {
    fun play(rec: Int, fromStart: Boolean)
    /** A programme of a channel that is over. */
    fun again(rec: Int, s: Slot)
    fun mine(rec: Int, on: Boolean)
    fun off(rec: Int)
    /** Which episodes of a series come first on its page. */
    fun order(newest: Boolean)
    /** The settings as they are now; asked again after every change. */
    fun settings(): List<Menu.Row>
    /** How many settings pages lie behind the shown one, and one step back; false on the first. */
    fun depth(): Int
    fun back(): Boolean
    /** The settings are left with the arrows. */
    fun away()
    /** The box for typing a search comes or goes. */
    fun typing(on: Boolean)
    /** The keys go to that box. */
    fun type()
    /** Back from the first page. */
    fun leave()
}

/**
 * The pages of the TV app, made for a remote with arrows, OK and back. Drawn by hand: only what is in sight is asked for,
 * and a list of a hundred thousand entries moves like one of ten. One unit is a pixel of a 1080 line picture.
 */
@SuppressLint("ViewConstructor")
class Stage(context: Context, private val book: Book, private val hands: Hands) : View(context) {
    private val pictures = Pictures(context) { invalidate() }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = WHITE }
    private val image = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val src = Rect(); private val dst = RectF()
    private var u = 1f
    private var before = 0L
    private var moving = false

    private val tabs = listOf("home", "live", "tab_films", "tab_shows", "search", "settings")
    private val pages = listOf(Home(), Groups(LIVE), Groups(FILM), Groups(SHOW), Search(), Settings())
    private var tab = 0
    private var onTabs = false
    /** The keys are with the search box, so nothing here is framed. */
    var typing = false; set(on) { field = on; invalidate() }
    private val over = ArrayList<Page>()
    private val page: Page get() = over.lastOrNull() ?: pages[tab]
    private var said = ""; private var saidUntil = 0L

    private abstract inner class Page {
        /** Asks the list anew; what is chosen stays chosen where it can. */
        abstract fun refresh(newList: Boolean)
        abstract fun draw(c: Canvas, on: Boolean)
        /** False when the key leads out of the page. */
        abstract fun press(k: Key): Boolean
        open fun rec(): Int? = null
        var y = 0f
    }

    init { setBackgroundColor(GROUND); isFocusable = true; defaultFocusHighlightEnabled = false } // Android would lay a light veil over all of it

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { u = h / 1080f }

    fun refresh(newList: Boolean) { if (newList) over.removeAll { it !is Pin }; pages.forEach { it.refresh(newList) }; over.forEach { it.refresh(newList) }; boxed(); invalidate() }
    fun toast(s: String) { said = s; saidUntil = SystemClock.uptimeMillis() + 2500; invalidate(); postInvalidateDelayed(2600) }
    fun look(query: String) = (pages[4] as Search).look(query)
    private val searching get() = tab == 4 && over.isEmpty()
    /** The search box is a view of its own above all pages, so it goes while one lies over the search. After every change of [tab] or [over]. */
    private fun boxed() = hands.typing(searching)
    fun again() { pages[5].refresh(false) }
    /** Asks for a PIN. [waits] tells for how many seconds none is taken, [take] what is wrong with the one entered, null when it is good. */
    fun pin(title: String, note: String, waits: () -> Int, take: (String) -> String?) { over += Pin(title, note, waits, take); boxed(); invalidate() }
    /** A digit of the remote; false when the page has no use for it. */
    fun digit(d: Int): Boolean { val p = over.lastOrNull() as? Pin ?: return false; p.digit(d); invalidate(); return true }
    fun toTabs() { onTabs = true; invalidate() }
    fun toResults() { onTabs = false; if (page.rec() == null) hands.type(); invalidate() }

    private fun go(t: Int) { if (t == tab) return; if (tab == 5) hands.away(); tab = t; boxed(); invalidate() }

    /** False when nobody wants the key. */
    fun press(k: Key): Boolean {
        invalidate()
        if (onTabs && over.isEmpty()) {
            when (k) {
                Key.LEFT -> if (tab > 0) go(tab - 1)
                Key.RIGHT -> if (tab < tabs.size - 1) go(tab + 1)
                Key.DOWN, Key.OK -> { onTabs = false; if (searching) hands.type() }
                Key.BACK -> if (tab == 0) hands.leave() else go(0)
                Key.UP -> {}
            }
            return true
        }
        if (page.press(k)) return true
        when (k) {
            Key.BACK -> if (over.isNotEmpty()) { over.removeAt(over.size - 1); boxed() } else onTabs = true
            Key.UP -> if (searching) hands.type() else if (over.isEmpty()) onTabs = true
            else -> {}
        }
        return true
    }

    /** OK held down: on the list or off it, wherever an entry is. */
    fun hold(): Boolean {
        if (onTabs && over.isEmpty()) return false
        val r = page.rec() ?: return false
        val t = book.tile(r) ?: return false
        hands.mine(r, !t.card.mine)
        toast(Said.say(if (t.card.mine) "removed_from_your_list" else "added_to_your_list"))
        return true
    }

    private fun open(rec: Int) { val t = book.tile(rec); if (t?.card?.kind == LIVE) hands.play(rec, false) else { over += Detail(rec); boxed() } }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        ease = if (moving) 1 - Math.exp(-(now - before).coerceIn(1, 100) / 70.0).toFloat() else 0.2f
        before = now; moving = false
        c.save(); c.scale(u, u)
        page.draw(c, !(onTabs && over.isEmpty()) && !typing)
        if (over.isEmpty()) tabs(c)
        if (now < saidUntil) {
            size(30f, WHITE); val w = text.measureText(said); val x = (WIDE - w) / 2
            fill.color = 0xF0263842.toInt(); c.drawRoundRect(x - 36, 940f, x + w + 36, 1010f, 35f, 35f, fill); c.drawText(said, x, 985f, text)
        }
        c.restore()
        if (moving) postInvalidateOnAnimation()
    }

    private var ease = 0.2f
    /** A step from [from] towards [to]; another picture follows until it is there. */
    private fun slide(from: Float, to: Float): Float { val d = to - from; if (Math.abs(d) < 0.7f) return to; moving = true; return from + d * ease }

    private fun size(s: Float, color: Int, strong: Boolean = false) { text.textSize = s; text.color = color; text.typeface = if (strong) bold else Typeface.DEFAULT }
    // Measuring text took most of a frame on the box, and the same words come again in every frame.
    private val fitted = HashMap<Long, LruCache<String, String>>()
    private val broken = HashMap<Int, LruCache<String, List<String>>>()
    private fun say(c: Canvas, s: String, x: Float, y: Float, w: Float) {
        val strong = if (text.typeface === bold) 1L else 0L
        val kept = fitted.getOrPut((text.textSize.toLong() shl 32) or (w.toLong() shl 1) or strong) { LruCache(400) }
        val fits = kept[s] ?: (if (text.measureText(s) <= w) s else TextUtils.ellipsize(s, text, w, TextUtils.TruncateAt.END).toString()).also { kept.put(s, it) }
        c.drawText(fits, x, y, text)
    }

    private fun tabs(c: Canvas) {
        fill.color = GROUND; c.drawRect(0f, 0f, WIDE, TOP, fill)
        var x = SIDE
        size(34f, WHITE, true)
        tabs.forEachIndexed { i, k ->
            val s = Said.say(k); val w = text.measureText(s); val here = i == tab
            if (here && onTabs) { fill.color = WHITE; c.drawRoundRect(x - 26, 44f, x + w + 26, 106f, 31f, 31f, fill) }
            text.color = if (here && onTabs) GROUND else if (here) AMBER else MUTED
            c.drawText(s, x, 87f, text); x += w + 64
        }
    }

    /** Returns where it ends. */
    private fun button(c: Canvas, s: String, x: Float, y: Float, here: Boolean): Float {
        size(30f, WHITE, true); val to = x + text.measureText(s) + 64
        fill.color = if (here) WHITE else CARD; c.drawRoundRect(x, y, to, y + 72, 36f, 36f, fill)
        text.color = if (here) GROUND else WHITE; c.drawText(s, x + 32, y + 47, text)
        return to
    }

    /** A line in the middle for a page that has nothing to show. */
    private fun empty(c: Canvas, s: String) { size(38f, MUTED); val w = minOf(text.measureText(s), WIDE - 2 * SIDE); say(c, s, (WIDE - w) / 2, 560f, WIDE - 2 * SIDE) }
    private fun nothing() = when (book.state) {
        Book.State.READING -> Said.say("preparing_the_list"); Book.State.NONE -> Said.say("tv.no_list"); Book.State.BROKEN -> Said.say("tv.list_broken"); Book.State.READY -> Said.say("tv.nothing_here")
    }

    /** A poster or a channel's logo with its name below. */
    private fun cell(c: Canvas, rec: Int, x: Float, y: Float, w: Float, h: Float, here: Boolean) {
        val t = book.tile(rec); val grow = if (here) 6f else 0f
        dst.set(x - grow, y - grow, x + w + grow, y + h + grow)
        val b = t?.poster?.let { pictures.get(it, ((w + 12) * u).toInt(), ((h + 12) * u).toInt(), t.card.kind == LIVE) }
        if (b == null || t.card.kind == LIVE) { fill.color = CARD; c.drawRoundRect(dst, 10f, 10f, fill) }
        if (t != null) {
            if (b != null) picture(c, b, t.card.kind == LIVE) else plain(c, t.card.title, x, y, w, h)
            if (t.card.kind != LIVE && t.card.pos >= 60 && t.card.dur > 0 && !t.card.done) {
                fill.color = 0x99000000.toInt(); c.drawRect(dst.left, dst.bottom - 8, dst.right, dst.bottom, fill)
                fill.color = AMBER; c.drawRect(dst.left, dst.bottom - 8, dst.left + dst.width() * (t.card.pos.toFloat() / t.card.dur).coerceAtMost(1f), dst.bottom, fill)
            }
            if (t.card.mine) { fill.color = AMBER; c.drawCircle(dst.right - 18, dst.top + 18, 8f, fill) }
            size(24f, if (here) WHITE else MUTED); say(c, t.card.label, x, y + h + 38, w)
        }
        if (here) { line.strokeWidth = 5f; c.drawRoundRect(dst, 12f, 12f, line) }
    }

    /** Fills [dst]; a logo stays whole. */
    private fun picture(c: Canvas, b: Bitmap, whole: Boolean) {
        val bw = b.width.toFloat(); val bh = b.height.toFloat()
        if (whole) {
            val s = minOf((dst.width() - 40) / bw, (dst.height() - 30) / bh); val w = bw * s; val h = bh * s
            src.set(0, 0, b.width, b.height); c.drawBitmap(b, src, RectF(dst.centerX() - w / 2, dst.centerY() - h / 2, dst.centerX() + w / 2, dst.centerY() + h / 2), image)
        } else {
            val s = maxOf(dst.width() / bw, dst.height() / bh); val w = dst.width() / s; val h = dst.height() / s
            src.set(((bw - w) / 2).toInt(), ((bh - h) / 2).toInt(), ((bw + w) / 2).toInt(), ((bh + h) / 2).toInt()); c.drawBitmap(b, src, dst, image)
        }
    }

    /** The name on the card while there is no picture; at most four lines. */
    private fun plain(c: Canvas, name: String, x: Float, y: Float, w: Float, h: Float) {
        size(26f, WHITE, true)
        val kept = broken.getOrPut(w.toInt()) { LruCache(400) }
        val lines = kept[name] ?: cut(name, w).also { kept.put(name, it) }
        var at = y + h / 2 - (lines.size - 1) * 17 + 9
        for (l in lines) { c.drawText(l, x + 16, at, text); at += 34 }
    }
    private fun cut(name: String, w: Float): List<String> {
        var rest = name; val lines = ArrayList<String>()
        while (rest.isNotEmpty() && lines.size < 4) {
            var n = text.breakText(rest, true, w - 32, null)
            if (n < rest.length) { val sp = rest.lastIndexOf(' ', n); if (sp > 0) n = sp }
            if (n == 0) break
            lines += rest.substring(0, n).trim(); rest = rest.substring(n).trim()
        }
        return lines
    }

    // Pages

    private inner class Shelf(val key: String, val title: String, val recs: IntArray, val wide: Boolean) {
        var x = 0f
        val w get() = if (wide) 290f else 196f
        val h get() = if (wide) 164f else 294f
        val tall get() = 62 + h + 74
    }

    /** Shelves under each other, each moving sideways by itself. */
    private abstract inner class Shelves : Page() {
        var shelves = listOf<Shelf>()
        var rows = Rows(emptyList())
        open val top get() = TOP
        protected fun put(all: List<Shelf>) {
            val old = shelves; val new = all.filter { it.recs.isNotEmpty() }
            for (s in new) old.find { it.key == s.key }?.let { s.x = it.x }
            rows = Rows(new.map { it.recs.size }, new.map { it.key }, rows); shelves = new; invalidate()
        }
        override fun rec() = shelves.getOrNull(rows.row)?.recs?.getOrNull(rows.at)
        override fun press(k: Key): Boolean { if (k == Key.OK) { rec()?.let(::open); return true }; return rows.press(k) }
        override fun draw(c: Canvas, on: Boolean) {
            if (shelves.isEmpty()) return empty(c, nothing())
            var at = 0f; var a = 0f; var b = 0f
            shelves.forEachIndexed { i, s -> if (i == rows.row) { a = at; b = at + s.tall }; at += s.tall }
            y = slide(y, scroll(a, b, at + 40, HIGH - top))
            c.save(); c.clipRect(0f, top, WIDE, HIGH)
            var yy = top - y
            shelves.forEachIndexed { i, s ->
                if (yy < HIGH && yy + s.tall > top) shelf(c, s, i, yy, on && i == rows.row)
                yy += s.tall
            }
            c.restore()
        }
        private fun shelf(c: Canvas, s: Shelf, i: Int, yy: Float, on: Boolean) {
            size(32f, if (on) WHITE else MUTED, true); say(c, s.title, SIDE, yy + 40, WIDE - 2 * SIDE)
            val step = s.w + GAP; val place = rows.placeIn(i)
            s.x = slide(s.x, scroll(place * step, place * step + s.w, s.recs.size * step - GAP, WIDE - 2 * SIDE))
            val first = maxOf(0, ((s.x - SIDE) / step).toInt()); val last = minOf(s.recs.size - 1, ((s.x + WIDE - SIDE) / step).toInt())
            for (n in first..last) if (!(on && n == place)) cell(c, s.recs[n], SIDE + n * step - s.x, yy + 62, s.w, s.h, false)
            if (on) cell(c, s.recs[place], SIDE + place * step - s.x, yy + 62, s.w, s.h, true)
        }
    }

    private inner class Home : Shelves() {
        override fun refresh(newList: Boolean) = book.ask({ k ->
            val own = listOf(Triple("continue", Ask.CONTINUE, false), Triple("my_list", Ask.MINE, false), Triple("recent_channels", Ask.RECENT, true), Triple("new_arrivals", Ask.ARRIVED, false))
                .map { (n, what, wide) -> Shelf(n, n, k.ask(what), wide) }
            own + listOf(FILM, SHOW).flatMap { kind -> k.ask(Ask.GROUPS, kind).map { g -> Shelf("$kind:$g", k.text(Text.GROUP, g), k.ask(Ask.ITEMS, g).let { it.copyOf(minOf(it.size, 30)) }, false) } }
        }) { all -> put(all.map { if (it.key == it.title) Shelf(it.key, Said.say(it.key), it.recs, it.wide) else it }) }
        init { refresh(true) }
    }

    /** Groups on the left, what is in the chosen one on the right. */
    private inner class Groups(val kind: Int) : Page() {
        private var groups = IntArray(0); private var names = listOf<String>(); private var counts = IntArray(0)
        private var at = 0; private var first = 0
        private var recs = IntArray(0); private var grid = Grid(0, 1); private var inGrid = false
        /** The button above the channels, there only with a guide; [onGuide] while the arrows are on it. */
        private val guided get() = kind == LIVE && book.guided && recs.isNotEmpty()
        private var onGuide = false; get() = field && guided
        private val many = if (kind == LIVE) 4 else 6
        private val w = (WIDE - SIDE - LEFT - (many - 1) * GAP) / many
        private val h = if (kind == LIVE) w * .5625f else w * 1.5f

        override fun refresh(newList: Boolean) {
            val was = names.getOrNull(at)
            book.ask({ k -> val g = k.ask(Ask.GROUPS, kind); Triple(g, g.map { k.text(Text.GROUP, it) }, IntArray(g.size) { i -> k.ask(Ask.GROUP, g[i])[1] }) }) { (g, n, m) ->
                groups = g; names = n; counts = m; at = maxOf(0, was?.let(n::indexOf) ?: 0); fill(!newList)
            }
        }
        private fun fill(stay: Boolean) {
            val g = groups.getOrNull(at); if (g == null) { recs = IntArray(0); grid = Grid(0, many); inGrid = false; invalidate(); return }
            book.ask({ it.ask(Ask.ITEMS, g) }) { r ->
                if (g != groups.getOrNull(at)) return@ask // moved on meanwhile
                recs = r; grid = Grid(r.size, many, if (stay) grid.at else 0); if (!stay) y = 0f; if (r.isEmpty()) inGrid = false; invalidate()
            }
        }
        override fun rec() = if (inGrid) recs.getOrNull(grid.at) else null
        override fun press(k: Key): Boolean {
            if (onGuide) {
                when (k) { Key.OK -> { over += Guide(recs); boxed() }; Key.DOWN -> { onGuide = false; inGrid = true }; Key.LEFT, Key.BACK -> onGuide = false; Key.RIGHT -> {}; Key.UP -> return false }
                return true
            }
            if (inGrid) {
                if (k == Key.OK) { rec()?.let(::open); return true }
                if (grid.press(k)) return true
                if (k == Key.UP && guided) { inGrid = false; onGuide = true; return true }
                if (k == Key.LEFT || k == Key.BACK) { inGrid = false; return true }
                return false
            }
            when (k) {
                Key.UP -> if (at == 0) return false else { at--; fill(false) }
                Key.DOWN -> if (at < groups.size - 1) { at++; fill(false) }
                Key.RIGHT, Key.OK -> if (recs.isNotEmpty()) inGrid = true
                Key.LEFT -> {}
                Key.BACK -> return false
            }
            return true
        }
        override fun draw(c: Canvas, on: Boolean) {
            if (groups.isEmpty()) return empty(c, nothing())
            val fit = 13; first = Menu.top(first, at, groups.size, fit)
            for (n in 0 until minOf(fit, groups.size)) {
                val i = first + n; val yy = TOP + 12 + n * 70; val here = i == at; val mark = on && !inGrid && !onGuide
                if (here) { fill.color = if (mark) WHITE else CARD; c.drawRoundRect(SIDE - 24, yy, LEFT - 48, yy + 62, 14f, 14f, fill) }
                val color = if (here && mark) GROUND else if (here) WHITE else MUTED
                size(24f, color); val m = "${counts[i]}"; val mw = text.measureText(m); c.drawText(m, LEFT - 72 - mw, yy + 40, text)
                size(28f, color); say(c, names[i], SIDE, yy + 41, LEFT - 96 - mw - SIDE)
            }
            if (guided) button(c, Said.say("tv.guide"), LEFT, TOP + 8, on && onGuide)
            val top = if (guided) TOP + 90 else TOP
            val step = h + 74; val l = grid.at / many
            y = slide(y, scroll(l * step, l * step + step, grid.lines * step + 30, HIGH - top))
            c.save(); c.clipRect(LEFT - 20, top, WIDE, HIGH)
            val from = maxOf(0, (y / step).toInt()); val to = minOf(grid.lines - 1, ((y + HIGH - top) / step).toInt())
            for (row in from..to) for (col in 0 until many) {
                val i = row * many + col; if (i >= recs.size) break
                if (!(on && inGrid && i == grid.at)) cell(c, recs[i], LEFT + col * (w + GAP), top + 12 + row * step - y, w, h, false)
            }
            if (on && inGrid) rec()?.let { cell(c, it, LEFT + grid.at % many * (w + GAP), top + 12 + l * step - y, w, h, true) }
            c.restore()
        }
        init { refresh(true) }
    }

    private inner class Search : Shelves() {
        private var query = ""
        override val top get() = TOP + 110
        fun look(q: String) { if (q != query) { query = q; y = 0f; rows = Rows(emptyList()); refresh(false) } }
        override fun refresh(newList: Boolean) {
            val q = query.trim(); if (q.isEmpty()) return put(emptyList())
            book.ask({ k -> listOf(Triple("channels", LIVE, true), Triple("films", FILM, false), Triple("shows", SHOW, false)).map { (n, kind, wide) -> Shelf(n, n, k.ask(Ask.SEARCH, kind, 0, q), wide) } }) { all ->
                if (q == query.trim()) put(all.map { Shelf(it.key, Said.say(it.key), it.recs, it.wide) })
            }
        }
        override fun draw(c: Canvas, on: Boolean) { if (shelves.isEmpty()) empty(c, if (book.state != Book.State.READY) nothing() else Said.say(if (query.isBlank()) "type_the_name_of_a_film_show" else "nothing_has_this_name_hidden_groups_are")) else super.draw(c, on) }
    }

    private inner class Settings : Page() {
        private val menus = ArrayList<Menu>()
        /** One menu for each page that is open; the ones behind keep their place. */
        override fun refresh(newList: Boolean) {
            val deep = hands.depth(); val now = listOf(Menu.Column("", hands.settings()))
            while (menus.size > deep + 1) menus.removeAt(menus.size - 1)
            if (menus.size == deep + 1) menus[deep] = Menu(now, menus[deep]) else { menus += Menu(now); first = 0 }
            invalidate()
        }
        override fun press(k: Key): Boolean {
            if (menus.isEmpty()) refresh(false)
            val m = menus.last()
            if (k == Key.BACK) { if (!hands.back()) return false; refresh(false); return true }
            if (k == Key.UP && m.row == 0) return hands.depth() > 0
            m.press(k); if (k == Key.OK) refresh(false)
            return true
        }
        override fun draw(c: Canvas, on: Boolean) {
            if (menus.isEmpty()) refresh(false)
            val m = menus.last(); val all = m.columns[0].rows; val fit = 12; first = Menu.top(first, m.row, all.size, fit)
            for (n in 0 until minOf(fit, all.size)) {
                val r = all[first + n]; val yy = TOP + 20 + n * 74; val here = on && first + n == m.row
                if (here) { fill.color = WHITE; c.drawRoundRect(SIDE - 24, yy, WIDE - SIDE + 24, yy + 66, 14f, 14f, fill) }
                val (name, value) = r.text.split('\t', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                size(30f, if (here) GROUND else MUTED); val vw = minOf(text.measureText(value), 900f); say(c, value, WIDE - SIDE - vw, yy + 44, 900f)
                size(32f, if (here) GROUND else WHITE); say(c, name, SIDE, yy + 44, WIDE - 2 * SIDE - vw - 60)
            }
        }
        private var first = 0
    }

    /** One film, or one series with its seasons and episodes. */
    private inner class Detail(private val rec: Int) : Page() {
        private var next = rec; private var going = false
        private var seasons = IntArray(0); private var season = 0; private var episodes = IntArray(0)
        /** The episodes have pictures of their own. */
        private var stills = false
        /** The next picture shows the list where it belongs, without sliding there. */
        private var jump = true
        private var group = ""; private var newest = false
        /** 0 the buttons, 1 the seasons, 2 the episodes. */
        private var zone = 0; private var button = 0; private var episode = 0

        override fun refresh(newList: Boolean) {
            if (newList) return
            val was = seasons.getOrNull(season)
            book.ask({ k ->
                val n = k.ask(Ask.NEXT_UP, rec).firstOrNull() ?: rec; val s = k.ask(Ask.SEASONS, rec); val g = Card.of(k, rec)?.let { k.text(Text.GROUP, it.group) } ?: ""
                val of = Card.of(k, n)?.season ?: 0; val open = was ?: of; val e = k.ask(Ask.EPISODES, rec, open)
                Found(n, s, maxOf(0, s.indexOf(open)), e, stills(k, e), k.ask(Ask.CONTINUE).contains(n), g, k.ask(Ask.NEWEST).firstOrNull() == 1)
            }) { f ->
                val begun = was == null || newest != f.newest
                next = f.next; seasons = f.seasons; season = f.season; episodes = f.episodes; stills = f.stills; going = f.going; group = f.group; newest = f.newest
                if (begun) { episode = maxOf(0, episodes.indexOf(next)); jump = true }
                stay(); invalidate()
            }
        }
        private fun fill() {
            val s = seasons[season]
            book.ask({ k -> k.ask(Ask.EPISODES, rec, s).let { it to stills(k, it) } }) { (e, own) -> if (seasons.getOrNull(season) == s) { episodes = e; stills = own; episode = 0; jump = true; invalidate() } }
        }
        /** Many lists give every episode the poster of the series: the same picture again and again says nothing. */
        private fun stills(k: Core, e: IntArray) = (if (e.size > 1) e.take(12) else e.toList() + rec).mapNotNull { Card.of(k, it)?.let { c -> book.address(c.logoAt, c.logoLen) } }.toSet().size > 1

        /** On the same button. While the entry is asked for again there is only one, and that would play. */
        private fun stay() { if (book.tile(next) != null) button = button.coerceAtMost(buttons().size - 1) }
        private fun buttons(): List<Pair<String, () -> Unit>> {
            val t = book.tile(next)?.card ?: return listOf(Said.say("play") to { hands.play(next, false) }); val out = ArrayList<Pair<String, () -> Unit>>()
            val begun = t.pos >= 60 && !t.done
            out += (if (t.kind == SHOW) Said.say(if (begun) "continue_episode" else "play_episode", if (t.number < 0) "" else "${t.number}").trim() else Said.say(if (begun) "continue" else "play")) to { hands.play(next, false) }
            if (begun) out += Said.say("from_the_start") to { hands.play(next, true) }
            val mine = book.tile(rec)?.card?.mine == true
            out += Said.say(if (mine) "remove_from_my_list" else "add_to_my_list") to { hands.mine(rec, !mine) }
            if (going) out += Said.say("remove_from_row") to { hands.off(next) }
            if (episodes.size > 1 || seasons.size > 1) out += Said.say(if (newest) "oldest_first" else "newest_first") to { hands.order(!newest) }
            return out
        }
        override fun rec() = if (zone == 0) rec else null
        override fun press(k: Key): Boolean {
            val b = buttons()
            when (zone) {
                0 -> when (k) {
                    Key.LEFT -> if (button > 0) button--
                    Key.RIGHT -> if (button < b.size - 1) button++
                    Key.DOWN -> if (seasons.size > 1) zone = 1 else if (episodes.isNotEmpty()) zone = 2
                    Key.OK -> b.getOrNull(button)?.second?.invoke()
                    Key.BACK -> return false
                    Key.UP -> {}
                }
                1 -> when (k) {
                    Key.LEFT -> if (season > 0) { season--; fill() }
                    Key.RIGHT -> if (season < seasons.size - 1) { season++; fill() }
                    Key.DOWN, Key.OK -> if (episodes.isNotEmpty()) zone = 2
                    Key.UP -> zone = 0
                    Key.BACK -> return false
                }
                else -> when (k) {
                    Key.UP -> if (episode > 0) episode-- else zone = if (seasons.size > 1) 1 else 0
                    Key.DOWN -> if (episode < episodes.size - 1) episode++
                    Key.OK -> episodes.getOrNull(episode)?.let { hands.play(it, false) }
                    Key.BACK -> return false
                    else -> {}
                }
            }
            return true
        }
        private var sx = 0f
        override fun draw(c: Canvas, on: Boolean) {
            val t = book.tile(rec) ?: return; val x = 620f; val wide = WIDE - x - SIDE
            dst.set(SIDE, 130f, SIDE + 440, 790f); fill.color = CARD; c.drawRoundRect(dst, 14f, 14f, fill)
            val b = t.poster?.let { pictures.get(it, (440 * u).toInt(), (660 * u).toInt(), false) }
            if (b != null) picture(c, b, false) else plain(c, t.card.title, SIDE, 130f, 440f, 660f)
            size(60f, WHITE, true); say(c, t.card.title, x, 190f, wide)
            val facts = listOfNotNull(t.card.year.takeIf { it > 0 }?.toString(), group.ifEmpty { null }, if (t.card.kind == SHOW) Said.count("episodes", t.card.episodes) else null,
                t.card.takeIf { it.kind == FILM && it.pos >= 60 && !it.done && it.dur > 0 }?.let { Said.count("minutes_left", (it.dur - it.pos + 59) / 60) })
            size(30f, MUTED); say(c, facts.joinToString(", "), x, 244f, wide)
            stay(); var bx = x; var by = 290f
            buttons().forEachIndexed { i, (s, _) ->
                size(30f, WHITE, true); if (bx > x && bx + text.measureText(s) + 64 > WIDE - SIDE) { bx = x; by += 88 } // a second line for long words
                bx = button(c, s, bx, by, on && zone == 0 && i == button) + 20
            }
            if (t.card.kind != SHOW) return
            var top = by + 120
            if (seasons.size > 1) {
                size(28f, WHITE); val widths = seasons.map { text.measureText(Said.say("season_n", "$it")) + 48 }
                val from = widths.take(season).sum() + season * 14; sx = slide(sx, scroll(from, from + widths[season], widths.sum() + (widths.size - 1) * 14, wide))
                c.save(); c.clipRect(x, top - 10, WIDE, top + 60); var px = x - sx
                seasons.forEachIndexed { i, s ->
                    val here = on && zone == 1 && i == season
                    fill.color = if (here) WHITE else if (i == season) CARD else GROUND; c.drawRoundRect(px, top - 6, px + widths[i], top + 54, 30f, 30f, fill)
                    text.color = if (here) GROUND else if (i == season) WHITE else MUTED; c.drawText(Said.say("season_n", "$s"), px + 24, top + 34, text); px += widths[i] + 14
                }
                c.restore(); top += 84
            }
            if (episodes.isEmpty()) return
            val to = scroll(episode * LINE, episode * LINE + LINE, episodes.size * LINE + 20, HIGH - top); y = if (jump) to else slide(y, to); jump = false
            c.save(); c.clipRect(0f, top, WIDE, HIGH)
            for (i in maxOf(0, (y / LINE).toInt())..minOf(episodes.size - 1, ((y + HIGH - top) / LINE).toInt())) line(c, i, x, top + i * LINE - y, on && zone == 2 && i == episode)
            c.restore()
        }
        /** An episode: its picture or its number, its name, and how far it was watched. One that was watched to the end steps back. */
        private fun line(c: Canvas, i: Int, x: Float, y: Float, here: Boolean) {
            val t = book.tile(episodes[i]) ?: return; val e = t.card; val begun = e.pos >= 60 && e.dur > 0 && !e.done
            if (here) { fill.color = WHITE; c.drawRoundRect(x - 12, y, WIDE - SIDE + 24, y + LINE - 8, 14f, 14f, fill) }
            dst.set(x, y + 12, x + 185, y + 116)
            val b = if (stills) t.logo?.let { pictures.get(it, (185 * u).toInt(), (104 * u).toInt(), false) } else null
            if (b != null) picture(c, b, false) else {
                fill.color = CARD; c.drawRect(dst, fill)
                if (e.number >= 0) { size(52f, if (e.done) MUTED else WHITE, true); val s = "${e.number}"; c.drawText(s, dst.centerX() - text.measureText(s) / 2, dst.centerY() + 18, text) }
            }
            if (e.done) {
                fill.color = 0x99000000.toInt(); c.drawRect(dst, fill)
                val cx = dst.right - 24; val cy = dst.bottom - 24; fill.color = AMBER; c.drawCircle(cx, cy, 16f, fill)
                line.color = GROUND; line.strokeWidth = 4f; c.drawLine(cx - 8, cy, cx - 2, cy + 6, line); c.drawLine(cx - 2, cy + 6, cx + 8, cy - 6, line); line.color = WHITE
            }
            if (begun) {
                fill.color = 0x99000000.toInt(); c.drawRect(dst.left, dst.bottom - 8, dst.right, dst.bottom, fill)
                fill.color = AMBER; c.drawRect(dst.left, dst.bottom - 8, dst.left + dst.width() * (e.pos.toFloat() / e.dur).coerceAtMost(1f), dst.bottom, fill)
            }
            val note = if (e.done) Said.say("watched") else if (begun) Said.count("minutes_left", (e.dur - e.pos + 59) / 60) else ""
            val tx = dst.right + 30; val w = WIDE - SIDE - tx
            size(32f, if (here) GROUND else if (e.done) MUTED else WHITE, !e.done); say(c, e.episode, tx, y + if (note.isEmpty()) 75 else 56, w)
            if (note.isNotEmpty()) { size(25f, if (here) GROUND else MUTED); say(c, note, tx, y + 96, w) }
        }
        init { refresh(false) }
    }
    /** The channels of a group below each other, the time from left to right; [Hours] has the arithmetic. Only the rows in sight are asked for, one question at a time, however fast the arrows run. */
    private inner class Guide(private val recs: IntArray) : Page() {
        private inner class Day(val slots: List<Slot>, val turn: Int, val days: Int)
        private val days = LruCache<Int, Day>(40)
        private val hours = Hours(recs.size, now(), { days.get(it)?.days ?: 0 }) { days.get(it)?.slots }
        private var turn = 0; private var asking = false; private var minute = 0L
        /** How far the time is moved, in units from the first moment. */
        private var x = 0f
        /** A later programme whose text lies over the page. */
        private var whole: Slot? = null
        private val small = TextPaint(Paint.ANTI_ALIAS_FLAG); private var about: StaticLayout? = null; private var of: Slot? = null
        private val fits = LruCache<String, String>(200)
        private fun now() = System.currentTimeMillis() / 1000

        override fun refresh(newList: Boolean) { turn++ }
        override fun rec() = recs.getOrNull(hours.row)
        override fun press(k: Key): Boolean {
            if (whole != null) { whole = null; return true }
            if (k == Key.BACK) return false
            if (k != Key.OK) return hours.press(k)
            val s = hours.cell(); val r = rec() ?: return true
            if (hours.live) hands.play(r, false) else if (s.title.isEmpty()) return true else if (s.to <= now()) hands.again(r, s) else whole = s
            return true
        }
        private fun ask(rows: List<Int>) {
            asking = true; val t = turn; val a = hours.begin; val b = hours.end
            book.ask({ k -> rows.map { i ->
                val back = k.ask(Ask.ABOUT, recs[i]).getOrElse(15) { 0 }
                Day(Hours.tiled(day(k, recs[i], if (back > 0) a - Hours.DAY else a, b), a, b, back), t, back)
            } }) { all -> asking = false; rows.forEachIndexed { n, i -> days.put(i, all[n]) }; hours.settle(); invalidate() }
        }
        private fun lines(s: Slot, w: Float, most: Int): StaticLayout? {
            if (of !== s || about?.width != w.toInt()) { of = s; small.textSize = 28f; small.color = MUTED; about = broken(s.about, small, w.toInt(), most) }
            return about
        }

        override fun draw(c: Canvas, on: Boolean) {
            val now = now(); if (now / 60 != minute) { minute = now / 60; hours.tick(now); postInvalidateDelayed((60 - now % 60) * 1000 + 100) }
            y = slide(y, scroll(hours.row * ROW, hours.row * ROW + ROW, recs.size * ROW + 20, HIGH - ROWS))
            val to = (hours.left - hours.begin) * PX; x = slide(x, to)
            val first = maxOf(0, (y / ROW).toInt()); val last = minOf(recs.size - 1, ((y + HIGH - ROWS) / ROW).toInt())
            if (!asking) (first..last).filter { days.get(it)?.turn != turn }.let { if (it.isNotEmpty()) ask(it) }
            head(c)
            val from = hours.begin + (x / PX).toLong()
            size(26f, MUTED); say(c, Words.day(from), SIDE, ROWS - 20, NAMES - SIDE - 24)
            c.save(); c.clipRect(NAMES - 40, 0f, WIDE, HIGH)
            var t = from - from % Hours.HALF
            while (t < from + Hours.SPAN) { if (t >= from) c.drawText(Words.hour(t), NAMES + (t - hours.begin) * PX - x, ROWS - 20, text); t += Hours.HALF }
            c.restore()
            c.save(); c.clipRect(0f, ROWS, WIDE, HIGH)
            for (i in first..last) row(c, i, ROWS + i * ROW - y, from, x == to, now)
            c.restore()
            whole?.let { over(c, it) }
        }
        private fun row(c: Canvas, i: Int, y: Float, from: Long, still: Boolean, now: Long) {
            val chosen = i == hours.row
            size(27f, if (chosen) WHITE else MUTED, chosen); book.tile(recs[i])?.let { say(c, it.card.label, SIDE, y + 49, NAMES - SIDE - 24) }
            var t = from; val known = days.get(i) != null; val focus = if (chosen) hours.cell() else null
            while (true) {
                val s = hours.cell(i, t); if (s.to <= t) return
                val a = maxOf(NAMES, NAMES + (s.from - hours.begin) * PX - x); val b = minOf(EDGE, NAMES + (s.to - hours.begin) * PX - x) - 5; val here = focus != null && focus.from == s.from
                if (a < b) {
                    val again = hours.again(i, s); val gone = s.to <= now && !again
                    fill.color = if (here) WHITE else if (s.title.isEmpty() || gone) DIM else if (now >= s.from && now < s.to) LIT else CARD
                    c.drawRoundRect(a, y, b, y + ROW - 8, 10f, 10f, fill)
                    val line = NAMES + (now - hours.begin) * PX - x // where the clock is, behind the words
                    if (line >= a && line < b) { fill.color = AMBER; c.drawRect(line - 1.5f, y, line + 1.5f, y + ROW - 8, fill) }
                    val what = s.title.ifEmpty { if (known && b - a > 340) Said.say("tv.no_programme") else "" }
                    if (what.isNotEmpty() && b - a > 60) { 
                        val ink = if (here) GROUND else if (s.title.isEmpty() || gone) MUTED else WHITE; val m = if (again && b - a > 110) 38f else 0f
                        if (m > 0) mark(c, a + 28, y + 37, ink)
                        size(27f, ink); title(c, what, a + 16 + m, y + 47, b - a - 28 - m, still)
                    }
                }
                if (NAMES + (s.to - hours.begin) * PX - x >= EDGE) return
                t = s.to
            }
        }
        /** An arrow that goes round: this can be played again. */
        private fun mark(c: Canvas, x: Float, y: Float, ink: Int) {
            line.color = ink; line.strokeWidth = 3f; c.drawArc(x - 11, y - 11, x + 11, y + 11, -60f, 300f, false, line); line.color = WHITE
            fill.color = ink; head.rewind(); head.moveTo(x - 1, y - 18); head.lineTo(x - 1, y - 4); head.lineTo(x - 11, y - 11); head.close(); c.drawPath(head, fill)
        }
        private val head = Path()
        /** While the time slides the widths change in every frame: then the text is only cut off, not measured. */
        private fun title(c: Canvas, s: String, x: Float, y: Float, w: Float, still: Boolean) {
            if (!still) { c.save(); c.clipRect(x, y - 40, x + w, y + 20); c.drawText(s, x, y, text); c.restore(); return }
            val k = "${w.toInt()} $s"; c.drawText(fits.get(k) ?: TextUtils.ellipsize(s, text, w, TextUtils.TruncateAt.END).toString().also { fits.put(k, it) }, x, y, text)
        }
        /** Above the rows: what the arrows are on. */
        private fun head(c: Canvas) {
            val s = hours.cell(); val w = WIDE - 2 * SIDE
            size(28f, AMBER, true); rec()?.let(book::tile)?.let { say(c, it.card.label, SIDE, 66f, w) }
            size(42f, WHITE, true); say(c, s.title.ifEmpty { if (days.get(hours.row) == null) "" else Said.say("tv.no_programme") }, SIDE, 118f, w - 260)
            if (s.title.isEmpty()) return
            size(30f, MUTED); val times = times(s); c.drawText(times, WIDE - SIDE - text.measureText(times), 118f, text)
            if (whole == null) lines(s, w, 2)?.let { c.save(); c.translate(SIDE, 142f); it.draw(c); c.restore() }
        }
        private fun times(s: Slot) = "${Words.hour(s.from)} – ${Words.hour(s.to)}"
        private fun over(c: Canvas, s: Slot) {
            val more = lines(s, 1080f, 11); val high = 200f + (more?.height?.plus(44) ?: 0); val top = (HIGH - high) / 2
            c.drawColor(0xB0000000.toInt()); fill.color = CARD; c.drawRoundRect(360f, top, 1560f, top + high, 24f, 24f, fill)
            size(44f, WHITE, true); say(c, s.title, 420f, top + 90, 1080f)
            size(30f, AMBER); c.drawText("${Words.day(s.from)}  ${times(s)}", 420f, top + 146, text)
            if (more != null) { c.save(); c.translate(420f, top + 180); more.draw(c); c.restore() }
        }
    }

    /** Keys for a PIN on the screen; [Pad] knows what they do. */
    private inner class Pin(private val title: String, private var note: String, private val waits: () -> Int, private val take: (String) -> String?) : Page() {
        private val pad = Pad(); private var busy = false
        override fun refresh(newList: Boolean) {}
        override fun press(k: Key): Boolean { if (k == Key.BACK) return false; if (!busy && waits() == 0) { pad.press(k); entered() }; return true }
        fun digit(d: Int) { if (!busy && waits() == 0) { pad.digit(d); entered() } }
        /** The fourth dot is seen before the answer comes: working out the hash takes a moment. */
        private fun entered() {
            if (pad.typed.isNotEmpty()) note = ""
            if (!pad.full) return
            busy = true
            postDelayed({
                busy = false; val no = if (this in over) take(pad.typed) else null; pad.clear()
                if (no == null) { over.remove(this); boxed() } else note = no
                invalidate()
            }, 120)
        }
        override fun draw(c: Canvas, on: Boolean) {
            val left = waits(); if (left > 0) postInvalidateDelayed(500)
            fun middle(s: String, y: Float) { val w = minOf(text.measureText(s), WIDE - 2 * SIDE); say(c, s, (WIDE - w) / 2, y, w + 1) }
            size(46f, WHITE, true); middle(title, 210f)
            for (i in 0 until Pad.LONG) { fill.color = if (i < pad.typed.length) WHITE else CARD; c.drawCircle(WIDE / 2 + (i - 1.5f) * 70, 290f, 16f, fill) }
            size(32f, AMBER); middle(if (left > 0) Said.say("tv.pin_wait", "$left") else note, 370f)
            Pad.KEYS.forEachIndexed { i, k ->
                val x = WIDE / 2 - 230 + i % 3 * 160; val y = 430f + i / 3 * 130; val here = left == 0 && i == pad.at
                fill.color = if (here) WHITE else CARD; c.drawRoundRect(x, y, x + 140, y + 110, 18f, 18f, fill)
                size(44f, if (here) GROUND else if (left > 0) MUTED else WHITE, true); val s = if (i == Pad.BACK) "⌫" else "$k"; c.drawText(s, x + 70 - text.measureText(s) / 2, y + 71, text)
            }
        }
    }
    private class Found(val next: Int, val seasons: IntArray, val season: Int, val episodes: IntArray, val stills: Boolean, val going: Boolean, val group: String, val newest: Boolean)

    companion object {
        const val WIDE = 1920f; const val HIGH = 1080f; const val SIDE = 96f; const val TOP = 140f; const val LEFT = 560f; const val GAP = 28f
        /** An episode in the list of its series. */
        const val LINE = 136f
        // The guide: where the names end and the time begins and ends, the first row, and a second of time.
        const val NAMES = 450f; const val EDGE = WIDE - SIDE + 24; const val ROWS = 290f; const val ROW = 82f; const val PX = (EDGE - NAMES) / Hours.SPAN
        const val DIM = 0xFF15272F.toInt(); const val LIT = 0xFF2B4957.toInt()
        const val GROUND = 0xFF0F1E27.toInt(); const val CARD = 0xFF1C303B.toInt(); const val MUTED = 0xFFA9BCC4.toInt(); const val AMBER = 0xFFFFB547.toInt(); const val WHITE = 0xFFFFFFFF.toInt()
    }
}
