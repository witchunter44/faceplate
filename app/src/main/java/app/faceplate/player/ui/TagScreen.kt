// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.app.Activity
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import app.faceplate.engine.AudioFile
import app.faceplate.engine.AudioInfo
import app.faceplate.player.App
import app.faceplate.player.app
import app.faceplate.player.library.Scanner
import app.faceplate.player.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FIELDS = listOf("TITLE" to "Title", "ARTIST" to "Artist", "ALBUM" to "Album", "ALBUMARTIST" to "Album artist", "TRACKNUMBER" to "Track", "DISCNUMBER" to "Disc", "DATE" to "Year", "GENRE" to "Genre", "LYRICS" to "Lyrics")

@Composable
fun TagScreen(track: Track, nav: Nav) {
    val app = LocalContext.current.app
    var info by remember { mutableStateOf<AudioInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    val values = remember { mutableStateMapOf<String, String>() }
    var cover by remember { mutableStateOf<ByteArray?>(null) } // null: as it was, empty: none
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(track.uri) {
        val read = withContext(Dispatchers.IO) { app.scanner.open(track.uri.toUri())?.use { AudioFile.read(it, track.name) } }
        info = read
        failed = read == null
        for ((key, _) in FIELDS) values[key] = read?.tags?.get(key).orEmpty().ifEmpty { if (key == "LYRICS") read?.tags?.get("UNSYNCEDLYRICS").orEmpty() else "" }
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch(Dispatchers.Main) {
            val bytes = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull() }
            if (bytes == null || mime(bytes) == null) nav.note = "The cover has to be a JPG or a PNG" else cover = bytes
        }
    }
    fun write() {
        val old = info ?: return
        busy = true
        app.scope.launch(Dispatchers.Main) {
            val changes = FIELDS.map { it.first }.filter { values[it].orEmpty() != old.tags[it].orEmpty() }.associateWith { values[it].orEmpty().trim() }
            val ok = withContext(Dispatchers.IO) { writeTags(app, track, changes, cover) }
            busy = false
            nav.note = if (ok) "Saved" else "This file could not be changed"
            if (ok) nav.back()
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { if (it.resultCode == Activity.RESULT_OK) write() }

    Window("Edit tags", nav::back) {
        val i = info
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Note(track.name, Modifier.padding(top = 6.un))
            if (failed) Note("This file cannot be opened.")
            if (track.startMs != 0L || track.endMs != 0L) Note("This track is a part of a longer file described by a CUE sheet, so its title lives in the sheet. The fields below belong to the whole file.")
            if (i != null && !i.writable) Note("Faceplate can play this format, but cannot write tags into it.")
            if (i != null && i.writable) {
                for ((key, name) in FIELDS) {
                    val number = key in setOf("TRACKNUMBER", "DISCNUMBER", "DATE")
                    Label(name, Modifier.padding(start = 10.un, top = 5.un), color = LocalUi.current.onCase)
                    Field(values[key].orEmpty(), name, Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 2.un), lines = if (key == "LYRICS") 12 else 1, number = number && values[key].orEmpty().all { it.isDigit() }) { values[key] = it }
                }
                Note("Lyrics with times, such as [01:23.45], follow the music.")
                Row(Modifier.fillMaxWidth().padding(8.un), Arrangement.spacedBy(2.un)) {
                    PushButton(if (cover?.isNotEmpty() == true) "New cover chosen" else "Choose cover", Modifier.weight(1f)) { picture.launch(arrayOf("image/jpeg", "image/png")) }
                    PushButton("Remove cover", Modifier.weight(1f), down = cover?.isEmpty() == true) { cover = if (cover?.isEmpty() == true) null else ByteArray(0) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(2.un)) {
            PushButton("Cancel", Modifier.weight(1f)) { nav.back() }
            PushButton(if (busy) "Saving..." else "Save", Modifier.weight(1f), enabled = !busy && i?.writable == true) {
                // files from the system index belong to the system: it asks the person first
                if (Build.VERSION.SDK_INT >= 30 && track.source == Scanner.MEDIA) ask.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(app.contentResolver, listOf(track.uri.toUri()))).build()) else write()
            }
        }
    }
}

fun mime(b: ByteArray): String? = when {
    b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
    b.size > 8 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> "image/png"
    else -> null
}

private suspend fun writeTags(app: App, track: Track, changes: Map<String, String>, cover: ByteArray?): Boolean {
    if (changes.isEmpty() && cover == null) return true
    val ok = runCatching { app.scanner.open(track.uri.toUri(), "rw")?.use { AudioFile.writeTags(it, track.name, changes, cover, cover?.let(::mime) ?: "image/jpeg") } ?: false }.getOrDefault(false)
    if (!ok) return false
    app.artwork.forget()
    for (t in app.db.tracks().byUri(track.uri)) app.scanner.refresh(t)
    val fresh = app.db.tracks().byUri(track.uri)
    withContext(Dispatchers.Main) {
        for (t in fresh) app.playback.refresh(t)
        app.playback.reload(track)
    }
    return true
}
