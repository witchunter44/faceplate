// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import app.faceplate.player.library.Cue
import app.faceplate.player.library.Lyrics
import app.faceplate.player.library.PlaylistFiles
import app.faceplate.player.library.Track
import app.faceplate.player.library.decodeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFormatsTest {
    private fun track(folder: String, name: String, title: String = name, artist: String = "") = Track(uri = "$folder/$name", name = name, folder = folder, title = title, artist = artist, source = "t", durationMs = 61_500)

    @Test fun m3uRoundTrip() {
        val tracks = listOf(track("Music/A", "one.flac", "One", "Band"), track("Music/B", "one.flac", "Other"))
        val entries = PlaylistFiles.parse(PlaylistFiles.writeM3u(tracks))
        assertEquals(listOf("Band - One", "Other"), entries.map { it.title })
        assertEquals(61, entries[0].seconds)
        assertEquals(tracks, entries.map { PlaylistFiles.match(it, tracks) })
    }

    @Test fun windowsPathsMatchByTheEndOfThePath() {
        val tracks = listOf(track("Music/Disc 1", "01.mp3"), track("Music/Disc 2", "01.mp3"))
        val entries = PlaylistFiles.parse("D:\\Muzyka\\Disc 2\\01.MP3\r\n# comment\r\n\r\nmissing.ogg")
        assertEquals(tracks[1], PlaylistFiles.match(entries[0], tracks))
        assertNull(PlaylistFiles.match(entries[1], tracks))
    }

    @Test fun pls() {
        val entries = PlaylistFiles.parse("[playlist]\nFile2=b.mp3\nTitle2=B\nFile1=a.mp3\nLength1=5\nNumberOfEntries=2\nVersion=2")
        assertEquals(listOf("a.mp3", "b.mp3"), entries.map { it.path })
        assertEquals(5, entries[0].seconds)
        assertEquals("B", entries[1].title)
    }

    @Test fun cueTracksEndWhereTheNextBegins() {
        val sheet = Cue.parse(
            """REM GENRE Rock
            REM DATE 1999
            PERFORMER "The Band"
            TITLE "Album"
            FILE "album.flac" WAVE
              TRACK 01 AUDIO
                TITLE "First"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Second"
                PERFORMER "Guest"
                INDEX 00 03:58:00
                INDEX 01 04:00:15""",
        )
        assertEquals("Album" to 1999, sheet.title to sheet.year)
        assertEquals(listOf(0L to 240_200L, 240_200L to 0L), sheet.tracks.map { it.startMs to it.endMs })
        assertEquals(listOf("", "Guest"), sheet.tracks.map { it.performer })
    }

    @Test fun lyrics() {
        val l = Lyrics.parse("[ar:X]\n[offset:+500]\n[00:10.50][00:20.5]Chorus\n[00:01.00]Start")!!
        assertTrue(l.synced)
        assertEquals(listOf(500L, 10_000L, 20_000L), l.lines.map { it.timeMs })
        assertEquals(-1, l.indexAt(100))
        assertEquals(1, l.indexAt(19_999))
        assertFalse(Lyrics.parse("just\nwords")!!.synced)
        assertNull(Lyrics.parse("[ti:nothing]\n\n"))
    }

    @Test fun encodings() {
        assertEquals("Zażółć", decodeText("Zażółć".toByteArray()))
        assertEquals("Motörhead", decodeText("Motörhead".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("ok", decodeText(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "ok".toByteArray(Charsets.UTF_16LE)))
    }
}
