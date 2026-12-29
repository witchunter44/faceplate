// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

/**
 * The colour map: every thing on the panel has a colour of its own. Whoever wants a round Play button in the corner
 * paints a round spot in the colour of Play there.
 */
object MapColors {
    /** In the order of layout.json. New elements go to the end, so that old maps keep working. */
    private val order = listOf(
        "rollPlayer", "menu", "skins", "state", "clock", "visual", "song", "info", "info2", "subtitle", "cover", "volume", "balance", "eqToggle", "listToggle", "seek",
        "previous", "play", "pause", "stop", "next", "shuffle", "repeat", "rollEq", "eqOn", "presets", "curve", "preamp", "band0", "band1", "band2", "band3", "band4",
        "band5", "band6", "band7", "band8", "band9", "rollList", "rows", "library", "add", "remove", "save", "total",
    )

    /** Steps of 60 on every channel are far enough apart to survive careless saving; greys are left for the background. */
    private val palette: List<Int> = buildList {
        val steps = listOf(0, 85, 170, 255)
        for (r in steps) for (g in steps) for (b in steps) if (!(r == g && g == b)) add(argb(255, r, g, b))
    }.let { all -> List(all.size) { all[it * 23 % all.size] } }

    fun color(id: String): Int = order.indexOf(id).let { if (it < 0) 0 else palette[it] }
    fun of(ids: Set<String>): Map<Int, String> = ids.filter { it in order }.associateBy { color(it) }

    fun draw(layout: Layout, d: Int): Raster {
        val out = Raster(layout.width * d, layout.panelHeight * d)
        out.px.fill(-1)
        for ((id, e) in layout.elements.entries.sortedBy { if (it.value.type == Kind.ROLL) 0 else 1 }) if (!e.hidden) out.fill(SkinMaker.scaled(layout.onPanel(e), d), color(id))
        return out
    }

    class Reading(val elements: Map<String, Element>, val map: Raster, val missing: List<String>)

    /** Finds the painted spots. Anything that is not on the map is hidden from the panel. */
    fun read(picture: Raster, layout: Layout): Reading {
        val d = maxOf(1, picture.w / layout.width)
        val clean = Raster(layout.width * d, layout.panelHeight * d)
        clean.px.fill(-1)
        val known = of(layout.elements.keys)
        val boxes = HashMap<String, IntArray>()
        for (y in 0 until minOf(clean.h, picture.h)) for (x in 0 until minOf(clean.w, picture.w)) {
            val c = picture[x, y]
            if (c ushr 24 < 128) continue
            val snapped = argb(255, step(c shr 16 and 255), step(c shr 8 and 255), step(c and 255))
            val id = known[snapped] ?: continue
            if (difference(c, snapped) > 24) continue
            clean[x, y] = snapped
            val b = boxes.getOrPut(id) { intArrayOf(x, y, x, y, 0) }
            b[0] = minOf(b[0], x); b[1] = minOf(b[1], y); b[2] = maxOf(b[2], x); b[3] = maxOf(b[3], y); b[4]++
        }
        val missing = ArrayList<String>()
        val elements = layout.elements.mapValues { (id, e) ->
            val b = boxes[id]?.takeIf { it[4] >= 9 * d * d }
            if (b == null) {
                missing += id
                e.copy(hidden = true)
            } else {
                val a = Area(b[0] / d, b[1] / d, (b[2] - b[0]) / d + 1, (b[3] - b[1]) / d + 1)
                val part = layout.partAt(a.y + a.h / 2)
                e.at(a.moved(0, -layout.top(part)), part).copy(hidden = false, vertical = if (e.type == Kind.SLIDER) a.h > a.w else e.vertical)
            }
        }
        return Reading(elements, clean, missing)
    }

    private fun step(v: Int) = (v + 42) / 85 * 85
}
