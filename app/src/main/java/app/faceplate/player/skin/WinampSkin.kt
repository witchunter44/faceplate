// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Turns a classic skin (.wsz, made for Winamp 2) into a skin of this player. Such a file is a ZIP with bitmaps, each of which
 * holds many small pictures at places that are the same in every skin. The three windows are 275 pixels wide and
 * are put one under another, exactly as they were drawn.
 */
object WinampSkin {
    private const val W = 275
    private const val H = 116
    private const val TITLE = 20
    private const val BODY = 58
    private const val FOOTER = 38
    private const val STRIP = 34

    private class Sheets(private val files: Map<String, ByteArray>, private val decode: (ByteArray) -> Raster?) {
        private val open = HashMap<String, Raster?>()
        operator fun get(name: String): Raster? = open.getOrPut(name) {
            val bytes = files["$name.bmp"] ?: files["$name.png"] ?: return@getOrPut null
            decode(bytes)?.also { r -> for (i in r.px.indices) r.px[i] = opaque(r.px[i]) }
        }

        /** Null when the sheet is missing or too small to hold this picture. */
        fun cut(name: String, x: Int, y: Int, w: Int, h: Int): Raster? = this[name]?.takeIf { it.w >= x + w && it.h >= y + h }?.crop(Area(x, y, w, h))
        fun text(name: String): String? = files[name]?.toString(Charsets.ISO_8859_1)
    }

    /** Where a button lies in its sheet, and where its pressed version does. */
    private class Key(val id: String, val area: Area, val part: Part, val sheet: String, val x: Int, val y: Int, val downX: Int, val downY: Int)

    private fun key(id: String, x: Int, y: Int, w: Int, h: Int, sheet: String, sx: Int, sy: Int, dx: Int, dy: Int, part: Part = Part.PLAYER) = Key(id, Area(x, y, w, h), part, sheet, sx, sy, dx, dy)

    private val keys = listOf(
        key("previous", 16, 88, 23, 18, "cbuttons", 0, 0, 0, 18),
        key("play", 39, 88, 23, 18, "cbuttons", 23, 0, 23, 18),
        key("pause", 62, 88, 23, 18, "cbuttons", 46, 0, 46, 18),
        key("stop", 85, 88, 23, 18, "cbuttons", 69, 0, 69, 18),
        key("next", 108, 88, 22, 18, "cbuttons", 92, 0, 92, 18),
        key("library", 136, 89, 22, 16, "cbuttons", 114, 0, 114, 16),
        key("shuffle", 164, 89, 47, 15, "shufrep", 28, 0, 28, 30),
        key("repeat", 210, 89, 28, 15, "shufrep", 0, 0, 0, 30),
        key("eqToggle", 219, 58, 23, 12, "shufrep", 0, 61, 0, 73),
        key("listToggle", 242, 58, 23, 12, "shufrep", 23, 61, 23, 73),
        key("menu", 6, 3, 9, 9, "titlebar", 0, 0, 0, 9),
        key("eqOn", 14, 18, 26, 12, "eqmain", 10, 119, 69, 119, Part.EQ),
        key("auto", 40, 18, 32, 12, "eqmain", 36, 119, 95, 119, Part.EQ),
        key("presets", 217, 18, 44, 12, "eqmain", 224, 164, 224, 176, Part.EQ),
    )

    fun convert(files: Map<String, ByteArray>, title: String, base: Layout, decode: (ByteArray) -> Raster?): Pair<SkinFile, Map<String, Raster>> {
        val s = Sheets(files, decode)
        val main = s["main"] ?: throw SkinException(if ("skin.xml" in files) "This is a skin for Winamp 3 or 5. Only classic skins, for Winamp 2, can be used." else "This is not a skin: it has neither skin.json nor main.bmp")
        if (main.w < W || main.h < H) throw SkinException("main.bmp is too small")

        val panel = Raster(W, 2 * H + TITLE + BODY + FOOTER)
        val case = main.mainColor(Area(0, 0, W, H))
        panel.px.fill(case)
        val lists = ini(s.text("pledit.txt"))["text"].orEmpty()
        val ground = lists["normalbg"]?.let(::parseColor) ?: opaque(0)
        val eqTop = H
        val listTop = 2 * H

        // ---- the main window
        panel.paste(main.crop(Area(0, 0, W, H)), 0, 0)
        s.cut("titlebar", 27, 0, W, 14)?.let { panel.paste(it, 0, 0) }
        for ((x, sx, sy) in listOf(Triple(6, 0, 0), Triple(244, 9, 0), Triple(254, 0, 18), Triple(264, 18, 0))) s.cut("titlebar", sx, sy, 9, 9)?.let { panel.paste(it, x, 3) }
        s.cut("titlebar", 304, 0, 8, 43)?.let { panel.paste(it, 10, 22) }
        s.cut("posbar", 0, 0, 248, 10)?.let { panel.paste(it, 16, 72) }

        // ---- the equalizer
        val eq = s["eqmain"]?.takeIf { it.w >= W && it.h >= 294 }
        if (eq != null) {
            panel.paste(eq.crop(Area(0, 0, W, H)), 0, eqTop)
            s.cut("eqmain", 0, 134, W, 14)?.let { panel.paste(it, 0, eqTop) }
            s.cut("eqmain", 0, 116, 9, 9)?.let { panel.paste(it, 264, eqTop + 3) }
            s.cut("eqmain", 0, 294, 113, 19)?.let { panel.paste(it, 86, eqTop + 17) }
        } else SkinMaker.plate(panel, Area(0, eqTop, W, H), 1, case, false)

        // ---- the playlist
        val list = s["pledit"]?.takeIf { it.w >= 276 && it.h >= 110 }
        val rows = Area(12, 0, W - 12 - 20, BODY)
        if (list != null) {
            for (x in 25 until 250 step 25) panel.paste(list.crop(Area(127, 0, 25, 20)), x, listTop)
            panel.paste(list.crop(Area(26, 0, 100, 20)), 87, listTop)
            panel.paste(list.crop(Area(0, 0, 25, 20)), 0, listTop)
            panel.paste(list.crop(Area(153, 0, 25, 20)), 250, listTop)
            for (y in 0 until BODY step 29) {
                panel.paste(list.crop(Area(0, 42, 12, 29)), 0, listTop + TITLE + y)
                panel.paste(list.crop(Area(31, 42, 20, 29)), W - 20, listTop + TITLE + y)
            }
            panel.paste(list.crop(Area(0, 72, 125, 38)), 0, listTop + TITLE + BODY)
            panel.paste(list.crop(Area(126, 72, 150, 38)), 125, listTop + TITLE + BODY)
        } else SkinMaker.plate(panel, Area(0, listTop, W, TITLE + BODY + FOOTER), 1, case, false)
        panel.fill(rows.moved(0, listTop + TITLE), ground)

        // ---- where everything is
        val places = HashMap<String, Element>()
        fun put(id: String, a: Area, part: Part, change: (Element) -> Element = { it }) {
            val e = base.elements[id] ?: Element(part.id, "button", 0, 0, 1, 1, id)
            places[id] = change(e.at(a, part).copy(hidden = false))
        }
        put("rollPlayer", Area(0, 0, W, 14), Part.PLAYER)
        put("rollEq", Area(0, 0, W, 14), Part.EQ)
        put("rollList", Area(0, 0, W, TITLE), Part.LIST_TITLE)
        put("state", Area(26, 28, 9, 9), Part.PLAYER)
        put("clock", Area(39, 26, 60, 13), Part.PLAYER)
        put("visual", Area(24, 43, 76, 16), Part.PLAYER)
        put("song", Area(111, 27, 154, 6), Part.PLAYER)
        put("info", Area(111, 43, 15, 6), Part.PLAYER) { it.copy(does = "kbps", name = "Kilobits per second") }
        put("info2", Area(156, 43, 10, 6), Part.PLAYER) { it.copy(does = "khz", name = "Kilohertz") }
        put("mono", Area(212, 41, 27, 12), Part.PLAYER) { it.copy(kind = "lamp", name = "Mono") }
        put("stereo", Area(239, 41, 29, 12), Part.PLAYER) { it.copy(kind = "lamp", name = "Stereo") }
        put("volume", Area(107, 57, 68, 13), Part.PLAYER)
        put("balance", Area(177, 57, 38, 13), Part.PLAYER) { it.copy(knob = "balance") }
        put("seek", Area(16, 72, 248, 10), Part.PLAYER)
        put("skins", Area(250, 88, 20, 20), Part.PLAYER)
        put("curve", Area(88, 17, 109, 19), Part.EQ)
        put("preamp", Area(21, 38, 14, 63), Part.EQ)
        for (i in 0..9) put("band$i", Area(78 + 18 * i, 38, 14, 63), Part.EQ)
        put("rows", rows, Part.LIST_BODY)
        put("add", Area(12, 8, 22, 18), Part.LIST_FOOTER)
        put("remove", Area(41, 8, 22, 18), Part.LIST_FOOTER)
        put("select", Area(70, 8, 22, 18), Part.LIST_FOOTER) { it.copy(name = "Select all tracks", does = "selectAll") }
        put("misc", Area(99, 8, 22, 18), Part.LIST_FOOTER) { it.copy(name = "Track menu", does = "song") }
        put("save", Area(231, 8, 22, 18), Part.LIST_FOOTER)
        put("total", Area(130, 9, 94, 8), Part.LIST_FOOTER) { it.copy(does = "length") }
        // the small buttons under the time do what the large ones do
        listOf("previous", "play", "pause", "stop", "next", "library").forEachIndexed { i, job -> put("mini$i", Area(127 + 10 * i, 21, 10, 10), Part.LIST_FOOTER) { it.copy(name = base.elements.getValue(job).name, does = job) } }
        for (k in keys) put(k.id, k.area, k.part) { if (k.id == "auto") it.copy(kind = "toggle", name = "Even out loudness", does = "normalize") else it }

        val knobs = linkedMapOf(
            "seek" to Area(0, 22, 29, 10), "seekDown" to Area(30, 22, 29, 10), "volume" to Area(60, 22, 14, 11), "volumeDown" to Area(75, 22, 14, 11),
            "balance" to Area(90, 22, 14, 11), "balanceDown" to Area(105, 22, 14, 11), "eq" to Area(120, 22, 11, 11), "eqDown" to Area(132, 22, 11, 11),
        )
        val layout = base.copy(
            width = W, player = PartSize(H), eq = PartSize(H), list = ListSize(TITLE, BODY, FOOTER), strip = STRIP, knobs = knobs, wells = base.wells,
            elements = base.elements.mapValues { (id, e) -> places[id] ?: e.copy(x = 0, y = 0, w = 1, h = 1, hidden = true) } + places,
        )

        // ---- buttons, up and down
        val missing = ArrayList<String>()
        for (k in keys) {
            val up = s.cut(k.sheet, k.x, k.y, k.area.w, k.area.h)
            if (up != null) panel.paste(up, k.area.x, k.area.y + layout.top(k.part)) else if (k.id != "menu") missing += k.id
        }
        s.cut("monoster", 29, 12, 27, 12)?.let { panel.paste(it, 212, 41) }
        s.cut("monoster", 0, 12, 29, 12)?.let { panel.paste(it, 239, 41) }

        // ---- sliders with a picture for every position
        val out = LinkedHashMap<String, Raster>()
        val frames = HashMap<String, Frames>()
        fun stack(name: String, pictures: List<Raster?>): Boolean {
            val good = pictures.filterNotNull()
            if (good.isEmpty() || good.size != pictures.size) return false
            out[name] = Raster(good[0].w, good.sumOf { it.h }).also { r -> var y = 0; for (p in good) { r.paste(p, 0, y); y += p.h } }
            return true
        }
        val volume = if (s["volume"] != null) "volume" else null
        val balance = if (s["balance"] != null) "balance" else volume
        if (volume != null && stack("volume.png", List(28) { s.cut(volume, 0, it * 15, 68, 13) })) frames["volume"] = Frames("volume.png", 28)
        if (balance != null && stack("balance.png", List(28) { s.cut(balance, 9, it * 15, 38, 13) })) frames["balance"] = Frames("balance.png", 28)
        if (eq != null && stack("bands.png", List(28) { s.cut("eqmain", 13 + it % 14 * 15, 164 + it / 14 * 65, 14, 63) })) for (id in listOf("preamp") + List(10) { "band$it" }) frames[id] = Frames("bands.png", 28)
        if (stack("state.png", List(3) { s.cut("playpaus", it * 9, 0, 9, 9) })) frames["state"] = Frames("state.png", 3)
        for (id in listOf("volume", "balance", "preamp") + List(10) { "band$it" }) if (id !in frames) missing += id
        if (s.cut("posbar", 0, 0, 248, 10) == null) missing += "seek"

        // ---- fonts and colours
        val fonts = HashMap<String, FontSpec>()
        val letters = s["text"]?.takeIf { it.w >= 150 && it.h >= 12 }?.let(::letters)
        if (letters != null) {
            out["text.png"] = letters.first
            for (id in listOf("display", "small")) fonts[id] = FontSpec(glyphs = "text.png", chars = letters.second, widths = List(letters.second.length) { 5 })
        }
        digits(s)?.let {
            out["clock.png"] = it
            fonts["clock"] = FontSpec(glyphs = "clock.png", chars = "0123456789:- ", widths = List(10) { 9 } + listOf(3, 6, 9), spacing = 3)
        }
        val vis = s.text("viscolor.txt")?.lines()?.mapNotNull { line -> Regex("\\d+").findAll(line.substringBefore("//")).map { it.value.toIntOrNull() ?: 0 }.take(3).toList().takeIf { it.size == 3 }?.let { (r, g, b) -> argb(255, r, g, b) } }?.takeIf { it.size >= 24 }
        val glass = panel.mainColor(Area(24, 43, 76, 16))
        val display = letters?.third ?: readable(-1, glass)
        val normal = lists["normal"]?.let(::parseColor) ?: opaque(0x00FF00)
        val colors = buildMap {
            put("text", normal)
            put("dim", mix(normal, ground, .35f))
            put("playing", lists["current"]?.let(::parseColor) ?: -1)
            put("selection", lists["selectedbg"]?.let(::parseColor) ?: opaque(0x0000C6))
            put("display", display)
            put("accent", display)
            if (vis != null) { put("low", vis[17]); put("mid", vis[9]); put("high", vis[2]); put("peak", vis[23]) }
        }.mapValues { formatColor(it.value) }
        val curve = s.cut("eqmain", 115, 294, 1, 19)?.px?.reversed()?.map(::formatColor).orEmpty()

        // ---- what is not in the file is drawn in its colours
        val strip = Raster(W, STRIP)
        val made = SkinMaker.colors(panel, null, layout, 1, colors)
        for (id in missing.distinct()) SkinBuilder.plain(panel, layout, id, layout.elements.getValue(id), 1, made.copy(button = mix(case, readable(case, case, 1.6), .5f)))
        val pressed = panel.copy()
        if (missing.isNotEmpty()) SkinMaker.pressed(panel, layout, 1, made).let { r -> for (id in missing) layout.onPanel(layout.elements.getValue(id)).let { pressed.paste(r.crop(it), it.x, it.y) } }
        for (k in keys) s.cut(k.sheet, k.downX, k.downY, k.area.w, k.area.h)?.takeIf { k.id !in missing }?.let { pressed.paste(it, k.area.x, k.area.y + layout.top(k.part)) }
        s.cut("monoster", 29, 0, 27, 12)?.let { pressed.paste(it, 212, 41) }
        s.cut("monoster", 0, 0, 29, 12)?.let { pressed.paste(it, 239, 41) }

        fun knob(id: String, up: Raster?, down: Raster?, drawn: Boolean) {
            val a = knobs.getValue(id)
            if (up != null) strip.paste(up, a.x, a.y) else if (drawn) SkinMaker.plate(strip, a, 1, mix(made.button, -1, .2f), false)
            (down ?: up)?.let { d -> knobs.getValue(id + "Down").let { strip.paste(d, it.x, it.y) } } ?: if (drawn) SkinMaker.plate(strip, knobs.getValue(id + "Down"), 1, mix(made.button, -1, .2f), true) else Unit
        }
        // some skins leave the knobs out on purpose: the picture behind them moves instead
        knob("seek", s.cut("posbar", 248, 0, 29, 10), s.cut("posbar", 278, 0, 29, 10), s["posbar"] == null)
        knob("volume", s.cut("volume", 15, 422, 14, 11), s.cut("volume", 0, 422, 14, 11), s["volume"] == null)
        knob("balance", balance?.let { s.cut(it, 15, 422, 14, 11) }, balance?.let { s.cut(it, 0, 422, 14, 11) }, balance == null)
        knob("eq", s.cut("eqmain", 0, 164, 11, 11), s.cut("eqmain", 0, 176, 11, 11), eq == null)

        val region = ini(s.text("region.txt"))
        for ((name, top) in listOf("normal" to 0, "equalizer" to eqTop)) region[name]?.let { shape(it) }?.let { inside -> for (r in listOf(panel, pressed)) for (i in inside.indices) if (!inside[i]) r.px[top * W + i] = 0 }

        out["panel.png"] = panel
        out["pressed.png"] = pressed
        out["strip.png"] = strip
        val file = SkinFile(
            name = title.replace('_', ' ').trim().take(60).ifEmpty { "Winamp skin" }, fonts = fonts, layout = Layout.json.encodeToJsonElement(layout).jsonObject, colors = colors,
            spectrum = vis?.subList(2, 18)?.reversed()?.map(::formatColor).orEmpty(), frames = frames, curve = curve, tile = true, base = "winamp",
        )
        return file to out
    }

    /** Sections and keys in small letters. */
    private fun ini(text: String?): Map<String, Map<String, String>> {
        val out = HashMap<String, HashMap<String, String>>()
        var section = ""
        for (raw in text.orEmpty().lines()) {
            val line = raw.substringBefore(';').trim()
            if (line.startsWith("[")) section = line.trim('[', ']', ' ').lowercase()
            else if ('=' in line) out.getOrPut(section) { HashMap() }[line.substringBefore('=').trim().lowercase()] = line.substringAfter('=').trim()
        }
        return out
    }

    private const val ROW1 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ\"@   "
    private const val ROW2 = "0123456789\u2026.:()-'!_+\\/[]^&%,=$#"
    private const val ROW3 = "ÅÖÄ?*"

    /** Letters of 5 x 6 pixels, without the colour they stand on; also the characters and the colour of the ink. */
    private fun letters(sheet: Raster): Triple<Raster, String, Int> {
        val blank = if (sheet.w >= 155) sheet.crop(Area(150, 0, 5, 6)) else sheet
        val ground = blank.px.groupBy { it }.maxBy { it.value.size }.key
        val cells = ArrayList<Pair<Char, Raster>>()
        for ((row, text) in listOf(ROW1, ROW2, ROW3).withIndex()) text.forEachIndexed { i, c ->
            if (c == ' ' || (i + 1) * 5 > sheet.w || (row + 1) * 6 > sheet.h) return@forEachIndexed
            cells += c to sheet.crop(Area(i * 5, row * 6, 5, 6)).also { r -> for (k in r.px.indices) if (difference(r.px[k], ground) < 8) r.px[k] = 0 }
        }
        val ink = cells.flatMap { it.second.px.asIterable() }.filter { it != 0 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: readable(-1, ground)
        cells += ' ' to Raster(5, 6)
        val out = Raster(cells.size * 5, 6)
        cells.forEachIndexed { i, (_, r) -> out.paste(r, i * 5, 0) }
        return Triple(out, cells.joinToString("") { it.first.toString() }, ink)
    }

    /** The colon is part of main.bmp, so here it is only a gap. */
    private fun digits(s: Sheets): Raster? {
        val name = if (s["nums_ex"]?.let { it.w >= 108 && it.h >= 13 } == true) "nums_ex" else "numbers"
        val sheet = s[name]?.takeIf { it.w >= 90 && it.h >= 13 } ?: return null
        val out = Raster(108, 13)
        out.paste(sheet.crop(Area(0, 0, 90, 13)), 0, 0)
        if (name == "nums_ex") out.paste(sheet.crop(Area(100, 0, 6, 13)), 93, 0) else out.paste(sheet.crop(Area(20, 6, 5, 1)), 93, 6)
        s.cut(name, 90, 0, 9, 13)?.let { out.paste(it, 99, 0) }
        return out
    }

    /** Which pixels of a window belong to it; null when the description makes no sense. */
    private fun shape(section: Map<String, String>): BooleanArray? {
        fun numbers(key: String) = Regex("-?\\d+").findAll(section[key].orEmpty()).map { it.value.toIntOrNull() ?: 0 }.toList()
        val counts = numbers("numpoints")
        val points = numbers("pointlist")
        if (counts.isEmpty() || counts.any { it < 3 } || points.size < counts.sum() * 2) return null
        val inside = BooleanArray(W * H)
        var at = 0
        for (n in counts) {
            val p = List(n) { points[2 * (at + it)] to points[2 * (at + it) + 1] }
            at += n
            for (y in 0 until H) for (x in 0 until W) {
                var hit = false
                for (i in p.indices) {
                    val (ax, ay) = p[i]
                    val (bx, by) = p[(i + 1) % n]
                    if ((ay > y + .5) != (by > y + .5) && x + .5 < (bx - ax) * (y + .5 - ay) / (by - ay) + ax) hit = !hit
                }
                if (hit) inside[y * W + x] = true
            }
        }
        return inside.takeIf { i -> i.count { it } > i.size / 5 }
    }
}
