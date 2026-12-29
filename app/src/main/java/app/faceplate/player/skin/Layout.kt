// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/** Everything is measured in units: whole pixels of a skin that is 270 of them wide. */
@Serializable
data class Area(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
    fun contains(px: Float, py: Float) = px >= x && py >= y && px < right && py < bottom
    fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)

    fun meets(o: Area) = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    /** Distance from a point to the nearest edge; 0 inside. */
    fun distance(px: Float, py: Float): Float {
        val dx = maxOf(x - px, px - right, 0f)
        val dy = maxOf(y - py, py - bottom, 0f)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

enum class Kind { BUTTON, TOGGLE, LAMP, SLIDER, TEXT, VISUAL, COVER, STATE, CURVE, ROLL, ROWS }

/** What is one picture when it is off, and another when it is on or held. */
val PRESSED = setOf(Kind.BUTTON, Kind.TOGGLE, Kind.LAMP)

/** The parts of the panel. The body of the list is the one that grows with the screen. */
enum class Part(val id: String) { PLAYER("player"), EQ("eq"), LIST_TITLE("listTitle"), LIST_BODY("listBody"), LIST_FOOTER("listFooter") }

@Serializable
data class Element(
    val `in`: String,
    val kind: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val name: String,
    val knob: String? = null,
    val vertical: Boolean = false,
    val hidden: Boolean = false,
    /** What it does or says, when that is not what its key says: two buttons may both be "play". */
    val does: String = "",
    /** Room between the edge of the element and what appears in it, for a display that is painted together with its frame. */
    val pad: Int = 0,
    /** A slider that is turned like a dial, from half past seven to half past four, or a cover behind a round window. */
    val round: Boolean = false,
) {
    val part: Part get() = Part.entries.firstOrNull { it.id == `in` } ?: Part.PLAYER
    val type: Kind get() = Kind.entries.firstOrNull { it.name.equals(kind, true) } ?: Kind.BUTTON
    val area: Area get() = Area(x, y, w, h)

    /** Where its contents go. */
    val inner: Element get() = if (pad <= 0 || w <= 2 * pad || h <= 2 * pad) this else copy(x = x + pad, y = y + pad, w = w - 2 * pad, h = h - 2 * pad, pad = 0)
    fun at(a: Area, part: Part = this.part) = copy(x = a.x, y = a.y, w = a.w, h = a.h, `in` = part.id)
}

@Serializable data class PartSize(val height: Int)
@Serializable data class ListSize(val title: Int, val body: Int, val footer: Int)
@Serializable data class Well(val x: Int, val name: String)
@Serializable data class WellSize(val y: Int, val w: Int, val h: Int)

@Serializable
data class Layout(
    val width: Int,
    val player: PartSize,
    val eq: PartSize,
    val list: ListSize,
    /** Height of the strip under the panel, with the colour wells and the knobs. */
    val strip: Int,
    val elements: Map<String, Element>,
    val wells: Map<String, Well>,
    val well: WellSize,
    val knobs: Map<String, Area>,
) {
    fun height(part: Part): Int = when (part) {
        Part.PLAYER -> player.height
        Part.EQ -> eq.height
        Part.LIST_TITLE -> list.title
        Part.LIST_BODY -> list.body
        Part.LIST_FOOTER -> list.footer
    }

    /** Where a part begins on the panel picture. */
    fun top(part: Part): Int = Part.entries.takeWhile { it != part }.sumOf { height(it) }
    val panelHeight: Int get() = Part.entries.sumOf { height(it) }
    val sheetHeight: Int get() = panelHeight + strip

    /** Position on the panel picture. */
    fun onPanel(e: Element): Area = e.area.moved(0, top(e.part))
    fun partAt(y: Int): Part = Part.entries.lastOrNull { y >= top(it) } ?: Part.PLAYER
    /** The larger ones first: smaller things lie on top of them. */
    fun visible(part: Part): Map<String, Element> = elements.entries.filter { !it.value.hidden && it.value.part == part }.sortedByDescending { it.value.w * it.value.h }.associate { it.key to it.value }

    /** Buttons and lamps that somebody put on top of a slider, a title or another thing that changes: they are drawn over it every time. */
    fun raised(): Set<String> = Part.entries.flatMap { part ->
        val here = visible(part).entries.toList()
        here.withIndex().filter { (i, e) -> e.value.type in PRESSED && here.subList(0, i).any { it.value.type !in PRESSED && it.value.type != Kind.ROLL && it.value.type != Kind.ROWS && it.value.area.meets(e.value.area) } }.map { it.value.key }
    }.toSet()

    fun wellArea(name: String): Area = Area(wells.getValue(name).x, well.y, well.w, well.h)

    /** Keeps hand-edited or broken files from putting anything outside the panel. */
    fun checked(): Layout {
        require(width in 100..1080 && Part.entries.all { height(it) in 1..2000 }) { "The panel has an impossible size" }
        return copy(
            elements = elements.mapValues { (_, e) ->
                val limit = height(e.part)
                val w = e.w.coerceIn(1, width)
                val h = e.h.coerceIn(1, limit)
                e.copy(x = e.x.coerceIn(0, width - w), y = e.y.coerceIn(0, limit - h), w = w, h = h)
            },
        )
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; prettyPrint = true; encodeDefaults = false }

        /** [patch]: only what a skin changes, in the same shape as layout.json. */
        fun parse(base: String, patch: JsonObject? = null): Layout {
            val tree = json.parseToJsonElement(base).jsonObject
            return json.decodeFromJsonElement<Layout>(if (patch == null) tree else merge(tree, patch)).checked()
        }

        fun merge(base: JsonObject, patch: JsonObject): JsonObject = JsonObject(
            base + patch.mapValues { (key, value) ->
                val old = base[key]
                if (old is JsonObject && value is JsonObject) merge(old, value) else value
            },
        )
    }
}
