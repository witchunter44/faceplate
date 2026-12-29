// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream

enum class Sheet(val number: Int, val title: String, val hint: String) {
    PANEL(1, "Panel", "The whole face. This sheet alone makes a working faceplate."),
    PRESSED(2, "Pressed", "The same face with every button pressed, every lamp lit and every slider full. Also the digits of the clock."),
    LETTERS(3, "Letters", "Your own alphabet. Empty squares are filled in with a ready font."),
    MAP(4, "Map", "Where things are and what shape they have. Every thing has its own colour: paint its spot wherever you like."),
}

/** The grid of the letters sheet. */
object LetterGrid {
    const val COLUMNS = 15
    const val CELL_W = 18
    const val CELL_H = 24
    /** Lines to write on, from the top of a square. */
    const val CAP = 5
    const val BASE = 18
    const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789.,:;!?'\"-+*/=()[]&%#@_<>~" +
        "ĄĆĘŁŃÓŚŹŻąćęłńóśźżÄÖÜäöüßÀÂÇÉÈÊËÎÏÔÛÙàâçéèêëîïôûùÁÍÑÚáíñúÅÆØåæøÃÕãõČĎĚŇŘŠŤŮŽčďěňřšťůžŐŰőű"
    fun cell(i: Int) = Area(i % COLUMNS * CELL_W, i / COLUMNS * CELL_H, CELL_W, CELL_H)
}

/** Where the digits of the clock are painted, in the strip under the second sheet. */
object DigitCells {
    const val CHARS = "0123456789:-"
    const val H = 23
    fun width(c: Char) = when (c) { ':' -> 5; '-' -> 12; else -> 14 }
    fun x(i: Int): Int = 6 + CHARS.take(i).sumOf { width(it) + 3 }
    fun cell(layout: Layout, i: Int) = Area(x(i), layout.panelHeight + 4, width(CHARS[i]), H)
}

/** Draws the sheets people paint on, always from the same layout that the player uses. */
class Template(context: Context, private val layout: Layout) {
    private val font: Typeface = Typeface.createFromAsset(context.assets, "fonts/silkscreen.ttf")
    private val line = Paint().apply { color = GUIDE; style = Paint.Style.FILL }
    private val text = Paint().apply { color = GUIDE; typeface = font }

    /** The sheet as a picture, [d] pixels per unit. */
    fun raster(sheet: Sheet, d: Int): Raster {
        if (sheet == Sheet.MAP) return MapColors.draw(layout, d).let { map -> Raster(layout.width * d, layout.sheetHeight * d).also { it.px.fill(-1); it.paste(map, 0, 0) } }
        val bitmap = Bitmap.createBitmap(layout.width * d, layout.sheetHeight * d, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(bitmap)
        canvas.scale(d.toFloat(), d.toFloat())
        draw(canvas, sheet, if (d == 1) 1f else .5f)
        return bitmap.toRaster()
    }

    private fun box(c: Canvas, a: Area, w: Float) {
        c.drawRect(a.x.toFloat(), a.y.toFloat(), a.right.toFloat(), a.y + w, line)
        c.drawRect(a.x.toFloat(), a.bottom - w, a.right.toFloat(), a.bottom.toFloat(), line)
        c.drawRect(a.x.toFloat(), a.y.toFloat(), a.x + w, a.bottom.toFloat(), line)
        c.drawRect(a.right - w, a.y.toFloat(), a.right.toFloat(), a.bottom.toFloat(), line)
    }

    private fun label(c: Canvas, s: String, a: Area, size: Float = 8f) {
        text.textSize = size
        text.letterSpacing = 0f
        if (text.measureText(s) > a.w - 2) text.letterSpacing = -.125f
        val w = text.measureText(s)
        if (w > a.w - 1) return
        c.drawText(s, (a.x + (a.w - w) / 2).toInt().toFloat(), (a.y + a.h / 2 + size * 5 / 16).toInt().toFloat(), text)
    }

    /** Units are the unit of [c]. */
    fun draw(c: Canvas, sheet: Sheet, w: Float) {
        if (sheet == Sheet.LETTERS) {
            LetterGrid.CHARS.forEachIndexed { i, ch ->
                val a = LetterGrid.cell(i)
                box(c, a, w)
                c.drawRect(a.x + 2f, (a.y + LetterGrid.BASE).toFloat(), a.right - 2f, a.y + LetterGrid.BASE + w, line)
                text.typeface = Typeface.DEFAULT
                text.textSize = 5f
                c.drawText(ch.toString(), a.x + 1.5f, a.y + 5.5f, text)
                text.typeface = font
            }
            return
        }
        for (part in Part.entries) c.drawRect(0f, layout.top(part).toFloat(), layout.width.toFloat(), layout.top(part) + w, line)
        for ((id, e) in layout.elements) if (!e.hidden) {
            val a = layout.onPanel(e)
            box(c, a, w)
            label(c, LABELS[id] ?: e.name.uppercase(), a)
        }
        val y = layout.panelHeight
        c.drawRect(0f, y.toFloat(), layout.width.toFloat(), y + w, line)
        if (sheet == Sheet.PRESSED) {
            DigitCells.CHARS.forEachIndexed { i, ch ->
                val a = DigitCells.cell(layout, i)
                box(c, Area(a.x - 1, a.y - 1, a.w + 2, a.h + 2), w)
                label(c, ch.toString(), Area(a.x - 4, a.y, a.w + 8, a.h))
            }
            return
        }
        layout.wells.entries.forEachIndexed { i, (id, _) ->
            val a = layout.wellArea(id).moved(0, y)
            box(c, a, w)
            label(c, WELLS[id] ?: id.uppercase(), Area(a.x - 14, a.bottom + if (i % 2 == 0) 0 else 6, a.w + 28, 7))
        }
        for ((id, k) in layout.knobs) {
            val a = k.moved(0, y)
            box(c, a, w)
            label(c, KNOBS[id] ?: id.uppercase(), Area(a.x - 14, y + 20, a.w + 28, 7))
        }
        label(c, "KNOBS", Area(180, y + 26, 70, 7))
    }

    // ------------------------------------------------------------ paper

    /** One page with one sheet, in points. The four corner marks tell a photo how the page lies. */
    fun pdf(sheets: List<Sheet>, letter: Boolean, out: OutputStream) {
        val doc = PdfDocument()
        try {
            val pw = if (letter) 612 else 595
            val ph = if (letter) 792 else 842
            sheets.forEachIndexed { i, sheet ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                page(page.canvas, sheet, pw.toFloat(), ph.toFloat())
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    fun page(c: Canvas, sheet: Sheet, pw: Float, ph: Float) {
        val u = minOf((pw - 2 * SIDE) / (layout.width + 2 * PAPER_MARGIN), (ph - TOP - SIDE) / (layout.sheetHeight + 2 * PAPER_MARGIN))
        val left = (pw - layout.width * u) / 2
        val top = TOP + PAPER_MARGIN * u
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 11f }
        c.drawText("Faceplate sheet ${sheet.number}: ${sheet.title}", left, 30f, ink)
        ink.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        ink.textSize = 8f
        c.drawText("Paint over the blue lines. Keep the black corners clean and all four of them in the photo.", left, 42f, ink)
        c.save()
        c.translate(left, top)
        c.scale(u, u)
        draw(c, sheet, .4f)
        val black = Paint().apply { color = Color.BLACK }
        for ((i, m) in marks(layout).withIndex()) mark(c, m.first, m.second, i == 0, black)
        c.restore()
    }

    /** A black square with a white one inside and a black one in the middle; the first corner lacks the middle. */
    private fun mark(c: Canvas, x: Float, y: Float, first: Boolean, black: Paint) {
        val white = Paint().apply { color = Color.WHITE }
        fun square(r: Float, p: Paint) = c.drawRect(x - r, y - r, x + r, y + r, p)
        square(MARK, black)
        square(MARK * .66f, white)
        if (!first) square(MARK * .33f, black)
    }

    companion object {
        /** The light blue that draughtsmen drew their guides with, because cameras did not see it. */
        const val GUIDE = 0xFF58B8EC.toInt()
        const val SIDE = 20f
        const val TOP = 52f
        /** Units between the drawing and the edge of the marks. */
        const val PAPER_MARGIN = 16f
        const val MARK = 6f

        /** Centres of the corner marks in units of the sheet: top left, top right, bottom right, bottom left. */
        fun marks(layout: Layout): List<Pair<Float, Float>> {
            val m = PAPER_MARGIN - MARK - 1
            return listOf(-m to -m, layout.width + m to -m, layout.width + m to layout.sheetHeight + m, -m to layout.sheetHeight + m)
        }

        private val WELLS = mapOf("text" to "LIST", "dim" to "FAINT", "playing" to "NOW", "selection" to "PICK", "display" to "SCREEN", "accent" to "LAMP", "low" to "LOW", "mid" to "MID", "high" to "HIGH")
        private val KNOBS = mapOf("seek" to "SEEK", "volume" to "VOL", "eq" to "EQ")
        val LABELS: Map<String, String> = mapOf(
            "rollPlayer" to "TITLE BAR", "menu" to "MENU", "skins" to "SKIN", "state" to "", "clock" to "CLOCK", "visual" to "VISUALIZER", "song" to "SONG TITLE", "info" to "FORMAT", "info2" to "QUALITY",
            "subtitle" to "ALBUM / LYRICS", "cover" to "COVER", "volume" to "VOLUME", "balance" to "BALANCE", "eqToggle" to "EQ", "listToggle" to "PL", "seek" to "POSITION", "previous" to "BACK", "play" to "PLAY",
            "pause" to "PAUSE", "stop" to "STOP", "next" to "NEXT", "shuffle" to "SHUFFLE", "repeat" to "REPEAT", "rollEq" to "EQUALIZER", "eqOn" to "ON", "presets" to "PRESETS", "curve" to "CURVE", "preamp" to "PRE",
            "band0" to "60", "band1" to "170", "band2" to "310", "band3" to "600", "band4" to "1K", "band5" to "3K", "band6" to "6K", "band7" to "12K", "band8" to "14K", "band9" to "16K",
            "rollList" to "PLAYLIST", "rows" to "TRACKS (THIS PART GROWS WITH THE SCREEN)", "library" to "LIBRARY", "add" to "ADD", "remove" to "REMOVE", "save" to "LISTS", "total" to "TOTAL",
        )
    }
}
