// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What a skin is filled in with where nothing was painted. */
class BaseSkin(val panel: Raster, val pressed: Raster, val strip: Raster, val d: Int)

class Parts(val file: SkinFile, val panel: Raster, val pressed: Raster, val strip: Raster, val map: Raster? = null, val clock: SheetReader.Letters? = null, val letters: SheetReader.Letters? = null)

/** Puts a skin together from painted sheets. */
object SkinBuilder {
    fun build(name: String, author: String, base: Layout, panel: PaintedSheet, pressed: PaintedSheet?, map: MapColors.Reading?, letters: SheetReader.Letters?, fill: Fill, own: BaseSkin, baseId: String): Parts {
        val d = panel.d
        val layout = if (map == null) base else base.copy(elements = map.elements).checked()
        val sheet = panel.picture
        val face = sheet.crop(Area(0, 0, layout.width * d, layout.panelHeight * d))
        val strip = sheet.crop(Area(0, layout.panelHeight * d, layout.width * d, layout.strip * d))
        // wells nobody painted must not count as white
        for (id in layout.wells.keys - panel.paintedWells) strip.fill(SkinMaker.scaled(layout.wellArea(id), d), 0)
        val missing = if (map != null) emptySet() else layout.elements.filter { !it.value.hidden }.keys - panel.painted
        if (panel.painted.isEmpty()) throw SkinException("Nothing is painted on this sheet yet")

        val glass = setOf(Kind.TEXT, Kind.VISUAL, Kind.STATE, Kind.COVER, Kind.CURVE, Kind.ROWS)
        val basePanel by lazy { own.panel.fitted(own.d, d) }
        val basePressed by lazy { own.pressed.fitted(own.d, d) }
        val pasted = HashSet<String>()
        for (part in Part.entries) {
            val here = layout.visible(part)
            val screens = here.filter { it.value.type in glass && it.value.type != Kind.CURVE }
            // a display is borrowed as a whole or not at all
            if (fill == Fill.BASE && screens.isNotEmpty() && screens.keys.all { it in missing }) {
                val areas = screens.values.map { layout.onPanel(it) }
                val a = Area(areas.minOf { it.x } - 4, areas.minOf { it.y } - if (part == Part.LIST_BODY) 0 else 4, 0, 0).let { o -> Area(maxOf(0, o.x), o.y, minOf(layout.width, areas.maxOf { it.right } + 4) - maxOf(0, o.x), areas.maxOf { it.bottom } + (if (part == Part.LIST_BODY) 0 else 4) - o.y) }
                val s = SkinMaker.scaled(a, d)
                face.paste(basePanel.crop(s), s.x, s.y)
                pasted += screens.keys
            }
            for ((id, e) in here) if (id in missing && (e.type !in glass || e.type == Kind.CURVE) && fill == Fill.BASE) {
                val s = SkinMaker.scaled(layout.onPanel(e), d)
                face.paste(basePanel.crop(s), s.x, s.y)
                pasted += id
            }
        }
        var colors = SkinMaker.colors(face, strip, layout, d)
        if (fill == Fill.PLAIN) {
            colors = colors.copy(button = mix(colors.case, readable(colors.case, colors.case, 1.6), .5f))
            for (id in missing) layout.elements.getValue(id).let { e -> if (e.type !in glass) plain(face, layout, id, e, d, colors) }
            colors = SkinMaker.colors(face, strip, layout, d)
        }
        SkinMaker.knobs(strip, layout, d, colors, layout.knobs.keys - panel.paintedKnobs)

        val down = SkinMaker.pressed(face, layout, d, colors)
        for (id in pasted) SkinMaker.scaled(layout.onPanel(layout.elements.getValue(id)), d).let { down.paste(basePressed.crop(it), it.x, it.y) }
        if (pressed != null) {
            val other = if (pressed.d == d) pressed.picture else pressed.picture.resized(layout.width * d, layout.sheetHeight * d)
            for (id in if (map != null) layout.elements.keys else pressed.painted) layout.elements[id]?.takeIf { !it.hidden }?.let { e -> SkinMaker.scaled(layout.onPanel(e), d).let { down.paste(other.crop(it), it.x, it.y) } }
        }
        val clock = pressed?.let { SheetReader.digits(it.picture, base, it.d) }
        val fonts = buildMap {
            if (clock != null) put("clock", FontSpec(glyphs = "clock.png", chars = clock.chars, widths = clock.widths))
            if (letters != null) for (key in listOf("display", "small", "list")) put(key, FontSpec(glyphs = "letters.png", chars = letters.chars, widths = letters.widths, tint = letters.tint))
        }
        val file = SkinFile(name = name.ifBlank { "My faceplate" }, author = author, fonts = fonts, layout = map?.let { patch(base, layout) }, colors = colors.named().mapValues { formatColor(it.value) }, shapes = map != null, base = baseId)
        return Parts(file, face, down, strip, map?.map, clock, letters)
    }

    private fun Raster.fitted(from: Int, to: Int): Raster = if (from == to) this else if (to % from == 0) enlarged(to / from) else resized(w * to / from, h * to / from)

    /** A plain button in the colours of the drawing, with its name on it. */
    fun plain(face: Raster, layout: Layout, id: String, e: Element, d: Int, c: SkinColors) {
        val a = SkinMaker.scaled(layout.onPanel(e), d)
        val ink = readable(opaque(0), c.button)
        when (e.type) {
            Kind.SLIDER -> {
                val across = (if (e.vertical) a.w else a.h) / 3 / d * d
                val g = if (e.vertical) Area(a.x + (a.w - across) / 2, a.y + d, across, a.h - 2 * d) else Area(a.x, a.y + (a.h - across) / 2, a.w, across)
                SkinMaker.plate(face, g, d, mix(c.case, opaque(0), .45f), true)
            }
            Kind.ROLL -> Unit
            else -> {
                SkinMaker.plate(face, a, d, c.button, false)
                Glyphs.write(face, Template.LABELS[id].orEmpty(), a, d, ink, id)
            }
        }
    }

    /** Only what differs, so that a skin keeps working when the default layout gets new elements. */
    fun patch(base: Layout, now: Layout): JsonObject = buildJsonObject {
        if (now.width != base.width) put("width", now.width)
        if (now.player != base.player) putJsonObject("player") { put("height", now.player.height) }
        if (now.eq != base.eq) putJsonObject("eq") { put("height", now.eq.height) }
        if (now.list != base.list) putJsonObject("list") { put("title", now.list.title); put("body", now.list.body); put("footer", now.list.footer) }
        val changed = now.elements.filter { base.elements[it.key] != it.value }
        if (changed.isNotEmpty()) putJsonObject("elements") {
            for ((id, e) in changed) {
                val old = base.elements[id]
                putJsonObject(id) {
                    if (old == null || old.`in` != e.`in`) put("in", e.`in`)
                    if (old == null || old.area != e.area) { put("x", e.x); put("y", e.y); put("w", e.w); put("h", e.h) }
                    if (old == null || old.vertical != e.vertical) put("vertical", e.vertical)
                    if (old == null || old.pad != e.pad) put("pad", e.pad)
                    if (old == null || old.round != e.round) put("round", e.round)
                    if (old == null || old.does != e.does) put("does", e.does)
                    if (old == null || old.hidden != e.hidden) put("hidden", JsonPrimitive(e.hidden))
                    if (old == null) { put("kind", e.kind); put("name", e.name); e.knob?.let { put("knob", it) } }
                }
            }
        }
    }
}

/** Pixel letters and signs for buttons that nobody painted. */
object Glyphs {
    private const val LETTERS = "A.#.#.#####.##.# B##.#.###.#.###. C.###..#..#...## D##.#.##.##.###. E####..##.#..### F####..##.#..#.. G.###..#.##.#.## H#.##.####.##.# I###.#..#..#.### K#.##.###.#.##.# L#..#..#..#..### " +
        "M#.#####.##.##.# N##.#.##.##.##.# O.#.#.##.##.#.#. P##.#.###.#..#.. Q.#.#.##.##.#.## R##.#.###.#.##.# S.###...#...###. T###.#..#..#..#. U#.##.##.##.#### V#.##.##.##.#.#. X#.##.#.#.#.##.# Y#.##.#.#..#..#. Z###..#.#.#..### /..#..#.#.#..#.."
    private val shapes: Map<Char, String> by lazy {
        LETTERS.split(' ').filter { it.isNotEmpty() }.associate { it[0] to it.drop(1).padEnd(15, '.') }
    }
    val signs = mapOf(
        "previous" to "#...#/#..##/#.###/#..##/#...#", "play" to "#..../###../#####/###../#....", "pause" to "##.##/##.##/##.##/##.##/##.##", "stop" to "#####/#####/#####/#####/#####", "next" to "#...#/##..#/###.#/##..#/#...#",
        "menu" to "#####/...../#####/...../#####", "skins" to "..#../.###./#####/...../#####",
    )

    fun write(to: Raster, text: String, a: Area, d: Int, ink: Int, id: String) {
        val sign = signs[id]
        if (sign != null) {
            val rows = sign.split('/')
            val s = maxOf(1, minOf(a.w / d, a.h / d) / 14) * d
            stamp(to, rows, a.x + (a.w - 5 * s) / 2, a.y + (a.h - 5 * s) / 2, s, ink)
            return
        }
        val w = text.length * 4 - 1
        if (w * d > a.w - 2 * d) return
        var x = a.x + (a.w / d - w) / 2 * d
        val y = a.y + (a.h / d - 5) / 2 * d
        for (c in text) {
            shapes[c]?.let { s -> stamp(to, s.chunked(3), x, y, d, ink) }
            x += 4 * d
        }
    }

    private fun stamp(to: Raster, rows: List<String>, x: Int, y: Int, s: Int, ink: Int) = rows.forEachIndexed { ry, row -> row.forEachIndexed { rx, c -> if (c == '#') to.fill(Area(x + rx * s, y + ry * s, s, s), ink) } }
}
