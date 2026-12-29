// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.library

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Playlists, CUE sheets and lyrics are plain text in whatever encoding their author's computer used. */
fun decodeText(bytes: ByteArray, fallback: Charset = Charset.forName("windows-1252")): String {
    fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
    return when {
        starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        starts(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        starts(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrElse { String(bytes, fallback) }
    }
}

/** An entry of an M3U or PLS file. */
data class PlaylistEntry(val path: String, val title: String = "", val seconds: Int = -1) {
    /** File name without folders, whichever slash the file uses. */
    val fileName: String get() = path.substringAfterLast('/').substringAfterLast('\\')
}

object PlaylistFiles {
    fun parse(text: String): List<PlaylistEntry> = if (text.lineSequence().any { it.trim().equals("[playlist]", ignoreCase = true) }) parsePls(text) else parseM3u(text)

    private fun parseM3u(text: String): List<PlaylistEntry> {
        val entries = mutableListOf<PlaylistEntry>()
        var title = ""
        var seconds = -1
        for (line in text.lineSequence().map { it.trim() }) when {
            line.startsWith("#EXTINF:", ignoreCase = true) -> {
                val rest = line.substring(8)
                seconds = rest.takeWhile { it.isDigit() || it == '-' }.toIntOrNull() ?: -1
                title = rest.substringAfter(',', "").trim()
            }
            line.isEmpty() || line.startsWith("#") -> Unit
            else -> {
                entries += PlaylistEntry(line, title, seconds)
                title = ""
                seconds = -1
            }
        }
        return entries
    }

    private fun parsePls(text: String): List<PlaylistEntry> {
        val values = text.lineSequence().mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }.toMap()
        return values.keys.filter { it.startsWith("file") }.mapNotNull { it.substring(4).toIntOrNull() }.sorted().map { n ->
            PlaylistEntry(values.getValue("file$n"), values["title$n"].orEmpty(), values["length$n"]?.toIntOrNull() ?: -1)
        }
    }

    fun writeM3u(tracks: List<Track>): String = buildString {
        append("#EXTM3U\n")
        for (t in tracks) {
            append("#EXTINF:${t.durationMs / 1000},${t.displayTitle.replace('\n', ' ')}\n")
            append(if (t.folder.isEmpty()) t.name else "${t.folder}/${t.name}").append('\n')
        }
    }

    /** Finds the tracks a playlist speaks of. Folders differ between devices, so the longest matching end of the path wins. */
    fun match(entry: PlaylistEntry, candidates: List<Track>): Track? {
        val wanted = entry.path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        fun score(t: Track): Int {
            val have = "${t.folder}/${t.name}".split('/').filter { it.isNotEmpty() }
            var n = 0
            while (n < wanted.size && n < have.size && wanted[wanted.size - 1 - n].equals(have[have.size - 1 - n], ignoreCase = true)) n++
            return n
        }
        return candidates.filter { it.name.equals(entry.fileName, ignoreCase = true) }
            .maxWithOrNull(compareBy<Track> { score(it) }.thenBy { it.displayTitle.equals(entry.title, ignoreCase = true) })
    }
}

data class CueTrack(val file: String, val number: Int, val title: String, val performer: String, val startMs: Long, val endMs: Long)
data class CueSheet(val title: String, val performer: String, val genre: String, val year: Int, val tracks: List<CueTrack>)

object Cue {
    private val word = Regex("\"([^\"]*)\"|(\\S+)")

    fun parse(text: String): CueSheet {
        var albumTitle = ""; var albumPerformer = ""; var genre = ""; var year = 0
        var file = ""; var number = 0; var title = ""; var performer = ""; var start = -1L
        val tracks = mutableListOf<CueTrack>()
        fun finish() {
            if (number > 0 && start >= 0) tracks += CueTrack(file, number, title, performer, start, 0)
            number = 0; title = ""; performer = ""; start = -1
        }
        for (line in text.lineSequence()) {
            val words = word.findAll(line.trim()).map { it.groups[1]?.value ?: it.groups[2]?.value ?: "" }.toList()
            if (words.size < 2) continue
            when (words[0].uppercase()) {
                "REM" -> if (words.size > 2) when (words[1].uppercase()) {
                    "GENRE" -> genre = words[2]
                    "DATE" -> year = words[2].take(4).toIntOrNull() ?: 0
                }
                "FILE" -> { finish(); file = words[1] }
                "TRACK" -> { finish(); number = words[1].toIntOrNull() ?: 0 }
                "TITLE" -> if (number > 0) title = words[1] else albumTitle = words[1]
                "PERFORMER" -> if (number > 0) performer = words[1] else albumPerformer = words[1]
                // INDEX 01 is where the track starts; INDEX 00 is the pause before it and belongs to the previous one
                "INDEX" -> if (words.size > 2 && words[1].toIntOrNull() == 1) time(words[2])?.let { start = it }
            }
        }
        finish()
        val closed = tracks.mapIndexed { i, t -> tracks.getOrNull(i + 1)?.takeIf { it.file == t.file }?.let { t.copy(endMs = it.startMs) } ?: t }
        return CueSheet(albumTitle, albumPerformer, genre, year, closed)
    }

    /** mm:ss:ff with 75 frames to a second. */
    private fun time(s: String): Long? {
        val p = s.split(':').map { it.toLongOrNull() ?: return null }
        return if (p.size == 3) (p[0] * 60 + p[1]) * 1000 + p[2] * 1000 / 75 else null
    }
}

data class LyricLine(val timeMs: Long, val text: String)

/** Synchronised when any line carries a time; otherwise every line has time -1. */
data class Lyrics(val lines: List<LyricLine>) {
    val synced: Boolean get() = lines.any { it.timeMs >= 0 }
    fun indexAt(positionMs: Long): Int = if (synced) lines.indexOfLast { it.timeMs in 0..positionMs } else -1

    companion object {
        private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        private val wordStamp = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
        private val offset = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
        private val header = Regex("^\\[(ar|ti|al|by|au|la|re|ve|length|offset|#)[^]]*]\\s*$", RegexOption.IGNORE_CASE)

        fun parse(text: String): Lyrics? {
            // a positive offset makes the lyrics appear sooner
            val shift = offset.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val timed = mutableListOf<LyricLine>()
            val plain = mutableListOf<LyricLine>()
            for (raw in text.lines().map { it.trim() }) {
                val stamps = stamp.findAll(raw).toList()
                if (stamps.isEmpty()) {
                    if (!header.matches(raw)) plain += LyricLine(-1, raw)
                    continue
                }
                val words = raw.replace(stamp, "").replace(wordStamp, "").trim()
                for (s in stamps) {
                    val (m, sec, f) = s.destructured
                    val fraction = if (f.isEmpty()) 0 else f.padEnd(3, '0').take(3).toLong()
                    timed += LyricLine(maxOf(0, (m.toLong() * 60 + sec.toLong()) * 1000 + fraction - shift), words)
                }
            }
            if (timed.isNotEmpty()) return Lyrics(timed.sortedBy { it.timeMs })
            val trimmed = plain.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
            return if (trimmed.isEmpty()) null else Lyrics(trimmed)
        }
    }
}
