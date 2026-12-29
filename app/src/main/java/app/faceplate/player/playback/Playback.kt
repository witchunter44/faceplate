// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.faceplate.engine.AudioEngine
import app.faceplate.engine.OpenTrack
import app.faceplate.engine.DacState
import app.faceplate.engine.EqualizerSettings
import app.faceplate.engine.LoudnessScan
import app.faceplate.engine.OutputConfig
import app.faceplate.engine.UsbOutput
import app.faceplate.player.GainMode
import app.faceplate.player.Settings
import app.faceplate.player.Repeat
import app.faceplate.player.SavedQueue
import app.faceplate.player.SettingsStore
import app.faceplate.player.library.FaceplateDatabase
import app.faceplate.player.library.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.pow

/** A track in the queue. The same track can be there twice, so entries have ids of their own. */
data class QueueItem(val uid: Long, val track: Track)

data class PlaybackState(
    val queue: List<QueueItem> = emptyList(),
    val currentUid: Long? = null,
    val playing: Boolean = false,
    val stopped: Boolean = true,
    /** Name of a file that could not be played. */
    val error: String? = null,
    /** What a USB DAC is being sent, such as "96 kHz" or "DSD64"; null when Android's mixer plays. */
    val dac: String? = null,
    /** When the sleep timer stops the music, in the time of SystemClock.elapsedRealtime; -1 at the end of the track, 0 off. */
    val sleepAt: Long = 0,
    /** Goes up with every jump within a track, so that the notification and the widgets hear about it. */
    val seeks: Int = 0,
) {
    val index: Int get() = queue.indexOfFirst { it.uid == currentUid }
    val current: Track? get() = queue.firstOrNull { it.uid == currentUid }?.track
}

/** The player itself: the queue, what is playing, and everything that can be done to it. Call it on the main thread. */
class Playback(private val context: Context, private val db: FaceplateDatabase, private val settings: SettingsStore, private val usb: UsbOutput, private val dac: StateFlow<DacState>) : AudioEngine.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val engine = AudioEngine(context, usb, this)
    private val order = QueueOrder()
    private val state = MutableStateFlow(PlaybackState())
    val flow: StateFlow<PlaybackState> = state.asStateFlow()
    val value: PlaybackState get() = state.value

    /** Done when what was playing last time is back. */
    lateinit var restored: Job
        private set

    private var nextUid = 1L
    private var nextSerial = 1L
    private val serials = HashMap<Long, Long>() // engine serial -> queue uid
    private var heardSerial = -1L
    private var decodingSerial = -1L
    private var preparedUid: Long? = null
    private var sought = 0L // where the engine is on its way to
    private var soughtUntil = 0L
    private var pendingSeek = 0L // where to start once play is pressed on a track that is not loaded
    private var opening: Job? = null
    private var preparing: Job? = null
    private var counting: Job? = null
    private var sleeping: Job? = null

    init {
        val s = settings.value
        engine.setVolume(s.volume, s.balance)
        order.setShuffle(s.shuffle, null)
        scope.launch { settings.flow.map(::equalizer).distinctUntilChanged().collect { (mode, eq, curve) -> engine.setEqualizer(EqualizerSettings(mode, eq.gains.toFloatArray(), eq.preamp, curve?.toFloatArray())) } }
        scope.launch { settings.flow.map { it.volume to it.balance }.distinctUntilChanged().collect { (v, b) -> engine.setVolume(v, b) } }
        scope.launch {
            settings.flow.map { listOf(it.repeat, it.gainMode, it.normalize, it.crossfade, it.crossfadeAlbums) }.distinctUntilChanged().collect {
                regain()
                prepareNext(force = true)
            }
        }
        scope.launch { settings.flow.map { it.output }.distinctUntilChanged().collect { changeOutput(it) } }
        scope.launch {
            var before = DacState()
            dac.collect { now ->
                if (now.device == null && before.device != null) engine.dacGone()
                // plugged in and allowed while the music plays: move over to it
                if (settings.value.usbDac && now.allowed && !before.allowed && value.playing && !engine.exclusive) reopen()
                before = now
            }
        }
        restored = scope.launch { restore() }
        usb.onAttached = { if (settings.value.usbDac) usb.askPermission() }
        val noisy = object : BroadcastReceiver() {
            // to Android it looks as if the DAC had been unplugged when Faceplate takes it over
            override fun onReceive(c: Context, i: Intent) = if (engine.exclusive) Unit else pause()
        }
        ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // ------------------------------------------------------------ what is heard

    val positionMs: Long get() = if (heardSerial < 0) pendingSeek else if (SystemClock.elapsedRealtime() < soughtUntil) sought else engine.positionMs.coerceAtMost(value.current?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE)

    fun spectrum(out: FloatArray, scope: Boolean) = engine.spectrum(out, scope)

    // ------------------------------------------------------------ transport

    fun play() {
        val item = value.queue.firstOrNull { it.uid == value.currentUid } ?: value.queue.firstOrNull() ?: return
        if (!takeFocus()) return
        if (heardSerial < 0 || value.stopped) start(item, pendingSeek, true)
        else {
            engine.setPlaying(true)
            update { it.copy(playing = true) }
        }
    }

    fun pause() {
        resumeOnFocus = false
        if (!value.playing) return
        pendingSeek = positionMs
        engine.setPlaying(false)
        update { it.copy(playing = false) }
        save()
    }

    fun toggle() = if (value.playing) pause() else play()

    fun stop() {
        opening?.cancel()
        engine.stop()
        heardSerial = -1
        pendingSeek = 0
        leaveFocus()
        setSleep(0)
        update { it.copy(playing = false, stopped = true) }
        save()
    }

    fun next() = order.next(value.currentUid, settings.value.repeat, automatic = false)?.let { jump(it) } ?: Unit

    /** Like on a CD player: back to the beginning first, to the previous track when pressed again. */
    fun previous() {
        val to = order.previous(value.currentUid, settings.value.repeat)
        if (positionMs > 3000 || to == null) seek(0) else jump(to)
    }

    fun previousTrack() = order.previous(value.currentUid, settings.value.repeat)?.let { jump(it) } ?: seek(0)

    fun seek(ms: Long) {
        val to = ms.coerceIn(0, value.current?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (heardSerial < 0) pendingSeek = to else {
            engine.seek(to)
            sought = to
            soughtUntil = SystemClock.elapsedRealtime() + 200
        }
        update { it.copy(seeks = it.seeks + 1) }
        if (!value.playing) save()
    }

    /** Goes to a queue entry; keeps being paused when it was paused, unless [start]. */
    fun jump(uid: Long, start: Boolean = value.playing || value.stopped) {
        val item = value.queue.firstOrNull { it.uid == uid } ?: return
        pendingSeek = 0
        if (start && !takeFocus()) return
        start(item, 0, start)
    }

    // ------------------------------------------------------------ queue

    fun playAll(tracks: List<Track>, index: Int = 0, shuffle: Boolean = settings.value.shuffle) {
        if (tracks.isEmpty()) return
        val items = tracks.map { QueueItem(nextUid++, it) }
        val first = if (shuffle && index == 0 && !settings.value.shuffle) items.random() else items[index.coerceIn(items.indices)]
        if (shuffle != settings.value.shuffle) settings.update { it.copy(shuffle = shuffle) }
        order.setShuffle(false, null)
        order.update(items.map { it.uid }, first.uid)
        order.setShuffle(shuffle, first.uid)
        update { it.copy(queue = items, currentUid = first.uid) }
        pendingSeek = 0
        if (takeFocus()) start(first, 0, true)
    }

    fun add(tracks: List<Track>, afterCurrent: Boolean = false) {
        if (tracks.isEmpty()) return
        val items = tracks.map { QueueItem(nextUid++, it) }
        val at = if (afterCurrent) value.index + 1 else value.queue.size
        change(value.queue.toMutableList().apply { addAll(at, items) })
        if (afterCurrent) {
            order.bring(items.map { it.uid }, value.currentUid)
            prepareNext(force = true)
        }
        if (value.currentUid == null) update { it.copy(currentUid = items.first().uid) }
    }

    fun remove(uids: Set<Long>) {
        val current = value.currentUid
        val following = if (current in uids) generateSequence(current) { order.next(it, Repeat.OFF, false) }.firstOrNull { it !in uids } else current
        val wasPlaying = value.playing
        if (current in uids) {
            engine.stop()
            heardSerial = -1
            pendingSeek = 0
            update { it.copy(currentUid = following, playing = false, stopped = true) }
        }
        change(value.queue.filter { it.uid !in uids })
        if (current in uids && wasPlaying) if (following != null) jump(following, true) else stop()
    }

    fun move(from: Int, to: Int) {
        if (from !in value.queue.indices || to !in value.queue.indices || from == to) return
        change(value.queue.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun clear() = remove(value.queue.mapTo(HashSet()) { it.uid })

    fun setShuffle(on: Boolean) {
        settings.update { it.copy(shuffle = on) }
        order.setShuffle(on, value.currentUid)
        prepareNext(force = true)
    }

    fun setRepeat(mode: Repeat) = settings.update { it.copy(repeat = mode) }

    /** Tags were edited: shows the new ones without interrupting the music. */
    fun refresh(track: Track) = update { s -> s.copy(queue = s.queue.map { if (it.track.id == track.id) it.copy(track = track) else it }) }

    /** The file of this track was rewritten: opens it again at the same place. */
    fun reload(track: Track) {
        if (heardSerial < 0) return
        val item = value.queue.firstOrNull { it.uid == value.currentUid }?.takeIf { it.track.uri == track.uri }
        if (item != null) start(item, positionMs, value.playing) else prepareNext(force = true)
    }

    private fun change(queue: List<QueueItem>) {
        update { it.copy(queue = queue) }
        order.update(queue.map { it.uid }, value.currentUid)
        prepareNext()
        save()
    }

    // ------------------------------------------------------------ sleep timer

    /** Minutes until the music stops; -1 at the end of this track; 0 off. */
    fun setSleep(minutes: Int) {
        sleeping?.cancel()
        val at = when {
            minutes > 0 -> SystemClock.elapsedRealtime() + minutes * 60_000L
            else -> minutes.toLong()
        }
        update { it.copy(sleepAt = at) }
        prepareNext(force = true)
        if (minutes > 0) sleeping = scope.launch {
            delay(minutes * 60_000L - FADE_MS)
            val volume = settings.value.volume
            for (step in 20 downTo 0) {
                engine.setVolume(volume * step / 20, settings.value.balance)
                delay(FADE_MS / 20)
            }
            pause()
            delay(300)
            engine.setVolume(settings.value.volume, settings.value.balance)
            update { it.copy(sleepAt = 0) }
        } else engine.setVolume(settings.value.volume, settings.value.balance)
    }

    // ------------------------------------------------------------ engine

    private suspend fun open(track: Track): OpenTrack? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openFileDescriptor(track.uri.toUri(), "r")?.use { engine.open(it, track.name, track.startMs, track.endMs) }
        }.getOrNull()
    }

    private fun equalizer(s: Settings) = Triple(
        if (!s.eqEnabled) EqualizerSettings.Mode.OFF else if (s.eqLinear) EqualizerSettings.Mode.LINEAR else EqualizerSettings.Mode.CLASSIC,
        s.eq, s.eqCurve.takeIf { s.eqEnabled && s.eqLinear },
    )

    /** Opens the current track again at the same place, because the way it is played has changed. */
    private fun reopen() {
        val item = value.queue.firstOrNull { it.uid == value.currentUid } ?: return
        if (heardSerial >= 0 && !value.stopped) start(item, positionMs, value.playing)
    }

    private fun changeOutput(config: OutputConfig) {
        val at = positionMs
        val item = value.queue.firstOrNull { it.uid == value.currentUid }
        val again = heardSerial >= 0 && !value.stopped && item != null
        engine.setOutput(config)
        if (config.usb && dac.value.device != null && !dac.value.allowed) usb.askPermission()
        if (again) start(item!!, at, value.playing)
    }

    private fun gain(track: Track): Float {
        val s = settings.value
        val tagged = when (s.gainMode) {
            GainMode.OFF -> if (s.normalize) track.trackGain ?: track.albumGain else null
            GainMode.TRACK -> track.trackGain ?: track.albumGain
            GainMode.ALBUM -> track.albumGain ?: track.trackGain
        }
        if (tagged != null) return 10f.pow(tagged.coerceIn(-24f, 24f) / 20f)
        val loudness = track.loudness?.takeIf { s.normalize } ?: return 1f
        // a quiet track with loud moments is raised only as far as those moments allow
        return minOf(10f.pow((REFERENCE - loudness).coerceIn(-24f, 12f) / 20f), maxOf(1f, 1f / (track.peak ?: 1f).coerceAtLeast(.01f)))
    }

    /** The levelling was changed, or a loudness became known: adjusts what is already being played. */
    private fun regain() {
        for ((serial, uid) in serials) value.queue.firstOrNull { it.uid == uid }?.let { engine.setGain(serial, gain(it.track)) }
        value.current?.let { measure(it) }
    }

    private val measuring = HashSet<Long>()
    private val oneAtATime = Mutex()
    @Volatile private var worthMeasuring = emptySet<Long>()

    /** Finds out how loud a track without ReplayGain is, once and for all. */
    private fun measure(track: Track) {
        if (!settings.value.normalize || track.loudness != null || track.trackGain != null || track.albumGain != null || !measuring.add(track.id)) return
        worthMeasuring = worthMeasuring + track.id
        scope.launch {
            val found = oneAtATime.withLock {
                withContext(Dispatchers.IO) {
                    val open = runCatching { context.contentResolver.openFileDescriptor(track.uri.toUri(), "r")?.use { OpenTrack.open(it, track.name, track.startMs, track.endMs) } }.getOrNull()
                    var gaveUp = open == null
                    val result = open?.let { LoudnessScan.measure(it) { (track.id in worthMeasuring).also { on -> if (!on) gaveUp = true } } }
                    // silence counts as measured, too
                    if (gaveUp) null else (result ?: (REFERENCE to 1f)).also { db.tracks().setLoudness(track.id, it.first, it.second) }
                }
            }
            measuring -= track.id
            if (found != null) {
                update { s -> s.copy(queue = s.queue.map { if (it.track.id == track.id) it.copy(track = it.track.copy(loudness = found.first, peak = found.second)) else it }) }
                regain()
            }
        }
    }

    /** How long two tracks overlap. Neighbours on an album were joined by their makers already. */
    private fun fade(from: Track?, to: Track): Int {
        val s = settings.value
        if (s.crossfade <= 0 || from == null) return 0
        val neighbours = from.album.isNotEmpty() && from.album == to.album && from.discNo == to.discNo && from.trackNo > 0 && to.trackNo == from.trackNo + 1
        if (neighbours && !s.crossfadeAlbums) return 0
        return minOf(s.crossfade * 1000L, from.durationMs.takeIf { it > 0 }?.div(3) ?: Long.MAX_VALUE, to.durationMs.takeIf { it > 0 }?.div(3) ?: Long.MAX_VALUE).toInt()
    }

    private fun start(item: QueueItem, at: Long, play: Boolean, attempts: Int = 0) {
        opening?.cancel()
        preparing?.cancel()
        sought = at
        soughtUntil = SystemClock.elapsedRealtime() + 400
        update { it.copy(currentUid = item.uid, playing = play, stopped = false) }
        opening = scope.launch {
            val opened = open(item.track)
            if (opened == null) {
                update { it.copy(error = item.track.name) }
                // skip what cannot be played, but do not run in circles through a queue of missing files
                val following = order.next(item.uid, settings.value.repeat.takeIf { it != Repeat.ONE } ?: Repeat.OFF, true)?.let { uid -> value.queue.firstOrNull { it.uid == uid } }
                if (following != null && attempts < value.queue.size) start(following, 0, play, attempts + 1) else stop()
                return@launch
            }
            val serial = nextSerial++
            serials.clear()
            serials[serial] = item.uid
            heardSerial = serial
            decodingSerial = serial
            preparedUid = null
            worthMeasuring = setOf(item.track.id)
            engine.play(opened, serial, gain(item.track), at, play)
            measure(item.track)
            save()
        }
    }

    /** Opens the follow-up of the track being decoded, so that it can join without a gap. */
    private fun prepareNext(force: Boolean = false) {
        if (heardSerial < 0) return
        // when the decoder has run ahead, the follow-up of the audible track is what may have changed
        val base = if (decodingSerial != heardSerial && serials[decodingSerial] == following(serials[heardSerial])) decodingSerial else heardSerial
        val baseUid = serials[base] ?: return
        val wanted = following(baseUid)
        if (!force && wanted == preparedUid && base == decodingSerial) return
        preparing?.cancel()
        preparedUid = wanted
        val item = value.queue.firstOrNull { it.uid == wanted }
        if (item == null) {
            engine.setNext(base, null, 0, 1f)
            return
        }
        preparing = scope.launch {
            val opened = open(item.track) ?: run {
                engine.setNext(base, null, 0, 1f)
                return@launch
            }
            val serial = nextSerial++
            serials[serial] = item.uid
            engine.setNext(base, opened, serial, gain(item.track), fade(value.queue.firstOrNull { it.uid == baseUid }?.track, item.track))
            measure(item.track)
        }
    }

    private fun following(uid: Long?): Long? = if (value.sleepAt == -1L) null else order.next(uid, settings.value.repeat, automatic = true)

    override fun onTrackHeard(serial: Long) = onMain {
        val uid = serials[serial] ?: return@onMain
        heardSerial = serial
        serials.keys.removeAll { it < serial }
        if (value.queue.none { it.uid == uid }) return@onMain
        update { it.copy(currentUid = uid, error = if (it.currentUid == uid) it.error else null) }
        val track = value.current ?: return@onMain
        worthMeasuring = setOfNotNull(track.id, value.queue.firstOrNull { it.uid == preparedUid }?.track?.id)
        counting?.cancel()
        counting = scope.launch {
            delay(minOf(30_000, track.durationMs / 2).coerceAtLeast(1000))
            if (heardSerial == serial && value.playing) withContext(Dispatchers.IO) { db.tracks().played(track.id, System.currentTimeMillis()) }
        }
        save()
    }

    override fun onTrackDecoding(serial: Long) = onMain {
        if (serial !in serials) return@onMain
        decodingSerial = serial
        preparedUid = null
        prepareNext(force = true)
    }

    override fun onReopen(serial: Long, ms: Long) = onMain {
        if (serial != heardSerial) return@onMain
        value.queue.firstOrNull { it.uid == serials[serial] }?.let { start(it, ms, value.playing) }
    }

    override fun onOutput(dac: String?) = onMain { update { it.copy(dac = dac) } }

    override fun onOutputLost() = onMain {
        pendingSeek = positionMs
        engine.stop()
        heardSerial = -1
        resumeOnFocus = false
        update { it.copy(playing = false) }
        save()
    }

    /** Whether the volume keys of the phone have no power over the sound, so that Faceplate has to listen to them. */
    val exclusive: Boolean get() = engine.exclusive

    override fun onEnded() = onMain {
        if (!value.playing) return@onMain
        val sleepy = value.sleepAt == -1L
        val uid = value.currentUid
        // the follow-up may have failed to open: try the one after it
        val following = if (sleepy) null else order.next(uid, settings.value.repeat, automatic = true)
        if (following != null) {
            jump(following, true)
            return@onMain
        }
        heardSerial = -1
        pendingSeek = 0
        val restart = if (sleepy) order.next(uid, Repeat.ALL, false) else order.next(uid, Repeat.OFF, false) ?: order.next(uid, Repeat.ALL, false)
        engine.stop()
        leaveFocus()
        update { it.copy(playing = false, stopped = true, currentUid = restart ?: uid, sleepAt = if (sleepy) 0 else it.sleepAt) }
        save()
    }

    private fun onMain(block: () -> Unit) {
        main.post(block)
    }

    // ------------------------------------------------------------ audio focus and staying awake

    private val audio = context.getSystemService(AudioManager::class.java)
    private val wake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "faceplate:playback").apply { setReferenceCounted(false) }
    private var hasFocus = false
    private var resumeOnFocus = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) play()
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasFocus = false
                    pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    val resume = value.playing
                    pause()
                    resumeOnFocus = resume
                }
                // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: the system lowers the volume by itself
            }
        }, main).build()

    private fun takeFocus(): Boolean {
        resumeOnFocus = false
        if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun leaveFocus() {
        if (hasFocus) audio.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    // ------------------------------------------------------------ state

    private fun update(change: (PlaybackState) -> PlaybackState) {
        val before = state.value
        state.value = change(before)
        if (state.value.playing != before.playing) if (state.value.playing) wake.acquire(12 * 60 * 60_000L) else wake.release()
    }

    private var saving: Job? = null
    private fun save() {
        saving?.cancel()
        saving = scope.launch {
            delay(300)
            settings.queue = SavedQueue(value.queue.map { it.track.id }, maxOf(0, value.index), positionMs)
        }
    }

    private suspend fun restore() {
        val saved = settings.queue
        if (saved.tracks.isEmpty()) return
        val known = withContext(Dispatchers.IO) { saved.tracks.distinct().chunked(500).flatMap { db.tracks().byIds(it) } }.associateBy { it.id }
        if (value.queue.isNotEmpty()) return // something was started meanwhile
        val items = saved.tracks.map { id -> known[id]?.let { QueueItem(nextUid++, it) } }
        val current = items.getOrNull(saved.index)
        val queue = items.filterNotNull()
        order.setShuffle(false, null)
        order.update(queue.map { it.uid }, current?.uid)
        order.setShuffle(settings.value.shuffle, current?.uid)
        pendingSeek = if (current != null) saved.positionMs else 0
        update { it.copy(queue = queue, currentUid = (current ?: queue.firstOrNull())?.uid) }
    }

    private companion object {
        const val FADE_MS = 8000L
        /** Loudness that ReplayGain 2.0 aims at, in LUFS. */
        const val REFERENCE = -18f
    }
}
