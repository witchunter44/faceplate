// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.engine

import android.os.ParcelFileDescriptor

/** What is known about a file: numbers from the decoder, tags as TagLib names them (TITLE, ARTIST, ALBUM...). */
data class AudioInfo(
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val bits: Int,
    val bitrate: Int,
    val writable: Boolean,
    val tags: Map<String, String>,
) {
    val codec: String get() = tags["CODEC"].orEmpty()
}

object AudioFile {
    /** Null when Faceplate cannot play the file. [name] is the file name with its extension. */
    fun read(fd: ParcelFileDescriptor, name: String): AudioInfo? {
        val n = LongArray(6)
        val pairs = Native.readMetadata(fd.fd, name.encodeToByteArray(), n) ?: return null
        val tags = (pairs.indices step 2).associate { pairs[it].decodeToString() to pairs[it + 1].decodeToString() }
        return AudioInfo(n[0], n[1].toInt(), n[2].toInt(), n[3].toInt(), n[4].toInt(), n[5] != 0L, tags)
    }

    fun cover(fd: ParcelFileDescriptor, name: String): ByteArray? = Native.readCover(fd.fd, name.encodeToByteArray())

    /** Changes only the tags in [changes]; an empty value removes a tag. [cover]: null keeps the picture, empty removes it. */
    fun writeTags(fd: ParcelFileDescriptor, name: String, changes: Map<String, String>, cover: ByteArray?, mime: String): Boolean {
        val pairs = changes.flatMap { (key, value) -> listOf(key.encodeToByteArray(), value.encodeToByteArray()) }.toTypedArray()
        return Native.writeTags(fd.fd, name.encodeToByteArray(), pairs, cover, mime.encodeToByteArray())
    }

    /** Extensions worth offering to [read] when a folder is scanned. */
    val extensions: Set<String> = (
        "mp3 mp2 mp1 mpa aac m4a m4b mp4 m4r alac flac fla wav wave w64 rf64 aif aiff aifc au snd caf ogg oga ogx opus spx webm mka wma asf ape wv tta tak " +
            "mpc mp+ mpp shn dsf dff wsd ac3 eac3 ec3 dts dtshd thd truehd mlp amr awb 3gp 3ga ra rm oma aa3 at3 voc vqf osq gsm qcp xwma " +
            "mod xm s3m it mptm stm nst mtm med far mdl ams dsm amf okt dmf ptm psm mt2 dbm digi imf j2b gdm umx plm mo3 ult 669 sfx symmod dtm"
        ).split(' ').toSet()
}
