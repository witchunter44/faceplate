// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import app.faceplate.player.Repeat
import app.faceplate.player.SettingsStore
import app.faceplate.player.library.Track
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

fun Track.toMediaItem(mediaId: String = "track/$id"): MediaItem = MediaItem.Builder()
    .setMediaId(mediaId)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title).setArtist(displayArtist.ifEmpty { null }).setAlbumTitle(album.ifEmpty { null }).setAlbumArtist(albumArtist.ifEmpty { null })
            .setTrackNumber(trackNo.takeIf { it > 0 }).setRecordingYear(year.takeIf { it > 0 }).setGenre(genre.ifEmpty { null })
            .setDurationMs(durationMs.takeIf { it > 0 }).setArtworkUri(CoverProvider.uri(id))
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
    ).build()

fun trackIdOf(mediaId: String): Long? = mediaId.substringAfterLast("track/", "").toLongOrNull()

/** Shows [Playback] to the system: notification, lock screen, headset buttons, Android Auto. */
@OptIn(UnstableApi::class)
class SessionPlayer(
    private val playback: Playback,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val find: suspend (List<Long>) -> List<Track>,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var listFor: List<QueueItem>? = null
    private var list: List<MediaItemData> = emptyList()

    private val commands = Player.Commands.Builder().addAll(
        COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SEEK_TO_DEFAULT_POSITION, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM,
        COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD, COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE,
        COMMAND_GET_METADATA, COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS, COMMAND_GET_AUDIO_ATTRIBUTES, COMMAND_RELEASE,
    ).build()

    // Android's volume does nothing to a DAC that it cannot see, so the volume keys are asked to turn ours
    private val withVolume = commands.buildUpon().addAll(COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS).build()
    private val phone = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_LOCAL).build()
    private val remote = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(STEPS).build()

    // after the fields above, because the first state is asked for at once
    init {
        scope.launch { combine(playback.flow, settings.flow) { _, _ -> }.collect { invalidateState() } }
    }

    override fun getState(): State {
        val s = playback.value
        if (s.queue !== listFor) {
            listFor = s.queue
            list = s.queue.map { q ->
                MediaItemData.Builder(q.uid).setMediaItem(q.track.toMediaItem())
                    .setDurationUs(if (q.track.durationMs > 0) q.track.durationMs * 1000 else C.TIME_UNSET).setIsSeekable(true).build()
            }
        }
        val builder = State.Builder()
            .setAvailableCommands(if (playback.exclusive) withVolume else commands)
            .setDeviceInfo(if (playback.exclusive) remote else phone)
            .setDeviceVolume(if (playback.exclusive) (settings.value.volume * STEPS).roundToInt() else 0)
            .setPlaylist(list)
            .setPlayWhenReady(s.playing, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (list.isEmpty()) STATE_IDLE else STATE_READY)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setShuffleModeEnabled(settings.value.shuffle)
            .setRepeatMode(
                when (settings.value.repeat) {
                    Repeat.OFF -> REPEAT_MODE_OFF
                    Repeat.ALL -> REPEAT_MODE_ALL
                    Repeat.ONE -> REPEAT_MODE_ONE
                },
            )
        if (list.isNotEmpty()) {
            builder.setCurrentMediaItemIndex(maxOf(0, s.index))
            val position = playback.positionMs
            builder.setContentPositionMs(if (s.playing) PositionSupplier.getExtrapolating(position, 1f) else PositionSupplier.getConstant(position))
        }
        return builder.build()
    }


    private fun done(action: () -> Unit): ListenableFuture<*> {
        action()
        return Futures.immediateVoidFuture()
    }

    private fun turn(to: Int) = done { settings.update { it.copy(volume = (to.toFloat() / STEPS).coerceIn(0f, 1f)) } }
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int) = turn(deviceVolume)
    override fun handleIncreaseDeviceVolume(flags: Int) = turn((settings.value.volume * STEPS).roundToInt() + 1)
    override fun handleDecreaseDeviceVolume(flags: Int) = turn((settings.value.volume * STEPS).roundToInt() - 1)

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = done { if (playWhenReady) playback.play() else playback.pause() }
    override fun handlePrepare() = done { }
    override fun handleStop() = done { playback.stop() }
    override fun handleRelease() = done { }
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean) = done { playback.setShuffle(shuffleModeEnabled) }
    override fun handleSetRepeatMode(repeatMode: Int) = done {
        playback.setRepeat(
            when (repeatMode) {
                REPEAT_MODE_ONE -> Repeat.ONE
                REPEAT_MODE_ALL -> Repeat.ALL
                else -> Repeat.OFF
            },
        )
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = done {
        when (seekCommand) {
            // the timeline knows nothing about our shuffled order
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> playback.next()
            COMMAND_SEEK_TO_PREVIOUS -> playback.previous()
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> playback.previousTrack()
            else -> {
                val item = playback.value.queue.getOrNull(mediaItemIndex)
                if (item != null && item.uid != playback.value.currentUid) playback.jump(item.uid)
                if (positionMs != C.TIME_UNSET && (item == null || item.uid == playback.value.currentUid)) playback.seek(positionMs)
            }
        }
    }

    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) = done {
        scope.launch {
            val tracks = resolve(mediaItems)
            if (tracks.isNotEmpty()) playback.playAll(tracks, if (startIndex == C.INDEX_UNSET) 0 else startIndex)
        }
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>) = done { scope.launch { playback.add(resolve(mediaItems)) } }
    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int) = done {
        playback.remove(playback.value.queue.subList(fromIndex, minOf(toIndex, playback.value.queue.size)).mapTo(HashSet()) { it.uid })
    }
    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) = done { if (toIndex == fromIndex + 1) playback.move(fromIndex, newIndex) }

    private companion object {
        const val STEPS = 40
    }

    private suspend fun resolve(items: List<MediaItem>): List<Track> {
        val ids = items.mapNotNull { trackIdOf(it.mediaId) }
        val known = find(ids.distinct()).associateBy { it.id }
        return ids.mapNotNull { known[it] }
    }
}
