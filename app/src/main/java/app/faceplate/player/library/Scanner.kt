// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.library

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.core.net.toUri
import app.faceplate.engine.AudioFile
import app.faceplate.engine.AudioInfo
import app.faceplate.player.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

data class ScanProgress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val file: String = "", val added: Int = 0)

private class Found(val uri: Uri, val name: String, val folder: String, val size: Long, val modified: Long)

/** Fills the library from the system's music index and from the folders the user picked. */
class Scanner(private val context: Context, private val db: FaceplateDatabase, private val settings: SettingsStore) {
    private val mutex = Mutex()
    private val state = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = state.asStateFlow()
    private val tracks get() = db.tracks()

    val permission: String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val permitted: Boolean get() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Folders that Android has closed to Faceplate, which happens when its data was moved to a new phone. */
    fun shut(folders: List<String>): List<String> {
        val open = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
        return folders.filter { it !in open }
    }

    suspend fun scan() = withContext(Dispatchers.IO) {
        mutex.withLock {
            state.value = ScanProgress(running = true)
            try {
                val folders = settings.value.folders
                for (gone in tracks.sources() - folders.toSet() - MEDIA - OPENED) tracks.deleteSource(gone)
                db.sidecars().keep(folders)
                val covered = HashSet<String>()
                for (folder in folders) scanFolder(folder, covered)
                if (permitted) scanMedia(covered)
            } finally {
                state.value = state.value.copy(running = false, file = "")
            }
        }
    }

    private suspend fun scanMedia(covered: Set<String>) {
        val found = queryMedia().filter { key(it.folder, it.name) !in covered }
        import(found, MEDIA, emptyMap())
    }

    private fun queryMedia(): List<Found> {
        val out = mutableListOf<Found>()
        val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.Audio.Media.DATA
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, path, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED)
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val root = @Suppress("DEPRECATION") Environment.getExternalStorageDirectory().path + "/"
        context.contentResolver.query(base, columns, "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0", null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val raw = c.getString(2).orEmpty()
                val folder = if (Build.VERSION.SDK_INT >= 29) raw.trimEnd('/') else raw.removePrefix(root).substringBeforeLast('/', "")
                out += Found(ContentUris.withAppendedId(base, c.getLong(0)), name, folder, c.getLong(3), c.getLong(4))
            }
        }
        return out
    }

    private suspend fun scanFolder(tree: String, covered: MutableSet<String>) {
        val root = tree.toUri()
        val audio = mutableListOf<Found>()
        val cues = mutableListOf<Found>()
        val sidecars = mutableListOf<Sidecar>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(root)))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        var readable = false
        while (pending.isNotEmpty()) {
            val folderId = pending.removeFirst()
            val folder = folderId.substringAfter(':')
            runCatching {
                context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(root, folderId), columns, null, null, null)?.use { c ->
                    readable = true
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        val name = c.getString(1) ?: continue
                        if (c.getString(2) == Document.MIME_TYPE_DIR) {
                            if (!name.startsWith('.')) pending += id
                            continue
                        }
                        val item = Found(DocumentsContract.buildDocumentUriUsingTree(root, id), name, folder, c.getLong(3), c.getLong(4) / 1000)
                        val base = name.substringBeforeLast('.').lowercase()
                        when (val ext = name.substringAfterLast('.', "").lowercase()) {
                            "cue" -> cues += item
                            "lrc" -> sidecars += Sidecar("$folder/$base", Sidecar.LYRICS, item.uri.toString(), tree)
                            "jpg", "jpeg", "png", "webp" -> if (base in coverNames) sidecars += Sidecar(folder, Sidecar.COVER, item.uri.toString(), tree)
                            else -> if (ext in AudioFile.extensions || base.startsWith("mod.")) audio += item
                        }
                    }
                }
            }
        }
        // the memory card is out or the permission is gone: keep what is known instead of emptying the library
        if (!readable) return
        db.sidecars().replace(tree, sidecars)
        audio.mapTo(covered) { key(it.folder, it.name) }
        val sheets = HashMap<String, Pair<CueSheet, List<CueTrack>>>()
        for (cue in cues) {
            val sheet = runCatching { context.contentResolver.openInputStream(cue.uri)?.use { Cue.parse(decodeText(it.readBytes())) } }.getOrNull() ?: continue
            for ((file, parts) in sheet.tracks.groupBy { it.file }) {
                val name = file.substringAfterLast('/').substringAfterLast('\\')
                val near = audio.filter { it.folder == cue.folder }
                // the sheet often still names the WAV that was later packed into FLAC or APE
                val target = near.firstOrNull { it.name.equals(name, true) }
                    ?: near.firstOrNull { it.name.substringBeforeLast('.').equals(name.substringBeforeLast('.'), true) }
                    ?: near.firstOrNull { it.name.substringBeforeLast('.').equals(cue.name.substringBeforeLast('.'), true) } ?: continue
                if (parts.size > 1) sheets[target.uri.toString()] = sheet to parts
            }
        }
        import(audio, tree, sheets)
    }

    private suspend fun import(found: List<Found>, source: String, sheets: Map<String, Pair<CueSheet, List<CueTrack>>>) = coroutineScope {
        val known = tracks.known(source).groupBy { it.uri }
        val present = found.mapTo(HashSet()) { it.uri.toString() }
        known.filterKeys { it !in present }.values.flatten().map { it.id }.chunked(500).forEach { tracks.delete(it) }
        val changed = found.filter { f -> known[f.uri.toString()].let { k -> k == null || k.any { it.size != f.size || it.modified != f.modified } || (f.uri.toString() in sheets && k.size < 2) } }
        // files that move from the system index into a picked folder keep their play counts and playlists
        val adoptable = if (source == MEDIA) emptyMap() else tracks.known(MEDIA).map { it.id }.chunked(500).flatMap { tracks.byIds(it) }.filter { it.startMs == 0L && it.endMs == 0L }.associateBy { key(it.folder, it.name) }
        val done = AtomicInteger()
        state.value = state.value.copy(done = 0, total = changed.size)
        val gate = Semaphore((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4))
        changed.map { f ->
            async {
                gate.withPermit {
                    val made = runCatching { read(f, source, sheets[f.uri.toString()]) }.getOrDefault(emptyList())
                    val stale = known[f.uri.toString()].orEmpty().filter { k -> made.none { it.startMs == k.startMs } }
                    if (stale.isNotEmpty()) tracks.delete(stale.map { it.id })
                    val old = adoptable[key(f.folder, f.name)]
                    if (old != null && made.size == 1 && known[f.uri.toString()] == null) {
                        tracks.update(made[0].copy(id = old.id, added = old.added, plays = old.plays, lastPlayed = old.lastPlayed))
                    } else {
                        made.forEach { tracks.put(it) }
                    }
                    state.value = state.value.copy(done = done.incrementAndGet(), file = f.name, added = state.value.added + made.size)
                }
            }
        }.awaitAll()
    }

    /** Reads one file again, after its tags were edited. */
    suspend fun refresh(track: Track) = withContext(Dispatchers.IO) {
        if (track.startMs != 0L || track.endMs != 0L) return@withContext
        val f = Found(track.uri.toUri(), track.name, track.folder, track.size, track.modified)
        read(f, track.source, null).singleOrNull()?.let { tracks.update(it.copy(id = track.id, added = track.added, plays = track.plays, lastPlayed = track.lastPlayed)) }
    }

    /** A file that another app wants to have played: it joins the library without a folder of its own. */
    suspend fun readOnce(uri: Uri, name: String): List<Track> = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val made = runCatching { read(Found(uri, name, "", 0, 0), OPENED, null) }.getOrDefault(emptyList())
        made.forEach { tracks.put(it) }
        if (made.isEmpty()) emptyList() else tracks.byUri(uri.toString())
    }

    private fun read(f: Found, source: String, sheet: Pair<CueSheet, List<CueTrack>>?): List<Track> {
        val info = open(f.uri)?.use { AudioFile.read(it, f.name) } ?: return emptyList()
        val whole = describe(info, f, source)
        val embedded = if (sheet == null) info.tags["CUESHEET"]?.let(Cue::parse)?.takeIf { it.tracks.size > 1 } else null
        val (cue, parts) = sheet ?: embedded?.let { it to it.tracks } ?: return listOf(whole)
        return parts.map { p ->
            val end = if (p.endMs > 0) p.endMs else 0
            whole.copy(
                startMs = p.startMs, endMs = end, durationMs = (if (end > 0) end else info.durationMs) - p.startMs,
                title = p.title.ifEmpty { "Track ${p.number}" }, artist = p.performer.ifEmpty { cue.performer.ifEmpty { whole.artist } },
                album = cue.title.ifEmpty { whole.album }, albumArtist = cue.performer.ifEmpty { whole.albumArtist }, trackNo = p.number,
                year = if (cue.year > 0) cue.year else whole.year, genre = cue.genre.ifEmpty { whole.genre },
            )
        }.filter { it.durationMs > 0 }
    }

    private fun describe(info: AudioInfo, f: Found, source: String): Track {
        fun tag(vararg names: String) = names.firstNotNullOfOrNull { info.tags[it]?.trim()?.ifEmpty { null } }.orEmpty()
        fun number(s: String) = s.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        // Opus stores its gain as Q7.8 relative to -23 LUFS, ReplayGain aims at -18
        fun gain(plain: String, opus: String) = tag(plain).lowercase().removeSuffix("db").trim().toFloatOrNull() ?: tag(opus).toIntOrNull()?.let { it / 256f + 5f }
        return Track(
            uri = f.uri.toString(), name = f.name, folder = f.folder, source = source,
            title = tag("TITLE").ifEmpty { f.name.substringBeforeLast('.') }, artist = tag("ARTIST"), album = tag("ALBUM"), albumArtist = tag("ALBUMARTIST", "ALBUM ARTIST"),
            trackNo = number(tag("TRACKNUMBER")), discNo = number(tag("DISCNUMBER")), year = number(tag("DATE", "YEAR", "ORIGINALDATE").take(4)), genre = tag("GENRE"),
            durationMs = info.durationMs, sampleRate = info.sampleRate, channels = info.channels, bits = info.bits, bitrate = info.bitrate, codec = info.codec,
            trackGain = gain("REPLAYGAIN_TRACK_GAIN", "R128_TRACK_GAIN"), albumGain = gain("REPLAYGAIN_ALBUM_GAIN", "R128_ALBUM_GAIN"),
            size = f.size, modified = f.modified, added = System.currentTimeMillis(),
        )
    }

    fun open(uri: Uri, mode: String = "r"): ParcelFileDescriptor? = runCatching { context.contentResolver.openFileDescriptor(uri, mode) }.getOrNull()

    companion object {
        const val MEDIA = "media"
        const val OPENED = "opened"
        private val coverNames = setOf("cover", "folder", "front", "album", "albumart")
        private fun key(folder: String, name: String) = "$folder/$name".lowercase()
    }
}
