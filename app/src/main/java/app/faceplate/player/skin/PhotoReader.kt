// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class Spot(val x: Double, val y: Double)

/** Turns a photo of a painted sheet back into the flat sheet, with white paper that is white everywhere. */
object PhotoReader {
    // ------------------------------------------------------------ the four corner marks

    private class Mark(val x: Double, val y: Double, val size: Double, val filled: Boolean)

    /** Centres of the marks: top left, top right, bottom right, bottom left of the sheet, whichever way up it lies. */
    fun find(photo: Raster, layout: Layout): List<Spot>? {
        val long = max(photo.w, photo.h)
        val times = min(1.0, 1600.0 / long)
        val small = if (times < 1) photo.resized((photo.w * times).roundToInt(), (photo.h * times).roundToInt()) else photo
        val marks = marks(small)
        val whole = marks.filter { it.filled }
        val open = marks.filter { !it.filled }
        val at = Template.marks(layout)
        val shape = (at[1].first - at[0].first) / (at[3].second - at[0].second).toDouble()
        var best: List<Mark>? = null
        var least = 0.35
        for (first in open) for (i in whole.indices) for (j in i + 1 until whole.size) for (k in j + 1 until whole.size) {
            val four = listOf(first, whole[i], whole[j], whole[k])
            val cx = four.sumOf { it.x } / 4
            val cy = four.sumOf { it.y } / 4
            val start = atan2(first.y - cy, first.x - cx)
            val q = four.sortedBy { ((atan2(it.y - cy, it.x - cx) - start) % (2 * Math.PI) + 2 * Math.PI) % (2 * Math.PI) }
            if (q[0] !== first || !convex(q)) continue
            val top = hypot(q[1].x - q[0].x, q[1].y - q[0].y)
            val right = hypot(q[2].x - q[1].x, q[2].y - q[1].y)
            val bottom = hypot(q[3].x - q[2].x, q[3].y - q[2].y)
            val left = hypot(q[0].x - q[3].x, q[0].y - q[3].y)
            val wrong = abs(kotlin.math.ln((top + bottom) / (left + right) / shape))
            val unit = (top + bottom + left + right) / 2 / (at[1].first - at[0].first + at[3].second - at[0].second)
            val sizes = four.sumOf { abs(kotlin.math.ln(it.size / (unit * 2 * Template.MARK))) } / 4
            if (sizes > .45) continue
            if (wrong + sizes / 2 < least && real(small, q, at)) { least = wrong + sizes / 2; best = q }
        }
        return best?.map { Spot((it.x + .5) / times - .5, (it.y + .5) / times - .5) }
    }

    /**
     * Four squares that merely happen to lie in the right places are not enough: seen from the same angle as the sheet
     * between them, every mark must be black, white and black again in just the right spots.
     */
    private fun real(r: Raster, q: List<Mark>, at: List<Pair<Float, Float>>): Boolean {
        val t = runCatching { transform(at.map { Spot(it.first.toDouble(), it.second.toDouble()) }, q.map { Spot(it.x, it.y) }) }.getOrNull() ?: return false
        fun grey(x: Double, y: Double): Int = t.map(x, y).let { p -> r.near(p.x.roundToInt(), p.y.roundToInt()).let { c -> ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3 } }
        return at.withIndex().all { (i, m) ->
            fun ring(part: Double) = List(16) { k ->
                val side = (k % 4 - 1.5) / 2 * part
                val (dx, dy) = when (k / 4) { 0 -> side to -part; 1 -> part to side; 2 -> side to part; else -> -part to side }
                grey(m.first + dx * Template.MARK, m.second + dy * Template.MARK)
            }
            val black = ring(.83)
            val white = ring(.49)
            val outside = ring(1.3)
            val middle = grey(m.first.toDouble(), m.second.toDouble())
            val line = (black.sorted()[8] + white.sorted()[8]) / 2
            black.count { it < line } >= 14 && white.count { it > line } >= 14 && outside.count { it > line } >= 14 && (middle < line) == (i != 0) && white.sorted()[8] - black.sorted()[8] > 40
        }
    }

    private fun convex(q: List<Mark>): Boolean = q.indices.all { i ->
        val a = q[i]
        val b = q[(i + 1) % 4]
        val c = q[(i + 2) % 4]
        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0
    }

    /** Dark compared with what is around, so that a shadow over half of the page does not matter. */
    private fun dark(r: Raster): BooleanArray {
        val w = r.w
        val sums = LongArray((w + 1) * (r.h + 1))
        val grey = IntArray(r.px.size) { r.px[it].let { c -> ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8 } }
        for (y in 0 until r.h) {
            var row = 0L
            for (x in 0 until w) {
                row += grey[y * w + x]
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row
            }
        }
        val n = max(w, r.h) / 22
        return BooleanArray(grey.size) { i ->
            val x0 = max(0, i % w - n)
            val y0 = max(0, i / w - n)
            val x1 = min(w, i % w + n + 1)
            val y1 = min(r.h, i / w + n + 1)
            val mean = (sums[y1 * (w + 1) + x1] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0] + sums[y0 * (w + 1) + x0]).toDouble() / ((x1 - x0) * (y1 - y0))
            grey[i] < mean * .72 && grey[i] < mean - 18
        }
    }

    private fun marks(r: Raster): List<Mark> {
        val dark = dark(r)
        val w = r.w
        val long = max(w, r.h)
        val seen = BooleanArray(dark.size)
        val stack = IntArray(dark.size)
        val out = ArrayList<Mark>()
        for (start in dark.indices) {
            if (!dark[start] || seen[start]) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var count = 0
            var sx = 0L
            var sy = 0L
            var x0 = w; var x1 = 0; var y0 = r.h; var y1 = 0
            while (top > 0) {
                val i = stack[--top]
                val x = i % w
                val y = i / w
                count++; sx += x; sy += y
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                if (x > 0 && dark[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[top++] = i - 1 }
                if (x < w - 1 && dark[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[top++] = i + 1 }
                if (y > 0 && dark[i - w] && !seen[i - w]) { seen[i - w] = true; stack[top++] = i - w }
                if (y < r.h - 1 && dark[i + w] && !seen[i + w]) { seen[i + w] = true; stack[top++] = i + w }
            }
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            if (count < 40 || max(bw, bh) !in (long * .008).toInt()..(long * .13).toInt() || bw > 2.4 * bh || bh > 2.4 * bw) continue
            check(dark, r, sx.toDouble() / count, sy.toDouble() / count, max(bw, bh))?.let { out += it }
        }
        return out
    }

    /** Along every line from the centre of a mark, light and dark change at the same thirds of the way. */
    private fun check(dark: BooleanArray, r: Raster, cx: Double, cy: Double, size: Int): Mark? {
        var ring = 0
        var filled = 0
        var empty = 0
        var reach = 0.0
        for (k in 0 until RAYS) {
            val dx = cos(2 * Math.PI * k / RAYS)
            val dy = sin(2 * Math.PI * k / RAYS)
            fun at(t: Double): Boolean? {
                val x = (cx + dx * t).roundToInt()
                val y = (cy + dy * t).roundToInt()
                return if (x in 0 until r.w && y in 0 until r.h) dark[y * r.w + x] else null
            }
            val turns = ArrayList<Double>()
            var last = at(0.0) ?: return null
            val center = last
            var t = 0.0
            while (t < size * 1.1 && turns.size < 4) {
                t += .5
                val now = at(t) ?: break
                if (now != last) { turns += t; last = now }
            }
            val inner = turns.getOrNull(if (center) 1 else 0) ?: continue
            val outer = turns.getOrNull(if (center) 2 else 1) ?: continue
            if (inner / outer !in .5..0.82) continue
            if (center && turns[0] / outer !in .14..0.52) continue
            ring++
            reach += outer
            if (center) filled++ else empty++
        }
        if (ring < RAYS * 3 / 4) return null
        if (filled < ring * .9 && empty < ring * .9) return null
        // the way from the centre to the edge of a square is 1.122 times half its side on average
        return Mark(cx, cy, reach / ring / 1.122 * 2, filled > empty)
    }

    private const val RAYS = 24

    // ------------------------------------------------------------ straightening

    /** Eight numbers that turn a point of the sheet, in units, into a point of the photo. */
    fun transform(from: List<Spot>, to: List<Spot>): DoubleArray {
        val m = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val (x, y) = from[i]
            val (u, v) = to[i]
            m[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            m[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (c in 0 until 8) {
            val pivot = (c until 8).maxBy { abs(m[it][c]) }
            if (abs(m[pivot][c]) < 1e-9) throw SkinException("The corners do not make a sheet of paper")
            val t = m[c]; m[c] = m[pivot]; m[pivot] = t
            for (row in 0 until 8) if (row != c) {
                val f = m[row][c] / m[c][c]
                for (k in c until 9) m[row][k] -= f * m[c][k]
            }
        }
        return DoubleArray(8) { m[it][8] / m[it][it] }
    }

    fun DoubleArray.map(x: Double, y: Double): Spot {
        val w = this[6] * x + this[7] * y + 1
        return Spot((this[0] * x + this[1] * y + this[2]) / w, (this[3] * x + this[4] * y + this[5]) / w)
    }

    private val linear = FloatArray(256) { v -> (v / 255f).let { if (it <= .04045f) it / 12.92f else ((it + .055f) / 1.055f).pow(2.4f) } }

    private fun FloatArray.toColor(): Int {
        fun ch(v: Float) = (if (v <= .0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - .055f)
        return argb(255, (ch(this[0]) * 255).roundToInt(), (ch(this[1]) * 255).roundToInt(), (ch(this[2]) * 255).roundToInt())
    }

    /** Adds the light at a point between four pixels. */
    private fun Raster.light(p: Spot, into: FloatArray, share: Float) {
        val x = p.x.coerceIn(0.0, w - 1.001)
        val y = p.y.coerceIn(0.0, h - 1.001)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val fx = (x - x0).toFloat()
        val fy = (y - y0).toFloat()
        for (dy in 0..1) for (dx in 0..1) {
            val c = near(x0 + dx, y0 + dy)
            val s = share * (if (dx == 0) 1 - fx else fx) * (if (dy == 0) 1 - fy else fy)
            into[0] += linear[c shr 16 and 255] * s
            into[1] += linear[c shr 8 and 255] * s
            into[2] += linear[c and 255] * s
        }
    }

    /** Ink on paper looks paler in a photo than it does to the eye. */
    private fun vivid(c: Int): Int {
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        val grey = (r + g + b) / 3f
        fun ch(v: Int) = (grey + (v - grey) * 1.08f).roundToInt()
        return argb(255, ch(r), ch(g), ch(b))
    }

    /** [corners]: the centres of the marks as [find] or a finger gives them. The result has [d] pixels per unit. */
    fun straighten(photo: Raster, corners: List<Spot>, layout: Layout, d: Int = 4): Raster {
        val t = transform(Template.marks(layout).map { Spot(it.first.toDouble(), it.second.toDouble()) }, corners)
        val w = layout.width
        val h = layout.sheetHeight
        val paper = Paper(photo, t, layout)
        val out = Raster(w * d, h * d)
        // every line is worked out by itself, so all the cores of the phone can help
        IntStream.range(0, out.h).parallel().forEach { y ->
            val sum = FloatArray(3)
            val white = FloatArray(3)
            for (x in 0 until out.w) {
                sum.fill(0f)
                for (k in 0..3) photo.light(t.map((x + .25 + (k and 1) * .5) / d, (y + .25 + (k shr 1) * .5) / d), sum, .25f)
                paper.white(x.toFloat() / out.w, y.toFloat() / out.h, white)
                for (c in 0..2) sum[c] = ((sum[c] - paper.black[c]) / max(.02f, white[c] - paper.black[c]) * 1.06f).coerceIn(0f, 1f)
                val color = sum.toColor()
                out[x, y] = if (min(color shr 16 and 255, min(color shr 8 and 255, color and 255)) > 236) -1 else vivid(color)
            }
        }
        return out
    }

    /** How bright white paper is in every place, measured in the margin between the marks, where nobody paints. */
    private class Paper(photo: Raster, t: DoubleArray, layout: Layout) {
        val black = FloatArray(3)
        private val top: Array<FloatArray>
        private val bottom: Array<FloatArray>
        private val left: Array<FloatArray>
        private val right: Array<FloatArray>

        init {
            val w = layout.width.toDouble()
            val h = layout.sheetHeight.toDouble()
            val m = Template.PAPER_MARGIN / 2.0
            fun patch(x: Double, y: Double): FloatArray {
                val all = ArrayList<FloatArray>()
                for (dy in -3..3) for (dx in -3..3) all += FloatArray(3).also { photo.light(t.map(x + dx * .7, y + dy * .7), it, 1f) }
                return all.sortedBy { it.sum() }[all.size * 3 / 4]
            }
            fun side(at: (Double) -> Spot): Array<FloatArray> {
                val raw = Array(STEPS + 1) { i -> at((i + .35) / (STEPS + .7)).let { patch(it.x, it.y) } }
                val middle = raw.map { it.sum() }.sorted()[raw.size / 2]
                // a place somebody has painted over does not count
                val good = raw.indices.filter { raw[it].sum() > middle * .55f }
                return Array(raw.size) { i -> if (i in good) raw[i] else raw[good.minBy { abs(it - i) }] }
            }
            top = side { Spot(it * w, -m - 1) }
            bottom = side { Spot(it * w, h + m + 1) }
            left = side { Spot(-m - 1, it * h) }
            right = side { Spot(w + m + 1, it * h) }
            // the darkest places of every mark, so that corners set by hand need not be exact; a covered mark does not count
            val darkest = Template.marks(layout).map { (x, y) ->
                val all = ArrayList<FloatArray>()
                for (dy in -6..6) for (dx in -6..6) all += FloatArray(3).also { photo.light(t.map(x + dx * Template.MARK * .15, y + dy * Template.MARK * .15), it, 1f) }
                all.sortBy { it.sum() }
                all[8]
            }.sortedBy { it.sum() }[1]
            for (c in 0..2) black[c] = min(darkest[c], .1f)
        }

        private fun along(side: Array<FloatArray>, t: Float, c: Int): Float {
            val x = t * STEPS
            val i = x.toInt().coerceIn(0, STEPS - 1)
            return side[i][c] + (side[i + 1][c] - side[i][c]) * (x - i)
        }

        fun white(u: Float, v: Float, out: FloatArray) {
            for (c in 0..2) {
                val tl = (top[0][c] + left[0][c]) / 2
                val tr = (top[STEPS][c] + right[0][c]) / 2
                val bl = (bottom[0][c] + left[STEPS][c]) / 2
                val br = (bottom[STEPS][c] + right[STEPS][c]) / 2
                out[c] = (1 - v) * along(top, u, c) + v * along(bottom, u, c) + (1 - u) * along(left, v, c) + u * along(right, v, c) -
                    ((1 - u) * (1 - v) * tl + u * (1 - v) * tr + (1 - u) * v * bl + u * v * br)
            }
        }

        private companion object { const val STEPS = 8 }
    }
}
