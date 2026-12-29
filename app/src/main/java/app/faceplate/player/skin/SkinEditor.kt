// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlinx.serialization.json.JsonObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Everything somebody changed on a skin. It is applied to the original each time, so every step can be taken back. */
data class Edits(
    val elements: Map<String, Element> = emptyMap(),
    /** Pictures of one's own for single buttons. */
    val art: Map<String, Raster> = emptyMap(),
    /** Places on the panel where something painted was wiped off. */
    val wiped: List<Area> = emptyList(),
    val colors: Map<String, Int> = emptyMap(),
    /** Of the whole faceplate: degrees, and percent. */
    val hue: Int = 0,
    val saturation: Int = 100,
    val light: Int = 0,
    val fonts: Map<String, FontSpec> = emptyMap(),
    val fontFiles: Map<String, ByteArray> = emptyMap(),
) {
    val recolors: Boolean get() = hue != 0 || saturation != 100 || light != 0
}

/** Moves, resizes, hides and recolours what is on a finished skin, by cutting its pictures up and putting them together again. */
class SkinEditor(
    val file: SkinFile,
    val layout: Layout,
    private val panel: Raster,
    private val pressed: Raster,
    private val strip: Raster,
    private val window: Raster,
    private val map: Raster?,
    private val frames: Map<String, Raster>,
    private val colors: SkinColors,
    /** The window picture was painted for this skin, so the material of its case is known. */
    textured: Boolean,
    /** The case with nothing on it. Skins that bring this picture lose nothing when their parts are moved. */
    private val bare: Raster? = null,
) {
    private val d = panel.w / layout.width
    private val grain = if (textured) Grain(if (window.w == 270) window else window.resized(270, window.h * 270 / window.w)) else null

    class Result(val file: SkinFile, val layout: Layout, val pictures: Map<String, Raster>)

    fun canMove(id: String): Boolean = layout.elements[id]?.type.let { it != null && it != Kind.ROLL && it != Kind.ROWS }

    /** Sliders that are a film of pictures have the size of those pictures. */
    fun canResize(id: String): Boolean = canMove(id) && id !in file.frames

    fun least(id: String): Pair<Int, Int> {
        val e = layout.elements.getValue(id)
        val knob = e.knob?.let { layout.knobs[it] } ?: return 6 to 6
        return if (e.round) knob.w * 3 to knob.h * 3 else if (e.vertical) knob.w to knob.h + 8 else knob.w + 8 to knob.h
    }

    /** Puts an element at [a], a place on the whole panel, and keeps it inside one part of it. The list grows with the screen, so nothing can lie there. */
    fun settle(id: String, a: Area, now: Element = layout.elements.getValue(id)): Element {
        val (lw, lh) = least(id)
        val w = a.w.coerceIn(minOf(lw, now.w), layout.width)
        val wanted = Part.entries.filter { it != Part.LIST_BODY && layout.height(it) >= maxOf(minOf(a.h, now.h), minOf(lh, now.h)) }
        val middle = a.y + a.h / 2
        val part = wanted.minByOrNull { p -> maxOf(layout.top(p) - middle, middle - layout.top(p) - layout.height(p) + 1, 0) } ?: now.part
        val h = a.h.coerceIn(minOf(lh, now.h), layout.height(part))
        return now.at(Area(a.x.coerceIn(0, layout.width - w), (a.y - layout.top(part)).coerceIn(0, layout.height(part) - h), w, h), part)
    }

    fun apply(e: Edits): Result {
        val now = layout.copy(elements = layout.elements + e.elements).checked()
        val changed = now.elements.filter { (id, el) -> layout.elements[id] != el || id in e.art }.keys
        var face = panel.copy()
        var down = pressed.copy()
        val ground = bare?.takeIf { it.w == face.w && it.h == face.h }?.let { if (e.wiped.isEmpty()) it else it.copy() }
        if (changed.isNotEmpty() || e.wiped.isNotEmpty()) {
            val holes = BooleanArray(face.w * face.h)
            fun open(a: Area) {
                val s = SkinMaker.scaled(a, d)
                for (y in maxOf(0, s.y) until minOf(face.h, s.bottom)) for (x in maxOf(0, s.x) until minOf(face.w, s.right)) holes[y * face.w + x] = true
            }
            val left = changed.mapNotNull { id -> layout.elements[id]?.takeIf { !it.hidden && it.type != Kind.ROLL && it.type != Kind.ROWS && !blank(it) }?.let { framed(it, layout) } }
            if (ground != null) uncover(ground, face, down, left, now.elements.filter { it.key !in changed && !it.value.hidden && it.value.type != Kind.ROLL }.map { framed(it.value, now) })
            val spots = if (ground != null) e.wiped else e.wiped + left
            spots.forEach(::open)
            // both pictures get the same patch: around it they are the same, too
            face.heal(holes)
            grain?.apply(face, holes, d)
            val stamped = spots.mapNotNull { a -> source(a, spots)?.let { from -> a to panel.crop(SkinMaker.scaled(from, d)) } }
            for ((a, r) in stamped) face.paste(r, a.x * d, a.y * d)
            if (ground != null) for (a in e.wiped) SkinMaker.scaled(a, d).let { ground.paste(face.crop(it), it.x, it.y) }
            for (i in holes.indices) if (holes[i]) down.px[i] = face.px[i]
            for ((id, el) in now.elements) if (id in changed && !el.hidden) place(face, down, now, id, el, e.art[id])
        }
        if (listOf("low", "mid", "high", "accent").any { it in e.colors }) relight(face, down, now, e)
        val pictures = HashMap<String, Raster>()
        var knobs = strip
        var windows = window
        val films = frames.toMutableMap()
        if (e.recolors) {
            val tint = Tint(e.hue, e.saturation, e.light)
            face = tint.of(face); down = tint.of(down); knobs = tint.of(strip); windows = tint.of(window)
            for ((name, r) in frames) films[name] = tint.of(r)
            pictures += films
        }
        if ("accent" in e.colors) windows = windows.copy().also { w -> for (a in listOf(SkinMaker.LAMP_ON, SkinMaker.GROOVE_FULL)) swap(w, SkinMaker.scaled(a, w.w / 270), tinted(colors.accent, e), e.colors.getValue("accent")) }
        pictures["panel.png"] = face
        pictures["pressed.png"] = down
        if (ground != null && (e.recolors || e.wiped.isNotEmpty())) pictures["bare.png"] = if (e.recolors) Tint(e.hue, e.saturation, e.light).of(ground) else ground
        if (e.recolors) pictures["strip.png"] = knobs
        if (e.recolors || "accent" in e.colors) pictures["window.png"] = windows
        if (map != null && file.shapes && changed.isNotEmpty()) pictures["map.png"] = remap(now, changed)
        val named = colors.named().mapValues { formatColor(tinted(it.value, e)) }
        val bars = listOf("low", "mid", "high").any { it in e.colors }
        fun ramp(list: List<String>) = if (bars) emptyList() else if (!e.recolors) list else list.mapNotNull(::parseColor).map { formatColor(tinted(it, e)) }
        return Result(
            file.copy(
                layout = Layout.merge(file.layout ?: JsonObject(emptyMap()), SkinBuilder.patch(layout, now)).takeIf { it.isNotEmpty() },
                colors = (if (e.recolors || e.colors.isNotEmpty()) file.colors.mapValues { (_, c) -> parseColor(c)?.let { formatColor(tinted(it, e)) } ?: c } + named else file.colors) + e.colors.mapValues { formatColor(it.value) },
                spectrum = ramp(file.spectrum), curve = ramp(file.curve), fonts = file.fonts + e.fonts,
            ),
            now, pictures,
        )
    }

    /** Shows the bare case where something was, with the shadow that it threw, but does not touch what [stays]. */
    private fun uncover(ground: Raster, face: Raster, down: Raster, left: List<Area>, stays: List<Area>) {
        for (a in left) for (y in maxOf(0, a.y - 3) until minOf(layout.panelHeight, a.bottom + 3)) for (x in maxOf(0, a.x - 3) until minOf(layout.width, a.right + 3)) {
            if (stays.any { it.contains(x + .5f, y + .5f) }) continue
            for (py in y * d until (y + 1) * d) for (px in x * d until (x + 1) * d) { face[px, py] = ground[px, py]; down[px, py] = ground[px, py] }
        }
    }

    /** Which units of the panel have something painted on them. */
    private val taken: BooleanArray by lazy {
        BooleanArray(layout.width * layout.panelHeight).also { t ->
            for (e in layout.elements.values) if (!e.hidden && e.type != Kind.ROLL && !blank(e)) framed(e, layout).let { a -> for (y in maxOf(0, a.y) until minOf(layout.panelHeight, a.bottom)) for (x in maxOf(0, a.x) until minOf(layout.width, a.right)) t[y * layout.width + x] = true }
        }
    }

    /** An empty piece of the panel that fits into the hole [a] so that no seam shows, or null. */
    private fun source(a: Area, holes: List<Area>): Area? {
        val ring = buildList {
            for (x in a.x - 1..a.right) { add(x to a.y - 1); add(x to a.bottom) }
            for (y in a.y until a.bottom) { add(a.x - 1 to y); add(a.right to y) }
        }.filter { (x, y) -> x in 0 until layout.width && y in 0 until layout.panelHeight && !taken[y * layout.width + x] && holes.none { it.contains(x + .5f, y + .5f) } }
        if (ring.size < a.w + a.h) return null
        return sources.getOrPut(a to ring) { listOfNotNull(search(a, ring)) }.firstOrNull()
    }

    private val sources = java.util.concurrent.ConcurrentHashMap<Any, List<Area>>()

    private fun search(a: Area, ring: List<Pair<Int, Int>>): Area? {
        val w = layout.width
        // in a mixed order, so that a place that does not fit is found out soon
        val at = IntArray(ring.size) { i -> ring[(i.toLong() * 37 % ring.size).toInt()].let { (x, y) -> y * w + x } }.distinct().toIntArray()
        val want = IntArray(at.size) { units[at[it]] }
        val main = panel.mainColor(SkinMaker.scaled(Area(a.x - 2, a.y - 2, a.w + 4, a.h + 4), d))
        var best: Area? = null
        var least = 7 * at.size
        for (oy in 1 - a.y until layout.panelHeight - a.bottom) for (ox in 1 - a.x until w - a.right) {
            var sum = 0
            for (i in at.indices) {
                val p = at[i] + oy * w + ox
                sum += if (taken[p]) 60 else difference(units[p], want[i])
                if (sum >= least) break
            }
            if (sum >= least) continue
            var odd = 0
            loop@ for (y in a.y + oy until a.bottom + oy) for (x in a.x + ox until a.right + ox) {
                if (taken[y * w + x]) { odd = Int.MAX_VALUE; break@loop }
                if (difference(units[y * w + x], main) > 45) odd++
            }
            if (odd > a.w * a.h / 50) continue
            best = a.moved(ox, oy)
            least = sum
        }
        return best
    }

    /** One pixel of the panel for every unit. */
    private val units: IntArray by lazy { IntArray(layout.width * layout.panelHeight) { panel[it % layout.width * d, it / layout.width * d] } }

    private fun tinted(c: Int, e: Edits) = if (e.recolors) Tint(e.hue, e.saturation, e.light).of(c) else c

    /** Whether there is nothing on the panel where this element is, only the glass that its text appears on. */
    private fun blank(e: Element): Boolean {
        if (e.type !in GLASS) return false
        val s = SkinMaker.scaled(layout.onPanel(e), d)
        val main = panel.mainColor(s)
        var other = 0
        for (y in s.y until s.bottom) for (x in s.x until s.right) if (difference(panel[x, y], main) > 40) other++
        return other * 50 < s.w * s.h
    }

    /** A cover has a line around it. */
    private fun framed(e: Element, on: Layout): Area = on.onPanel(e).let { if (e.type == Kind.COVER) Area(it.x - 1, it.y - 1, it.w + 2, it.h + 2) else it }

    private fun place(face: Raster, down: Raster, now: Layout, id: String, e: Element, art: Raster?) {
        val to = SkinMaker.scaled(now.onPanel(e), d)
        val old = layout.elements[id]
        if (art != null) {
            face.paste(art.resized(to.w, to.h), to.x, to.y)
            down.paste(face.crop(to), to.x, to.y)
            when (e.type) {
                Kind.TOGGLE, Kind.LAMP -> SkinMaker.light(down, to, d, colors.accent)
                Kind.SLIDER -> SkinMaker.fill(down, to, d, e, colors)
                else -> SkinMaker.press(face, down, to, d)
            }
        } else if (old == null || old.hidden) {
            // this skin has no picture of it
            if (e.type in GLASS || e.type == Kind.ROLL) return
            SkinBuilder.plain(face, now, id, e, d, colors)
            down.paste(face.crop(to), to.x, to.y)
            if (e.type == Kind.SLIDER) SkinMaker.fill(down, to, d, e, colors) else SkinMaker.press(face, down, to, d)
        } else {
            val from = SkinMaker.scaled(framed(old, layout), d)
            val at = SkinMaker.scaled(framed(e, now), d)
            val shape = if (e.type in SHAPED) SkinMaker.depth(panel, from, 1) else null
            fun piece(of: Raster): Raster {
                val r = of.crop(from)
                if (shape != null) for (i in r.px.indices) if (shape[i] == 0) r.px[i] = 0
                return r.stretched(at.w, at.h, 5 * d)
            }
            face.paste(piece(panel), at.x, at.y)
            down.paste(piece(pressed), at.x, at.y)
        }
    }

    /** New colours for what lights up: the lamps in the buttons and the filled part of the sliders. */
    private fun relight(face: Raster, down: Raster, now: Layout, e: Edits) {
        val c = colors.copy(low = e.colors["low"] ?: colors.low, mid = e.colors["mid"] ?: colors.mid, high = e.colors["high"] ?: colors.high)
        for ((id, el) in now.elements) if (!el.hidden) {
            val a = SkinMaker.scaled(now.onPanel(el), d)
            if (el.type == Kind.SLIDER && id !in file.frames && (c.low != colors.low || c.mid != colors.mid || c.high != colors.high)) {
                down.paste(face.crop(a), a.x, a.y)
                SkinMaker.fill(down, a, d, el, c)
            }
            if (el.type == Kind.TOGGLE || el.type == Kind.LAMP) e.colors["accent"]?.let { swap(down, a, colors.accent, it) }
        }
    }

    /** Gives everything that has the colour [from] in the area the colour [to], keeping light and shade. */
    private fun swap(r: Raster, a: Area, from: Int, to: Int) {
        val f = hsv(from)
        val t = hsv(to)
        for (y in a.y until a.bottom) for (x in a.x until a.right) {
            val c = r[x, y]
            val p = hsv(c)
            val turn = abs((p[0] - f[0] + 540) % 360 - 180)
            val near = if (f[1] < .15f) p[1] < .2f && p[2] > f[2] * .6f else turn < 28 && p[1] > .25f
            if (near) r[x, y] = rgb(t[0], if (f[1] < .15f) t[1] else (p[1] * t[1] / f[1]).coerceAtMost(1f), (p[2] * t[2] / f[2].coerceAtLeast(.05f)).coerceAtMost(1f), c ushr 24)
        }
    }

    /** The painted shapes that touch follows move along with what they belong to. */
    private fun remap(now: Layout, changed: Set<String>): Raster {
        val out = map!!.copy()
        val md = out.w / layout.width
        val before = changed.associateWith { id -> layout.elements[id]?.takeIf { !it.hidden }?.let { SkinMaker.scaled(layout.onPanel(it), md) } }
        for ((id, a) in before) if (a != null) for (y in a.y until minOf(a.bottom, out.h)) for (x in a.x until a.right) if (out[x, y] == MapColors.color(id)) out[x, y] = -1
        for ((id, a) in before) {
            val e = now.elements.getValue(id)
            if (e.hidden) continue
            val color = MapColors.color(id)
            val to = SkinMaker.scaled(now.onPanel(e), md)
            for (y in 0 until to.h) for (x in 0 until to.w) {
                val mine = a == null || map.near(a.x + x * a.w / to.w, a.y + y * a.h / to.h) == color
                if (mine && to.x + x < out.w && to.y + y < out.h) out[to.x + x, to.y + y] = color
            }
        }
        return out
    }

    /** The fine structure of the material of the case, for places where something was taken away. */
    private inner class Grain(window: Raster) {
        private val body = SkinMaker.BODY.let { window.crop(Area(it.x + 8, it.y, it.w - 16, it.h)) }
        private val main = body.mainColor(Area(0, 0, body.w, body.h))
        private val bumps = Array(3) { ch -> IntArray(body.w * body.h).also { out -> fill(out, 16 - 8 * ch) } }

        private fun fill(out: IntArray, shift: Int) {
            for (x in 0 until body.w) {
                var sum = 0
                var n = 0
                for (dx in -8..8) for (y in 0 until body.h) { sum += body.near(x + dx, y) shr shift and 255; n++ }
                for (y in 0 until body.h) out[y * body.w + x] = (body[x, y] shr shift and 255) - sum / n
            }
        }

        /** Sums over everything above and to the left, for red, green, blue and the number of pixels: only the bare case counts. */
        private val sums: Array<IntArray> by lazy {
            val w = layout.width + 1
            Array(4) { IntArray(w * (layout.panelHeight + 1)) }.also { out ->
                for (y in 0 until layout.panelHeight) for (x in 0 until layout.width) {
                    val c = panel[x * d, y * d]
                    val bare = !taken[y * layout.width + x] && difference(c, main) < 40
                    for (k in 0..3) out[k][(y + 1) * w + x + 1] = (if (!bare) 0 else if (k == 3) 1 else c shr 16 - 8 * k and 255) + out[k][y * w + x + 1] + out[k][(y + 1) * w + x] - out[k][y * w + x]
                }
            }
        }

        /** The light on the case at a place, from what can be seen of the case around it. */
        private fun light(x: Int, y: Int): IntArray? {
            val w = layout.width + 1
            for (r in listOf(14, 24, 40, 70)) {
                val x0 = maxOf(0, x - r); val x1 = minOf(layout.width, x + r + 1); val y0 = maxOf(0, y - r); val y1 = minOf(layout.panelHeight, y + r + 1)
                val v = IntArray(4) { k -> sums[k].let { it[y1 * w + x1] - it[y0 * w + x1] - it[y1 * w + x0] + it[y0 * w + x0] } }
                if (v[3] > r * r / 3) return IntArray(3) { v[it] / v[3] }
            }
            return null
        }

        fun apply(to: Raster, where: BooleanArray, d: Int) {
            for (y in 0 until to.h step d) for (x in 0 until to.w step d) {
                if (!where[y * to.w + x] || difference(to[x, y], main) >= 70) continue
                val l = light(x / d, y / d) ?: continue
                val k = y / d % body.h * body.w + x / d % body.w
                to.fill(Area(x, y, d, d), argb(255, l[0] + bumps[0][k], l[1] + bumps[1][k], l[2] + bumps[2][k]))
            }
        }
    }

    private companion object {
        val GLASS = setOf(Kind.TEXT, Kind.VISUAL, Kind.STATE, Kind.CURVE, Kind.ROWS)
        val SHAPED = setOf(Kind.BUTTON, Kind.TOGGLE, Kind.LAMP)
    }
}

/** Turns all colours of a picture around the colour circle, washes them out or makes them stronger, lighter or darker. */
class Tint(hue: Int, saturation: Int, light: Int) {
    private val m: IntArray

    // black stays black and white stays white, so that a display keeps its depth
    private val curve = (if (light >= 0) 1 - light * .008 else 1 - light * .02).let { g -> IntArray(256) { (Math.pow(it / 255.0, g) * 255).roundToInt() } }

    init {
        val s = saturation / 100.0
        val c = cos(Math.toRadians(hue.toDouble())) * s
        val n = sin(Math.toRadians(hue.toDouble())) * s
        // the grey part stays where it is, the coloured part is turned and scaled
        val r = .2126; val g = .7152; val b = .0722
        m = doubleArrayOf(
            r + c * (1 - r) - n * r, g - c * g - n * g, b - c * b + n * (1 - b),
            r - c * r + n * .143, g + c * (1 - g) + n * .140, b - c * b - n * .283,
            r - c * r - n * (1 - r), g - c * g + n * g, b + c * (1 - b) + n * b,
        ).map { (it * 1024).roundToInt() }.toIntArray()
    }

    fun of(c: Int): Int {
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        fun row(i: Int): Int = curve[(m[i] * r + m[i + 1] * g + m[i + 2] * b + 512 shr 10).coerceIn(0, 255)]
        return argb(c ushr 24, row(0), row(3), row(6))
    }

    fun of(raster: Raster) = Raster(raster.w, raster.h, IntArray(raster.px.size) { of(raster.px[it]) })
}

/** Hue 0..360, saturation and value 0..1. */
fun hsv(c: Int): FloatArray {
    val r = (c shr 16 and 255) / 255f
    val g = (c shr 8 and 255) / 255f
    val b = (c and 255) / 255f
    val high = maxOf(r, g, b)
    val span = high - minOf(r, g, b)
    val h = when {
        span == 0f -> 0f
        high == r -> 60 * (((g - b) / span) + 6) % 360
        high == g -> 60 * ((b - r) / span + 2)
        else -> 60 * ((r - g) / span + 4)
    }
    return floatArrayOf(h, if (high == 0f) 0f else span / high, high)
}

fun rgb(h: Float, s: Float, v: Float, alpha: Int = 255): Int {
    fun ch(n: Int): Int {
        val k = (n + h / 60) % 6
        return ((v - v * s * minOf(k, 4 - k, 1f).coerceAtLeast(0f)) * 255).roundToInt()
    }
    return argb(alpha, ch(5), ch(3), ch(1))
}
