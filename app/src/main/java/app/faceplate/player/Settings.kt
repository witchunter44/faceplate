// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.content.Context
import app.faceplate.engine.DsdMode
import app.faceplate.engine.OutputConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Repeat { OFF, ALL, ONE }
enum class GainMode { OFF, TRACK, ALBUM }
enum class Visual { SPECTRUM, SCOPE, OFF }

@Serializable
data class EqPreset(val gains: List<Float>, val preamp: Float = 0f)

@Serializable
data class Settings(
    val eqEnabled: Boolean = false,
    val eq: EqPreset = EqPreset(List(10) { 0f }),
    val userPresets: Map<String, EqPreset> = emptyMap(),
    val volume: Float = 1f,
    val balance: Float = 0f,
    val repeat: Repeat = Repeat.OFF,
    val shuffle: Boolean = false,
    val gainMode: GainMode = GainMode.OFF,
    /** Also measures and levels the files that carry no ReplayGain. */
    val normalize: Boolean = false,
    /** Seconds; 0 joins tracks without a gap. */
    val crossfade: Int = 0,
    val crossfadeAlbums: Boolean = false,
    /** The equalizer that leaves the phase alone. */
    val eqLinear: Boolean = false,
    /** A curve drawn by hand, evenly by octaves from 20 Hz to 20 kHz; it takes the place of the ten sliders. */
    val eqCurve: List<Float>? = null,
    /** Sliders and curve that were set by hand and not saved, kept while presets are tried out on a widget. */
    val eqOwn: EqPreset? = null,
    val eqOwnCurve: List<Float>? = null,
    val usbDac: Boolean = false,
    val usbDirect: Boolean = true,
    val usbUpsample: Int = 0,
    val usbDsd: DsdMode = DsdMode.PCM,
    val usbToDsd: Int = 0,
    val visual: Visual = Visual.SPECTRUM,
    val timeRemaining: Boolean = false,
    val playerRolled: Boolean = false,
    val eqRolled: Boolean = false,
    val eqShown: Boolean = true,
    val listRolled: Boolean = false,
    val listShown: Boolean = true,
    val skin: String = "deck2000",
    /** Folders picked by the user, as tree URIs. */
    val folders: List<String> = emptyList(),
    val largeText: Boolean = false,
    val keepScreenOn: Boolean = false,
) {
    val output: OutputConfig get() = OutputConfig(usbDac, usbDirect, usbUpsample, usbDsd, usbToDsd)
}

/** What was playing, so that the player comes back the way it was left. */
@Serializable
data class SavedQueue(val tracks: List<Long> = emptyList(), val index: Int = 0, val positionMs: Long = 0)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("faceplate", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val state = MutableStateFlow(read("settings") ?: Settings())
    val flow: StateFlow<Settings> = state.asStateFlow()
    val value: Settings get() = state.value

    fun update(change: (Settings) -> Settings) {
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        prefs.edit().putString("settings", json.encodeToString(next)).apply()
    }

    var queue: SavedQueue
        get() = read("queue") ?: SavedQueue()
        set(value) = prefs.edit().putString("queue", json.encodeToString(value)).apply()

    // a value written by a newer version must never keep the app from starting
    private inline fun <reified T> read(key: String): T? = prefs.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }
}

object EqPresets {
    private fun p(preamp: Int, vararg g: Int) = EqPreset(g.map { it.toFloat() }, preamp.toFloat())

    /** Bands: 60, 170, 310, 600, 1k, 3k, 6k, 12k, 14k, 16k. The preamp makes room for the loudest band. */
    val builtIn: Map<String, EqPreset> = linkedMapOf(
        "Flat" to p(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        "Rock" to p(-5, 5, 3, -2, -4, -1, 2, 5, 6, 6, 6),
        "Pop" to p(-4, -1, 2, 4, 4, 3, 0, -1, -1, -1, -1),
        "Dance" to p(-6, 7, 5, 2, 0, 0, -3, -4, -4, 0, 0),
        "Techno" to p(-5, 6, 4, 0, -3, -3, 0, 5, 6, 6, 5),
        "Hip-hop" to p(-6, 7, 5, 1, 2, -1, -1, 1, 0, 2, 3),
        "Classical" to p(0, 0, 0, 0, 0, 0, 0, -4, -4, -4, -5),
        "Jazz" to p(-4, 3, 2, 1, 2, -1, -1, 0, 1, 2, 3),
        "Live" to p(-3, -3, 0, 2, 3, 3, 3, 2, 1, 1, 1),
        "Full bass" to p(-7, 8, 7, 6, 3, 1, -2, -4, -5, -5, -5),
        "Full treble" to p(-8, -5, -5, -5, -2, 2, 6, 8, 8, 8, 8),
        "Bass & treble" to p(-6, 6, 4, 0, -3, -2, 1, 5, 6, 7, 7),
        "Headphones" to p(-5, 3, 6, 3, -1, -1, 1, 3, 5, 6, 6),
        "Small speaker" to p(-4, -8, -4, 1, 3, 4, 4, 2, 0, -2, -3),
        "Voice" to p(-4, -6, -4, 0, 3, 4, 4, 2, 0, -3, -5),
    )
}
