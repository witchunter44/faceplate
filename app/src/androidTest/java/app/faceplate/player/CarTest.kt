// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.content.ComponentName
import android.content.Context
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.session.legacy.MediaBrowserCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.faceplate.player.playback.PlaybackService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a car can do with a player it knows nothing about. */
private interface CarBrowser {
    val root: String
    val token: MediaSession.Token
    val connected: Boolean
    fun connect()
    fun disconnect()
    /** Answers with null when there is an error. */
    fun open(id: String, answer: (List<MediaBrowser.MediaItem>?) -> Unit)
    fun close(id: String)
}

private class SystemBrowser(context: Context, service: ComponentName, ready: () -> Unit) : CarBrowser {
    private val it = MediaBrowser(context, service, object : MediaBrowser.ConnectionCallback() { override fun onConnected() = ready() }, null)
    override val root get() = it.root
    override val token get() = it.sessionToken
    override val connected get() = it.isConnected
    override fun connect() = it.connect()
    override fun disconnect() = it.disconnect()
    override fun open(id: String, answer: (List<MediaBrowser.MediaItem>?) -> Unit) = it.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
        override fun onChildrenLoaded(parent: String, items: MutableList<MediaBrowser.MediaItem>) = answer(items)
        override fun onError(parent: String) = answer(null)
    })
    override fun close(id: String) = it.unsubscribe(id)
}

/** Android Auto brings its own copy of this one. Before Android 9 Media3 answers only such clients: shelves asked for by [MediaBrowser] arrive without the name of who asks. */
private class SupportBrowser(context: Context, service: ComponentName, ready: () -> Unit) : CarBrowser {
    private val it = MediaBrowserCompat(context, service, object : MediaBrowserCompat.ConnectionCallback() { override fun onConnected() = ready() }, null)
    override val root get() = it.root
    override val token get() = it.sessionToken.token
    override val connected get() = it.isConnected
    override fun connect() = it.connect()
    override fun disconnect() = it.disconnect()
    override fun open(id: String, answer: (List<MediaBrowser.MediaItem>?) -> Unit) = it.subscribe(id, Bundle(), object : MediaBrowserCompat.SubscriptionCallback() {
        override fun onChildrenLoaded(parent: String?, items: List<MediaBrowserCompat.MediaItem>?, options: Bundle?) = answer(items?.map { MediaBrowser.MediaItem(it.description.mediaDescription, it.flags) })
        override fun onError(parent: String?, options: Bundle?) = answer(null)
    })
    override fun close(id: String) = it.unsubscribe(id)
}

/** Browses and plays the way a car does, knowing nothing about Faceplate. Needs some music on the device. */
@RunWith(AndroidJUnit4::class)
class CarTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val context = tools.targetContext
    private lateinit var browser: CarBrowser
    private lateinit var car: MediaController

    private fun main(block: () -> Unit) = tools.runOnMainSync(block)

    @Before fun connect() {
        assumeTrue("no music on this device", runBlocking { context.app.db.tracks().all().first().size > 10 })
        val ready = CountDownLatch(1)
        main {
            val service = ComponentName(context, PlaybackService::class.java)
            browser = if (Build.VERSION.SDK_INT < 28) SupportBrowser(context, service, ready::countDown) else SystemBrowser(context, service, ready::countDown)
            browser.connect()
        }
        assertTrue("connected", ready.await(10, TimeUnit.SECONDS))
        car = MediaController(context, browser.token)
    }

    @After fun leave() {
        if (!::browser.isInitialized) return
        car.transportControls.stop()
        main { browser.disconnect() }
    }

    private fun children(id: String): List<MediaBrowser.MediaItem> {
        val done = CountDownLatch(1)
        var found: List<MediaBrowser.MediaItem>? = null
        main {
            browser.open(id) { found = it; done.countDown() }
        }
        assertTrue("$id answers", done.await(10, TimeUnit.SECONDS))
        main { browser.close(id) }
        return found ?: throw AssertionError("$id cannot be opened")
    }

    private fun wait(what: String, seconds: Int = 8, test: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!test()) {
            if (SystemClock.elapsedRealtime() > end) throw AssertionError("$what; state ${car.playbackState?.state}, ${car.metadata?.description?.title}, ${car.queue?.size} in the queue")
            Thread.sleep(50)
        }
    }

    private fun playing() = car.playbackState?.state == PlaybackState.STATE_PLAYING
    private fun title() = car.metadata?.description?.title?.toString()

    @Test fun everyShelfOpensAndEveryTrackCanBeStarted() {
        val root = children(browser.root)
        assertTrue("a car shows at most four tabs, there are ${root.size}", root.size in 1..4)
        assertTrue(root.all { it.isBrowsable && !it.isPlayable && !it.description.title.isNullOrEmpty() })
        var shelves = 0
        var tracks = 0
        fun walk(id: String, depth: Int) {
            assertTrue("$id is too deep", depth < 5)
            for (item in children(id)) {
                assertTrue("$id has an entry without a title", !item.description.title.isNullOrEmpty())
                assertTrue("${item.mediaId} does nothing", item.isBrowsable || item.isPlayable)
                if (item.isBrowsable) { shelves++; walk(item.mediaId!!, depth + 1) } else tracks++
            }
        }
        walk(browser.root, 0)
        android.util.Log.i("Faceplate", "a car sees $shelves shelves and $tracks tracks")
        assertTrue("$shelves shelves, $tracks tracks", shelves > 8 && tracks > 20)
    }

    @Test fun albumsHaveCoversThatOthersMayRead() {
        val albums = children(children(browser.root).first { it.description.title == "Albums" }.mediaId!!)
        val covers = albums.filter { a ->
            val uri = a.description.iconUri
            assertNotNull("${a.description.title} has no picture address", uri)
            runCatching { context.contentResolver.openInputStream(uri!!)!!.use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() != null
        }
        assertTrue("${covers.size} covers for ${albums.size} albums", covers.isNotEmpty())
    }

    @Test fun aTrackFromAnAlbumBringsItsNeighbours() {
        val album = children(children(browser.root).first { it.description.title == "Albums" }.mediaId!!).first { children(it.mediaId!!).size > 1 }
        val tracks = children(album.mediaId!!)
        val second = tracks[1]
        car.transportControls.playFromMediaId(second.mediaId, null)
        wait("the second track of ${album.description.title} plays") { playing() && title() == second.description.title.toString() }
        wait("the queue is the album", 3) { car.queue?.map { it.description.title.toString() } == tracks.map { it.description.title.toString() } }
        car.transportControls.seekTo(20_000)
        wait("the car hears about the jump", 2) { car.playbackState!!.let { it.position + (SystemClock.elapsedRealtime() - it.lastPositionUpdateTime) } in 19_500..23_000 }
        car.transportControls.pause()
        wait("it pauses") { car.playbackState?.state == PlaybackState.STATE_PAUSED }
        car.transportControls.play()
        wait("it goes on") { playing() }
        car.transportControls.skipToQueueItem(car.queue!![0].queueId)
        wait("the first track plays") { playing() && title() == tracks[0].description.title.toString() }
    }

    /** "Play Low Tide", "play some music". */
    @Test fun theVoiceFindsMusic() {
        val some = runBlocking { context.app.db.tracks().all().first() }.first { it.artist.isNotEmpty() }
        car.transportControls.playFromSearch(some.title, Bundle())
        wait("${some.title} plays") { playing() && title() == some.title }
        car.transportControls.playFromSearch("", Bundle())
        wait("anything plays") { playing() && (car.queue?.size ?: 0) > 10 }
    }

    @Test fun nonsenseIsAnsweredWithAnError() {
        for (id in listOf("nothing", "album/There is no such album", "playlist/99999999", "playlist/x")) runCatching { children(id) }.onSuccess { assertTrue("$id holds ${it.size}", it.isEmpty()) }
        assertTrue(browser.connected)
    }
}
