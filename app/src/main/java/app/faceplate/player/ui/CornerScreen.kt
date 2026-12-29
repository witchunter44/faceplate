// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.faceplate.player.app
import app.faceplate.player.skin.Raster
import app.faceplate.player.skin.Sheet
import app.faceplate.player.skin.Spot
import app.faceplate.player.skin.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** A photo whose corners somebody has to point at. */
class Corners(val sheet: Sheet, val uri: Uri, picture: Raster, points: List<Spot>?) {
    var turns = 0
        private set
    var picture by mutableStateOf(picture)
    var bitmap: Bitmap by mutableStateOf(picture.toBitmap())
    /** In pixels of the picture: top left, top right, bottom right, bottom left. */
    var points by mutableStateOf(points ?: inset(picture))

    fun turn() {
        turns = (turns + 1) % 4
        val old = picture
        val r = Raster(old.h, old.w)
        for (y in 0 until old.h) for (x in 0 until old.w) r[old.h - 1 - y, x] = old[x, y]
        picture = r
        bitmap = r.toBitmap()
        // the points stay on their marks, but each one now means the next corner
        points = points.map { Spot(old.h - 1 - it.y, it.x) }.let { listOf(it[3], it[0], it[1], it[2]) }
    }

    private companion object {
        fun inset(r: Raster) = listOf(.12 to .1, .88 to .1, .88 to .9, .12 to .9).map { Spot(r.w * it.first, r.h * it.second) }
    }
}

@Composable
fun CornerScreen(shop: Workshop, nav: Nav) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    val job = shop.corners ?: return
    var held by remember { mutableIntStateOf(-1) }
    Window("Set the corners", nav::back) {
        Note("Drag each cross to the middle of the black mark nearest to it. The title of the sheet should be at the top: use TURN if it is not.")
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.un).plateWell()) {
            Canvas(
                Modifier.fillMaxSize().padding(6.un).clipToBounds().semantics { contentDescription = "Photo with four corners to drag" }.pointerInput(job, job.bitmap) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val f = Fit(size.width.toFloat(), size.height.toFloat(), job.bitmap)
                        val i = job.points.indices.minBy { hypot(f.x(job.points[it].x) - down.position.x, f.y(job.points[it].y) - down.position.y) }
                        // the finger may lie beside the cross: it moves along without jumping
                        val dx = f.x(job.points[i].x) - down.position.x
                        val dy = f.y(job.points[i].y) - down.position.y
                        if (hypot(dx, dy) > 72.dp.toPx()) return@awaitEachGesture
                        held = i
                        down.consume()
                        drag(down.id) { change ->
                            change.consume()
                            val spot = Spot(((change.position.x + dx - f.left) / f.scale).toDouble().coerceIn(0.0, job.picture.w - 1.0), ((change.position.y + dy - f.top) / f.scale).toDouble().coerceIn(0.0, job.picture.h - 1.0))
                            job.points = job.points.mapIndexed { k, p -> if (k == i) spot else p }
                        }
                        held = -1
                    }
                },
            ) {
                val f = Fit(size.width, size.height, job.bitmap)
                sprite { it.drawBitmap(job.bitmap, null, android.graphics.RectF(f.left, f.top, f.left + job.bitmap.width * f.scale, f.top + job.bitmap.height * f.scale), smooth) }
                val p = job.points.map { Offset(f.x(it.x), f.y(it.y)) }
                for (i in p.indices) {
                    drawLine(Color.Black, p[i], p[(i + 1) % 4], 3 * ui.u)
                    drawLine(MARKER, p[i], p[(i + 1) % 4], ui.u)
                }
                p.forEachIndexed { i, o -> cross(o, ui, i == held) }
                if (held >= 0) magnify(job, held, p[held], ui)
            }
        }
        shop.error?.let { Note(it) }
        Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(4.un)) {
            PushButton("Turn", Modifier.weight(1f), enabled = !shop.busy) { job.turn() }
            PushButton(if (shop.busy) "One moment" else "Done", Modifier.weight(2f), enabled = !shop.busy) {
                app.scope.launch(Dispatchers.Main) { if (shop.straighten(job)) nav.back() }
            }
        }
    }
}

/** Seen on white paper as well as on a dark table. */
private val MARKER = Color(0xFFFF2A7F)

private val smooth = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

private class Fit(w: Float, h: Float, b: Bitmap) {
    val scale = minOf(w / b.width, h / b.height)
    val left = (w - b.width * scale) / 2
    val top = (h - b.height * scale) / 2
    fun x(v: Double) = left + (v.toFloat() + .5f) * scale
    fun y(v: Double) = top + (v.toFloat() + .5f) * scale
}

private fun DrawScope.cross(o: Offset, ui: Ui, held: Boolean) {
    val r = (if (held) 12 else 9) * ui.u
    for ((color, w) in listOf(Color.Black to 4 * ui.u, MARKER to 2 * ui.u)) {
        drawRect(color, Offset(o.x - r, o.y - w / 2), Size(r * .6f, w)); drawRect(color, Offset(o.x + r * .4f, o.y - w / 2), Size(r * .6f, w))
        drawRect(color, Offset(o.x - w / 2, o.y - r), Size(w, r * .6f)); drawRect(color, Offset(o.x - w / 2, o.y + r * .4f), Size(w, r * .6f))
    }
}

/** What the finger covers, enlarged, in the corner that is farthest from it. */
private fun DrawScope.magnify(job: Corners, i: Int, at: Offset, ui: Ui) {
    val side = 84 * ui.u
    val x = if (at.x > size.width / 2) 0f else size.width - side
    val y = if (at.y > size.height / 2) 0f else size.height - side
    val p = job.points[i]
    val half = maxOf(job.picture.w, job.picture.h) / 28
    val u = ui.u
    drawRect(Color.Black, Offset(x, y), Size(side, side))
    sprite { it.drawBitmap(job.bitmap, Rect(p.x.toInt() - half, p.y.toInt() - half, p.x.toInt() + half, p.y.toInt() + half), android.graphics.RectF(x + u, y + u, x + side - u, y + side - u), smooth) }
    drawRect(MARKER, Offset(x + side / 2 - u / 2, y + side * .2f), Size(u, side * .6f))
    drawRect(MARKER, Offset(x + side * .2f, y + side / 2 - u / 2), Size(side * .6f, u))
}
