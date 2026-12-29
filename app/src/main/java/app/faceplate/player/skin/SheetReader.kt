// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A painted sheet with the blue guides taken out. */
class PaintedSheet(val picture: Raster, val d: Int, val painted: Set<String>, val paintedWells: Set<String>, val paintedKnobs: Set<String>)

enum class Fill { BASE, PLAIN }

/** Finds out what somebody painted on a template. */
object SheetReader {
    /** Whether a picture has the shape of the template; a photo of a sheet of paper has not, or only by accident. */
    fun fits(picture: Raster, layout: Layout): Boolean = abs(picture.w.toDouble() / picture.h / (layout.width.toDouble() / layout.sheetHeight) - 1) <= .02

    /** Brings a picture to a whole number of pixels per unit, or says why that cannot be done. */
    fun normalize(picture: Raster, layout: Layout): Raster {
        val w = layout.width
        val h = layout.sheetHeight
        for (d in 1..4) if (picture.w == w * d && picture.h == h * d) return flat(picture)
        val stretch = (picture.w.toDouble() / picture.h) / (w.toDouble() / h)
        if (abs(stretch - 1) > .02) throw SkinException("The picture is ${picture.w} x ${picture.h} pixels. It should keep the size of the template, ${w * 4} x ${h * 4}, or at least its proportions.")
        if (picture.w < w) throw SkinException("The picture is too small: it should be at least $w pixels wide")
        return flat(picture).resized(w * 4, h * 4)
    }

    /** Transparent places count as untouched paper. */
    private fun flat(r: Raster): Raster = Raster(r.w, r.h, IntArray(r.px.size) { over(r.px[it], -1) })

    /** [guide]: the empty template of the same size. [paper]: the sheet comes from a photo, so its colours are only roughly right. */
    fun read(sheet: Raster, guide: Raster, layout: Layout, paper: Boolean = false, areas: Map<String, Area> = areas(layout)): PaintedSheet {
        require(sheet.w == guide.w && sheet.h == guide.h)
        val d = sheet.w / layout.width
        val out = sheet.copy()
        val blank = BooleanArray(sheet.px.size) { untouched(sheet.px[it], guide.px[it], paper) }
        val near = if (paper) grown(guide, d) else BooleanArray(guide.px.size) { guide.px[it] != -1 }
        // guides that show through are replaced with what was painted around them
        val holes = BooleanArray(sheet.px.size) { near[it] && (blank[it] || paper && isGuide(sheet.px[it])) }
        val painted = areas.filterValues { a ->
            val s = SkinMaker.scaled(a, d)
            var touched = 0
            for (y in max(0, s.y) until min(sheet.h, s.bottom)) for (x in max(0, s.x) until min(sheet.w, s.right)) if (!blank[y * sheet.w + x] && !(paper && near[y * sheet.w + x])) touched++
            touched > s.w * s.h * (if (paper) .02 else .01)
        }.keys
        val regions = IntArray(sheet.px.size)
        areas.values.sortedByDescending { it.w * it.h }.forEachIndexed { i, a ->
            val s = SkinMaker.scaled(a, d)
            for (y in max(0, s.y) until min(sheet.h, s.bottom)) regions.fill(i + 1, y * sheet.w + max(0, s.x), y * sheet.w + min(sheet.w, s.right))
        }
        out.heal(holes, regions)
        return PaintedSheet(out, d, painted.filterTo(HashSet()) { it in layout.elements }, painted.filter { it.startsWith("well:") }.mapTo(HashSet()) { it.drop(5) }, painted.filter { it.startsWith("knob:") }.mapTo(HashSet()) { it.drop(5) })
    }

    fun areas(layout: Layout): Map<String, Area> = buildMap {
        for ((id, e) in layout.elements) if (!e.hidden) put(id, layout.onPanel(e))
        for (id in layout.wells.keys) put("well:$id", layout.wellArea(id).moved(0, layout.panelHeight).let { Area(it.x + 2, it.y + 2, it.w - 4, it.h - 4) })
        for ((id, k) in layout.knobs) put("knob:$id", k.moved(0, layout.panelHeight))
    }

    private fun untouched(c: Int, guide: Int, paper: Boolean): Boolean = if (paper) (guide == -1 && isPaper(c)) || (guide != -1 && (isGuide(c) || isPaper(c))) else difference(c, guide) <= 20

    fun isPaper(c: Int) = min(min(c shr 16 and 255, c shr 8 and 255), c and 255) > 205

    /** Light, and more blue than red: the guide after printing and photographing. */
    fun isGuide(c: Int): Boolean {
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        return b > 150 && g > 120 && b - r in 14..190 && b >= g - 6 && g >= r - 4
    }

    private fun grown(guide: Raster, by: Int): BooleanArray {
        val out = BooleanArray(guide.px.size)
        for (y in 0 until guide.h) for (x in 0 until guide.w) if (guide[x, y] != -1)
            for (ty in max(0, y - by)..min(guide.h - 1, y + by)) for (tx in max(0, x - by)..min(guide.w - 1, x + by)) out[ty * guide.w + tx] = true
        return out
    }

    // ------------------------------------------------------------ letters and digits

    /** The drawing without its background: whatever differs from the edge of the square. */
    fun cutOut(cell: Raster): Raster {
        val edge = HashMap<Int, Int>()
        for (x in 0 until cell.w) { edge.merge(cell[x, 0], 1, Int::plus); edge.merge(cell[x, cell.h - 1], 1, Int::plus) }
        for (y in 0 until cell.h) { edge.merge(cell[0, y], 1, Int::plus); edge.merge(cell[cell.w - 1, y], 1, Int::plus) }
        val ground = edge.maxByOrNull { it.value }!!.key
        return Raster(cell.w, cell.h, IntArray(cell.px.size) {
            val far = difference(cell.px[it], ground)
            if (far < 24) 0 else (cell.px[it] and 0xFFFFFF) or (min(255, (far - 24) * 5) shl 24)
        })
    }

    private fun inked(r: Raster) = r.px.count { it ushr 24 > 96 }

    class Letters(val sheet: Raster, val chars: String, val widths: List<Int>, val tint: Boolean)

    /** The digits of the clock, or null when they were not all painted. */
    fun digits(sheet: Raster, layout: Layout, d: Int): Letters? {
        val cells = DigitCells.CHARS.indices.map { cutOut(sheet.crop(SkinMaker.scaled(DigitCells.cell(layout, it), d))) }
        if (cells.take(10).any { inked(it) < 6 * d * d }) return null
        val used = DigitCells.CHARS.indices.filter { inked(cells[it]) >= 2 * d * d }
        val chars = used.map { DigitCells.CHARS[it] }.joinToString("")
        return row(used.map { cells[it] }, chars, d, false)
    }

    /** The painted alphabet at half its painted size, or null when nothing was painted. */
    fun letters(sheet: Raster, d: Int): Letters? {
        val chars = StringBuilder()
        val cells = ArrayList<Raster>()
        LetterGrid.CHARS.forEachIndexed { i, ch ->
            val a = SkinMaker.scaled(LetterGrid.cell(i), d)
            if (a.bottom > sheet.h) return@forEachIndexed
            val inner = cutOut(sheet.crop(Area(a.x + d, a.y + d, a.w - 2 * d, a.h - 2 * d)))
            if (inked(inner) < d * d) return@forEachIndexed
            val columns = (0 until inner.w).filter { x -> (0 until inner.h).any { inner[x, it] ushr 24 > 96 } }
            val gap = d
            val from = max(0, columns.first() - gap / 2)
            val wide = columns.last() + 1 + gap / 2 - from
            val units = max(1, ((wide / 2f) / d).roundToInt() + 1)
            val glyph = Raster(units * OUT, (LetterGrid.CELL_H - 2) / 2 * OUT)
            val small = inner.crop(Area(from, 0, wide, inner.h)).resized(max(1, (wide / 2f / d * OUT).roundToInt()), glyph.h)
            glyph.paste(small, 0, 0)
            chars.append(ch)
            cells += glyph
        }
        if (cells.isEmpty()) return null
        return row(cells, chars.toString(), OUT, plain(cells))
    }

    private const val OUT = 4

    /** Letters in one dark or grey ink take the colour of the text they stand for. */
    private fun plain(cells: List<Raster>): Boolean {
        var colored = 0
        var all = 0
        for (c in cells) for (p in c.px) if (p ushr 24 > 200) {
            all++
            val r = p shr 16 and 255
            val g = p shr 8 and 255
            val b = p and 255
            if (max(r, max(g, b)) - min(r, min(g, b)) > 40) colored++
        }
        return colored < all / 5
    }

    private fun row(cells: List<Raster>, chars: String, d: Int, tint: Boolean): Letters {
        val out = Raster(cells.sumOf { it.w }, cells.maxOf { it.h })
        var x = 0
        for (c in cells) {
            for (y in 0 until c.h) for (cx in 0 until c.w) out[x + cx, y] = c[cx, y]
            x += c.w
        }
        return Letters(out, chars, cells.map { it.w / d }, tint)
    }
}
