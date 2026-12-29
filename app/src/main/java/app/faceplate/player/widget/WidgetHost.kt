// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.widget

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.faceplate.player.App
import app.faceplate.player.EqPresets
import app.faceplate.player.MainActivity
import app.faceplate.player.R
import app.faceplate.player.app
import app.faceplate.player.playback.PlaybackService
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Skin
import app.faceplate.player.ui.Deck
import app.faceplate.player.ui.Nav
import app.faceplate.player.ui.job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class WidgetKind(val provider: Class<out SkinWidget>, val title: String, val size: String) {
    PLAYER(PlayerWidget::class.java, "Player", "all buttons"),
    BAR(BarWidget::class.java, "Bar", "one row"),
    COVER(CoverWidget::class.java, "Cover", "small"),
    PLAYLIST(PlaylistWidget::class.java, "Playlist", "tap to play"),
    EQUALIZER(EqualizerWidget::class.java, "Equalizer", "ten bands"),
}

/** Android talks to every kind of widget through a class of its own. All of them do the same. */
abstract class SkinWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = context.app.widgets.renew(ids)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = context.app.widgets.renew(intArrayOf(id))
    override fun onDeleted(context: Context, ids: IntArray) = context.app.widgets.forget(ids)
}

class PlayerWidget : SkinWidget()
class BarWidget : SkinWidget()
class CoverWidget : SkinWidget()
class PlaylistWidget : SkinWidget()
class EqualizerWidget : SkinWidget()

/** A finger on a widget. */
class WidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val (id, job) = intent.data?.schemeSpecificPart?.split('/', limit = 2)?.takeIf { it.size == 2 } ?: return
        val pending = goAsync()
        context.app.widgets.touch(id.toIntOrNull() ?: 0, job) { pending.finish() }
    }
}

/**
 * Draws the widgets with the same code and the same skin as the player and hands the pictures to the home screen.
 * Sleeps while there are none, while the screen is off or locked, and while the app itself covers the home screen.
 */
class WidgetHost(private val app: App) {
    private class Shown(val key: Any, val live: HashMap<Int, String>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(app)
    private val news = Channel<Unit>(Channel.CONFLATED)
    private val deck by lazy { Deck(app, Nav()) }
    private val shown = HashMap<Int, Shown>()
    private val pages = HashMap<Int, Int>()
    private val intents = HashMap<String, PendingIntent>()
    private val fresh = HashSet<Int>()
    private var watching = false
    private var skin: Skin? = null
    private var skinKey: Any? = null
    private var trackKey: Any? = null
    private val power by lazy { app.getSystemService(PowerManager::class.java) }
    private val guard by lazy { app.getSystemService(KeyguardManager::class.java) }

    /** The app is on the screen, so nobody can see the widgets. */
    var covered = false
        set(value) {
            field = value
            if (!value) { wake(); showInPicker() }
        }

    private fun ids(kind: WidgetKind): IntArray = runCatching { manager?.getAppWidgetIds(ComponentName(app, kind.provider)) }.getOrNull() ?: IntArray(0)

    fun start() {
        scope.launch { if (WidgetKind.entries.any { ids(it).isNotEmpty() }) watch() }
    }

    fun wake() { news.trySend(Unit) }

    /** New ones, or ones with a new size. */
    fun renew(ids: IntArray) {
        fresh += ids.toList()
        watch()
        wake()
    }

    fun forget(ids: IntArray) {
        for (id in ids) { shown.remove(id); pages.remove(id); fresh.remove(id) }
        intents.keys.removeAll { key -> ids.any { key.startsWith("$it/") } }
    }

    private fun watch() {
        if (watching) return
        watching = true
        val screen = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = wake() }
        ContextCompat.registerReceiver(app, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { combine(app.playback.flow, app.settings.flow, app.skinVersion) { _, _, _ -> }.collect { wake() } }
        scope.launch {
            app.playback.restored.join()
            while (true) {
                try {
                    draw(all = true)
                    while (withTimeoutOrNull(untilNextSecond()) { news.receive() } == null) draw(all = false)
                } catch (e: RuntimeException) {
                    // a home screen that refuses a picture must not stop the music
                    Log.w("Faceplate", "A widget was not drawn", e)
                    news.receive()
                }
                delay(30) // several changes often come together
            }
        }
    }

    private fun untilNextSecond(): Long {
        val seen = !covered && app.playback.value.playing && power.isInteractive && !guard.isKeyguardLocked && shown.values.any { it.live.isNotEmpty() }
        if (!seen) return Long.MAX_VALUE
        val at = app.playback.positionMs % 1000
        return (if (app.settings.value.timeRemaining) at else 1000 - at) + 15
    }

    private suspend fun dress(): Skin {
        val key = app.settings.value.skin to app.skinVersion.value
        skin?.takeIf { key == skinKey }?.let { return it }
        return app.skins.load(key.first).also { skin = it; skinKey = key }
    }

    private suspend fun look() {
        deck.settings = app.settings.value
        deck.state = app.playback.value
        deck.position = app.playback.positionMs
        val t = deck.track
        val key = t?.let { Triple(it.id, it.modified, it.title) }
        if (key != trackKey) {
            deck.cover = t?.let { app.artwork.cover(it, 512) }
            deck.lyrics = t?.let { app.artwork.lyrics(it) }
            trackKey = key
            pages.clear()
        }
    }

    private suspend fun draw(all: Boolean) {
        if (covered && fresh.isEmpty()) return
        val skin = dress()
        look()
        for (kind in WidgetKind.entries) for (id in ids(kind)) {
            if (covered && id !in fresh) continue
            val (w, h) = room(id)
            val scene = Scenes.of(kind, skin, deck, w, h, unit(), pages[id] ?: 0)
            val key = listOf(skinKey, w, h, scene.zones)
            val before = shown[id]
            if (before == null || before.key != key || id in fresh) {
                fresh -= id
                manager?.updateAppWidget(id, whole(id, scene))
                shown[id] = Shown(key, scene.live.associateTo(HashMap()) { it.slot to it.key })
            } else {
                val views = RemoteViews(app.packageName, R.layout.widget)
                if (all) picture(views, scene)
                val changed = scene.live.filter { all || before.live[it.slot] != it.key }
                for (l in changed) { live(views, scene, l); before.live[l.slot] = l.key }
                if (all) for (slot in SLOTS.indices) if (scene.live.none { it.slot == slot }) { views.setViewVisibility(SLOTS[slot], View.INVISIBLE); before.live.remove(slot) }
                if (all || changed.isNotEmpty()) manager?.partiallyUpdateAppWidget(id, views)
            }
        }
    }

    // ------------------------------------------------------------ what is sent to the home screen

    private fun Bitmap.exact() = apply { density = app.resources.displayMetrics.densityDpi }

    private fun picture(views: RemoteViews, scene: Scene) {
        views.setImageViewBitmap(R.id.picture, scene.picture().exact())
    }

    private fun live(views: RemoteViews, scene: Scene, l: Scene.Live) {
        val (w, h) = scene.pixels
        views.setImageViewBitmap(SLOTS[l.slot], scene.picture(l.area).exact())
        views.setViewPadding(SLOTS[l.slot], scene.px(l.area.x), scene.px(l.area.y), w - scene.px(l.area.right), h - scene.px(l.area.bottom))
        views.setViewVisibility(SLOTS[l.slot], View.VISIBLE)
    }

    private fun whole(id: Int, scene: Scene): RemoteViews {
        val views = RemoteViews(app.packageName, R.layout.widget)
        picture(views, scene)
        for (l in scene.live) live(views, scene, l)
        for (slot in SLOTS.indices) if (scene.live.none { it.slot == slot }) views.setViewVisibility(SLOTS[slot], View.INVISIBLE)
        views.removeAllViews(R.id.zones)
        val (w, h) = scene.pixels
        // the first one is the whole faceplate. It is not put on the picture itself, which would catch a finger while the others are being replaced
        for (z in listOf(Zone("", Area(0, 0, scene.w, scene.h), Scenes.describe(deck))) + scene.zones) {
            val zone = RemoteViews(app.packageName, R.layout.widget_zone)
            zone.setViewPadding(R.id.pad, scene.px(z.area.x), scene.px(z.area.y), w - scene.px(z.area.right), h - scene.px(z.area.bottom))
            zone.setContentDescription(R.id.tap, z.say)
            zone.setOnClickPendingIntent(R.id.tap, intent(id, z.job))
            views.addView(R.id.zones, zone)
        }
        return views
    }

    private fun intent(id: Int, job: String): PendingIntent {
        fun make(): PendingIntent {
            val data = Uri.fromParts("faceplate", "$id/$job", null)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return if (job in Scenes.INSIDE) PendingIntent.getActivity(app, 0, Intent(MainActivity.ACTION_WIDGET, data, app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            else PendingIntent.getBroadcast(app, 0, Intent(Intent.ACTION_VIEW, data, app, WidgetReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND), flags)
        }
        // the entries of a playlist change all the time and are not worth keeping
        return if (job.startsWith("jump:")) make() else intents.getOrPut("$id/$job", ::make)
    }

    /** Pixels per unit in the app itself. */
    private fun unit(): Int = app.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels, (480 * it.density).toInt()) / 270 }.coerceAtLeast(1)

    private fun room(id: Int): Pair<Int, Int> {
        val o = manager?.getAppWidgetOptions(id) ?: Bundle()
        val upright = app.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val w = o.getInt(if (upright) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val h = o.getInt(if (upright) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val d = app.resources.displayMetrics.density
        val info = manager?.getAppWidgetInfo(id)
        return Pair(if (w > 0) (w * d).toInt() else info?.minWidth ?: 600, if (h > 0) (h * d).toInt() else info?.minHeight ?: 300)
    }

    // ------------------------------------------------------------ touching

    fun touch(id: Int, job: String, done: () -> Unit) {
        scope.launch {
            try {
                if (!app.playback.value.playing) holdService()
                watch()
                app.playback.restored.join()
                deck.settings = app.settings.value
                deck.state = app.playback.value
                press(job)
                act(id, job)
                wake()
            } finally {
                // the next touch only arrives after this
                done()
            }
            delay(130)
            deck.held.clear()
            wake()
        }
    }

    private var holding: Job? = null

    /** The service only lives by itself once music plays, so somebody has to hold on to it until then. */
    private fun holdService() {
        if (holding?.isActive == true) return
        holding = scope.launch {
            val service = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            try {
                withTimeoutOrNull(6000) { app.playback.flow.first { it.playing } }
                delay(4000)
            } finally {
                MediaController.releaseFuture(service)
            }
        }
    }

    /** Shows the button pressed, as far as one can tell from here that somebody pressed it. */
    private fun press(job: String) {
        val key = skin?.layout?.elements?.entries?.firstOrNull { (k, e) -> e.job(k) == job }?.key ?: job
        if (!job.contains(':') || job.startsWith("jump:")) deck.held[key] = true
    }

    private suspend fun act(id: Int, job: String) {
        val p = app.playback
        val at = job.substringAfter(':', "")
        when (job.substringBefore(':')) {
            "seek" -> p.seek(((at.toFloatOrNull() ?: 0f) * (p.value.current?.durationMs ?: 0)).toLong())
            "volume" -> app.settings.update { it.copy(volume = (at.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)) }
            "up", "down" -> { deck.slide(at, deck.value(at) + if (job.startsWith("up")) .125f else -.125f); deck.message = null }
            "page" -> pages[id] = ((pages[id] ?: 0) + (at.toIntOrNull() ?: 0)).coerceIn(-1000, 1000)
            "jump" -> at.split(':').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 }?.let { (index, track) ->
                val queue = p.value.queue
                (queue.getOrNull(index.toInt())?.takeIf { it.track.id == track } ?: queue.firstOrNull { it.track.id == track })?.let { p.jump(it.uid, true) }
            }
            "presets" -> {
                val presets = (EqPresets.builtIn + app.settings.value.userPresets).values.toList()
                app.settings.update { s ->
                    // what was set by hand must not be lost: it comes round again after the last preset
                    val now = if (s.eqCurve != null || s.eq !in presets) s.copy(eqOwn = s.eq, eqOwnCurve = s.eqCurve) else s
                    val at = if (now.eqCurve != null || now.eq !in presets) -1 else presets.indexOf(now.eq)
                    if (at == presets.lastIndex && now.eqOwn != null) now.copy(eqEnabled = true, eq = now.eqOwn, eqCurve = now.eqOwnCurve)
                    else now.copy(eqEnabled = true, eq = presets[(at + 1) % presets.size], eqCurve = null)
                }
            }
            "play", "pause", "next", "previous" -> {
                if (p.value.queue.isEmpty()) withContext(Dispatchers.IO) { app.db.tracks().all().first() }.let { p.playAll(it) } else deck.click(job)
            }
            else -> if (job !in Scenes.INSIDE) deck.click(job)
        }
    }

    // ------------------------------------------------------------ adding them

    val canPin: Boolean get() = manager?.isRequestPinAppWidgetSupported == true

    suspend fun pin(kind: WidgetKind): Boolean = withContext(Dispatchers.Main) {
        val extras = Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview(kind)) }
        manager?.requestPinAppWidget(ComponentName(app, kind.provider), extras, null) == true
    }

    /** The widget as it would look now, at a size that is usual for it. */
    suspend fun preview(kind: WidgetKind): RemoteViews {
        val views = RemoteViews(app.packageName, R.layout.widget)
        picture(views, sample(kind))
        return views
    }

    suspend fun sample(kind: WidgetKind): Scene {
        val skin = dress()
        look()
        val info = manager?.getInstalledProvidersForPackage(app.packageName, null)?.firstOrNull { it.provider.className == kind.provider.name }
        val d = app.resources.displayMetrics.density
        return Scenes.of(kind, skin, deck, maxOf(info?.minWidth ?: 0, ((if (kind == WidgetKind.COVER) 160 else 330) * d).toInt()), maxOf(info?.minHeight ?: 0, ((when (kind) { WidgetKind.PLAYER -> 230; WidgetKind.BAR -> 72; WidgetKind.COVER -> 190; WidgetKind.PLAYLIST -> 300; else -> 170 }) * d).toInt()), unit())
    }

    /** From Android 15 on, the list of widgets can show them in the faceplate that is worn. The system allows this only now and then. */
    private fun showInPicker() {
        if (Build.VERSION.SDK_INT < 35) return
        val prefs = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        val key = "${app.settings.value.skin}/${app.skinVersion.value}"
        if (prefs.getString("picker", null) == key) return
        scope.launch {
            val done = runCatching { WidgetKind.entries.all { manager?.setWidgetPreview(ComponentName(app, it.provider), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, preview(it)) == true } }
            if (done.getOrDefault(false)) prefs.edit().putString("picker", key).apply()
        }
    }

    private companion object { val SLOTS = intArrayOf(R.id.live0, R.id.live1, R.id.live2) }
}
