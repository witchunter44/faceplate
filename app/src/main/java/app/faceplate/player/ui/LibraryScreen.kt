// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.faceplate.player.App
import app.faceplate.player.app
import app.faceplate.player.library.Group
import app.faceplate.player.library.Playlist
import app.faceplate.player.library.PlaylistSummary
import app.faceplate.player.library.Scanner
import app.faceplate.player.library.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private enum class Tab(val title: String) { SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists"), LISTS("Playlists"), FOLDERS("Folders"), GENRES("Genres"), NEW("New"), TOP("Top") }

/** Opens at the Music folder. Older Androids would begin with an empty list and hide the memory of the phone. */
private object MusicFolder : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?) = super.createIntent(context, input).putExtra("android.content.extra.SHOW_ADVANCED", true)
}

fun folderName(folder: String) = Uri.decode(folder).substringAfterLast(':').ifEmpty { "whole storage" }

/** Lets the person pick a folder and keeps the right to read it, and to write tags into it. [start]: a folder that was picked before. */
@Composable
fun rememberFolderPicker(start: String? = null): () -> Unit {
    val app = LocalContext.current.app
    val launcher = rememberLauncherForActivityResult(MusicFolder) { uri ->
        if (uri != null) {
            val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { app.contentResolver.takePersistableUriPermission(uri, both) }.recoverCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            app.settings.update { if (uri.toString() in it.folders) it else it.copy(folders = it.folders + uri.toString()) }
            app.scope.launch { app.scanner.scan() }
        }
    }
    return {
        val known = start?.let(Uri::parse)?.let { tree -> runCatching { DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)) }.getOrNull() }
        launcher.launch(known ?: DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music"))
    }
}

@Composable
fun rememberMusicPermission(): () -> Unit {
    val app = LocalContext.current.app
    val context = LocalContext.current
    val asked = remember { longArrayOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        if (given) app.scope.launch { app.scanner.scan() }
        // an answer faster than a hand: Android has stopped asking, and only its own settings can change that
        else if (SystemClock.elapsedRealtime() - asked[0] < 400) runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))) }
    }
    return { asked[0] = SystemClock.elapsedRealtime(); launcher.launch(app.scanner.permission) }
}

@Composable
fun <T> Flow<T>.seen(initial: T): T {
    val value by collectAsStateWithLifecycle(initial)
    return value
}

@Composable
fun LibraryScreen(nav: Nav) {
    val app = LocalContext.current.app
    var tab by rememberSaveable { mutableStateOf(Tab.SONGS) }
    var query by rememberSaveable { mutableStateOf("") }
    val pick = rememberFolderPicker()
    val allow = rememberMusicPermission()
    val total = remember { app.db.tracks().count() }.seen(-1)
    val progress by app.scanner.progress.collectAsStateWithLifecycle()

    Window("Music library", nav::back, { IconButton(Icons.PLUS, "Add a music folder", onClick = pick) }) {
        if (total == 0 && !progress.running) {
            Note("No music here yet.")
            Note("Faceplate can list the music that Android knows about. Formats that Android does not know, such as APE, DSF or MOD, are found in the folders that you add.")
            Column(Modifier.padding(horizontal = 10.un), Arrangement.spacedBy(6.un)) {
                if (!app.scanner.permitted) PushButton("Allow access to music", Modifier.fillMaxWidth(), onClick = allow)
                else PushButton("Look again", Modifier.fillMaxWidth()) { app.scope.launch { app.scanner.scan() } }
                PushButton("Add a music folder", Modifier.fillMaxWidth(), onClick = pick)
            }
            return@Window
        }
        Field(query, "Search", Modifier.fillMaxWidth().padding(horizontal = 6.un, vertical = 4.un), hint = "Search in ${count(maxOf(0, total), "track")}") { query = it }
        if (query.isBlank()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 6.un, end = 6.un, bottom = 4.un), Arrangement.spacedBy(2.un)) {
            for (t in Tab.entries) PushButton(t.title, down = t == tab) { tab = t }
        }
        val dao = app.db.tracks()
        val folders = app.settings.flow.collectAsStateWithLifecycle().value.folders
        val shut = remember(folders, progress.running) { app.scanner.shut(folders) }.firstOrNull()
        val lost by produceState(false, progress.running) { value = !app.scanner.permitted && Scanner.MEDIA in dao.sources() }
        val reopen = rememberFolderPicker(shut)
        if (shut != null) Closed("Android does not let Faceplate into the folder ${folderName(shut)} any more.", "Open it again", reopen)
        else if (lost) Closed("Android does not let Faceplate read your music any more.", "Allow access to music", allow)
        if (query.isNotBlank()) TrackList(remember(query) { dao.search(query.trim()) }, nav, "Nothing matches \"$query\".") else when (tab) {
            Tab.SONGS -> TrackList(remember { dao.all() }, nav)
            Tab.NEW -> TrackList(remember { dao.recentlyAdded() }, nav)
            Tab.TOP -> TrackList(remember { dao.mostPlayed() }, nav, "What you listen to most will gather here.")
            Tab.ALBUMS -> Groups(remember { dao.albums() }, "album", nav)
            Tab.ARTISTS -> Groups(remember { dao.artists() }, "artist", nav)
            Tab.FOLDERS -> Groups(remember { dao.folders() }, "folder", nav)
            Tab.GENRES -> Groups(remember { dao.genres() }, "genre", nav)
            Tab.LISTS -> Playlists(nav)
        }
        if (progress.running) Note(if (progress.total > 0) "Reading ${progress.done} of ${progress.total}: ${progress.file}" else "Looking for music...", Modifier.height(26.un))
    }
}

/** Why nothing would play, and the way out. */
@Composable
private fun Closed(why: String, open: String, onOpen: () -> Unit) {
    Note(why)
    PushButton(open, Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un, bottom = 6.un), onClick = onOpen)
}

private fun source(app: App, kind: String, name: String): Flow<List<Track>> = when (kind) {
    "album" -> app.db.tracks().album(name)
    "artist" -> app.db.tracks().artist(name)
    "folder" -> app.db.tracks().folder(name)
    "genre" -> app.db.tracks().genre(name)
    else -> flowOf(emptyList())
}

@Composable
private fun ColumnScope.Groups(flow: Flow<List<Group>>, kind: String, nav: Nav) {
    val app = LocalContext.current.app
    val groups = flow.seen(emptyList())
    Listing(Modifier.weight(1f).fillMaxWidth().padding(bottom = 6.un)) {
        items(groups, key = { it.name }) { g ->
            val shown = if (kind == "folder") g.name.substringAfterLast('/').ifEmpty { "Main folder" } else g.name
            Line(shown, if (kind == "folder") g.name.substringBeforeLast('/', "") else g.detail, g.count.toString(), more = {
                nav.popup = {
                    Popup(nav::close, shown) {
                        MenuItem("Play") { nav.close(); app.collect(source(app, kind, g.name)) { app.playback.playAll(it) } }
                        MenuItem("Shuffle") { nav.close(); app.collect(source(app, kind, g.name)) { app.playback.playAll(it, shuffle = true) } }
                        MenuItem("Play next") { nav.close(); app.collect(source(app, kind, g.name)) { app.playback.add(it, afterCurrent = true) } }
                        MenuItem("Add to the end") { nav.close(); app.collect(source(app, kind, g.name)) { app.playback.add(it); nav.note = "${count(it.size, "track")} added" } }
                        MenuItem("Add to a playlist...") { app.collect(source(app, kind, g.name)) { all -> nav.popup = { PickPlaylist(all, nav) } } }
                    }
                }
            }) { nav.open(Screen.Tracks(kind, g.name)) }
        }
    }
}

/** Runs [use] on the main thread with what the database says now. */
fun <T> App.collect(flow: Flow<T>, use: (T) -> Unit) {
    scope.launch {
        val value = flow.first()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { use(value) }
    }
}

@Composable
fun TracksScreen(screen: Screen.Tracks, nav: Nav) {
    val app = LocalContext.current.app
    val flow = remember(screen) { source(app, screen.kind, screen.name) }
    Window(if (screen.kind == "folder") screen.name.substringAfterLast('/').ifEmpty { "Main folder" } else screen.name, nav::back) {
        val tracks = flow.seen(emptyList())
        Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(2.un)) {
            PushButton("Play", Modifier.weight(1f)) { app.playback.playAll(tracks); nav.home() }
            PushButton("Shuffle", Modifier.weight(1f)) { app.playback.playAll(tracks, shuffle = true); nav.home() }
            PushButton("Add", Modifier.weight(1f)) { app.playback.add(tracks); nav.note = "${count(tracks.size, "track")} added" }
        }
        TrackList(flow, nav, numbered = screen.kind == "album")
    }
}

/** Tapping plays the track and goes on with the ones below; holding a finger on it starts choosing several. */
@Composable
fun ColumnScope.TrackList(flow: Flow<List<Track>>, nav: Nav, empty: String = "Nothing here yet.", numbered: Boolean = false, menu: (@Composable (Track, Int) -> Unit)? = null) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    val tracks = flow.seen(null as List<Track>?)
    val chosen = remember(flow) { mutableStateMapOf<Int, Boolean>() }
    val playing by app.playback.flow.collectAsStateWithLifecycle()
    val state = rememberLazyListState()
    LaunchedEffect(tracks?.size) { chosen.clear() }
    Listing(Modifier.weight(1f).fillMaxWidth().padding(bottom = 6.un), state, empty.takeIf { tracks != null && tracks.isEmpty() }) {
        itemsIndexed(tracks.orEmpty()) { i, t ->
            Line(
                (if (numbered && t.trackNo > 0) "${t.trackNo}. " else "") + t.title, listOf(t.displayArtist, if (numbered) "" else t.album).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { t.name }, length(t.durationMs),
                if (playing.current?.id == t.id) ui.playing else ui.text, chosen[i] == true,
                onLong = { if (chosen.remove(i) == null) chosen[i] = true },
                more = { nav.popup = { if (menu != null) menu(t, i) else TrackMenu(t, nav) } },
            ) {
                if (chosen.isEmpty()) app.playback.playAll(tracks.orEmpty(), i, shuffle = app.settings.value.shuffle) else if (chosen.remove(i) == null) chosen[i] = true
            }
        }
    }
    if (chosen.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un, bottom = 6.un), Arrangement.spacedBy(2.un)) {
        val picked = chosen.keys.sorted().mapNotNull { tracks.orEmpty().getOrNull(it) }
        PushButton("Play", Modifier.weight(1f)) { app.playback.playAll(picked); chosen.clear() }
        PushButton("Add", Modifier.weight(1f)) { app.playback.add(picked); nav.note = "${count(picked.size, "track")} added"; chosen.clear() }
        PushButton("To a list", Modifier.weight(1f)) { nav.popup = { PickPlaylist(picked, nav) }; chosen.clear() }
        PushButton("All", Modifier.weight(.7f)) { tracks.orEmpty().indices.forEach { chosen[it] = true } }
        IconButton(Icons.CROSS, "Stop choosing") { chosen.clear() }
    }
}

// ------------------------------------------------------------ playlists

@Composable
private fun ColumnScope.Playlists(nav: Nav) {
    val app = LocalContext.current.app
    val lists = remember { app.db.playlists().all() }.seen(null as List<PlaylistSummary>?)
    val import = rememberPlaylistImport(nav)
    Row(Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un, bottom = 4.un), Arrangement.spacedBy(2.un)) {
        PushButton("New", Modifier.weight(1f)) { nav.popup = { NamePlaylist("", "New playlist", nav) { name -> app.scope.launch { app.db.playlists().insert(Playlist(name = name, created = System.currentTimeMillis())) } } } }
        PushButton("Import M3U or PLS", Modifier.weight(2f), onClick = import)
    }
    Listing(Modifier.weight(1f).fillMaxWidth().padding(bottom = 6.un), empty = "No playlists yet. Make a new one, or fill the player and save it with LISTS.".takeIf { lists != null && lists.isEmpty() }) {
        items(lists.orEmpty(), key = { it.id }) { p ->
            Line(p.name, count(p.count, "track"), length(p.durationMs), more = { nav.popup = { PlaylistMenu(p.id, p.name, nav) } }) { nav.open(Screen.List(p.id, p.name)) }
        }
    }
}

@Composable
fun PlaylistScreen(screen: Screen.List, nav: Nav) {
    val app = LocalContext.current.app
    val flow = remember(screen) { app.db.playlists().tracks(screen.id) }
    Window(screen.name, nav::back, { IconButton(Icons.MORE, "Playlist menu") { nav.popup = { PlaylistMenu(screen.id, screen.name, nav) } } }) {
        val tracks = flow.seen(emptyList())
        fun change(next: List<Track>) = app.scope.launch { app.db.playlists().replace(screen.id, next.map { it.id }) }
        Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(2.un)) {
            PushButton("Play", Modifier.weight(1f)) { app.playback.playAll(tracks); nav.home() }
            PushButton("Shuffle", Modifier.weight(1f)) { app.playback.playAll(tracks, shuffle = true); nav.home() }
            PushButton("Add", Modifier.weight(1f)) { app.playback.add(tracks); nav.note = "${count(tracks.size, "track")} added" }
        }
        TrackList(flow, nav, "This playlist is empty. Hold a finger on tracks in the library and press TO A LIST.") { t, i ->
            Popup(nav::close, t.title) {
                MenuItem("Move up", enabled = i > 0) { nav.close(); change(tracks.toMutableList().apply { add(i - 1, removeAt(i)) }) }
                MenuItem("Move down", enabled = i < tracks.size - 1) { nav.close(); change(tracks.toMutableList().apply { add(i + 1, removeAt(i)) }) }
                MenuItem("Remove from this playlist") { nav.close(); change(tracks.filterIndexed { k, _ -> k != i }) }
                Divider()
                MenuItem("More...") { nav.popup = { TrackMenu(t, nav) } }
            }
        }
    }
}
