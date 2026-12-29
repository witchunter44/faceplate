// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.faceplate.player.library.Track
import app.faceplate.player.playback.PlaybackService
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinStore
import app.faceplate.player.ui.CurveScreen
import app.faceplate.player.ui.EditScreen
import app.faceplate.player.ui.SoundScreen
import app.faceplate.player.ui.AboutScreen
import app.faceplate.player.ui.CornerScreen
import app.faceplate.player.ui.Deck
import app.faceplate.player.ui.DrawScreen
import app.faceplate.player.ui.Label
import app.faceplate.player.ui.LibraryScreen
import app.faceplate.player.ui.LicenceScreen
import app.faceplate.player.ui.LocalUi
import app.faceplate.player.ui.Nav
import app.faceplate.player.ui.NowPlayingScreen
import app.faceplate.player.ui.PlayerScreen
import app.faceplate.player.ui.PlaylistScreen
import app.faceplate.player.ui.Saver
import app.faceplate.player.ui.Screen
import app.faceplate.player.ui.SettingsScreen
import app.faceplate.player.ui.SkinsScreen
import app.faceplate.player.ui.TagScreen
import app.faceplate.player.ui.TracksScreen
import app.faceplate.player.ui.Ui
import app.faceplate.player.ui.Workshop
import app.faceplate.player.ui.case
import app.faceplate.player.ui.displayName
import app.faceplate.player.ui.frame
import app.faceplate.player.ui.importSkin
import app.faceplate.player.ui.nothingIn
import app.faceplate.player.ui.readPlaylist
import app.faceplate.player.ui.un
import app.faceplate.player.ui.windowUnit
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val nav = Nav()
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        app.playback
        if (savedInstanceState == null) {
            app.scope.launch { app.scanner.scan() }
            handle(intent)
        } else nav.restore(savedInstanceState.getStringArrayList(SCREENS).orEmpty())
        setContent { Root(nav, app) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(SCREENS, nav.saved())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** The service lives as long as someone holds on to it, or the music plays. */
    override fun onStart() {
        super.onStart()
        app.widgets.covered = true
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        app.widgets.covered = false
        super.onStop()
    }

    private fun handle(intent: Intent) {
        // only in builds for development: am start ... --es skin jelly
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) intent.getStringExtra("skin")?.let { id -> app.settings.update { it.copy(skin = id) } }
        when (intent.action) {
            ACTION_RESET_SKIN -> {
                app.settings.update { it.copy(skin = SkinStore.DEFAULT) }
                nav.home()
                nav.note = "Deck 2000 is back"
            }
            ACTION_WIDGET -> {
                nav.home()
                nav.request = intent.data?.schemeSpecificPart?.substringAfter('/')?.ifEmpty { null }
            }
            Intent.ACTION_VIEW -> intent.data?.let { open(it, intent.type) }
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { open(it, intent.type) }
        }
    }

    private fun open(uri: Uri, type: String?) {
        val name = displayName(this, uri)
        val skin = name.endsWith(".faceplate", true) || name.endsWith(".wsz", true) || type?.startsWith("image/") == true
        val list = name.substringAfterLast('.').lowercase() in setOf("m3u", "m3u8", "pls") || type?.contains("mpegurl") == true || type?.contains("scpls") == true
        if (skin) importSkin(app, uri, nav) else if (list) app.scope.launch {
            val (entries, found) = readPlaylist(app, uri)
            withContext(Dispatchers.Main) {
                if (found.isNotEmpty()) app.playback.playAll(found)
                if (found.size < entries || entries == 0) nav.note = if (found.isEmpty()) nothingIn(entries) else "${found.size} of $entries tracks are in the library"
            }
        } else app.scope.launch {
            val tracks = app.scanner.readOnce(uri, name)
            withContext(Dispatchers.Main) { if (tracks.isEmpty()) nav.note = "Faceplate cannot play $name" else app.playback.playAll(tracks) }
        }
    }

    companion object {
        private const val SCREENS = "screens"
        const val ACTION_RESET_SKIN = "app.faceplate.player.RESET_SKIN"
        const val ACTION_WIDGET = "app.faceplate.player.WIDGET"
    }
}

@Composable
private fun MainActivity.Root(nav: Nav, app: App) {
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val state by app.playback.flow.collectAsStateWithLifecycle()
    val version by app.skinVersion.collectAsStateWithLifecycle()
    val deck = remember { Deck(app, nav) }
    val shop = remember { Workshop(app) }
    Saver(app, shop, nav)
    deck.settings = settings
    deck.state = state
    val track: Track? = state.current
    LaunchedEffect(track?.id, track?.modified, track?.title) {
        deck.cover = track?.let { app.artwork.cover(it, 256) }
        deck.lyrics = track?.let { app.artwork.lyrics(it) }
    }
    val awake = settings.keepScreenOn && state.playing
    LaunchedEffect(awake) { if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    val problem = app.dac.collectAsStateWithLifecycle().value.problem
    LaunchedEffect(problem) { problem?.let { nav.note = "USB DAC: $it" } }
    LaunchedEffect(state.error) { state.error?.let { nav.note = "Cannot play $it" } }

    LaunchedEffect(nav.request) {
        val job = nav.request ?: return@LaunchedEffect
        nav.request = null
        when (job) {
            "eqToggle" -> app.settings.update { it.copy(eqShown = true, eqRolled = false) }
            "listToggle" -> app.settings.update { it.copy(listShown = true, listRolled = false) }
            "menu", "skins", "library", "add", "remove", "save", "cover" -> {
                app.playback.restored.join()
                deck.state = app.playback.value
                deck.click(job)
            }
        }
    }

    val loaded by produceState<Skin?>(null, settings.skin, version) { value = app.skins.load(settings.skin) }
    val skin = loaded ?: return
    val large = settings.largeText || LocalDensity.current.fontScale >= 1.3f
    val zoom = if (large) 1.25f else 1f
    val u = windowUnit(270)
    val focus = LocalFocusManager.current
    LaunchedEffect(nav.popup != null) { if (nav.popup != null) focus.clearFocus() }
    CompositionLocalProvider(LocalUi provides remember(skin, u, zoom) { Ui(skin, u, zoom) }) {
        BackHandler(nav.popup != null || nav.stack.isNotEmpty()) { nav.back() }
        // a screen that something covers keeps its place in the list, its tab and what was searched for; a closed one forgets
        val places = rememberSaveableStateHolder()
        val open = listOf("player") + nav.stack.mapIndexed { i, s -> "$i $s" }
        val before = remember { mutableSetOf<String>() }
        LaunchedEffect(open) {
            (before - open.toSet()).forEach(places::removeState)
            before.clear()
            before += open
        }
        Box(Modifier.fillMaxSize()) {
            // a screen reader must not wander off to what lies under a small window
            Box(if (nav.popup != null) Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().clearAndSetSemantics { } else Modifier) {
                val screen = nav.stack.lastOrNull()
                places.SaveableStateProvider(open.last()) {
                    when (screen) {
                        null -> PlayerScreen(deck, skin, zoom)
                        Screen.Library -> LibraryScreen(nav)
                        is Screen.Tracks -> TracksScreen(screen, nav)
                        is Screen.List -> PlaylistScreen(screen, nav)
                        Screen.NowPlaying -> NowPlayingScreen(deck, nav)
                        is Screen.Tags -> TagScreen(screen.track, nav)
                        Screen.Skins -> SkinsScreen(deck, nav)
                        Screen.Draw -> DrawScreen(shop, deck, nav)
                        is Screen.Import -> DrawScreen(shop, deck, nav, screen.sheet)
                        Screen.Corners -> CornerScreen(shop, nav)
                        is Screen.Edit -> EditScreen(screen.id, deck, nav)
                        Screen.Settings -> SettingsScreen(nav)
                        Screen.Sound -> SoundScreen(deck, nav)
                        Screen.Curve -> CurveScreen(deck, nav)
                        Screen.About -> AboutScreen(nav)
                        is Screen.Licence -> LicenceScreen(screen, nav)
                    }
                }
            }
            nav.popup?.invoke()
            nav.note?.let { Notice(it, nav) }
        }
    }
}

/** A line of news at the bottom, gone after a few seconds. */
@Composable
private fun Notice(text: String, nav: Nav) {
    val now by rememberUpdatedState(text)
    LaunchedEffect(text) {
        delay(2500 + text.length * 40L)
        if (nav.note == now) nav.note = null
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(8.un), Alignment.BottomCenter) {
        Label(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.case().frame().padding(horizontal = 10.un, vertical = 7.un), color = LocalUi.current.onCase, lines = 4)
    }
}
