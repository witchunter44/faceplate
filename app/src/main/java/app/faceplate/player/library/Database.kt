// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.library

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** One playable thing: a file, or a part of a file when it comes from a CUE sheet. */
@Entity(tableName = "tracks", indices = [Index("uri", "startMs", unique = true), Index("album"), Index("artist"), Index("folder")])
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    /** File name with extension. */
    val name: String,
    /** Readable path of the folder, used for browsing and for finding lyrics. */
    val folder: String,
    val startMs: Long = 0,
    /** 0: up to the end of the file. */
    val endMs: Long = 0,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val trackNo: Int = 0,
    val discNo: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val durationMs: Long = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val bits: Int = 0,
    /** Bits per second. */
    val bitrate: Int = 0,
    val codec: String = "",
    /** ReplayGain in dB, null when the file has none. */
    val trackGain: Float? = null,
    val albumGain: Float? = null,
    /** Measured by Faceplate, in LUFS, and the highest sample. */
    val loudness: Float? = null,
    val peak: Float? = null,
    val size: Long = 0,
    val modified: Long = 0,
    val added: Long = 0,
    /** "media" for the system index, otherwise the folder the user picked. */
    val source: String,
    val plays: Int = 0,
    val lastPlayed: Long = 0,
) {
    val displayArtist: String get() = artist.ifEmpty { albumArtist }
    val kbps: Int get() = (bitrate + 500) / 1000
    /** What the scrolling display shows. */
    val displayTitle: String get() = if (displayArtist.isEmpty()) title else "$displayArtist - $title"
}

@Entity(tableName = "playlists")
data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val created: Long)

@Entity(
    tableName = "playlist_items",
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("playlistId"), Index("trackId")],
)
data class PlaylistItem(@PrimaryKey(autoGenerate = true) val id: Long = 0, val playlistId: Long, val trackId: Long, val position: Int)

/** A file that lies next to the music: lyrics for "folder/name", or the cover of a folder. */
@Entity(tableName = "sidecars", primaryKeys = ["path", "kind", "source"])
data class Sidecar(val path: String, val kind: String, val uri: String, val source: String) {
    companion object {
        const val LYRICS = "lrc"
        const val COVER = "cover"
    }
}

data class PlaylistSummary(val id: Long, val name: String, val count: Int, val durationMs: Long)
data class Group(val name: String, val detail: String, val count: Int,
    /** One of its tracks, to take the cover from. */
    val sample: Long = 0,
)
data class Known(val id: Long, val uri: String, val startMs: Long, val size: Long, val modified: Long)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE") fun all(): Flow<List<Track>>
    @Query("SELECT COUNT(*) FROM tracks") fun count(): Flow<Int>
    @Query("SELECT * FROM tracks WHERE id IN (:ids)") suspend fun byIds(ids: List<Long>): List<Track>
    @Query("SELECT * FROM tracks WHERE id = :id") suspend fun byId(id: Long): Track?
    @Query("SELECT * FROM tracks WHERE uri = :uri ORDER BY startMs") suspend fun byUri(uri: String): List<Track>
    @Query("SELECT * FROM tracks WHERE name = :name COLLATE NOCASE") suspend fun byName(name: String): List<Track>
    @Query("SELECT * FROM tracks WHERE album = :album ORDER BY discNo, trackNo, name COLLATE NOCASE, startMs") fun album(album: String): Flow<List<Track>>
    @Query("SELECT * FROM tracks WHERE artist = :artist OR albumArtist = :artist ORDER BY year, album COLLATE NOCASE, discNo, trackNo, startMs") fun artist(artist: String): Flow<List<Track>>
    @Query("SELECT * FROM tracks WHERE folder = :folder ORDER BY name COLLATE NOCASE, startMs") fun folder(folder: String): Flow<List<Track>>
    @Query("SELECT * FROM tracks WHERE genre = :genre ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE, discNo, trackNo") fun genre(genre: String): Flow<List<Track>>
    @Query("SELECT * FROM tracks ORDER BY added DESC, album, discNo, trackNo LIMIT 200") fun recentlyAdded(): Flow<List<Track>>
    @Query("SELECT * FROM tracks WHERE plays > 0 ORDER BY plays DESC, lastPlayed DESC LIMIT 100") fun mostPlayed(): Flow<List<Track>>

    @Query("SELECT album AS name, MAX(CASE WHEN albumArtist != '' THEN albumArtist ELSE artist END) AS detail, COUNT(*) AS count, MIN(id) AS sample FROM tracks WHERE album != '' GROUP BY album ORDER BY album COLLATE NOCASE")
    fun albums(): Flow<List<Group>>
    @Query("SELECT who AS name, '' AS detail, COUNT(*) AS count, 0 AS sample FROM (SELECT CASE WHEN albumArtist != '' THEN albumArtist ELSE artist END AS who FROM tracks) WHERE who != '' GROUP BY who ORDER BY who COLLATE NOCASE")
    fun artists(): Flow<List<Group>>
    @Query("SELECT folder AS name, '' AS detail, COUNT(*) AS count, 0 AS sample FROM tracks GROUP BY folder ORDER BY folder COLLATE NOCASE") fun folders(): Flow<List<Group>>
    @Query("SELECT genre AS name, '' AS detail, COUNT(*) AS count, 0 AS sample FROM tracks WHERE genre != '' GROUP BY genre ORDER BY genre COLLATE NOCASE") fun genres(): Flow<List<Group>>

    @Query(
        "SELECT * FROM tracks WHERE title LIKE '%' || :text || '%' OR artist LIKE '%' || :text || '%' OR albumArtist LIKE '%' || :text || '%' " +
            "OR album LIKE '%' || :text || '%' OR name LIKE '%' || :text || '%' ORDER BY title COLLATE NOCASE LIMIT 500",
    )
    fun search(text: String): Flow<List<Track>>

    @Query("SELECT id, uri, startMs, size, modified FROM tracks WHERE source = :source") suspend fun known(source: String): List<Known>
    @Query("SELECT DISTINCT source FROM tracks") suspend fun sources(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(track: Track): Long
    @Update suspend fun update(track: Track)
    @Query("DELETE FROM tracks WHERE id IN (:ids)") suspend fun delete(ids: List<Long>)
    @Query("DELETE FROM tracks WHERE source = :source") suspend fun deleteSource(source: String)
    @Query("UPDATE tracks SET loudness = :loudness, peak = :peak WHERE id = :id") suspend fun setLoudness(id: Long, loudness: Float, peak: Float)
    @Query("UPDATE tracks SET plays = plays + 1, lastPlayed = :now WHERE id = :id") suspend fun played(id: Long, now: Long)

    /** Inserts a scanned track, or refreshes it without losing its play count and its place in playlists. */
    @Transaction
    suspend fun put(track: Track) {
        if (insert(track) != -1L) return
        val old = byUri(track.uri).firstOrNull { it.startMs == track.startMs } ?: return
        val same = old.size == track.size && old.modified == track.modified
        update(track.copy(id = old.id, added = old.added, plays = old.plays, lastPlayed = old.lastPlayed, loudness = old.loudness.takeIf { same }, peak = old.peak.takeIf { same }))
    }
}

@Dao
interface PlaylistDao {
    @Query(
        "SELECT p.id, p.name, COUNT(t.id) AS count, COALESCE(SUM(t.durationMs), 0) AS durationMs FROM playlists p " +
            "LEFT JOIN playlist_items i ON i.playlistId = p.id LEFT JOIN tracks t ON t.id = i.trackId GROUP BY p.id ORDER BY p.name COLLATE NOCASE",
    )
    fun all(): Flow<List<PlaylistSummary>>
    @Query("SELECT t.* FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId = :id ORDER BY i.position") fun tracks(id: Long): Flow<List<Track>>
    @Insert suspend fun insert(playlist: Playlist): Long
    @Query("UPDATE playlists SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_items WHERE playlistId = :id") suspend fun last(id: Long): Int
    @Insert suspend fun insertItems(items: List<PlaylistItem>)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") suspend fun clear(id: Long)

    @Transaction
    suspend fun append(id: Long, trackIds: List<Long>) {
        val from = last(id) + 1
        insertItems(trackIds.mapIndexed { i, track -> PlaylistItem(playlistId = id, trackId = track, position = from + i) })
    }

    @Transaction
    suspend fun replace(id: Long, trackIds: List<Long>) {
        clear(id)
        insertItems(trackIds.mapIndexed { i, track -> PlaylistItem(playlistId = id, trackId = track, position = i) })
    }
}

@Dao
interface SidecarDao {
    @Query("SELECT * FROM sidecars WHERE path = :path AND kind = :kind LIMIT 1") suspend fun find(path: String, kind: String): Sidecar?
    @Query("DELETE FROM sidecars WHERE source NOT IN (:sources)") suspend fun keep(sources: List<String>)
    @Query("DELETE FROM sidecars WHERE source = :source") suspend fun clear(source: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(items: List<Sidecar>)

    @Transaction
    suspend fun replace(source: String, items: List<Sidecar>) {
        clear(source)
        insert(items)
    }
}

@Database(entities = [Track::class, Playlist::class, PlaylistItem::class, Sidecar::class], version = 2)
abstract class FaceplateDatabase : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun playlists(): PlaylistDao
    abstract fun sidecars(): SidecarDao

    companion object {
        /** Room for the measured loudness. */
        val LOUDNESS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN loudness REAL")
                db.execSQL("ALTER TABLE tracks ADD COLUMN peak REAL")
            }
        }
    }
}
