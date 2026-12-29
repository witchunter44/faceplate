// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.faceplate.player.skin.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Classic .wsz skins, with a skin drawn for this test (tools/skins/classic_test_skin.py). */
@RunWith(AndroidJUnit4::class)
class WinampSkinTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val store = SkinStore(test.targetContext)
    private val base = Layout.parse(store.baseLayout)
    private val bytes = test.context.assets.open("classic.wsz").use { it.readBytes() }
    private val files = SkinStore.unzip(bytes.inputStream())
    private fun sheet(name: String) = SkinStore.decode(files.getValue("$name.bmp"))!!
    private fun convert(f: Map<String, ByteArray>) = WinampSkin.convert(f, "Copper_Kettle", base, SkinStore::decode)

    @Test fun everyPictureLandsWhereItBelongs() {
        val (file, out) = convert(files)
        val layout = Layout.parse(store.baseLayout, file.layout)
        assertEquals("Copper Kettle", file.name)
        assertEquals(275, layout.width)
        assertEquals(116 + 116 + 20 + 58 + 38, layout.panelHeight)
        val panel = out.getValue("panel.png")
        val pressed = out.getValue("pressed.png")
        fun same(what: String, r: Raster, id: String, s: String, x: Int, y: Int) = layout.onPanel(layout.elements.getValue(id)).let { a -> assertArrayEquals(what, sheet(s).crop(Area(x, y, a.w, a.h)).px, r.crop(a).px) }
        same("play", panel, "play", "cbuttons", 23, 0)
        same("play pressed", pressed, "play", "cbuttons", 23, 18)
        same("repeat on", pressed, "repeat", "shufrep", 0, 30)
        same("equalizer on", pressed, "eqOn", "eqmain", 69, 119)
        same("presets", panel, "presets", "eqmain", 224, 164)
        assertEquals(28, file.frames.getValue("volume").count)
        assertArrayEquals("volume at its fullest", sheet("volume").crop(Area(0, 27 * 15, 68, 13)).px, out.getValue("volume.png").crop(Area(0, 27 * 13, 68, 13)).px)
        assertArrayEquals("a band at the top", sheet("eqmain").crop(Area(13 + 13 * 15, 164 + 65, 14, 63)).px, out.getValue("bands.png").crop(Area(0, 27 * 63, 14, 63)).px)
        assertEquals("the corner is cut off", 0, panel[0, 0])
        assertEquals(opaque(0x1C120C), panel.mainColor(layout.onPanel(layout.elements.getValue("rows"))))
        assertEquals("#E8C08A", file.colors["text"])
        assertEquals(16, file.spectrum.size)
        assertEquals(19, file.curve.size)
        assertTrue(layout.elements.getValue("cover").hidden)
        assertTrue("letters", file.fonts.getValue("display").chars.toSet().containsAll("AZ09?".toList()))
    }

    @Test fun importedSkinLoadsAndReacts() = runBlocking {
        val id = store.import(bytes.inputStream(), "Copper Kettle")
        try {
            val skin = store.load(id)
            assertEquals("Copper Kettle", skin.name)
            assertEquals("play", skin.hit(Part.PLAYER, 50f, 97f, 4f))
            assertEquals("shuffle", skin.hit(Part.PLAYER, 180f, 96f, 4f))
            assertEquals("band3", skin.hit(Part.EQ, 78f + 54 + 7, 60f, 4f))
            assertEquals("add", skin.hit(Part.LIST_FOOTER, 20f, 15f, 4f))
            assertEquals("just outside the button", "stop", skin.hit(Part.PLAYER, 96f, 108f, 4f))
            // four digits end where the picture of the clock ends
            assertEquals(51f, skin.clock.width("03:21"), .01f)
            assertEquals(60f, skin.clock.width("-03:21"), .01f)
            assertEquals(25f, skin.display.width("ABC D"), .01f)
        } finally { store.delete(id) }
    }

    @Test fun missingSheetsAreDrawnInTheColoursOfTheSkin() = runBlocking {
        for (gone in listOf(setOf("cbuttons"), setOf("eqmain"), setOf("pledit", "pledit.txt"), setOf("volume", "balance", "posbar"), setOf("text", "numbers"), files.keys.map { it.removeSuffix(".bmp") }.toSet() - "main")) {
            val (file, out) = convert(files.filterKeys { it.removeSuffix(".bmp") !in gone && it !in gone })
            val skin = store.preview(file, out.mapValues { SkinStore.png(it.value) })
            assertEquals("without $gone", 275, skin.layout.width)
            val play = skin.layout.onPanel(skin.layout.elements.getValue("play"))
            assertTrue("play can be seen without $gone", out.getValue("panel.png").crop(play).px.toSet().size > 2)
        }
    }

    @Test fun brokenFilesAreRefusedOrSurvived() {
        fun zip(vararg f: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, b) in f) { z.putNextEntry(ZipEntry(n)); z.write(b) } } }.toByteArray()
        for ((name, data) in mapOf("other files" to zip("readme.txt" to ByteArray(9)), "a later Winamp" to zip("skin.xml" to ByteArray(9)), "a broken bitmap" to zip("main.bmp" to ByteArray(500)), "a tiny bitmap" to zip("main.bmp" to files.getValue("playpaus.bmp")))) try {
            runBlocking { store.import(data.inputStream(), "x") }
            fail("$name must be refused")
        } catch (e: SkinException) { assertTrue(e.message!!.isNotEmpty()) }
        // whatever is wrong with the other files, the result can still be shown
        val random = Random(7)
        repeat(60) {
            val damaged = files.mapValues { (name, b) ->
                if (name == "main.bmp") b else when (random.nextInt(5)) {
                    0 -> b.copyOf(random.nextInt(b.size))
                    1 -> b.copyOf().also { c -> repeat(12) { c[random.nextInt(minOf(c.size, 200))] = random.nextInt().toByte() } }
                    2 -> ByteArray(0)
                    else -> b
                }
            }
            val (file, out) = try { convert(damaged) } catch (e: SkinException) { return@repeat }
            runBlocking { store.preview(file, out.mapValues { SkinStore.png(it.value) }) }
        }
    }
}
