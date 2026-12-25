package com.randaladams.bingocaller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import kotlin.math.min

const val LIME = 0xFF97D700.toInt()
const val LIGHT_LIME = 0xFFB9EA4A.toInt()
const val WHITE = 0xFFF6F3FB.toInt()
const val RED = 0xFFD40F14.toInt()
const val INK = 0xFF111111.toInt()
const val OLIVE = 0xFF334B00.toInt()

class Fonts(context: Context) {
    val display: Typeface = Typeface.createFromAsset(context.assets, "abril.ttf")
    val medium: Typeface = jost(context, 500)
    val bold: Typeface = jost(context, 600)

    private fun jost(context: Context, weight: Int): Typeface =
        Typeface.Builder(context.assets, "jost.ttf").setFontVariationSettings("'wght' $weight").build()
            ?: Typeface.DEFAULT_BOLD
}

private fun Canvas.centered(text: String, x: Float, y: Float, p: Paint) =
    drawText(text, x, y - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2, p)

/** The 1 to 75 board. */
class BoardView(context: Context, private val fonts: Fonts) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    var game: Game? = null
        set(value) { field = value; refresh() }

    fun refresh() {
        contentDescription = "Called: " + (game?.called?.sorted()?.joinToString(", ") { Game.label(it) }
            ?.ifEmpty { null } ?: "none yet")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val g = game ?: return
        val called = g.called.toSet()
        val gap = 6 * d
        val col = (width - 4 * gap) / 5
        val row = height / 16.6f
        for (c in 0 until 5) {
            val left = c * (col + gap)
            p.color = INK
            p.typeface = fonts.display
            p.textSize = min(row * 1.2f, 30 * d)
            canvas.centered("BINGO"[c].toString(), left + col / 2, row * 0.8f, p)
            p.typeface = fonts.bold
            p.textSize = min(row * 0.72f, 22 * d)
            for (r in 0 until 15) {
                val n = c * 15 + r + 1
                val top = row * (1.6f + r)
                if (n in called) {
                    p.color = if (n == g.current) RED else WHITE
                    canvas.drawRoundRect(left, top + d, left + col, top + row - d, 3 * d, 3 * d, p)
                }
                p.color = if (n == g.current) WHITE else if (n in called) INK else OLIVE
                canvas.centered(n.toString(), left + col / 2, top + row / 2, p)
            }
        }
    }
}

/** The white window with the red tab that shows the current number. */
class WindowView(context: Context, private val fonts: Fonts) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var number: Int? = null
    private var note = ""

    fun show(number: Int?, note: String) {
        if (number == this.number && note == this.note) return
        this.number = number
        this.note = note
        contentDescription = if (number == null) "Ready to call. $note" else "${Game.label(number)}. $note"
        invalidate()
    }

    private fun Paint.fit(text: String, size: Float, width: Float) {
        textSize = size
        val w = measureText(text)
        if (w > width) textSize = size * width / w
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val tab = 9 * d
        p.color = RED
        canvas.drawArc(w / 2 - 32 * d, 0f, w / 2 + 32 * d, 36 * d, 180f, 180f, true, p)
        p.color = WHITE
        canvas.drawRoundRect(0f, tab, w, h, 6 * d, 6 * d, p)
        p.color = INK
        val mid = tab + (h - tab) * 0.42f
        val n = number
        p.textAlign = Paint.Align.CENTER
        if (n == null) {
            p.typeface = fonts.display
            p.fit("Ready to call", 44 * d, w - 32 * d)
            canvas.centered("Ready to call", w / 2, mid, p)
        } else {
            val digits = n.toString()
            var size = min((h - tab) * 0.62f, 130 * d)
            val space = 12 * d
            fun letterWidth(): Float { p.typeface = fonts.display; p.textSize = size * 0.66f; return p.measureText(Game.letter(n)) }
            fun numberWidth(): Float { p.typeface = fonts.bold; p.textSize = size; return p.measureText(digits) }
            val total = letterWidth() + space + numberWidth()
            if (total > w - 24 * d) size *= (w - 24 * d) / total
            val lw = letterWidth()
            val nw = numberWidth()
            val left = (w - lw - nw - space) / 2
            p.textAlign = Paint.Align.LEFT
            // Both share the number's baseline, so the letter and digits line up.
            val base = mid + p.textSize * 0.35f
            canvas.drawText(digits, left + lw + space, base, p)
            p.typeface = fonts.display
            p.textSize = size * 0.66f
            canvas.drawText(Game.letter(n), left, base, p)
        }
        p.textAlign = Paint.Align.CENTER
        p.typeface = fonts.medium
        p.fit(note, 17 * d, w - 24 * d)
        canvas.centered(note, w / 2, h - 26 * d, p)
    }
}
