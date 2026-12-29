// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Layout
import app.faceplate.player.skin.MapColors
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.Raster
import app.faceplate.player.skin.SkinBuilder
import app.faceplate.player.skin.SkinMaker
import app.faceplate.player.skin.argb
import app.faceplate.player.skin.contrast
import app.faceplate.player.skin.parseColor
import app.faceplate.player.skin.readable
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkinPartsTest {
    private val json = File("../skin/assets/layout.json").readText()
    private val layout = Layout.parse(json)

    @Test fun `everything in the default layout is inside its part and nothing overlaps`() {
        for (part in Part.entries) {
            val here = layout.visible(part).filter { it.value.kind != "roll" }.entries.toList()
            for ((id, e) in here) assertTrue(id, e.x >= 0 && e.y >= 0 && e.x + e.w <= layout.width && e.y + e.h <= layout.height(part))
            for (i in here.indices) for (j in i + 1 until here.size) {
                val a = here[i].value.area
                val b = here[j].value.area
                assertFalse("${here[i].key} and ${here[j].key} overlap", a.x < b.right && b.x < a.right && a.y < b.bottom && b.y < a.bottom)
            }
        }
    }

    @Test fun `a patch changes only what it names and comes back out the same`() {
        val moved = layout.copy(elements = layout.elements.mapValues { (id, e) -> if (id == "play") e.copy(x = 3, w = 50) else if (id == "stop") e.copy(hidden = true) else e })
        val patch = SkinBuilder.patch(layout, moved)
        assertEquals(setOf("play", "stop"), patch["elements"]!!.jsonObject.keys)
        assertEquals(moved.checked(), Layout.parse(json, patch))
    }

    @Test fun `a layout with nonsense in it stays inside the panel`() {
        val patch = Layout.json.parseToJsonElement("""{"elements":{"play":{"x":-50,"y":9999,"w":5000,"h":0},"next":{"in":"nowhere"}}}""").jsonObject
        val e = Layout.parse(json, patch).elements.getValue("play")
        assertTrue(e.x >= 0 && e.y + e.h <= layout.player.height && e.w <= layout.width && e.h >= 1)
    }

    @Test fun `every thing on the panel has a colour of its own on the map`() {
        val known = MapColors.of(layout.elements.keys)
        assertEquals(layout.elements.size, known.size)
        assertFalse(known.keys.any { it == 0 || it == -1 })
    }

    @Test fun `the map brings back the layout it was drawn from`() {
        for (d in listOf(1, 4)) {
            val read = MapColors.read(MapColors.draw(layout, d), layout)
            assertEquals(emptyList<String>(), read.missing)
            for ((id, e) in layout.elements) if (e.kind != "roll") assertEquals("$id at $d", layout.onPanel(e), Layout::onPanel.invoke(layout, read.elements.getValue(id)))
        }
    }

    @Test fun `the map finds a thing in another part and hides what was rubbed out`() {
        val map = MapColors.draw(layout, 4)
        val play = layout.onPanel(layout.elements.getValue("play"))
        val stop = layout.onPanel(layout.elements.getValue("stop"))
        map.fill(SkinMaker.scaled(play, 4), -1)
        map.fill(SkinMaker.scaled(stop, 4), -1)
        val to = Area(100, layout.top(Part.LIST_FOOTER) + 2, 20, 10)
        map.fill(SkinMaker.scaled(to, 4), MapColors.color("play"))
        val read = MapColors.read(map, layout)
        assertEquals(Part.LIST_FOOTER, read.elements.getValue("play").part)
        assertEquals(to, layout.onPanel(read.elements.getValue("play")))
        assertTrue(read.elements.getValue("stop").hidden)
        assertEquals(listOf("stop"), read.missing)
    }

    @Test fun `changing the size of a button keeps its edges and its middle`() {
        val r = Raster(38, 36)
        for (y in 0 until 36) for (x in 0 until 38) r[x, y] = argb(255, x * 6, y * 6, 40)
        val big = r.stretched(60, 50, 3)
        assertEquals(r[0, 0], big[0, 0]); assertEquals(r[37, 35], big[59, 49]); assertEquals(r[19, 18], big[30, 25])
        val small = r.stretched(30, 28, 3)
        assertEquals(r[2, 2], small[2, 2]); assertEquals(r[36, 34], small[28, 26])
        assertArrayEquals(r.px, r.stretched(38, 36, 3).px)
    }

    @Test fun `a round button is found inside its field`() {
        val case = argb(255, 240, 200, 60)
        val red = argb(255, 200, 40, 40)
        val r = Raster(60, 40).also { it.px.fill(case) }
        for (y in 0 until 40) for (x in 0 until 60) if ((x - 30) * (x - 30) + (y - 20) * (y - 20) <= 14 * 14) r[x, y] = red
        val a = Area(14, 4, 32, 32)
        val deep = SkinMaker.depth(r, a, 4)
        for (y in 0 until a.h) for (x in 0 until a.w) assertEquals(r[a.x + x, a.y + y] == red, deep[y * a.w + x] > 0)
        val pressed = r.copy()
        SkinMaker.press(r, pressed, a, 2)
        assertEquals("the case next to the button stays as it was", case, pressed[a.x, a.y])
        assertTrue(pressed[30, 20] != red)
    }

    @Test fun `holes are filled with what is around them`() {
        val r = Raster(9, 9).also { it.px.fill(argb(255, 10, 200, 30)) }
        val mask = BooleanArray(81) { it % 9 in 2..6 && it / 9 in 2..6 }
        for (i in mask.indices) if (mask[i]) r.px[i] = -1
        r.heal(mask)
        assertTrue(r.px.all { it == argb(255, 10, 200, 30) })
    }

    @Test fun `text can always be read`() {
        for (ground in listOf(0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFFFFFF00, 0xFF2030A0).map { it.toInt() }) for (ink in listOf(0xFF101010, 0xFFEEEEEE, 0xFF7F7F7F, 0xFF00E000).map { it.toInt() })
            assertTrue(contrast(readable(ink, ground), ground) >= 4.5)
        assertEquals(argb(255, 255, 0, 170), parseColor("#f0a"))
        assertEquals(null, parseColor("red"))
    }
}
