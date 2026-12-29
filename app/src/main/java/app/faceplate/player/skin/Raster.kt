// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A picture as plain numbers (ARGB), so that everything that makes skins can be tested without a phone. */
class Raster(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {
    init { require(w > 0 && h > 0 && px.size == w * h) { "Bad picture size $w x $h" } }

    operator fun get(x: Int, y: Int): Int = px[y * w + x]
    operator fun set(x: Int, y: Int, c: Int) { px[y * w + x] = c }
    fun near(x: Int, y: Int): Int = px[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
    fun copy() = Raster(w, h, px.copyOf())

    fun fill(a: Area, c: Int) {
        for (y in max(0, a.y) until min(h, a.bottom)) for (x in max(0, a.x) until min(w, a.right)) px[y * w + x] = c
    }

    fun crop(a: Area): Raster {
        val out = Raster(a.w, a.h)
        for (y in 0 until a.h) for (x in 0 until a.w) if (x + a.x in 0 until w && y + a.y in 0 until h) out[x, y] = this[x + a.x, y + a.y]
        return out
    }

    /** Draws [src] with its top left corner at x, y. Transparent pixels leave what is below. */
    fun paste(src: Raster, x: Int, y: Int) {
        for (sy in 0 until src.h) for (sx in 0 until src.w) {
            val tx = x + sx
            val ty = y + sy
            if (tx in 0 until w && ty in 0 until h) this[tx, ty] = over(src[sx, sy], this[tx, ty])
        }
    }

    /** Whole number of times larger, every pixel becoming a square. */
    fun enlarged(n: Int): Raster {
        if (n == 1) return this
        val out = Raster(w * n, h * n)
        for (y in 0 until out.h) for (x in 0 until out.w) out[x, y] = this[x / n, y / n]
        return out
    }

    /** Any size: averages when it gets smaller, repeats pixels when it gets larger. */
    fun resized(nw: Int, nh: Int): Raster {
        if (nw == w && nh == h) return this
        val out = Raster(nw, nh)
        val fx = w.toDouble() / nw
        val fy = h.toDouble() / nh
        for (y in 0 until nh) {
            val y0 = (y * fy).toInt().coerceAtMost(h - 1)
            val y1 = max(y0 + 1, ((y + 1) * fy).roundToInt()).coerceAtMost(h)
            for (x in 0 until nw) {
                val x0 = (x * fx).toInt().coerceAtMost(w - 1)
                val x1 = max(x0 + 1, ((x + 1) * fx).roundToInt()).coerceAtMost(w)
                out[x, y] = if (x1 - x0 == 1 && y1 - y0 == 1) this[x0, y0] else average(x0, y0, x1, y1)
            }
        }
        return out
    }

    private fun average(x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var a = 0L; var r = 0L; var g = 0L; var b = 0L
        for (y in y0 until y1) for (x in x0 until x1) {
            val c = this[x, y]
            val ca = c ushr 24
            a += ca; r += (c shr 16 and 255) * ca; g += (c shr 8 and 255) * ca; b += (c and 255) * ca
        }
        if (a == 0L) return 0
        return argb((a / ((x1 - x0) * (y1 - y0))).toInt(), (r / a).toInt(), (g / a).toInt(), (b / a).toInt())
    }

    /**
     * Changes the size of a painted button without smearing its picture: the edges and the middle stay as they were painted,
     * the lines next to the edges are repeated or left out. [border] is how much of the edge is kept.
     */
    fun stretched(nw: Int, nh: Int, border: Int): Raster {
        val xs = seams(w, nw, border)
        val ys = seams(h, nh, border)
        if (xs == null || ys == null) return resized(nw, nh)
        val out = Raster(nw, nh)
        for (y in 0 until nh) for (x in 0 until nw) out[x, y] = this[xs[x], ys[y]]
        return out
    }

    /** Colour found most often in the area, with near colours counted together. */
    fun mainColor(a: Area): Int {
        val bins = HashMap<Int, IntArray>()
        for (y in max(0, a.y) until min(h, a.bottom)) for (x in max(0, a.x) until min(w, a.right)) {
            val c = this[x, y]
            if (c ushr 24 < 128) continue
            val key = (c shr 20 and 15 shl 8) or (c shr 12 and 15 shl 4) or (c shr 4 and 15)
            val b = bins.getOrPut(key) { IntArray(4) }
            b[0]++; b[1] += c shr 16 and 255; b[2] += c shr 8 and 255; b[3] += c and 255
        }
        // the neighbours count too: a painted area is rarely one flat colour
        val best = bins.maxByOrNull { (k, v) -> v[0] * 2 + listOf(1, 16, 256).sumOf { d -> (bins[k + d]?.get(0) ?: 0) + (bins[k - d]?.get(0) ?: 0) } }?.value ?: return 0
        return argb(255, best[1] / best[0], best[2] / best[0], best[3] / best[0])
    }

    /**
     * Fills the marked pixels with colours that grow in from around them. With [regions], a hole inside a button is filled
     * from inside that button first, so that the colour of the case does not leak into its edge.
     */
    fun heal(mask: BooleanArray, regions: IntArray? = null) {
        val hole = mask.copyOf()
        var open = mask.indices.filter { mask[it] }
        if (regions != null) open = grow(open, hole, regions)
        grow(open, hole, null)
    }

    /** Returns what could not be reached. */
    private fun grow(start: List<Int>, hole: BooleanArray, regions: IntArray?): List<Int> {
        var open = start
        while (open.isNotEmpty()) {
            val now = ArrayList<Int>()
            val rest = ArrayList<Int>()
            val colors = ArrayList<Int>()
            for (i in open) {
                val x = i % w
                val y = i / w
                var n = 0; var r = 0; var g = 0; var b = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val tx = x + dx
                    val ty = y + dy
                    val t = ty * w + tx
                    if (tx !in 0 until w || ty !in 0 until h || hole[t] || regions != null && regions[t] != regions[i]) continue
                    val c = px[t]
                    n++; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
                }
                if (n > 0) { now += i; colors += argb(255, r / n, g / n, b / n) } else rest += i
            }
            if (now.isEmpty()) break
            now.forEachIndexed { k, i -> px[i] = colors[k]; hole[i] = false }
            open = rest
        }
        return open
    }

    companion object {
        private fun seams(from: Int, to: Int, border: Int): IntArray? {
            if (from == to) return IntArray(to) { it }
            val edge = border.coerceAtMost(from / 3)
            val middle = from - 2 * edge - 2
            if (edge < 1 || middle < 1) return null
            if (to > from) {
                val left = (to - from) / 2
                val right = to - from - left
                return IntArray(to) {
                    when {
                        it < edge -> it
                        it < edge + left -> edge
                        it < to - edge - right -> it - left
                        it < to - edge -> from - edge - 1
                        else -> it - (to - from)
                    }
                }
            }
            // smaller: takes lines out from both sides of the middle, as long as the middle keeps a quarter
            val cut = from - to
            if (cut > middle * 3 / 4) return null
            val left = cut / 2
            return IntArray(to) {
                when {
                    it < edge -> it
                    it < to - edge -> it + left
                    else -> it + cut
                }
            }
        }
    }
}

fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
fun opaque(rgb: Int): Int = rgb or (255 shl 24)

fun over(top: Int, below: Int): Int {
    val a = top ushr 24
    if (a == 255) return top
    if (a == 0) return below
    val ba = below ushr 24
    val out = a + ba * (255 - a) / 255
    fun ch(s: Int) = ((top shr s and 255) * a + (below shr s and 255) * ba * (255 - a) / 255) / out
    return argb(out, ch(16), ch(8), ch(0))
}

fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).roundToInt()
    return argb(((a ushr 24) + ((b ushr 24) - (a ushr 24)) * t).roundToInt(), ch(16), ch(8), ch(0))
}

/** Largest difference of the three channels. */
fun difference(a: Int, b: Int): Int = max(abs((a shr 16 and 255) - (b shr 16 and 255)), max(abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255))))

fun luminance(c: Int): Double {
    fun ch(s: Int): Double {
        val v = (c shr s and 255) / 255.0
        return if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
    }
    return .2126 * ch(16) + .7152 * ch(8) + .0722 * ch(0)
}

/** 1 to 21, the way WCAG counts it. */
fun contrast(a: Int, b: Int): Double {
    val x = luminance(a)
    val y = luminance(b)
    return (max(x, y) + .05) / (min(x, y) + .05)
}

/** [color] moved towards white or black until it can be read on [ground]. */
fun readable(color: Int, ground: Int, least: Double = 4.5): Int {
    if (contrast(color, ground) >= least) return color
    val goal = if (contrast(-1, ground) >= contrast(opaque(0), ground)) -1 else opaque(0)
    for (step in 1..10) mix(color, goal, step / 10f).let { if (contrast(it, ground) >= least) return it }
    return goal
}

fun parseColor(text: String): Int? {
    val hex = text.trim().removePrefix("#")
    val n = hex.toLongOrNull(16) ?: return null
    return when (hex.length) {
        6 -> opaque(n.toInt())
        8 -> n.toInt()
        3 -> opaque(((n.toInt() shr 8 and 15) * 17 shl 16) or ((n.toInt() shr 4 and 15) * 17 shl 8) or ((n.toInt() and 15) * 17))
        else -> null
    }
}

fun formatColor(c: Int): String = "#%06X".format(c and 0xFFFFFF)
