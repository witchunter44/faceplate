// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import app.faceplate.player.skin.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Taking a skin apart and putting it together again. */
class SkinEditorTest {
    private val json = File("../skin/assets/layout.json").readText()
    private val layout = Layout.parse(json)
    private val case = argb(255, 90, 100, 120)

    /** A grey case; every thing on it has a colour of its own, a dark outline and a mark in the middle. */
    private fun panel(d: Int): Raster {
        val r = Raster(layout.width * d, layout.panelHeight * d)
        r.px.fill(case)
        val random = Random(5)
        for ((_, e) in layout.elements) if (e.type != Kind.ROLL) {
            val a = SkinMaker.scaled(layout.onPanel(e), d)
            r.fill(a, opaque(0))
            r.fill(Area(a.x + d, a.y + d, a.w - 2 * d, a.h - 2 * d), argb(255, 100 + random.nextInt(150), random.nextInt(255), random.nextInt(90)))
            if (e.type == Kind.BUTTON) r.fill(Area(a.x + a.w / 2 - d, a.y + a.h / 2 - d, 2 * d, 2 * d), -1)
        }
        return r
    }

    private fun editor(d: Int, map: Raster? = null): Pair<SkinEditor, Raster> {
        val p = panel(d)
        val colors = SkinMaker.colors(p, null, layout, d)
        val strip = Raster(layout.width * d, layout.strip * d).also { SkinMaker.knobs(it, layout, d, colors) }
        return SkinEditor(SkinFile(name = "Test", shapes = map != null), layout, p, SkinMaker.pressed(p, layout, d, colors), strip, SkinMaker.window(colors), map, emptyMap(), colors, false) to p
    }

    private fun Raster.at(a: Area, d: Int) = crop(SkinMaker.scaled(a, d))

    @Test fun `nothing changed means the same pictures`() {
        val (editor, panel) = editor(2)
        val r = editor.apply(Edits())
        assertArrayEquals(panel.px, r.pictures.getValue("panel.png").px)
        assertEquals(null, r.file.layout)
    }

    @Test fun `a button moves with its picture and leaves the case behind`() {
        for (d in listOf(1, 3)) {
            val (editor, panel) = editor(d)
            val play = layout.elements.getValue("play")
            val new = editor.settle("play", Area(120, 172 + 90, play.w, play.h))
            assertEquals("eq", new.`in`)
            val r = editor.apply(Edits(elements = mapOf("play" to new)))
            val face = r.pictures.getValue("panel.png")
            assertArrayEquals(panel.at(layout.onPanel(play), d).px, face.at(r.layout.onPanel(new), d).px)
            assertTrue("the case is whole again", face.at(layout.onPanel(play), d).px.all { difference(it, case) < 4 })
            // everything else is untouched
            for ((id, e) in layout.elements) if (id != "play" && e.type != Kind.ROLL && !overlap(layout.onPanel(e), r.layout.onPanel(new))) assertArrayEquals(id, panel.at(layout.onPanel(e), d).px, face.at(layout.onPanel(e), d).px)
            // the layout that is written down leads to the same place
            assertEquals(new, Layout.parse(json, r.file.layout).elements["play"])
        }
    }

    private fun overlap(a: Area, b: Area) = a.x < b.right && b.x < a.right && a.y < b.bottom && b.y < a.bottom

    @Test fun `a larger button keeps its edges and its sign`() {
        val (editor, panel) = editor(2)
        val play = layout.elements.getValue("play")
        val a = layout.onPanel(play)
        val new = editor.settle("play", a.copy(w = 70, h = 20))
        val face = editor.apply(Edits(elements = mapOf("play" to new, "pause" to layout.elements.getValue("pause").copy(hidden = true)))).let { it.pictures.getValue("panel.png").at(it.layout.onPanel(new), 2) }
        val old = panel.at(a, 2)
        assertEquals(old[2, 2], face[2, 2])
        assertEquals(opaque(0), face[0, 0])
        assertEquals(opaque(0), face[face.w - 1, face.h - 1])
        assertEquals("the sign is neither lost nor smeared", old.px.count { it == -1 }, face.px.count { it == -1 })
    }

    @Test fun `things stay inside the panel and away from the growing list`() {
        val (editor, _) = editor(1)
        val random = Random(1)
        for ((id, e) in layout.elements) if (editor.canMove(id)) repeat(60) {
            val n = editor.settle(id, Area(random.nextInt(-200, 500), random.nextInt(-200, 800), random.nextInt(1, 400), random.nextInt(1, 300)))
            assertTrue(id, n.x >= 0 && n.y >= 0 && n.x + n.w <= layout.width && n.y + n.h <= layout.height(n.part))
            assertFalse(id, n.part == Part.LIST_BODY)
            assertTrue(id, n.w >= minOf(e.w, 6) && n.h >= minOf(e.h, 6))
        }
    }

    @Test fun `own pictures, hidden things and touch shapes`() {
        val map = MapColors.draw(layout, 1)
        val (editor, _) = editor(1, map)
        val red = Raster(10, 10).also { it.px.fill(argb(255, 255, 0, 0)) }
        val stop = layout.elements.getValue("stop")
        val next = editor.settle("next", layout.onPanel(layout.elements.getValue("next")).copy(y = 180, h = 12))
        val r = editor.apply(Edits(art = mapOf("play" to red), elements = mapOf("stop" to stop.copy(hidden = true), "next" to next)))
        assertTrue(r.pictures.getValue("panel.png").at(layout.onPanel(layout.elements.getValue("play")), 1).px.all { it == argb(255, 255, 0, 0) })
        assertFalse("pressing it can be seen", r.pictures.getValue("pressed.png").at(layout.onPanel(layout.elements.getValue("play")), 1).px.all { it == argb(255, 255, 0, 0) })
        val shapes = MapColors.read(r.pictures.getValue("map.png"), layout)
        assertTrue(shapes.elements.getValue("stop").hidden)
        assertEquals(next.area, shapes.elements.getValue("next").area)
        assertEquals(true, r.file.layout?.let { Layout.parse(json, it).elements.getValue("stop").hidden })
    }

    @Test fun `colours turn around the circle and grey stays grey`() {
        assertEquals(argb(255, 90, 90, 90), Tint(120, 100, 0).of(argb(255, 90, 90, 90)))
        assertEquals(argb(77, 10, 200, 30), Tint(0, 100, 0).of(argb(77, 10, 200, 30)))
        val grey = Tint(0, 0, 0).of(argb(255, 200, 30, 60))
        assertEquals(grey shr 16 and 255, grey and 255)
        for (c in listOf(argb(255, 12, 200, 90), argb(255, 255, 128, 0), argb(255, 1, 2, 250), -1, opaque(0))) hsv(c).let { assertTrue(difference(rgb(it[0], it[1], it[2]), c) <= 1) }
        val (editor, _) = editor(1)
        val r = editor.apply(Edits(colors = mapOf("accent" to argb(255, 1, 2, 3)), hue = 40))
        assertEquals("#010203", r.file.colors.getValue("accent").lowercase())
    }
}
