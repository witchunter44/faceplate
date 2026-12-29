// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.faceplate.player.App
import app.faceplate.player.Repeat
import app.faceplate.player.Settings
import app.faceplate.player.Visual
import app.faceplate.player.library.Lyrics
import app.faceplate.player.library.Track
import app.faceplate.player.playback.PlaybackState
import kotlin.math.abs
import kotlin.math.roundToInt

/** What every button and slider of a panel does, and what every display says. Skins only decide how it looks. */
class Deck(private val app: App, private val nav: Nav) {
    var settings by mutableStateOf(app.settings.value)
    var state by mutableStateOf(PlaybackState())
    var cover by mutableStateOf<Bitmap?>(null)
    var lyrics by mutableStateOf<Lyrics?>(null)
    var position by mutableLongStateOf(0)
    val held = mutableStateMapOf<String, Boolean>()
    val selected = mutableStateMapOf<Long, Boolean>()
    private var seeking by mutableFloatStateOf(-1f)
    /** Shown in place of the title while something is being set. */
    var message by mutableStateOf<String?>(null)

    val track: Track? get() = state.current
    private val duration: Long get() = track?.durationMs ?: 0
    val shownPosition: Long get() = if (seeking >= 0) (seeking * duration).toLong() else position

    fun click(id: String) {
        val p = app.playback
        when (id) {
            "menu" -> nav.popup = { MainMenu(this, nav) }
            "skins" -> nav.open(Screen.Skins)
            "previous" -> p.previous()
            "play" -> if (state.playing) p.seek(0) else p.play()
            "pause" -> p.toggle()
            "stop" -> p.stop()
            "next" -> p.next()
            "shuffle" -> p.setShuffle(!settings.shuffle)
            "repeat" -> p.setRepeat(Repeat.entries[(settings.repeat.ordinal + 1) % 3])
            "eqToggle" -> set { it.copy(eqShown = !it.eqShown, eqRolled = false) }
            "listToggle" -> set { it.copy(listShown = !it.listShown, listRolled = false) }
            "rollPlayer" -> set { it.copy(playerRolled = !it.playerRolled) }
            "rollEq" -> set { it.copy(eqRolled = !it.eqRolled) }
            "rollList" -> set { it.copy(listRolled = !it.listRolled) }
            "eqOn" -> set { it.copy(eqEnabled = !it.eqEnabled) }
            "normalize" -> set { it.copy(normalize = !it.normalize) }
            "presets" -> nav.popup = { PresetMenu(this, nav) }
            "clock" -> set { it.copy(timeRemaining = !it.timeRemaining) }
            "visual" -> set { it.copy(visual = Visual.entries[(it.visual.ordinal + 1) % 3]) }
            "song", "info", "info2" -> track?.let { t -> nav.popup = { TrackMenu(t, nav) } }
            "subtitle", "cover" -> if (track != null) nav.open(Screen.NowPlaying)
            "library" -> nav.open(Screen.Library)
            "add" -> nav.popup = { AddMenu(nav) }
            "remove" -> if (selected.isEmpty()) nav.popup = { RemoveMenu(this, nav) } else {
                p.remove(selected.keys.toSet())
                selected.clear()
            }
            "selectAll" -> if (selected.size == state.queue.size) selected.clear() else for (q in state.queue) selected[q.uid] = true
            "save" -> nav.popup = { ListsMenu(this, nav) }
        }
    }

    fun on(id: String): Boolean = when (id) {
        "shuffle" -> settings.shuffle
        "repeat" -> settings.repeat != Repeat.OFF
        "eqToggle" -> settings.eqShown
        "listToggle" -> settings.listShown
        "eqOn" -> settings.eqEnabled
        "normalize" -> settings.normalize
        "mono" -> track?.channels == 1
        "stereo" -> (track?.channels ?: 0) > 1
        else -> false
    }

    /** 0 at the left or at the bottom. */
    fun value(id: String): Float = when (id) {
        "volume" -> settings.volume
        "balance" -> (settings.balance + 1) / 2
        "seek" -> if (seeking >= 0) seeking else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        "preamp" -> (settings.eq.preamp + 12) / 24
        else -> band(id)?.let { (settings.eq.gains[it] + 12) / 24 } ?: 0f
    }

    /** Where a slider jumps back to when it is tapped twice. */
    fun rest(id: String): Float? = when (id) {
        "balance", "preamp" -> .5f
        else -> band(id)?.let { .5f }
    }

    fun slide(id: String, value: Float) {
        val v = value.coerceIn(0f, 1f)
        when (id) {
            "volume" -> set { it.copy(volume = v) }
            "balance" -> set { it.copy(balance = (v * 2 - 1).let { b -> if (abs(b) < .12f) 0f else b }) }
            "seek" -> if (duration > 0) seeking = v
            "preamp" -> set { it.copy(eqEnabled = true, eq = it.eq.copy(preamp = gain(v))) }
            else -> band(id)?.let { b -> set { it.copy(eqEnabled = true, eqCurve = null, eq = it.eq.copy(gains = it.eq.gains.mapIndexed { i, g -> if (i == b) gain(v) else g })) } }
        }
        message = say(id, spoken = false)
    }

    fun release(id: String) {
        if (id == "seek" && seeking >= 0) {
            app.playback.seek((seeking * duration).toLong())
            position = (seeking * duration).toLong()
            seeking = -1f
        }
        message = null
    }

    private fun gain(v: Float) = ((v * 24 - 12) * 2).roundToInt() / 2f
    private fun band(id: String): Int? = if (id.startsWith("band")) id.drop(4).toIntOrNull()?.takeIf { it in 0..9 } else null

    fun say(id: String, spoken: Boolean = true): String = when (id) {
        "volume" -> (if (spoken) "" else "Volume: ") + "${(settings.volume * 100).roundToInt()}%"
        "balance" -> (if (spoken) "" else "Balance: ") + (settings.balance * 100).roundToInt().let { if (it == 0) "center" else if (it < 0) "${-it}% left" else "$it% right" }
        "seek" -> if (spoken) "${time(shownPosition)} of ${time(duration)}" else "Seek to ${time(shownPosition)} / ${time(duration)} (${(value(id) * 100).roundToInt()}%)"
        "preamp" -> (if (spoken) "" else "Preamp: ") + "%+.1f dB".format(java.util.Locale.US, settings.eq.preamp)
        "repeat" -> when (settings.repeat) { Repeat.OFF -> "off"; Repeat.ALL -> "all"; Repeat.ONE -> "this track" }
        else -> band(id)?.let { (if (spoken) "" else "EQ ${BANDS[it]}: ") + "%+.1f dB".format(java.util.Locale.US, settings.eq.gains[it]) } ?: if (on(id)) "on" else "off"
    }

    fun text(id: String): String = when (id) {
        "clock" -> {
            val left = settings.timeRemaining && duration > 0
            val s = (if (left) duration - shownPosition else shownPosition) / 1000
            if (state.stopped && seeking < 0 && position == 0L) "" else (if (left) "-" else "") + "%02d:%02d".format(java.util.Locale.US, s / 60, s % 60)
        }
        "song" -> message ?: state.error?.takeIf { !state.playing }?.let { "Cannot play $it" } ?: track?.let { t -> "${state.index + 1}. ${t.displayTitle} (${length(t.durationMs)})" } ?: "Faceplate"
        "info" -> track?.let { t -> listOfNotNull(codecName(t.codec), t.kbps.takeIf { it > 0 }?.let { "${it}kbps" }).joinToString(" ") }.orEmpty()
        "info2" -> track?.let { t -> listOfNotNull(t.bits.takeIf { it > 0 }?.let { "${it}bit" }, t.sampleRate.takeIf { it > 0 }?.let { khz(it) }, if (state.dac != null) "USB" else channels(t.channels)).joinToString(" ") }.orEmpty()
        "subtitle" -> lyrics?.takeIf { it.synced }?.let { l -> l.lines.getOrNull(l.indexAt(shownPosition))?.text } ?: track?.let { t -> listOfNotNull(t.album.ifEmpty { null }, t.year.takeIf { it > 0 }?.toString()).joinToString(", ") }.orEmpty()
        "kbps" -> track?.kbps?.takeIf { it > 0 }?.let { if (it > 999) "${it / 100}H" else "$it".padStart(3) }.orEmpty()
        "khz" -> track?.sampleRate?.takeIf { it > 0 }?.let { "${it / 1000}".padStart(2) }.orEmpty()
        "length" -> if (state.queue.isEmpty()) "" else "${time(duration)}/${length(state.queue.sumOf { it.track.durationMs })}"
        "total" -> if (state.queue.isEmpty()) "" else "${state.index + 1}/${state.queue.size}\n${length(state.queue.sumOf { it.track.durationMs })}"
        else -> ""
    }

    private fun set(change: (Settings) -> Settings) = app.settings.update(change)

    companion object {
        val BANDS = listOf("60 Hz", "170 Hz", "310 Hz", "600 Hz", "1 kHz", "3 kHz", "6 kHz", "12 kHz", "14 kHz", "16 kHz")
        fun khz(rate: Int) = if (rate % 1000 == 0 || rate > 100_000) "${rate / 1000}kHz" else "%.1fkHz".format(java.util.Locale.US, rate / 1000f)
        fun channels(n: Int) = when (n) { 0 -> null; 1 -> "mono"; 2 -> "stereo"; else -> "${n}ch" }

        fun codecName(codec: String): String = when {
            codec.startsWith("pcm_") -> "PCM"
            codec.startsWith("dsd_") -> "DSD"
            codec.startsWith("mp3") -> "MP3"
            codec.startsWith("mp2") -> "MP2"
            codec.startsWith("adpcm") -> "ADPCM"
            codec == "wavpack" -> "WavPack"
            codec == "wmav1" || codec == "wmav2" -> "WMA"
            codec == "wmapro" -> "WMA Pro"
            codec == "wmalossless" -> "WMA lossless"
            codec == "vorbis" -> "Vorbis"
            codec == "opus" -> "Opus"
            codec == "speex" -> "Speex"
            codec == "shorten" -> "Shorten"
            codec == "mpc7" || codec == "mpc8" -> "Musepack"
            codec == "dca" -> "DTS"
            else -> codec.uppercase()
        }
    }
}
