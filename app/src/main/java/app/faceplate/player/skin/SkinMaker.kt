// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SkinColors(
    val text: Int, val dim: Int, val playing: Int, val selection: Int, val display: Int, val accent: Int,
    val low: Int, val mid: Int, val high: Int,
    /** Behind the list, behind the display, the case itself, the face of a button and what is written on it. */
    val list: Int, val glass: Int, val case: Int, val button: Int, val buttonText: Int,
) {
    fun named(): Map<String, Int> = mapOf("text" to text, "dim" to dim, "playing" to playing, "selection" to selection, "display" to display, "accent" to accent, "low" to low, "mid" to mid, "high" to high)
}

/** Works out what the author of a skin left out. */
object SkinMaker {
    fun scaled(a: Area, d: Int) = Area(a.x * d, a.y * d, a.w * d, a.h * d)

    /** [strip] may be null when nobody painted the colour wells; [strict] makes sure that everything can be read. */
    fun colors(panel: Raster, strip: Raster?, layout: Layout, d: Int, given: Map<String, String> = emptyMap(), strict: Boolean = true): SkinColors {
        fun main(id: String, inset: Int = 0): Int = layout.elements[id]?.let { e ->
            val a = layout.onPanel(e)
            panel.mainColor(scaled(Area(a.x + inset, a.y + inset, max(1, a.w - 2 * inset), max(1, a.h - 2 * inset)), d))
        }?.takeIf { it != 0 } ?: opaque(0)

        val list = main("rows")
        val glass = main("visual")
        val button = main("library", 2)
        val well = { name: String ->
            val a = layout.wellArea(name)
            given[name]?.let(::parseColor) ?: strip?.mainColor(scaled(Area(a.x + 3, a.y + 3, a.w - 6, a.h - 6), d))?.takeIf { it != 0 }
        }
        val light = readable(-1, list)
        val display = well("display") ?: readable(well("text") ?: light, glass)
        val text = well("text") ?: readable(display, list)
        val accent = well("accent") ?: display
        val raw = SkinColors(
            text = text, dim = well("dim") ?: mix(text, list, .35f), playing = well("playing") ?: light,
            selection = well("selection") ?: mix(list, accent, .4f), display = display, accent = accent,
            low = well("low") ?: accent, mid = well("mid") ?: mix(accent, light, .4f), high = well("high") ?: light,
            list = list, glass = glass, case = case(panel, layout, d), button = button, buttonText = ink(panel, layout, d, button),
        )
        if (!strict) return raw
        return raw.copy(
            text = readable(raw.text, list), dim = readable(raw.dim, list, 3.0), playing = readable(raw.playing, list),
            display = readable(raw.display, glass), selection = if (contrast(raw.selection, readable(raw.text, list)) >= 3) raw.selection else mix(list, raw.text, .25f),
        )
    }

    /** The colour of the panel between the things on it. */
    private fun case(panel: Raster, layout: Layout, d: Int): Int {
        val rest = panel.crop(Area(0, 0, panel.w, layout.top(Part.LIST_TITLE) * d))
        for (e in layout.elements.values) if (!e.hidden && e.type != Kind.ROLL) rest.fill(scaled(layout.onPanel(e), d), 0)
        return rest.mainColor(Area(0, 0, rest.w, rest.h))
    }

    /** What the labels are written with: the colour on the button that stands out most from its face. */
    private fun ink(panel: Raster, layout: Layout, d: Int, face: Int): Int {
        val a = layout.elements["library"]?.let { scaled(layout.onPanel(it), d) } ?: return readable(opaque(0), face)
        val m = 4 * d
        val counts = HashMap<Int, Int>()
        for (y in a.y + m until a.bottom - m) for (x in a.x + m until a.right - m) counts.merge(panel.near(x, y), 1, Int::plus)
        val best = counts.filter { contrast(it.key, face) >= 4.5 }.maxByOrNull { it.value }?.key
        return best ?: readable(opaque(0), face)
    }

    /** The panel with every button pressed, every lamp lit and every slider full. */
    fun pressed(panel: Raster, layout: Layout, d: Int, c: SkinColors): Raster {
        val out = panel.copy()
        for (e in layout.elements.values) if (!e.hidden) {
            val a = scaled(layout.onPanel(e), d)
            when (e.type) {
                Kind.BUTTON -> press(panel, out, a, d)
                Kind.TOGGLE -> light(out, a, d, c.accent)
                Kind.SLIDER -> fill(out, a, d, e, c)
                Kind.ROLL -> for (y in a.y until a.bottom) for (x in a.x until a.right) out[x, y] = mix(out[x, y], -1, .14f)
                else -> Unit
            }
        }
        return out
    }

    /**
     * How deep inside a painted button every pixel lies, in pixels, up to [deep]; 0 is outside. Round buttons are found
     * by following the colour of the case in from the corners.
     */
    fun depth(from: Raster, a: Area, deep: Int): IntArray {
        val out = IntArray(a.w * a.h) { -1 }
        fun at(x: Int, y: Int) = from.near(a.x + x, a.y + y)
        val queue = ArrayDeque<Int>()
        for ((x, y, ox, oy) in listOf(listOf(0, 0, -1, -1), listOf(a.w - 1, 0, 1, -1), listOf(0, a.h - 1, -1, 1), listOf(a.w - 1, a.h - 1, 1, 1))) {
            // a corner with an outline of its own belongs to the button
            val seed = at(x, y)
            if (difference(seed, at(x + ox, y + oy)) > 40 || out[y * a.w + x] == 0) continue
            out[y * a.w + x] = 0
            queue += y * a.w + x
            while (queue.isNotEmpty()) {
                val i = queue.removeFirst()
                for ((dx, dy) in SIDES) {
                    val nx = i % a.w + dx
                    val ny = i / a.w + dy
                    if (nx !in 0 until a.w || ny !in 0 until a.h || out[ny * a.w + nx] == 0 || difference(at(nx, ny), seed) > 40) continue
                    out[ny * a.w + nx] = 0
                    queue += ny * a.w + nx
                }
            }
        }
        // a button in the colour of the case has no shape that could be found
        if (out.count { it == 0 } > out.size * 3 / 5) out.fill(-1)
        var edge = out.indices.filter { i -> out[i] == -1 && (i % a.w == 0 || i % a.w == a.w - 1 || i / a.w == 0 || i / a.w == a.h - 1 || SIDES.any { (dx, dy) -> out[i + dx + dy * a.w] == 0 }) }
        for (n in 1..deep) {
            for (i in edge) out[i] = n
            edge = edge.flatMap { i -> SIDES.mapNotNull { (dx, dy) -> (i + dx + dy * a.w).takeIf { i % a.w + dx in 0 until a.w && i / a.w + dy in 0 until a.h && out[it] == -1 } } }.distinct()
        }
        for (i in out.indices) if (out[i] == -1) out[i] = deep + 1
        return out
    }

    private val SIDES = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    fun press(from: Raster, to: Raster, a: Area, d: Int) {
        val deep = depth(from, a, 2 * d)
        fun out(x: Int, y: Int) = x < 0 || y < 0 || deep[y * a.w + x] == 0
        for (y in 0 until a.h) for (x in 0 until a.w) {
            val n = deep[y * a.w + x]
            if (n <= d) continue // the outline stays where it is
            val px = a.x + x
            val py = a.y + y
            to[px, py] = when {
                out(x - 2 * d, y) || out(x, y - 2 * d) -> mix(from[px, py], opaque(0), .5f)
                else -> mix(if (out(x - d, y - d)) from[px, py] else from[px - d, py - d], opaque(0), if (n <= 2 * d) .08f else .22f)
            }
        }
    }

    fun light(to: Raster, a: Area, d: Int, accent: Int) {
        val deep = depth(to, a, 2 * d)
        for (y in 0 until a.h) for (x in 0 until a.w) {
            val n = deep[y * a.w + x]
            if (n == 0) continue
            to[a.x + x, a.y + y] = mix(to[a.x + x, a.y + y], accent, if (n in d + 1..2 * d) .9f else .16f)
        }
    }

    /** The lit version of a slider. A dial glows as a whole, because only the part behind its pointer is shown. */
    fun fill(to: Raster, a: Area, d: Int, e: Element, c: SkinColors) = if (e.round) light(to, a, d, c.accent) else fill(to, a, d, e.vertical, c)

    fun fill(to: Raster, a: Area, d: Int, vertical: Boolean, c: SkinColors) {
        val across = if (vertical) a.w else a.h
        val half = max(d, (across * .16f).roundToInt())
        val center = if (vertical) a.x + a.w / 2 else a.y + a.h / 2
        val length = (if (vertical) a.h else a.w).toFloat()
        for (y in a.y + d until a.bottom - d) for (x in a.x + d until a.right - d) {
            val off = if (vertical) x - center else y - center
            if (off < -half || off >= half) continue
            val t = if (vertical) 1 - (y - a.y) / length else (x - a.x) / length
            val color = if (t < .5f) mix(c.low, c.mid, t * 2) else mix(c.mid, c.high, t * 2 - 1)
            to[x, y] = mix(to[x, y], if (off == -half) mix(color, opaque(0), .35f) else color, .88f)
        }
    }

    /** Knobs for a skin whose author has not painted any. */
    fun knobs(strip: Raster, layout: Layout, d: Int, c: SkinColors, only: Set<String> = layout.knobs.keys) {
        for (name in only) {
            val a = scaled(layout.knobs[name] ?: continue, d)
            plate(strip, a, d, mix(c.button, -1, .1f), false)
            val line = if (contrast(c.button, opaque(0)) > 3) mix(c.button, opaque(0), .55f) else mix(c.button, -1, .5f)
            if (name == "eq") strip.fill(Area(a.x + 3 * d, a.y + a.h / 2 - d / 2 - d % 2, a.w - 6 * d, d), line) else strip.fill(Area(a.x + a.w / 2 - d / 2 - d % 2, a.y + 3 * d, d, a.h - 6 * d), line)
        }
    }

    /** A raised or sunken plate: a dark outline, a lit upper left edge, a soft slope in between. */
    fun plate(to: Raster, a: Area, d: Int, face: Int, down: Boolean) {
        val dark = opaque(0)
        for (y in a.y until a.bottom) for (x in a.x until a.right) {
            val left = (x - a.x) / d
            val top = (y - a.y) / d
            val right = (a.right - 1 - x) / d
            val bottom = (a.bottom - 1 - y) / d
            val t = (y - a.y).toFloat() / a.h
            to[x, y] = when {
                left == 0 || top == 0 || right == 0 || bottom == 0 -> mix(face, dark, .8f)
                left == 1 || top == 1 -> if (down) mix(face, dark, .5f) else mix(face, -1, .55f)
                right == 1 || bottom == 1 -> if (down) mix(face, -1, .1f) else mix(face, dark, .42f)
                down -> mix(face, dark, .3f - t * .12f)
                else -> if (t < .5f) mix(face, -1, .16f * (1 - t * 2)) else mix(face, dark, .18f * (t * 2 - 1))
            }
        }
    }

    // ------------------------------------------------------------ the picture that windows, menus and lists are built from

    const val WINDOW_HEIGHT = 64
    val TITLE = Area(0, 0, 270, 18)
    val BODY = Area(0, 18, 270, 16)
    val BUTTON = Area(0, 36, 48, 24)
    val BUTTON_DOWN = Area(50, 36, 48, 24)
    val WELL = Area(100, 36, 48, 24)
    val LAMP = Area(150, 36, 12, 12)
    val LAMP_ON = Area(164, 36, 12, 12)
    val THUMB = Area(178, 36, 10, 24)
    val GROOVE = Area(190, 36, 38, 9)
    val GROOVE_FULL = Area(230, 36, 38, 9)

    fun window(c: SkinColors): Raster {
        val out = Raster(270, WINDOW_HEIGHT)
        val dark = opaque(0)
        out.fill(BODY, c.case)
        out.fill(TITLE, mix(c.case, c.accent, .18f))
        for (x in 0 until 270) {
            out[x, 0] = mix(c.case, dark, .8f); out[x, 1] = mix(c.case, -1, .45f)
            out[x, 16] = mix(c.case, dark, .35f); out[x, 17] = mix(c.case, dark, .8f)
        }
        for (y in 0 until 34) {
            out[0, y] = mix(c.case, dark, .8f); out[269, y] = mix(c.case, dark, .8f)
            if (y in 1..16 || y >= 18) { out[1, y] = mix(c.case, -1, .35f); out[268, y] = mix(c.case, dark, .35f) }
        }
        plate(out, BUTTON, 1, c.button, false)
        plate(out, BUTTON_DOWN, 1, c.button, true)
        out.fill(WELL, c.list)
        for (x in 0 until WELL.w) { out[WELL.x + x, WELL.y] = mix(c.case, dark, .7f); out[WELL.x + x, WELL.bottom - 1] = mix(c.case, -1, .35f) }
        for (y in 0 until WELL.h - 1) { out[WELL.x, WELL.y + y] = mix(c.case, dark, .7f); out[WELL.right - 1, WELL.y + y] = mix(c.case, -1, .35f) }
        for ((a, color) in listOf(LAMP to mix(c.accent, dark, .75f), LAMP_ON to c.accent)) {
            plate(out, a, 1, c.button, true)
            out.fill(Area(a.x + 3, a.y + 3, a.w - 6, a.h - 6), color)
        }
        plate(out, THUMB, 1, c.button, false)
        for (a in listOf(GROOVE, GROOVE_FULL)) {
            out.fill(a, mix(c.case, dark, .75f))
            out.fill(Area(a.x + 1, a.y + 1, a.w - 2, a.h - 2), if (a === GROOVE) mix(c.case, dark, .55f) else c.accent)
        }
        return out
    }

    /**
     * How many rows at the top and at the bottom of the list area are an edge that somebody painted there. The list is as
     * long as the screen allows: these rows are drawn once, and only what lies between them is repeated.
     */
    fun edges(panel: Raster, layout: Layout, d: Int): Pair<Int, Int> {
        val top = layout.top(Part.LIST_BODY)
        val h = layout.height(Part.LIST_BODY)
        val from = layout.width / 10
        val rows = List(h) { y ->
            val sum = LongArray(3)
            for (x in from until layout.width - from) panel[x * d + d / 2, (top + y) * d + d / 2].let { c -> for (k in 0..2) sum[k] += (c shr (16 - 8 * k) and 255).toLong() }
            IntArray(3) { (sum[it] / (layout.width - 2 * from)).toInt() }
        }
        val third = h / 3
        val middle = rows.subList(third, h - third)
        val usual = IntArray(3) { k -> middle.map { it[k] }.sorted()[middle.size / 2] }
        fun off(r: IntArray) = (0..2).maxOf { kotlin.math.abs(r[it] - usual[it]) }
        val limit = maxOf(12, middle.maxOf(::off) * 3 / 2)
        return (0 until third).lastOrNull { off(rows[it]) > limit }.let { (it ?: -1) + 1 } to (0 until third).lastOrNull { off(rows[h - 1 - it]) > limit }.let { (it ?: -1) + 1 }
    }
}
