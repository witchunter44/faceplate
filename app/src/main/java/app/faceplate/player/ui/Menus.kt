// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.faceplate.player.App
import app.faceplate.player.EqPresets
import app.faceplate.player.app
import app.faceplate.player.library.Playlist
import app.faceplate.player.library.PlaylistFiles
import app.faceplate.player.library.Track
import app.faceplate.player.library.decodeText
import app.faceplate.player.widget.WidgetKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MainMenu(deck: Deck, nav: Nav) = Popup(nav::close, "Faceplate") {
    MenuItem("Music library") { nav.open(Screen.Library) }
    MenuItem("Now playing and lyrics", enabled = deck.track != null) { nav.open(Screen.NowPlaying) }
    MenuItem("Edit tags...", enabled = deck.track != null) { deck.track?.let { nav.open(Screen.Tags(it)) } }
    Divider()
    MenuItem("Equalizer", checked = deck.settings.eqShown) { nav.close(); deck.click("eqToggle") }
    MenuItem("Playlist", checked = deck.settings.listShown) { nav.close(); deck.click("listToggle") }
    MenuItem("Equalizer presets...") { nav.popup = { PresetMenu(deck, nav) } }
    MenuItem("Sleep timer...", if (deck.state.sleepAt == 0L) "off" else "on") { nav.popup = { SleepMenu(deck, nav) } }
    Divider()
    MenuItem("Change faceplate...") { nav.open(Screen.Skins) }
    if (LocalContext.current.app.widgets.canPin) MenuItem("Put on the home screen...") { nav.popup = { WidgetMenu(nav) } }
    MenuItem("Settings") { nav.open(Screen.Settings) }
    MenuItem("About Faceplate") { nav.open(Screen.About) }
}

/** The launcher then asks where to put it. */
@Composable
fun WidgetMenu(nav: Nav) {
    val app = LocalContext.current.app
    Popup(nav::close, "Widgets") {
        for (kind in WidgetKind.entries) MenuItem(kind.title, kind.size) { nav.close(); app.scope.launch { if (!app.widgets.pin(kind)) nav.note = "This home screen takes no widgets from apps. Hold a finger on it to add one." } }
        Note("They always wear the faceplate that the player wears.")
    }
}

@Composable
fun PresetMenu(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    fun use(p: app.faceplate.player.EqPreset) = app.settings.update { it.copy(eqEnabled = true, eq = p, eqCurve = null) }
    Popup(nav::close, "Equalizer presets") {
        MenuItem("Save these settings as...") {
            nav.popup = { NamePlaylist("", "Save preset", nav) { name -> app.settings.update { it.copy(userPresets = it.userPresets + (name to it.eq)) } } }
        }
        if (deck.settings.userPresets.isNotEmpty()) {
            Divider()
            for ((name, p) in deck.settings.userPresets) MenuItem(name, checked = deck.settings.eq == p) { nav.close(); use(p) }
            MenuItem("Delete a preset...") {
                nav.popup = {
                    Popup(nav::close, "Delete a preset") {
                        for (name in deck.settings.userPresets.keys) MenuItem(name) { nav.close(); app.settings.update { it.copy(userPresets = it.userPresets - name) } }
                    }
                }
            }
        }
        Divider()
        for ((name, p) in EqPresets.builtIn) MenuItem(name, checked = deck.settings.eq == p) { nav.close(); use(p) }
    }
}

@Composable
fun SleepMenu(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val at = deck.state.sleepAt
    Popup(nav::close, "Sleep timer") {
        if (at > 0) Note("The music stops in ${((at - android.os.SystemClock.elapsedRealtime()) / 60_000 + 1).coerceAtLeast(1)} min.")
        MenuItem("Off", checked = at == 0L) { nav.close(); app.playback.setSleep(0) }
        MenuItem("At the end of this track", checked = at == -1L) { nav.close(); app.playback.setSleep(-1) }
        for (m in listOf(10, 20, 30, 45, 60, 90)) MenuItem("In $m minutes") { nav.close(); app.playback.setSleep(m); nav.note = "The music will stop in $m minutes" }
    }
}

@Composable
fun AddMenu(nav: Nav) {
    val app = LocalContext.current.app
    val pick = rememberFolderPicker()
    Popup(nav::close, "Add") {
        MenuItem("From the library...") { nav.open(Screen.Library) }
        MenuItem("The whole library") { nav.close(); app.collect(app.db.tracks().all()) { app.playback.add(it); nav.note = "${count(it.size, "track")} added" } }
        MenuItem("A new music folder...") { pick() }
    }
}

@Composable
fun RemoveMenu(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val p = app.playback
    Popup(nav::close, "Remove") {
        Note("To remove certain tracks, hold a finger on them first.")
        MenuItem("The track that is playing", enabled = deck.track != null) { nav.close(); deck.state.currentUid?.let { p.remove(setOf(it)) } }
        MenuItem("Tracks before it", enabled = deck.state.index > 0) { nav.close(); p.remove(deck.state.queue.take(deck.state.index).mapTo(HashSet()) { it.uid }) }
        MenuItem("Repeated tracks") {
            nav.close()
            val seen = HashSet<Long>()
            p.remove(deck.state.queue.filter { !seen.add(it.track.id) && it.uid != deck.state.currentUid }.mapTo(HashSet()) { it.uid })
        }
        MenuItem("Everything", enabled = deck.state.queue.isNotEmpty()) { nav.close(); p.clear() }
    }
}

@Composable
fun ListsMenu(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val lists = remember { app.db.playlists().all() }.seen(emptyList())
    val import = rememberPlaylistImport(nav)
    Popup(nav::close, "Playlists") {
        MenuItem("Save the player's list as...", enabled = deck.state.queue.isNotEmpty()) { nav.popup = { PickPlaylist(deck.state.queue.map { it.track }, nav, fresh = true) } }
        MenuItem("Import M3U or PLS...") { import() }
        if (lists.isNotEmpty()) Divider()
        for (p in lists) MenuItem(p.name, count(p.count, "track")) { nav.open(Screen.List(p.id, p.name)) }
    }
}

@Composable
fun TrackMenu(t: Track, nav: Nav) {
    val app = LocalContext.current.app
    Popup(nav::close, t.title) {
        MenuItem("Play next") { nav.close(); app.playback.add(listOf(t), afterCurrent = true) }
        MenuItem("Add to the end") { nav.close(); app.playback.add(listOf(t)); nav.note = "Added" }
        MenuItem("Add to a playlist...") { nav.popup = { PickPlaylist(listOf(t), nav) } }
        Divider()
        if (t.album.isNotEmpty()) MenuItem("Album: ${t.album}") { nav.open(Screen.Tracks("album", t.album)) }
        if (t.displayArtist.isNotEmpty()) MenuItem("Artist: ${t.displayArtist}") { nav.open(Screen.Tracks("artist", t.displayArtist)) }
        MenuItem("Folder: ${t.folder.substringAfterLast('/').ifEmpty { "main folder" }}") { nav.open(Screen.Tracks("folder", t.folder)) }
        Divider()
        MenuItem("Edit tags...") { nav.open(Screen.Tags(t)) }
        MenuItem("About this file...") { nav.popup = { FileInfo(t, nav) } }
    }
}

@Composable
private fun FileInfo(t: Track, nav: Nav) = Popup(nav::close, "About this file", { PushButton("OK", onClick = nav::close) }) {
    val lines = listOf(
        "File" to t.name, "Folder" to "/" + t.folder, "Format" to Deck.codecName(t.codec), "Length" to length(t.durationMs),
        "Quality" to listOfNotNull(t.sampleRate.takeIf { it > 0 }?.let { "$it Hz" }, t.bits.takeIf { it > 0 }?.let { "$it bit" }, Deck.channels(t.channels), t.kbps.takeIf { it > 0 }?.let { "$it kbps" }).joinToString(", "),
        "Size" to if (t.size > 0) "%.1f MB".format(java.util.Locale.US, t.size / 1048576.0) else "",
        "ReplayGain" to listOfNotNull(t.trackGain?.let { "track %+.2f dB".format(java.util.Locale.US, it) }, t.albumGain?.let { "album %+.2f dB".format(java.util.Locale.US, it) }).joinToString(", "),
        "Loudness" to t.loudness?.let { "%.1f LUFS, measured by Faceplate".format(java.util.Locale.US, it) }.orEmpty(),
        "Played" to if (t.plays == 1) "once" else "${t.plays} times",
    )
    Column(Modifier.padding(vertical = 4.un)) { for ((name, value) in lines) if (value.isNotEmpty()) Note("$name: $value") }
}

/** Adds tracks to a playlist, or makes a new one of them. */
@Composable
fun PickPlaylist(tracks: List<Track>, nav: Nav, fresh: Boolean = false) {
    val app = LocalContext.current.app
    val lists = remember { app.db.playlists().all() }.seen(emptyList())
    fun put(id: Long, replace: Boolean) = app.scope.launch { if (replace) app.db.playlists().replace(id, tracks.map { it.id }) else app.db.playlists().append(id, tracks.map { it.id }) }
    Popup(nav::close, if (fresh) "Save the list" else "Add ${count(tracks.size, "track")} to") {
        MenuItem("A new playlist...") {
            nav.popup = { NamePlaylist("", "New playlist", nav) { name -> app.scope.launch { put(app.db.playlists().insert(Playlist(name = name, created = System.currentTimeMillis())), true) } } }
        }
        if (lists.isNotEmpty()) Divider()
        for (p in lists) MenuItem(if (fresh) "Replace: ${p.name}" else p.name, p.count.toString()) { nav.close(); put(p.id, fresh); nav.note = if (fresh) "Saved as ${p.name}" else "Added to ${p.name}" }
    }
}

@Composable
fun NamePlaylist(old: String, title: String, nav: Nav, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(old) }
    val done = { if (name.isNotBlank()) { nav.close(); onName(name.trim()) } }
    Popup(nav::close, title, { PushButton("Cancel", onClick = nav::close); PushButton("OK", enabled = name.isNotBlank(), onClick = done) }) {
        Label("Name", Modifier.padding(start = 10.un, top = 8.un), color = LocalUi.current.onCase)
        Field(name, "Name", Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 4.un), focus = true, onDone = done) { name = it.take(80) }
    }
}

@Composable
fun PlaylistMenu(id: Long, name: String, nav: Nav) {
    val app = LocalContext.current.app
    Popup(nav::close, name) {
        MenuItem("Play") { nav.home(); app.collect(app.db.playlists().tracks(id)) { app.playback.playAll(it) } }
        MenuItem("Add to the end") { nav.close(); app.collect(app.db.playlists().tracks(id)) { app.playback.add(it) } }
        MenuItem("Rename...") {
            nav.popup = {
                NamePlaylist(name, "Rename playlist", nav) { new ->
                    app.scope.launch { app.db.playlists().rename(id, new) }
                    if (nav.stack.lastOrNull() == Screen.List(id, name)) { nav.stack.removeAt(nav.stack.lastIndex); nav.stack += Screen.List(id, new) }
                }
            }
        }
        MenuItem("Save as an M3U file...") { nav.saving = Saving.playlist(id, name) }
        Divider()
        MenuItem("Delete...") {
            nav.popup = {
                Confirm("Delete playlist", "Delete \"$name\"? The music files stay where they are.", "Delete", nav) {
                    app.scope.launch { app.db.playlists().delete(id) }
                    nav.stack.removeAll { it is Screen.List && it.id == id }
                }
            }
        }
    }
}

@Composable
fun Confirm(title: String, text: String, yes: String, nav: Nav, onYes: () -> Unit) =
    Popup(nav::close, title, { PushButton("Cancel", onClick = nav::close); PushButton(yes) { nav.close(); onYes() } }) { Note(text, Modifier.padding(vertical = 6.un)) }

/** How many tracks an M3U or PLS file names, and those of them that are in the library. */
suspend fun readPlaylist(app: App, uri: Uri): Pair<Int, List<Track>> {
    val text = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)!!.use { decodeText(it.readBytes()) } }.getOrNull() }
    val entries = text?.let(PlaylistFiles::parse).orEmpty()
    return entries.size to entries.mapNotNull { e -> PlaylistFiles.match(e, app.db.tracks().byName(e.fileName)) }
}

fun nothingIn(entries: Int) = if (entries == 0) "This is not a playlist" else "None of its ${count(entries, "track")} is in the library"

@Composable
fun rememberPlaylistImport(nav: Nav): () -> Unit {
    val app = LocalContext.current.app
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch {
            nav.close()
            val name = displayName(app, uri).substringBeforeLast('.').ifEmpty { "Playlist" }
            val (entries, found) = readPlaylist(app, uri)
            if (found.isEmpty()) nav.note = nothingIn(entries)
            else {
                val id = app.db.playlists().insert(Playlist(name = name, created = System.currentTimeMillis()))
                app.db.playlists().append(id, found.map { it.id })
                nav.note = if (found.size == entries) "Imported ${count(found.size, "track")}" else "Imported ${found.size} of $entries tracks. The others are not in the library."
            }
        }
    }
    return { launcher.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/x-scpls", "application/octet-stream", "text/plain", "*/*")) }
}
