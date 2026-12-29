// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.faceplate.player.skin.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Drawing on a template, importing it, sharing it: with the real files and the real graphics of a phone. */
@RunWith(AndroidJUnit4::class)
class SkinTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = SkinStore(context)
    private val layout = Layout.parse(store.baseLayout)
    private val template = Template(context, layout)
    private val base = BaseSkin(store.raster("deck2000", "panel.png")!!, store.raster("deck2000", "pressed.png")!!, store.raster("deck2000", "strip.png")!!, 1)

    /** Goes through a real PNG, as every drawing does. */
    private fun through(r: Raster) = SkinStore.decode(SkinStore.png(r))!!

    private fun paint(d: Int, seed: Int): Raster {
        val r = Raster(layout.width * d, layout.sheetHeight * d)
        val random = Random(seed)
        for (y in 0 until r.h) for (x in 0 until r.w) r[x, y] = argb(255, 60 + (x / d + y / d) % 30, 30 + random.nextInt(8), 90 + (y / d) % 40)
        for (e in layout.elements.values) r.fill(SkinMaker.scaled(layout.onPanel(e), d), argb(255, random.nextInt(200), random.nextInt(120), random.nextInt(120)))
        return r
    }

    private fun build(sheet: Raster, pressed: Raster? = null, map: Raster? = null, fill: Fill = Fill.BASE): Parts {
        val d = sheet.w / layout.width
        return SkinBuilder.build("Test", "", layout, SheetReader.read(sheet, template.raster(Sheet.PANEL, d), layout), pressed?.let { SheetReader.read(it, template.raster(Sheet.PRESSED, d), layout) }, map?.let { MapColors.read(it, layout) }, null, fill, base, "deck2000")
    }

    private fun files(p: Parts) = buildMap {
        put("panel.png", SkinStore.png(p.panel)); put("pressed.png", SkinStore.png(p.pressed)); put("strip.png", SkinStore.png(p.strip))
        p.map?.let { put("map.png", SkinStore.png(it)) }
        p.clock?.let { put("clock.png", SkinStore.png(it.sheet)) }
    }

    @Test fun aPaintedSheetComesBackPixelForPixel() {
        for (d in listOf(1, 4)) {
            val sheet = paint(d, d)
            val pressed = paint(d, d + 10)
            val parts = build(through(SheetReader.normalize(sheet, layout)), through(pressed))
            assertArrayEquals("panel at $d", sheet.crop(Area(0, 0, layout.width * d, layout.panelHeight * d)).px, parts.panel.px)
            for (e in layout.elements.values) if (e.type != Kind.ROLL) SkinMaker.scaled(layout.onPanel(e), d).let { assertArrayEquals(e.name, pressed.crop(it).px, parts.pressed.crop(it).px) }
        }
    }

    @Test fun anUntouchedTemplateIsNotASkin() {
        val empty = through(template.raster(Sheet.PANEL, 4))
        try {
            build(empty)
            fail("An empty sheet must be refused")
        } catch (e: SkinException) {
            assertTrue(e.message!!.contains("Nothing"))
        }
    }

    @Test fun guidesDisappearAndEmptyPlacesComeFromTheDefaultSkin() {
        val d = 4
        val sheet = template.raster(Sheet.PANEL, d)
        val play = SkinMaker.scaled(layout.onPanel(layout.elements.getValue("play")), d)
        val red = argb(255, 200, 20, 20)
        // somebody painted inside the lines and left the lines themselves
        sheet.fill(Area(play.x + 2, play.y + 2, play.w - 4, play.h - 4), red)
        val parts = build(through(sheet))
        assertTrue("the blue line around Play is gone", parts.panel.crop(play).px.all { it == red })
        val stop = layout.onPanel(layout.elements.getValue("stop"))
        assertArrayEquals(base.panel.crop(stop).enlarged(d).px, parts.panel.crop(SkinMaker.scaled(stop, d)).px)
        assertFalse("no guide is left anywhere", parts.panel.px.any { it == Template.GUIDE })
    }

    @Test fun wellsBecomeColours() {
        val d = 4
        val sheet = paint(d, 3)
        val ink = argb(255, 255, 230, 40)
        sheet.fill(SkinMaker.scaled(layout.elements.getValue("visual").let(layout::onPanel), d), argb(255, 0, 0, 20))
        sheet.fill(SkinMaker.scaled(layout.wellArea("display").moved(0, layout.panelHeight), d), ink)
        val skin = runBlocking { build(through(sheet)).let { store.preview(it.file, files(it)) } }
        assertEquals(ink, skin.colors.display)
    }

    @Test fun aMovedRoundButtonAnswersWhereItIsPainted() {
        val d = 4
        val map = MapColors.draw(layout, d)
        val old = layout.onPanel(layout.elements.getValue("play"))
        map.fill(SkinMaker.scaled(old, d), -1)
        // a disc of 20 units across, over the empty corner of the playlist title
        val part = Part.LIST_TITLE
        val cx = 200
        val cy = layout.top(part) + 9
        for (y in -8..8) for (x in -8..8) if (x * x + y * y <= 64) map.fill(Area((cx + x) * d, (cy + y) * d, d, d), MapColors.color("play"))
        val parts = build(through(paint(d, 5)), map = through(map))
        val skin = runBlocking { store.preview(parts.file, files(parts)) }
        assertEquals("play", skin.hit(part, 200f, 9f, 0f))
        assertEquals("rollList", skin.hit(part, 193f, 2f, 0f))
        assertFalse(skin.hit(Part.PLAYER, old.x + 5f, old.y + 5f, 0f) == "play")
    }

    @Test fun paintedDigitsBecomeTheClock() {
        val d = 4
        val sheet = paint(d, 6)
        val pressed = template.raster(Sheet.PRESSED, d)
        for (i in 0 until 10) DigitCells.cell(layout, i).let { a ->
            pressed.fill(SkinMaker.scaled(a, d), argb(255, 20, 20, 60))
            pressed.fill(SkinMaker.scaled(Area(a.x + 3, a.y + 3, a.w - 6, a.h - 6), d), argb(255, 250, 200, 0))
        }
        val clock = build(through(sheet), through(pressed)).clock
        assertNotNull(clock)
        assertTrue(clock!!.chars.startsWith("0123456789"))
        assertEquals(argb(255, 250, 200, 0), clock.sheet[7 * d, 10 * d])
        assertEquals(0, clock.sheet[d, d] ushr 24)
    }

    @Test fun aSkinSurvivesBeingShared() = runBlocking {
        val parts = build(through(paint(1, 7)))
        val font = context.assets.open("fonts/ostry-gro-11.ttf").use { it.readBytes() }
        val file = parts.file.copy(name = "Shared one", fonts = mapOf("display" to FontSpec("own.ttf", 12f)))
        val id = store.newId("Shared one")
        try {
            store.save(id, file, files(parts) + ("own.ttf" to font))
            val zip = ByteArrayOutputStream().also { store.export(id, it) }.toByteArray()
            val copy = store.import(zip.inputStream())
            try {
                assertFalse(id == copy)
                val skin = store.load(copy)
                assertEquals("Shared one", skin.name)
                assertEquals(12f, (skin.display as OutlineFont).size)
                assertArrayEquals(parts.panel.px, store.raster(copy, "panel.png")!!.px)
            } finally { store.delete(copy) }
        } finally { store.delete(id) }
    }

    @Test fun brokenAndMaliciousFilesAreRefused() = runBlocking {
        fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b) } } }.toByteArray()
        val panel = SkinStore.png(Raster(270, layout.panelHeight))
        val name = """{"name":"x"}""".encodeToByteArray()
        val bad = listOf(
            "random" to Random(1).nextBytes(5000), "empty" to ByteArray(0), "no panel" to zip("skin.json" to name), "no json" to zip("panel.png" to panel),
            "bad json" to zip("skin.json" to "{{{".encodeToByteArray(), "panel.png" to panel), "tiny panel" to zip("skin.json" to name, "panel.png" to SkinStore.png(Raster(10, 10))),
            "cut off" to zip("skin.json" to name, "panel.png" to panel).let { it.copyOf(it.size / 3) },
            "impossible size" to zip("skin.json" to """{"name":"x","layout":{"width":99999}}""".encodeToByteArray(), "panel.png" to panel),
        )
        for ((what, bytes) in bad) try {
            val id = store.import(bytes.inputStream())
            store.delete(id)
            fail("$what was accepted")
        } catch (e: SkinException) { assertTrue(e.message!!.isNotEmpty()) }
        // a path that wants to leave the folder is refused by Android 14 and newer; before that it ends up as a plain name
        val id = try { store.import(zip("../../skin.json" to name, "../../../panel.png" to panel).inputStream()) } catch (e: SkinException) { "" }
        if (id.isNotEmpty()) {
            assertTrue(store.folder(id).resolve("panel.png").exists())
            store.delete(id)
        }
        assertFalse(context.filesDir.parentFile!!.resolve("panel.png").exists() || context.filesDir.resolve("panel.png").exists())
        assertEquals("a skin that is gone falls back to the default", "deck2000", store.load("my-nothing").id)
    }

    @Test fun templatesCanBeWritten() {
        for (sheet in Sheet.entries) {
            val r = template.raster(sheet, 4)
            assertEquals(1080, r.w)
            assertEquals(layout.sheetHeight * 4, r.h)
            assertTrue("${sheet.title} is not empty", r.px.count { it != -1 } > 5000)
        }
        val pdf = ByteArrayOutputStream().also { template.pdf(Sheet.entries.filter { it != Sheet.MAP }, false, it) }.toByteArray()
        assertEquals("%PDF", String(pdf, 0, 4))
        // the same files as in docs/templates; tools/templates.sh fetches them
        val out = File(context.cacheDir, "templates").apply { mkdirs() }
        for (sheet in Sheet.entries) {
            val name = "sheet${sheet.number}-${sheet.title.lowercase()}"
            File(out, "$name.png").writeBytes(SkinStore.png(template.raster(sheet, 4)))
            File(out, "$name-small.png").writeBytes(SkinStore.png(template.raster(sheet, 1)))
        }
        for ((name, letter) in listOf("print-a4" to false, "print-letter" to true)) File(out, "$name.pdf").outputStream().use { template.pdf(Sheet.entries.filter { it != Sheet.MAP }, letter, it) }
        assertTrue(BitmapFactory.decodeByteArray(SkinStore.png(template.raster(Sheet.PANEL, 1)), 0, 1, null) == null)
    }

    /** Edits the default skin, writes what it looks like, saves it and loads it again. */
    @Test fun anEditedSkinIsSavedAndComesBack() = runBlocking {
        val editor = store.editor("deck2000")
        fun move(id: String, x: Int, y: Int) = id to editor.settle(id, editor.layout.onPanel(editor.layout.elements.getValue(id)).copy(x = x, y = y))
        val t = System.nanoTime()
        val made = editor.apply(Edits(elements = mapOf(move("cover", 140, 230), move("play", 60, 225), move("stop", 220, 225), move("menu", 40, 400), "shuffle" to editor.layout.elements.getValue("shuffle").copy(hidden = true)), wiped = listOf(Area(28, 214, 16, 70))))
        android.util.Log.i("Faceplate", "Edited in ${(System.nanoTime() - t) / 1_000_000} ms")
        java.io.File(context.cacheDir, "edited.png").writeBytes(SkinStore.png(made.pictures.getValue("panel.png")))
        val id = store.newId("edited test")
        try {
            store.save(id, made.file, store.files("deck2000") + made.pictures.mapValues { SkinStore.png(it.value) })
            val skin = store.load(id)
            assertEquals(id, skin.id)
            assertEquals(made.layout.elements, skin.layout.elements)
            assertEquals("play", skin.hit(Part.EQ, 60 + 19f, 225 - 172 + 18f, 5f))
            assertEquals("menu", skin.hit(skin.layout.elements.getValue("menu").part, 50f, skin.layout.elements.getValue("menu").y + 5f, 5f))
        } finally {
            store.delete(id)
        }
    }

    /** All six: complete, readable, nothing outside its part, and every one of them can be taken apart in the editor. */
    @Test fun everyBuiltInSkinIsSound() = runBlocking {
        assertEquals(SkinStore.BUILT_IN.map { it.first }, store.list().filter { it.builtIn }.map { it.id })
        val problems = ArrayList<String>()
        for ((id, _) in SkinStore.BUILT_IN) {
            val skin = store.load(id)
            val c = skin.colors
            fun least(what: String, value: Double, limit: Double) { if (value < limit) problems += "$id: $what ${"%.1f".format(value)}" }
            least("list text", contrast(c.text, c.list), 4.5)
            least("faint text", contrast(c.dim, c.list), 3.0)
            least("playing", contrast(c.playing, c.list), 4.5)
            least("chosen row", contrast(readable(c.text, c.selection), c.selection), 4.5)
            least("display", contrast(c.display, c.glass), 4.5)
            least("button", contrast(c.buttonText, c.button), 4.5)
            val raw = context.assets.open("skins/$id/skin.json").use { Layout.json.decodeFromString<SkinFile>(it.readBytes().decodeToString()) }
            val wanted = Layout.json.parseToJsonElement(store.baseLayout).let { Layout.merge(it as kotlinx.serialization.json.JsonObject, raw.layout ?: kotlinx.serialization.json.JsonObject(emptyMap())) }.let { Layout.json.decodeFromJsonElement(Layout.serializer(), it) }
            // nothing had to be pushed back inside, and no two buttons cover each other
            for ((name, e) in wanted.elements) if (skin.layout.elements[name] != e) problems += "$id: $name lies outside"
            val touch = wanted.elements.filter { it.value.type in setOf(Kind.BUTTON, Kind.TOGGLE) }.toList()
            for ((n, a) in touch) for ((m, b) in touch) if (n < m && a.part == b.part && a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h) problems += "$id: $n covers $m"
            for ((name, a) in wanted.elements) if (a.type == Kind.BUTTON || a.type == Kind.TOGGLE) {
                val hit = skin.hit(a.part, a.x + a.w / 2f, a.y + a.h / 2f, 4f)
                if (hit != name) problems += "$id: touching $name reaches $hit"
            }
            // no line that is painted at an end of the list may turn up again in its middle
            val inside = skin.panel.bitmap.toRaster().let { p -> val d = p.w / 270; List(skin.layout.list.body - skin.edges.first - skin.edges.second) { y -> p.crop(Area(27 * d, (skin.layout.top(Part.LIST_BODY) + skin.edges.first + y) * d, 216 * d, d)).mainColor(Area(0, 0, 216 * d, d)) } }
            if (inside.any { difference(it, inside[inside.size / 2]) > 60 }) problems += "$id: a line in the middle of the list"
            for ((name, f) in raw.frames) skin.frames.getValue(name).let { (sprite, count) -> if (sprite.height % count != 0 || f.count != count) problems += "$id: film of $name" }
            val editor = store.editor(id)
            val play = editor.layout.elements.getValue("play")
            val made = editor.apply(Edits(elements = mapOf("play" to editor.settle("play", editor.layout.onPanel(play).copy(y = editor.layout.top(Part.LIST_TITLE) - 60))), hue = 40))
            val again = store.preview(made.file, emptyMap(), made.pictures)
            if (again.layout.elements["seek"] != skin.layout.elements["seek"] || again.layout.elements["cover"] != skin.layout.elements["cover"]) problems += "$id: the editor lost something"
            java.io.File(context.cacheDir, "edited-$id.png").writeBytes(SkinStore.png(made.pictures.getValue("panel.png")))
        }
        assertEquals("", problems.joinToString("\n"))
    }
}
