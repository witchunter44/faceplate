// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionError
import app.faceplate.player.App
import app.faceplate.player.MainActivity
import app.faceplate.player.R
import app.faceplate.player.app
import app.faceplate.player.library.Track
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps the music going when the app is not on the screen, and lets cars and other devices browse the library. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaLibrarySession
    private lateinit var player: SessionPlayer

    override fun onCreate() {
        super.onCreate()
        val app: App = app
        player = SessionPlayer(app.playback, app.settings, scope) { ids -> ids.chunked(500).flatMap { app.db.tracks().byIds(it) } }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, player, Library(app, scope)).setSessionActivity(open).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!app.playback.value.playing) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }
}

/** The tree seen from outside: root / section / album or playlist / tracks. A track remembers its shelf, so that its neighbours play after it. */
@OptIn(UnstableApi::class)
private class Library(private val app: App, private val scope: CoroutineScope) : MediaLibraryService.MediaLibrarySession.Callback {
    private val tracks get() = app.db.tracks()
    private val playlists get() = app.db.playlists()

    private fun <T : Any> reply(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        scope.launch {
            try {
                future.set(block())
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        return future
    }

    /** [grid]: what is inside is known by its picture rather than by its name. */
    private fun folder(id: String, title: String, detail: String? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, cover: Long = 0, grid: Boolean = false) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setSubtitle(detail).setIsBrowsable(true).setIsPlayable(false).setMediaType(type)
            .setArtworkUri(if (cover > 0) CoverProvider.uri(cover) else null)
            .apply { if (grid) setExtras(Bundle().apply { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM) }) }.build(),
    ).build()

    private suspend fun shelf(id: String): List<Track>? {
        val (kind, name) = id.split('/', limit = 2).takeIf { it.size == 2 } ?: listOf(id, "")
        return when (kind) {
            "recent" -> tracks.recentlyAdded().first()
            "top" -> tracks.mostPlayed().first()
            "all" -> tracks.all().first()
            "album" -> tracks.album(name).first()
            "artist" -> tracks.artist(name).first()
            "folder" -> tracks.folder(name).first()
            "playlist" -> name.toLongOrNull()?.let { playlists.tracks(it).first() }
            "search" -> tracks.search(name).first()
            else -> null
        }
    }

    private suspend fun children(id: String): List<MediaItem>? = when (id) {
        ROOT -> listOf(
            folder("playlists", "Playlists", type = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS), folder("albums", "Albums", type = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, grid = true),
            folder("artists", "Artists", type = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS), folder("more", "More"),
        )
        "more" -> listOf(folder("folders", "Folders"), folder("recent", "Recently added"), folder("top", "Most played"), folder("all", "All tracks"))
        "playlists" -> playlists.all().first().map { folder("playlist/${it.id}", it.name, "${it.count} tracks", MediaMetadata.MEDIA_TYPE_PLAYLIST) }
        "albums" -> tracks.albums().first().map { folder("album/${it.name}", it.name, it.detail, MediaMetadata.MEDIA_TYPE_ALBUM, it.sample) }
        "artists" -> tracks.artists().first().map { folder("artist/${it.name}", it.name, "${it.count} tracks", MediaMetadata.MEDIA_TYPE_ARTIST) }
        "folders" -> tracks.folders().first().map { folder("folder/${it.name}", it.name.substringAfterLast('/').ifEmpty { "Music" }, it.name) }
        else -> shelf(id)?.map { it.toMediaItem("$id$SHELF${it.id}") }
    }

    override fun onGetLibraryRoot(session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, params: MediaLibraryService.LibraryParams?) =
        reply { LibraryResult.ofItem(folder(ROOT, "Faceplate"), params) }

    override fun onGetItem(session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = reply {
        val track = trackIdOf(mediaId)?.let { tracks.byId(it) }
        if (track != null) LibraryResult.ofItem(track.toMediaItem(mediaId), null) else LibraryResult.ofItem(folder(mediaId, mediaId.substringAfter('/')), null)
    }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = reply {
        val all = children(parentId) ?: return@reply LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        LibraryResult.ofItemList(ImmutableList.copyOf(all.drop(page * pageSize).take(pageSize)), params)
    }

    override fun onSearch(session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<Void>> = reply {
        session.notifySearchResultChanged(browser, query, tracks.search(query).first().size, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = reply {
        LibraryResult.ofItemList(ImmutableList.copyOf(children("search/$query").orEmpty().drop(page * pageSize).take(pageSize)), params)
    }

    override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = reply { expand(items).first.toMutableList() }

    override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaItemsWithStartPosition> = reply {
        val (all, at) = expand(items)
        MediaItemsWithStartPosition(all, if (startIndex == C.INDEX_UNSET || items.size == 1) at else startIndex, startPositionMs)
    }

    /** One track picked from a shelf becomes the whole shelf; "play something by..." becomes a search. */
    private suspend fun expand(items: List<MediaItem>): Pair<List<MediaItem>, Int> {
        val one = items.singleOrNull() ?: return items to 0
        val query = one.requestMetadata.searchQuery
        if (query != null) return (if (query.isBlank()) tracks.all() else tracks.search(query)).first().map { it.toMediaItem() } to 0
        val id = trackIdOf(one.mediaId)
        val shelf = if (SHELF in one.mediaId) shelf(one.mediaId.substringBeforeLast(SHELF)) else if (id == null) shelf(one.mediaId) else null
        shelf ?: return items to 0
        return shelf.map { it.toMediaItem() } to maxOf(0, shelf.indexOfFirst { it.id == id })
    }

    override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaItemsWithStartPosition> = reply {
        val saved = app.settings.queue
        val known = saved.tracks.distinct().chunked(500).flatMap { tracks.byIds(it) }.associateBy { it.id }
        val items = saved.tracks.mapNotNull { known[it]?.toMediaItem() }
        if (items.isEmpty()) throw UnsupportedOperationException("nothing to resume")
        MediaItemsWithStartPosition(items, saved.index.coerceIn(items.indices), saved.positionMs)
    }

    private companion object {
        const val ROOT = "root"
        const val SHELF = "|track/"
    }
}
