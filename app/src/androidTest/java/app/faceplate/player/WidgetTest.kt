// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.faceplate.player.library.Track
import app.faceplate.player.playback.PlaybackState
import app.faceplate.player.playback.QueueItem
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinStore
import app.faceplate.player.ui.Deck
import app.faceplate.player.ui.Nav
import app.faceplate.player.widget.Scene
import app.faceplate.player.widget.Scenes
import app.faceplate.player.widget.WidgetKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The pictures and the touchable places that the home screen gets. */
@RunWith(AndroidJUnit4::class)
class WidgetTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.app
    private val names = listOf("Crossing at Four", "Deck Seven", "Harbour Lights", "Orchard Street, 5 a.m.", "Low Tide", "Busy Signal", "56k Romance", "Garage (take 3)")

    private fun deck(tracks: Int): Deck = Deck(app, Nav()).apply {
        settings = Settings(eqEnabled = true, eq = EqPresets.builtIn.getValue("Rock"), volume = .8f)
        val queue = List(tracks) { i ->
            QueueItem(i + 1L, Track(id = i + 1L, uri = "x$i", folder = "", name = "x.flac", modified = 0, size = 0, title = names[i % names.size], artist = "Polaris Avenue", album = "Night Ferry", year = 2001, durationMs = 242_000, sampleRate = 44100, bits = 16, channels = 2, codec = "flac", bitrate = 872_000, source = "media"))
        }
        state = PlaybackState(queue = queue, currentUid = queue.firstOrNull()?.uid, playing = tracks > 0, stopped = tracks == 0)
        position = if (tracks > 0) 83_000 else 0
        cover = if (tracks > 0) InstrumentationRegistry.getInstrumentation().context.assets.open("cover.png").use { android.graphics.BitmapFactory.decodeStream(it) } else null
    }

    /** The share of pixels that are clearly not the same. */
    private fun different(a: Bitmap, b: Bitmap): Double {
        val p = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val q = IntArray(p.size).also { b.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        return p.indices.count { i -> (0..24 step 8).any { kotlin.math.abs((p[i] ushr it and 255) - (q[i] ushr it and 255)) > 24 } }.toDouble() / p.size
    }

    private fun check(what: String, s: Scene, problems: MutableList<String>) {
        val (w, h) = s.pixels
        for (z in s.zones) {
            if (z.area.x < 0 || z.area.y < 0 || z.area.right > s.w || z.area.bottom > s.h || z.area.w < 1 || z.area.h < 1) problems += "$what: ${z.job} at ${z.area} is outside ${s.w}x${s.h}"
            if (z.say.isBlank()) problems += "$what: ${z.job} has no name"
        }
        val all = s.picture()
        if (all.width != w || all.height != h) problems += "$what: ${all.width}x${all.height} instead of ${w}x$h"
        for (l in s.live) {
            val a = l.area
            val part = s.picture(a)
            val same = Bitmap.createBitmap(all, s.px(a.x), s.px(a.y), part.width, part.height)
            // between whole sizes an edge may land one screen pixel aside, but nothing that can be seen
            val far = different(same, part)
            if (far > .005) problems += "$what: piece ${l.slot} differs from the whole in ${"%.1f".format(far * 100)} % of its pixels"
        }
        val px = IntArray(w * h).also { all.getPixels(it, 0, w, 0, 0, w, h) }
        if (px.toSet().size < 8) problems += "$what: nearly empty"
    }

    @Test fun everySkinDressesEveryWidget() = runBlocking {
        val problems = ArrayList<String>()
        val decks = listOf(deck(30), deck(0))
        for ((id, _) in SkinStore.BUILT_IN) {
            val skin: Skin = app.skins.load(id)
            for (kind in WidgetKind.entries) for ((w, h) in listOf(980 to 640, 420 to 420, 300 to 160, 2000 to 700)) for (deck in decks) InstrumentationRegistry.getInstrumentation().runOnMainSync {
                check("$id ${kind.title} ${w}x$h ${deck.state.queue.size}", Scenes.of(kind, skin, deck, w, h, 4), problems)
            }
        }
        assertEquals("", problems.joinToString("\n"))
    }

    @Test fun aWidgetOffersWhatThePlayerOffers() = runBlocking {
        val skin = app.skins.load(SkinStore.DEFAULT)
        val jobs = WidgetKind.entries.associateWith { k -> Scenes.of(k, skin, deck(30), 980, 1200, 4).zones.map { it.job } }
        for (job in listOf("previous", "play", "pause", "stop", "next", "shuffle", "repeat", "menu", "skins", "cover", "clock", "seek:0.5", "volume:1.0")) assertTrue(job, job in jobs.getValue(WidgetKind.PLAYER))
        for (kind in listOf(WidgetKind.BAR, WidgetKind.COVER)) assertTrue(kind.title, jobs.getValue(kind).containsAll(listOf("previous", "pause", "next", "cover")))
        for (job in listOf("eqOn", "presets", "up:band0", "down:band9", "up:preamp")) assertTrue(job, job in jobs.getValue(WidgetKind.EQUALIZER))
        for (job in listOf("jump:0:1", "jump:5:6", "page:1", "page:-1", "library", "save")) assertTrue(job, job in jobs.getValue(WidgetKind.PLAYLIST))
        val later = Scenes.of(WidgetKind.PLAYLIST, skin, deck(30), 980, 1200, 4, page = 9).zones
        assertTrue("the last page ends with the last track", later.any { it.job == "jump:29:30" })
    }

    @Test fun androidKnowsAllKinds() {
        val known = AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, null).map { it.provider.className }
        assertEquals(WidgetKind.entries.map { it.provider.name }.toSet(), known.toSet())
    }

    /** Not a check: makes the pictures for the list of widgets. tools/widget-previews.sh takes them from here. */
    @Test fun picturesForTheList() = runBlocking {
        val skin = app.skins.load(SkinStore.DEFAULT)
        for (kind in WidgetKind.entries) {
            val (w, h) = when (kind) { WidgetKind.PLAYER -> 540 to 400; WidgetKind.BAR -> 540 to 116; WidgetKind.COVER -> 260 to 330; WidgetKind.PLAYLIST -> 540 to 460; WidgetKind.EQUALIZER -> 540 to 300 }
            File(context.cacheDir, "widget_${kind.name.lowercase()}.png").outputStream().use { Scenes.of(kind, skin, deck(8), w, h, 2).picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
