package ev.iptv.box

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import ev.iptv.box.list.Ask
import ev.iptv.box.list.Card
import ev.iptv.box.list.LIVE
import ev.iptv.box.list.Text
import ev.iptv.box.play.Item
import ev.iptv.box.ui.Hands
import ev.iptv.box.ui.Menu
import ev.iptv.box.ui.Stage

/** The TV's own pages together with what they do: plays, keeps favourites, changes settings. Made once the service runs. */
@SuppressLint("ViewConstructor")
class Browser(context: Context, private val s: BoxService, private val rest: () -> Unit, private val leave: () -> Unit) : FrameLayout(context), Hands, Setup.Screen {
    private val setup = s.setup().also { it.screen = this; it.close() }
    private val stage = Stage(context, s.book, this)
    private val box = EditText(context)
    private val keyboard = context.getSystemService(InputMethodManager::class.java)
    private var held = false
    private var down = false

    init {
        addView(stage, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        box.setSingleLine(); box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; box.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        box.setTextColor(Stage.WHITE); box.setHintTextColor(Stage.MUTED); box.visibility = View.GONE
        box.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable) = stage.look(e.toString())
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        box.setOnEditorActionListener { _, _, _ -> hideKeyboard(); toResults(); true }
        box.setOnFocusChangeListener { _, on -> frame(); stage.typing = on }
        addView(box)
        settled()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val u = h / 1080f
        box.layoutParams = LayoutParams((1000 * u).toInt(), (84 * u).toInt()).apply { leftMargin = (Stage.SIDE * u).toInt(); topMargin = (150 * u).toInt() }
        box.setPadding((36 * u).toInt(), 0, (36 * u).toInt(), 0); box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 34 * u); frame()
        post { box.requestLayout() }
    }
    private fun frame() { box.background = GradientDrawable().apply { setColor(Stage.CARD); cornerRadius = height * .039f; if (box.isFocused) setStroke((height * .0045f).toInt(), Stage.WHITE) } }

    /** The list, the household's data or the language is another than before. */
    fun refresh(newList: Boolean) { stage.refresh(newList); setup.learn() }
    fun settled() { box.hint = Said.say("search_films_shows_or_channels"); stage.again(); stage.invalidate() }
    fun tiles() = stage.invalidate()
    override fun toast(text: String) = stage.toast(text)

    /** Every key while the pages are on the screen. False leaves it to Android: the keys of the keyboard, the volume. */
    fun key(e: KeyEvent, k: Key?): Boolean {
        if (box.isFocused) {
            if (k == null || k == Key.OK || k == Key.LEFT || k == Key.RIGHT) return false
            if (e.action == KeyEvent.ACTION_DOWN) when (k) { Key.DOWN -> toResults(); else -> { unfocus(); stage.toTabs() } }
            return true
        }
        if (k == null) return false
        if (k != Key.OK) { if (e.action == KeyEvent.ACTION_DOWN && (k != Key.BACK || e.repeatCount == 0)) stage.press(k); return true }
        // OK counts when it is let go, for held down it means something else.
        if (e.action == KeyEvent.ACTION_DOWN) { if (e.repeatCount == 0) { down = true; held = false } else if (down && !held) held = stage.hold() }
        else { if (down && !held) stage.press(k); down = false }
        return true
    }
    private fun hideKeyboard() = keyboard.hideSoftInputFromWindow(windowToken, 0)
    private fun unfocus() { hideKeyboard(); box.isFocusable = false; stage.requestFocus() }
    private fun toResults() { unfocus(); stage.toResults() }

    // What the pages ask

    override fun play(rec: Int, fromStart: Boolean) {
        val b = s.book
        b.ask({ c ->
            val all = c.ask(Ask.PLAYS, rec); val keys = c.text(Text.PLAY_KEYS, rec).split('\n'); val names = HashMap<Int, String>()
            val items = (1 until all.size).mapNotNull { n ->
                val x = Card.of(c, all[n]) ?: return@mapNotNull null
                Item(keys[n - 1], x.title, x.under(names.getOrPut(x.group) { c.text(Text.GROUP, x.group) }), (b.address(x.urlAt, x.urlLen) ?: return@mapNotNull null) + c.text(Text.HEADERS, x.rec).let { if (it.isEmpty()) "" else "|$it" }, x.kind == LIVE)
            }
            items to (all.firstOrNull() ?: 0)
        }) { (items, at) -> if (items.isNotEmpty()) s.remote.watch(items, at.coerceIn(items.indices), if (fromStart) 0 else null) }
    }
    override fun mine(rec: Int, on: Boolean) = s.book.ask({ c -> if (on) listOf(c.text(Text.LIST_KEY, rec)) else c.text(Text.KEPT_KEYS, rec).split('\n').filter { it.isNotEmpty() } }) { s.remote.mine(it, on) }
    override fun off(rec: Int) = s.book.ask({ it.text(Text.KEY, rec) }) { s.remote.off(it) }
    override fun settings(): List<Menu.Row> = setup.rows()
    override fun depth() = setup.depth
    override fun back() = setup.back()
    override fun typing(on: Boolean) { box.visibility = if (on) View.VISIBLE else View.GONE; if (!on) box.isFocusable = false }
    override fun type() { box.isFocusable = true; box.isFocusableInTouchMode = true; box.requestFocus() }
    override fun leave() = leave.invoke()

    override fun pair() = rest()
    override fun again() = stage.again()
    override fun askAddress() = askFor("list_address", "address_help", setup::address)
    override fun askGuide() = askFor("guide_address", "guide_help", setup::guide)
    private fun askFor(title: String, help: String, take: (String) -> Unit) {
        val field = EditText(context).apply { setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; hint = "https://"; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        fun save() { if (field.text.isNotBlank()) take(field.text.toString().trim()); again() }
        val asked = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(Said.say(title)).setMessage(Said.say(help)).setView(field)
            .setPositiveButton(Said.say("save")) { _, _ -> save() }.setNegativeButton(Said.say("cancel"), null).create()
        // The keyboard's own key saves as well: with a remote, the way from the keyboard to the button is long.
        field.setOnEditorActionListener { _, _, e -> if (e == null || e.action == KeyEvent.ACTION_DOWN) { save(); asked.dismiss() }; true }
        asked.show()
    }
}
