// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.faceplate.player.skin.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.random.Random

/** A printed, painted sheet, photographed at an angle in bad light. */
@RunWith(AndroidJUnit4::class)
class PhotoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = SkinStore(context)
    private val layout = Layout.parse(store.baseLayout)
    private val template = Template(context, layout)

    private class Shot(val photo: Raster, val corners: List<Spot>)

    private val colors = mapOf(
        "play" to argb(255, 200, 40, 40), "stop" to argb(255, 30, 120, 60), "cover" to argb(255, 40, 60, 160), "visual" to argb(255, 20, 20, 24),
        "rows" to argb(255, 250, 210, 60), "library" to argb(255, 120, 60, 150), "seek" to argb(255, 90, 90, 90),
    )

    /** [corners]: where the corners of an A4 page land in a photo of 1500 x 2000 pixels. */
    private fun shoot(corners: FloatArray, w: Int = 1500, h: Int = 2000, shade: Boolean = true, table: Int = Color.rgb(96, 70, 48), quality: Int = 85): Shot {
        val pw = 595f
        val ph = 842f
        val z = 3f
        val page = Bitmap.createBitmap((pw * z).toInt(), (ph * z).toInt(), Bitmap.Config.ARGB_8888)
        page.eraseColor(Color.WHITE)
        val c = Canvas(page)
        c.scale(z, z)
        template.page(c, Sheet.PANEL, pw, ph)
        val u = minOf((pw - 2 * Template.SIDE) / (layout.width + 2 * Template.PAPER_MARGIN), (ph - Template.TOP - Template.SIDE) / (layout.sheetHeight + 2 * Template.PAPER_MARGIN))
        val left = (pw - layout.width * u) / 2
        val top = Template.TOP + Template.PAPER_MARGIN * u
        for ((id, color) in colors) layout.onPanel(layout.elements.getValue(id)).let { a -> c.drawRect(left + a.x * u, top + a.y * u, left + a.right * u, top + a.bottom * u, Paint().apply { this.color = color }) }

        val m = Matrix()
        m.setPolyToPoly(floatArrayOf(0f, 0f, pw * z, 0f, pw * z, ph * z, 0f, ph * z), 0, corners, 0, 4)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.eraseColor(table)
        Canvas(out).apply {
            drawBitmap(page, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            // warm light from one side
            if (shade) drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.rgb(250, 240, 222), Color.rgb(150, 142, 130), Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            })
        }
        val r = out.toRaster()
        val random = Random(5)
        for (i in r.px.indices) { val n = random.nextInt(-5, 6); val p = r.px[i]; r.px[i] = argb(255, (p shr 16 and 255) + n, (p shr 8 and 255) + n, (p and 255) + n) }
        val jpg = ByteArrayOutputStream().also { r.toBitmap().compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        val points = FloatArray(8)
        Template.marks(layout).forEachIndexed { i, (x, y) -> points[2 * i] = (left + x * u) * z; points[2 * i + 1] = (top + y * u) * z }
        m.mapPoints(points)
        return Shot(SkinStore.photo(jpg)!!, List(4) { Spot(points[2 * it] - .5, points[2 * it + 1] - .5) })
    }

    private fun check(shot: Shot, limit: Double = 3.0) {
        val found = PhotoReader.find(shot.photo, layout)
        assertNotNull("the marks must be found", found)
        found!!.zip(shot.corners).forEachIndexed { i, (a, b) -> assertTrue("corner $i is ${hypot(a.x - b.x, a.y - b.y)} px off", hypot(a.x - b.x, a.y - b.y) < limit) }
        val d = 4
        val flat = PhotoReader.straighten(shot.photo, found, layout, d)
        val sheet = SheetReader.read(flat, template.raster(Sheet.PANEL, d), layout, paper = true)
        for ((id, color) in colors) {
            val a = SkinMaker.scaled(layout.onPanel(layout.elements.getValue(id)), d)
            val seen = sheet.picture.mainColor(Area(a.x + 8, a.y + 8, a.w - 16, a.h - 16))
            assertTrue("$id was ${formatColor(color)}, became ${formatColor(seen)}", difference(color, seen) < 48)
            assertTrue("$id counts as painted", id in sheet.painted)
            // the edges lie where they were painted: half a unit outside is no longer the colour
            for (y in listOf(a.y + a.h / 2)) {
                assertTrue("$id left edge inside", difference(flat[a.x + 5, y], seen) < 70)
                assertTrue("$id left edge outside", difference(flat[a.x - 5, y], seen) > 25)
                assertTrue("$id right edge inside", difference(flat[a.right - 6, y], seen) < 70)
            }
        }
        val untouched = sheet.painted - colors.keys - setOf("rollPlayer", "rollEq", "rollList")
        assertEquals("nothing else was painted", emptySet<String>(), untouched)
    }

    @Test fun straightFromAbove() = check(shoot(floatArrayOf(120f, 80f, 1380f, 90f, 1390f, 1880f, 110f, 1870f)))
    @Test fun atAnAngle() = check(shoot(floatArrayOf(260f, 200f, 1250f, 140f, 1440f, 1860f, 90f, 1780f)))
    @Test fun turnedOnTheTable() = check(shoot(floatArrayOf(420f, 120f, 1400f, 420f, 1010f, 1850f, 60f, 1500f)))
    @Test fun upsideDown() = check(shoot(floatArrayOf(1380f, 1880f, 120f, 1870f, 130f, 90f, 1370f, 80f)))
    @Test fun lyingSideways() = check(shoot(floatArrayOf(1900f, 90f, 1910f, 1410f, 80f, 1400f, 100f, 100f), 2000, 1500))
    @Test fun onAWhiteTable() = check(shoot(floatArrayOf(200f, 160f, 1330f, 150f, 1360f, 1800f, 170f, 1790f), table = Color.rgb(225, 224, 220)))
    @Test fun aFlatScan() = check(shoot(floatArrayOf(0f, 0f, 1653f, 0f, 1653f, 2339f, 0f, 2339f), 1653, 2339, shade = false))

    @Test fun picturesWithoutMarksAreNotSheets() {
        val random = Random(3)
        val noise = Raster(900, 1200)
        for (y in 0 until 1200) for (x in 0 until 900) noise[x, y] = argb(255, (x / 40 + y / 40) % 2 * 200 + random.nextInt(40), x / 5, y / 6)
        assertNull(PhotoReader.find(noise, layout))
        assertNull(PhotoReader.find(Raster(500, 800).also { it.px.fill(-1) }, layout))
        assertNull("a template without paper has no marks", PhotoReader.find(template.raster(Sheet.PANEL, 4), layout))
    }

    /** The painted sheet is full of squares; one of them must not be taken for the corner that a thumb covers. */
    @Test fun aCoveredCornerIsNotGuessed() {
        val shot = shoot(floatArrayOf(260f, 200f, 1250f, 140f, 1440f, 1860f, 90f, 1780f))
        for (c in shot.corners) {
            val covered = shot.photo.copy()
            covered.fill(Area(c.x.toInt() - 40, c.y.toInt() - 40, 80, 80), argb(255, 220, 180, 150))
            assertNull(PhotoReader.find(covered, layout))
        }
    }

    @Test fun cornersSetByHandWorkToo() {
        val shot = shoot(floatArrayOf(260f, 200f, 1250f, 140f, 1440f, 1860f, 90f, 1780f))
        val random = Random(1)
        val roughly = shot.corners.map { Spot(it.x + random.nextInt(-3, 4), it.y + random.nextInt(-3, 4)) }
        shot.corners[0].let { shot.photo.fill(Area(it.x.toInt() - 40, it.y.toInt() - 40, 80, 80), argb(255, 220, 180, 150)) }
        val flat = PhotoReader.straighten(shot.photo, roughly, layout)
        for ((id, color) in colors) {
            val a = SkinMaker.scaled(layout.onPanel(layout.elements.getValue(id)), 4)
            assertTrue(id, difference(color, flat.mainColor(Area(a.x + 12, a.y + 12, a.w - 24, a.h - 24))) < 48)
        }
    }
}
