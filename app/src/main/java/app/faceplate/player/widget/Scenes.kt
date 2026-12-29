// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.widget

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Element
import app.faceplate.player.skin.Kind
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinMaker
import app.faceplate.player.ui.Animation
import app.faceplate.player.ui.Deck
import app.faceplate.player.ui.Icons
import app.faceplate.player.ui.Ui
import app.faceplate.player.ui.caseGround
import app.faceplate.player.ui.icon
import app.faceplate.player.ui.job
import app.faceplate.player.ui.length
import app.faceplate.player.ui.listGround
import app.faceplate.player.ui.nine
import app.faceplate.player.ui.outline
import app.faceplate.player.ui.panelPart
import app.faceplate.player.ui.picture
import app.faceplate.player.ui.queueRow
import app.faceplate.player.ui.sprite
import app.faceplate.player.ui.time
import kotlin.math.floor
import kotlin.math.roundToInt

/** A place that can be touched, what it does, and what a screen reader says about it. */
data class Zone(val job: String, val area: Area, val say: String)

/**
 * One widget as it looks now, measured in units of the skin. A home screen cannot run anything of ours: it only
 * gets pictures, and a list of the places on them that answer to a finger.
 */
class Scene(val w: Int, val h: Int, val u: Float, val zones: List<Zone>, val live: List<Live>, private val paint: DrawScope.() -> Unit) {
    /** A piece that changes every second. [key] changes when it has to be drawn again. */
    class Live(val slot: Int, val area: Area, val key: String)

    val pixels: Pair<Int, Int> get() = px(w) to px(h)
    fun px(units: Int) = (units * u).roundToInt()

    fun picture(a: Area = Area(0, 0, w, h)): Bitmap {
        val b = Bitmap.createBitmap((px(a.right) - px(a.x)).coerceAtLeast(1), (px(a.bottom) - px(a.y)).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(b.asImageBitmap()), Size(px(w).toFloat(), px(h).toFloat())) {
            translate(-px(a.x).toFloat(), -px(a.y).toFloat()) { paint() }
        }
        return b
    }
}

/** Draws into an area as if there were nothing else. */
private fun DrawScope.within(a: Area, u: Float, block: DrawScope.() -> Unit) {
    val l = (a.x * u).roundToInt().toFloat()
    val t = (a.y * u).roundToInt().toFloat()
    inset(l, t, size.width - (a.right * u).roundToInt(), size.height - (a.bottom * u).roundToInt(), block)
}

object Scenes {
    private val still = Animation().apply { still = true }
    private const val ROW = 21

    /** Jobs that need the app on the screen. */
    val INSIDE = setOf("", "menu", "skins", "eqToggle", "listToggle", "library", "add", "remove", "save", "cover")

    /** [w], [h]: the room there is, in pixels. [unit]: pixels per unit in the app itself. */
    fun of(kind: WidgetKind, skin: Skin, deck: Deck, w: Int, h: Int, unit: Int, page: Int = 0): Scene = when (kind) {
        WidgetKind.PLAYER -> part(Part.PLAYER, skin, deck, w, h)
        WidgetKind.EQUALIZER -> part(Part.EQ, skin, deck, w, h)
        WidgetKind.PLAYLIST -> list(skin, deck, w, h, page)
        WidgetKind.BAR -> bar(skin, deck, w, h, unit)
        WidgetKind.COVER -> cover(skin, deck, w, h, unit)
    }

    /** Whole pixels when that loses little of the size. */
    private fun fit(exact: Float): Float = floor(exact).let { if (it >= 1 && exact / it <= 1.08f) it else exact.coerceAtLeast(.5f) }

    private fun part(part: Part, skin: Skin, deck: Deck, w: Int, h: Int): Scene {
        val wide = skin.layout.width
        val high = skin.layout.height(part)
        val u = fit(minOf(w.toFloat() / wide, h.toFloat() / high))
        return Scene(wide, high, u, zones(skin, part, deck), live(skin, part, deck)) { panelPart(part, deck, still, skin, u) }
    }

    private fun live(skin: Skin, part: Part, deck: Deck): List<Scene.Live> {
        val items = skin.layout.visible(part)
        return listOfNotNull(
            items["seek"]?.takeIf { it.type == Kind.SLIDER }?.let { Scene.Live(0, it.area, "${(deck.value("seek") * maxOf(it.w, it.h)).roundToInt()}") },
            // the letters may reach a little out of their place
            items["clock"]?.let { Scene.Live(1, room(it.area, 2, skin.layout.width, skin.layout.height(part)), deck.text("clock")) },
            items["subtitle"]?.takeIf { deck.lyrics?.synced == true }?.let { Scene.Live(2, room(it.area, 3, skin.layout.width, skin.layout.height(part)), deck.text("subtitle")) },
        // where one lies on the other, both have to change together
        ).let { all -> all.map { a -> Scene.Live(a.slot, a.area, all.filter { b -> a.area.x < b.area.right && b.area.x < a.area.right && a.area.y < b.area.bottom && b.area.y < a.area.bottom }.joinToString("|") { it.key }) } }
    }

    private fun room(a: Area, by: Int, w: Int, h: Int): Area {
        val x = maxOf(0, a.x - by)
        val y = maxOf(0, a.y - by)
        return Area(x, y, minOf(w, a.right + by) - x, minOf(h, a.bottom + by) - y)
    }

    private fun zones(skin: Skin, part: Part, deck: Deck): List<Zone> {
        val w = skin.layout.width
        val h = skin.layout.height(part)
        // small things lie on top, as they do in the app
        return skin.layout.visible(part).entries.sortedByDescending { it.value.w * it.value.h }.flatMap { (id, e) ->
            val job = e.job(id)
            val area = room(e.area, 1, w, h)
            when (e.type) {
                Kind.BUTTON -> listOf(if (job == "presets") Zone(job, area, "Next equalizer preset") else Zone(job, area, e.name))
                Kind.TOGGLE -> listOf(Zone(job, area, "${e.name}, ${deck.say(job)}"))
                Kind.COVER -> listOf(Zone("cover", area, "Now playing and lyrics"))
                Kind.TEXT -> listOf(Zone(if (job == "clock") job else if (job == "total") "" else "cover", area, e.name))
                Kind.SLIDER -> slider(job, e, room(e.area, 3, w, h))
                else -> emptyList()
            }
        }
    }

    private fun slider(job: String, e: Element, a: Area): List<Zone> = when {
        job.startsWith("band") || job == "preamp" -> {
            val half = a.h / 2
            if (e.vertical) listOf(Zone("up:$job", a.copy(h = half), "${e.name} up"), Zone("down:$job", a.copy(y = a.y + half, h = a.h - half), "${e.name} down")) else emptyList()
        }
        e.round || (job != "seek" && job != "volume") -> emptyList()
        else -> List(STEPS) { i ->
            val at = if (job == "seek") i / STEPS.toFloat() else i / (STEPS - 1f)
            val area = if (e.vertical) (STEPS - 1 - i).let { k -> a.copy(y = a.y + a.h * k / STEPS, h = a.h * (k + 1) / STEPS - a.h * k / STEPS) }
            else a.copy(x = a.x + a.w * i / STEPS, w = a.w * (i + 1) / STEPS - a.w * i / STEPS)
            Zone("$job:$at", area, "${e.name} ${(at * 100).roundToInt()}%")
        }
    }

    private const val STEPS = 10

    // ------------------------------------------------------------ the playlist

    private fun list(skin: Skin, deck: Deck, w: Int, h: Int, page: Int): Scene {
        val layout = skin.layout
        val u = fit(w.toFloat() / layout.width)
        val room = (h / u).toInt()
        val title = layout.height(Part.LIST_TITLE)
        // a small one keeps the rows and goes without the buttons
        val footer = layout.height(Part.LIST_FOOTER).takeIf { room >= title + it + 2 * ROW } ?: 0
        val body = (room - title - footer).coerceAtLeast(ROW)
        val rows = layout.elements["rows"]?.area ?: Area(6, 0, layout.width - 12, body)
        val fits = maxOf(1, (body - 2) / ROW)
        val queue = deck.state.queue
        val more = queue.size > fits
        val last = maxOf(0, queue.size - fits)
        val first = (deck.state.index - minOf(1, fits - 1) + page * fits).coerceIn(0, last)
        val wide = rows.w - if (more) BAR else 0
        val zones = ArrayList<Zone>()
        for (i in 0 until minOf(fits, queue.size - first)) queue[first + i].let { q ->
            zones += Zone("jump:${first + i}:${q.track.id}", Area(rows.x, title + 1 + i * ROW, wide, ROW), "${first + i + 1}. ${q.track.displayTitle}" + if (q.uid == deck.state.currentUid) ", playing now" else "")
        }
        if (more) {
            zones += Zone("page:-1", Area(rows.x + wide - 4, title, BAR + 4, body / 2), "Earlier in the playlist")
            zones += Zone("page:1", Area(rows.x + wide - 4, title + body / 2, BAR + 4, body - body / 2), "Later in the playlist")
        }
        if (footer > 0) zones += zones(skin, Part.LIST_FOOTER, deck).map { it.copy(area = it.area.moved(0, title + body)) }
        return Scene(layout.width, title + body + footer, u, zones, emptyList()) {
            within(Area(0, 0, layout.width, title), u) { panelPart(Part.LIST_TITLE, deck, still, skin, u) }
            within(Area(0, title, layout.width, body), u) { sprite { c -> c.save(); c.clipRect(0f, 0f, size.width, size.height) }; listGround(skin, u); sprite { it.restore() } }
            for (i in 0 until minOf(fits, queue.size - first)) queue[first + i].let { q ->
                val held = deck.held["jump:${first + i}:${q.track.id}"] == true
                within(Area(rows.x, title + 1 + i * ROW, wide, ROW), u) { queueRow(skin, "${first + i + 1}. ${q.track.displayTitle}", length(q.track.durationMs), q.uid == deck.state.currentUid, held, u) }
            }
            if (queue.isEmpty()) within(Area(rows.x, title + 1, rows.w, ROW), u) { queueRow(skin, "The playlist is empty", "", false, false, u) }
            if (more) {
                val track = Area(rows.x + wide + 1, title + 1, BAR - 2, body - 2)
                val thumb = maxOf(12, track.h * fits / queue.size)
                within(track, u) { nine(skin.window, SkinMaker.GROOVE, u, 2) }
                within(Area(track.x, track.y + (track.h - thumb) * first / maxOf(1, last), track.w, thumb), u) { nine(skin.window, SkinMaker.THUMB, u, 3) }
            }
            if (footer > 0) within(Area(0, title + body, layout.width, footer), u) { panelPart(Part.LIST_FOOTER, deck, still, skin, u) }
        }
    }

    private const val BAR = 12

    // ------------------------------------------------------------ small ones, made of the windows of the skin

    private fun DrawScope.key(ui: Ui, a: Area, art: String, held: Boolean) = within(a, ui.u) {
        nine(ui.skin.window, if (held) SkinMaker.BUTTON_DOWN else SkinMaker.BUTTON, ui.u)
        icon(art, ui.buttonText, ui.u, if (held) 1 else 0)
    }

    private fun DrawScope.keys(ui: Ui, deck: Deck, keys: List<Zone>) {
        for (k in keys) key(ui, k.area, when (k.job) { "previous" -> Icons.PREVIOUS; "next" -> Icons.NEXT; else -> if (deck.state.playing) Icons.PAUSE else Icons.PLAY }, deck.held[k.job] == true)
    }

    private fun keysAt(x: Int, y: Int, w: Int, h: Int, deck: Deck): List<Zone> = List(3) { i ->
        val a = Area(x + w * i / 3, y, w * (i + 1) / 3 - w * i / 3 - if (i < 2) 1 else 0, h)
        when (i) { 0 -> Zone("previous", a, "Previous"); 1 -> Zone("pause", a, if (deck.state.playing) "Pause" else "Play"); else -> Zone("next", a, "Next") }
    }

    private fun DrawScope.line(skin: Skin, text: String, x: Int, y: Int, w: Int, u: Float, color: Int, small: Boolean = false) = sprite { c ->
        val font = if (small) skin.smallFace else skin.listFace
        font.draw(c, font.fit(text, w.toFloat()), x.toFloat(), y.toFloat(), u, color)
    }

    private fun bar(skin: Skin, deck: Deck, wide: Int, high: Int, unit: Int): Scene {
        // never fewer units than the three buttons and some text need
        val u = minOf(unit, wide / 150).coerceAtLeast(1).toFloat()
        val ui = Ui(skin, u, 1f)
        val w = (wide / u).toInt()
        val h = (high / u).toInt().coerceIn(30, 62)
        val side = h - 8
        val bh = minOf(h - 8, 36)
        val bw = if (w >= 210) 96 else 81
        val keys = keysAt(w - 4 - bw, (h - bh) / 2, bw, bh, deck)
        val art = w >= side + bw + 100
        val well = Area(if (art) 4 + side + 2 else 4, 4, w - bw - 10 - if (art) side + 2 else 0, side)
        val two = side >= 30
        val top = well.y + if (two) (side - 27) / 2 else (side - 8) / 2
        val clock = Area(well.right - 38, top + 12, 34, 10)
        val progress = Area(well.x + 5, well.bottom - 6, well.w - 10, 2)
        val t = deck.track
        val live = if (!two || t == null) emptyList() else listOf(Scene.Live(0, room(progress, 1, w, h), "${(deck.value("seek") * progress.w).roundToInt()}"), Scene.Live(1, clock, deck.text("clock")))
        return Scene(w, h, u, listOf(Zone("cover", well, "Now playing and lyrics")) + keys, live) {
            caseGround(ui)
            outline(ui)
            if (art) sleeve(ui, deck, Area(4, 4, side, side))
            within(well, u) { nine(skin.window, SkinMaker.WELL, u) }
            line(skin, t?.title ?: "Faceplate", well.x + 6, top, well.w - 11, u, skin.colors.playing)
            if (two) {
                val clockText = deck.text("clock")
                val cw = if (t == null) 0f else skin.listFace.width(clockText)
                line(skin, t?.displayArtist ?: "Nothing is playing", well.x + 6, top + 13, well.w - 15 - cw.roundToInt(), u, skin.colors.dim)
                if (t != null) {
                    sprite { skin.listFace.draw(it, clockText, well.right - 5 - cw, top + 13f, u, skin.colors.text) }
                    val done = (deck.value("seek") * progress.w).roundToInt()
                    box(skin.colors.dim, progress, u, .45f)
                    box(skin.colors.playing, progress.copy(w = done), u)
                }
            }
            keys(ui, deck, keys)
        }
    }

    private fun DrawScope.box(color: Int, a: Area, u: Float, alpha: Float = 1f) {
        val l = (a.x * u).roundToInt().toFloat()
        val t = (a.y * u).roundToInt().toFloat()
        drawRect(Color(color), Offset(l, t), Size((a.right * u).roundToInt() - l, (a.bottom * u).roundToInt() - t), alpha)
    }

    /** The cover, or an empty sleeve, behind the edge of a well. */
    private fun DrawScope.sleeve(ui: Ui, deck: Deck, a: Area) {
        val u = ui.u
        within(a, u) { nine(ui.skin.window, SkinMaker.WELL, u) }
        val inside = Area(a.x + 2, a.y + 2, a.w - 4, a.h - 4)
        val cover = deck.cover
        if (cover != null) sprite { picture(it, cover, Element("player", "cover", inside.x, inside.y, inside.w, inside.h, ""), u) }
        else within(a, u) { icon(NOTE, Color(ui.skin.colors.dim), u) }
    }

    private fun cover(skin: Skin, deck: Deck, wide: Int, high: Int, unit: Int): Scene {
        val u = minOf(unit, wide / 84, high / 84).coerceAtLeast(1).toFloat()
        val ui = Ui(skin, u, 1f)
        val w = (wide / u).toInt()
        val bh = 26
        // the cover is square when there is room for it; the title fills what is left
        val h = minOf((high / u).toInt(), w - 8 + bh + 38)
        val rest = h - 8 - bh - 2
        val lines = if (rest >= w - 8 + 24) 2 else if (rest >= w - 8 + 13) 1 else 0
        val sleeve = Area(4, 4, w - 8, rest - lines * 12 - if (lines > 0) 2 else 0)
        val keys = keysAt(4, h - 4 - bh, w - 8, bh, deck)
        val t = deck.track
        return Scene(w, h, u, listOf(Zone("cover", sleeve, "Now playing and lyrics")) + keys, emptyList()) {
            caseGround(ui)
            outline(ui)
            sleeve(ui, deck, sleeve)
            val ink = ui.onCase.value.let { Color(it) }
            if (lines > 0) sprite { c -> skin.listFace.let { f -> f.draw(c, f.fit(t?.title ?: "Faceplate", w - 12f), 6f, sleeve.bottom + 4f, u, argb(ink)) } }
            if (lines > 1) sprite { c -> skin.listFace.let { f -> f.draw(c, f.fit(t?.displayArtist.orEmpty(), w - 12f), 6f, sleeve.bottom + 16f, u, argb(ui.onCaseDim)) } }
            keys(ui, deck, keys)
        }
    }

    private fun argb(c: Color) = android.graphics.Color.argb(c.alpha, c.red, c.green, c.blue)

    private const val NOTE = "......####/...#######/...####..#/...#.....#/...#.....#/...#.....#/...#..####/.###.#####/####..###./###......."

    /** What the time under the finger is called, for tests and for people who cannot see it. */
    fun describe(deck: Deck): String = deck.track?.let { "Faceplate, ${if (deck.state.playing) "playing" else "paused"}: ${it.displayTitle}, ${time(deck.shownPosition)} of ${time(it.durationMs)}" } ?: "Faceplate"
}
