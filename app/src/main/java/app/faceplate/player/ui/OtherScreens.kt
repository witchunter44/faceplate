// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.faceplate.player.BuildConfig
import app.faceplate.player.Visual
import app.faceplate.player.app
import app.faceplate.player.skin.SkinMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()

@Composable
fun NowPlayingScreen(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    val track = deck.track
    LaunchedEffect(Unit) { while (true) { deck.position = app.playback.positionMs; delay(100) } }
    Window(track?.title ?: "Nothing is playing", nav::back, { if (track != null) IconButton(Icons.MORE, "Track menu") { nav.popup = { TrackMenu(track, nav) } } }) {
        if (track == null) return@Window
        val big by produceState<android.graphics.Bitmap?>(null, track.id) { value = app.artwork.cover(track, 800) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(6.un)) {
            val wide = maxWidth > maxHeight
            val half = maxHeight * .42f
            val picture = @Composable { m: Modifier ->
                Box(m.plate(SkinMaker.WELL).padding(2.un), Alignment.Center) {
                    val b = big
                    if (b != null) Image(remember(b) { b.asImageBitmap() }, "Cover of ${track.album}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else Label("No cover", color = ui.dim)
                }
            }
            if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(6.un)) { picture(Modifier.fillMaxHeight().aspectRatio(1f)); LyricsView(deck, Modifier.weight(1f).fillMaxHeight()) }
            else Column(Modifier.fillMaxSize(), Arrangement.spacedBy(6.un)) { picture(Modifier.fillMaxWidth().height(half)); LyricsView(deck, Modifier.weight(1f).fillMaxWidth()) }
        }
        Label(listOf(track.displayArtist, track.album, if (track.year > 0) track.year.toString() else "").filter { it.isNotEmpty() }.joinToString(", "), Modifier.fillMaxWidth().padding(horizontal = 8.un), color = ui.onCase, lines = 2, align = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.un), verticalAlignment = Alignment.CenterVertically) {
            Label(time(deck.shownPosition), Modifier.width(38.un), color = ui.onCase)
            Fader(deck.value("seek"), "Position", Modifier.weight(1f), deck.say("seek"), { deck.release("seek") }) { deck.slide("seek", it) }
            Label(length(track.durationMs), Modifier.width(38.un), color = ui.onCase, align = TextAlign.End)
        }
        Row(Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un, bottom = 6.un), Arrangement.spacedBy(2.un)) {
            PushButton("Back", Modifier.weight(1f)) { app.playback.previous() }
            PushButton(if (deck.state.playing) "Pause" else "Play", Modifier.weight(1.4f)) { app.playback.toggle() }
            PushButton("Next", Modifier.weight(1f)) { app.playback.next() }
        }
    }
}

@Composable
private fun LyricsView(deck: Deck, modifier: Modifier) {
    val ui = LocalUi.current
    val app = LocalContext.current.app
    val lyrics = deck.lyrics
    Box(modifier.plate(SkinMaker.WELL).padding(1.un)) {
        if (lyrics == null || lyrics.lines.isEmpty()) {
            Empty("No lyrics. Faceplate shows lyrics from the tags, or from an LRC file with the same name in a folder that you have added.")
            return@Box
        }
        val state = rememberLazyListState()
        val now = lyrics.indexAt(deck.shownPosition)
        LaunchedEffect(now) { if (now >= 0 && !state.isScrollInProgress) state.scrollToItem(now, -state.layoutInfo.viewportSize.height / 3) }
        LazyColumn(Modifier.fillMaxSize(), state) {
            itemsIndexed(lyrics.lines) { i, line ->
                val source = remember { MutableInteractionSource() }
                Label(
                    line.text.ifEmpty { if (lyrics.synced) "~" else " " },
                    Modifier.fillMaxWidth().background(if (i == now) ui.selection else Color.Transparent).then(if (lyrics.synced && line.timeMs >= 0) Modifier.tap(source, label = "Play from here") { app.playback.seek(line.timeMs) } else Modifier).padding(horizontal = 8.un, vertical = 5.un),
                    color = if (i == now) ui.onSelection else ui.text, lines = 6, align = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(nav: Nav) {
    val app = LocalContext.current.app
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val pick = rememberFolderPicker()
    val allow = rememberMusicPermission()
    val progress by app.scanner.progress.collectAsStateWithLifecycle()
    val total = remember { app.db.tracks().count() }.seen(0)
    Window("Settings", nav::back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Heading("Music")
            if (!app.scanner.permitted) Entry("Allow access to music", "So that Faceplate can list the music that Android knows about.", allow)
            val shut = remember(s.folders, progress.running) { app.scanner.shut(s.folders) }
            val reopen = rememberFolderPicker(shut.firstOrNull())
            if (shut.isNotEmpty()) Entry("Open the folder ${folderName(shut.first())} again", "Android does not let Faceplate into it any more.", reopen)
            for (folder in s.folders) Entry("Folder: " + folderName(folder), "Tap to remove it from the library.") {
                nav.popup = {
                    Confirm("Remove folder", "Take this folder out of the library? The files stay where they are.", "Remove", nav) {
                        app.settings.update { it.copy(folders = it.folders - folder) }
                        app.scope.launch { app.scanner.scan() }
                    }
                }
            }
            Entry("Add a music folder...", "Formats that Android does not know, such as APE, DSF, MOD or CUE sheets, are only found in folders that you add.", pick)
            Entry("Look for new music", if (progress.running) (if (progress.total > 0) "Reading ${progress.done} of ${progress.total}" else "Looking...") else "${count(total, "track")} in the library") { app.scope.launch { app.scanner.scan() } }
            Divider()
            Heading("Sound")
            Entry("Sound and USB DAC...", "Crossfade, even loudness, the kind of equalizer, and what goes to an external DAC.") { nav.open(Screen.Sound) }
            Divider()
            Heading("Screen")
            Entry("Change faceplate...") { nav.open(Screen.Skins) }
            Note("Visualizer:")
            Choice(listOf(Visual.SPECTRUM to "Bars", Visual.SCOPE to "Wave", Visual.OFF to "Off"), s.visual) { v -> app.settings.update { it.copy(visual = v) } }
            Switch("Large text in lists and windows", s.largeText) { v -> app.settings.update { it.copy(largeText = v) } }
            Switch("Keep the screen on while music plays", s.keepScreenOn) { v -> app.settings.update { it.copy(keepScreenOn = v) } }
            Divider()
            Entry("About Faceplate") { nav.open(Screen.About) }
        }
    }
}

@Composable
fun AboutScreen(nav: Nav) = Window("About Faceplate", nav::back) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Note("Faceplate ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 8.un))
        Note("A music player whose face you can take off and draw yourself.")
        Note("There are no ads and no accounts, and the app has no access to the internet at all, so nothing you listen to leaves this phone.")
        Note("Faceplate is free software under the GNU General Public License, version 3 or later. You may use it, study it, change it and pass it on. The templates and the built-in faceplates are in the public domain (CC0).")
        Divider()
        Heading("Made with")
        for ((file, name) in LICENCES) Entry(name) { nav.open(Screen.Licence(file, name)) }
    }
}

val LICENCES = listOf(
    "gpl-3.0.txt" to "Faceplate: GNU GPL 3.0", "ffmpeg.txt" to "FFmpeg: decoding of most formats (LGPL 2.1)", "libopenmpt.txt" to "libopenmpt: MOD, XM, S3M, IT (BSD)", "taglib.txt" to "TagLib: tags (LGPL 2.1 or MPL 1.1)",
    "fonts.txt" to "Fonts: Silkscreen (OFL), DejaVu, Liberation", "apache-2.0.txt" to "AndroidX, Media3, Kotlin (Apache 2.0)",
)

@Composable
fun LicenceScreen(screen: Screen.Licence, nav: Nav) = Window(screen.name.substringBefore(':'), nav::back) {
    val context = LocalContext.current
    val lines by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { runCatching { context.assets.open("licences/${screen.file}").use { it.readBytes().decodeToString().lines() } }.getOrDefault(listOf("The text is missing from this build.")) } }
    Listing(Modifier.weight(1f).fillMaxWidth().padding(top = 6.un, bottom = 6.un)) {
        itemsIndexed(lines) { _, line -> Label(line.ifEmpty { " " }, Modifier.fillMaxWidth().padding(horizontal = 6.un, vertical = 1.un), lines = 12) }
    }
}

/** Forgets nothing between two screens: how large a unit is for a window of this width. */
@Composable
fun windowUnit(units: Int): Float {
    val density = LocalDensity.current
    val config = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    return scale(minOf(config.width, config.height, (420 * density.density).toInt()).toFloat(), units)
}
