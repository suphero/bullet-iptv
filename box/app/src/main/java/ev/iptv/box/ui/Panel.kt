package ev.iptv.box.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View

/** A [Menu] over the right side of the picture. Only the rows in sight are drawn. */
class Panel(context: Context) : View(context) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tops = IntArray(0)
    var menu: Menu? = null
        set(m) { if (field == null || m == null || m.columns.size != tops.size) tops = IntArray(m?.columns?.size ?: 0); field = m; visibility = if (m == null) GONE else VISIBLE; invalidate() }

    override fun onDraw(c: Canvas) {
        val m = menu ?: return
        val u = height / 1080f; val wide = 560 * u; val shown = m.columns.indices.filter { m.columns[it].rows.isNotEmpty() }
        val left = width - shown.size * wide - 72 * u
        fill.color = 0xFA101418.toInt(); c.drawRect(left - 48 * u, 0f, width.toFloat(), height.toFloat(), fill)
        shown.forEachIndexed { at, i ->
            val x = left + at * wide; val col = m.columns[i]
            text.textSize = 34 * u; text.color = 0xFFB8C2CA.toInt(); c.drawText(col.name, x, 130 * u, text)
            tops[i] = Menu.top(tops[i], m.rowOf(i), col.rows.size, FIT)
            text.textSize = 34 * u
            for (n in 0 until minOf(FIT, col.rows.size)) {
                val r = tops[i] + n; val row = col.rows[r]; val y = (175 + n * 68) * u; val here = i == m.column && r == m.row
                if (here) { fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(x - 24 * u, y, x + wide - 48 * u, y + 62 * u, 14 * u, 14 * u, fill) }
                text.color = if (here) 0xFF101418.toInt() else 0xFFFFFFFF.toInt()
                if (row.on) c.drawText("✓", x, y + 43 * u, text)
                c.drawText(TextUtils.ellipsize(row.text, text, wide - 120 * u, TextUtils.TruncateAt.END).toString(), x + 44 * u, y + 43 * u, text)
            }
        }
    }

    private companion object { const val FIT = 12 }
}
