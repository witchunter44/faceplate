// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.faceplate.engine.DsdMode
import app.faceplate.engine.EqualizerSettings
import app.faceplate.player.EqPreset
import app.faceplate.player.GainMode
import app.faceplate.player.Settings
import app.faceplate.player.app
import app.faceplate.player.skin.SkinMaker
import kotlin.math.log2
import kotlin.math.roundToInt

/** Everything about the way to the ear. */
@Composable
fun SoundScreen(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val dac by app.dac.collectAsStateWithLifecycle()
    fun set(change: (Settings) -> Settings) = app.settings.update(change)
    Window("Sound", nav::back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Heading("Between tracks")
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.un), Arrangement.spacedBy(6.un)) {
                Label(if (s.crossfade == 0) "Crossfade: off, tracks join without a gap" else "Crossfade: ${s.crossfade} s", Modifier.weight(1f), color = LocalUi.current.onCase, lines = 2)
            }
            Fader(s.crossfade / 12f, "Crossfade", Modifier.fillMaxWidth().padding(horizontal = 10.un), if (s.crossfade == 0) "off" else "${s.crossfade} seconds") { v -> set { it.copy(crossfade = (v * 12).roundToInt()) } }
            if (s.crossfade > 0) Switch("Also between tracks of one album", s.crossfadeAlbums, "Off: tracks that follow each other on an album are joined the way they were recorded.") { v -> set { it.copy(crossfadeAlbums = v) } }
            Divider()
            Heading("Even loudness")
            Note("ReplayGain, for files that carry the measurement:")
            Choice(listOf(GainMode.OFF to "Off", GainMode.TRACK to "By track", GainMode.ALBUM to "By album"), s.gainMode) { v -> set { it.copy(gainMode = v) } }
            Switch("Measure the other files, too", s.normalize, "Faceplate listens through each track once, a few seconds of work, and brings all of them to the same loudness.") { v -> set { it.copy(normalize = v) } }
            Divider()
            Heading("Equalizer")
            Switch("Linear phase", s.eqLinear, "One filter of 8192 taps in place of ten small ones. Sharp sounds keep their shape; it takes a little more battery.") { v -> set { it.copy(eqLinear = v, eqCurve = if (v) it.eqCurve else null) } }
            Entry("Draw the curve...", if (s.eqCurve != null) "A curve drawn by hand is in use." else "With a finger, from 20 Hz to 20 kHz, instead of ten sliders.") { nav.open(Screen.Curve) }
            Divider()
            Heading("USB DAC")
            Switch("Faceplate drives the DAC itself", s.usbDac, "The sound goes around Android's mixer, at the sample rate of the file. Other apps cannot use the DAC meanwhile; it is given back 10 seconds after you pause.") { v -> set { it.copy(usbDac = v) } }
            val device = dac.device
            Note(
                when {
                    device == null -> "No DAC is connected."
                    dac.problem != null -> "${device.name}: ${dac.problem}"
                    deck.state.dac != null -> "${device.name} is playing ${deck.state.dac}."
                    else -> "${device.name} is connected."
                },
            )
            if (device != null && !dac.allowed) Entry("Allow access to the DAC") { app.usb.askPermission() }
            if (device != null && device.rates.isNotEmpty()) Note(
                "${device.bits} bit, up to ${Deck.khz(device.rates.max())}" + (if (device.dsd.isNotEmpty()) ", room for DSD${device.dsd.max()}" else "") +
                    if (device.ownVolume) ". It has a volume control of its own, which Faceplate uses." else ".",
            )
            if (s.usbDac) {
                Switch("Untouched samples", s.usbDirect, "Leaves out the equalizer and the levelling. At full volume the DAC gets every bit of the file as it is.") { v -> set { it.copy(usbDirect = v) } }
                Note("Raise the sample rate:")
                Choice(listOf(0 to "Off", 1 to "x2", 2 to "x4", 9 to "Highest"), s.usbUpsample) { v -> set { it.copy(usbUpsample = v) } }
                Note("DSD files are sent as:")
                Choice(listOf(DsdMode.PCM to "PCM", DsdMode.DOP to "DoP", DsdMode.NATIVE to "Native"), s.usbDsd) { v -> set { it.copy(usbDsd = v) } }
                Note("Turn all other files into DSD:")
                Choice(listOf(0 to "Off", 64 to "DSD64", 128 to "DSD128"), s.usbToDsd) { v -> set { it.copy(usbToDsd = v) } }
                Note(
                    "DSD only makes sense with a DAC that says it can play it: any other turns it into loud noise. " +
                        "It also passes the volume slider by, unless the DAC has a volume control of its own, so turn your amplifier down before the first try.",
                )
            }
        }
    }
}

private const val LOW = 20.0
private val OCTAVES = log2(20000.0 / LOW)
private const val POINTS = 121
private const val RANGE = 12f

/** Where a frequency lies in a curve, 0..1. */
private fun place(hz: Double) = (log2(hz / LOW) / OCTAVES).toFloat()

/** An equalizer curve is drawn with a finger, like on the display of a measuring device. */
@Composable
fun CurveScreen(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    val s by app.settings.flow.collectAsStateWithLifecycle()
    fun sliders() = EqualizerSettings.curveOf(app.settings.value.eq.gains.toFloatArray()).toList()
    var drawing by remember { mutableStateOf<List<Float>?>(null) }
    val curve = drawing ?: s.eqCurve ?: remember(s.eq) { sliders() }
    val latest by rememberUpdatedState(curve)
    var finger by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    fun use(points: List<Float>) = app.settings.update {
        // the sliders follow, so that the panel shows what is heard
        val gains = BAND_HZ.map { hz -> (points[(place(hz) * (POINTS - 1)).roundToInt()] * 2).roundToInt() / 2f }
        it.copy(eqEnabled = true, eqLinear = true, eqCurve = points, eq = EqPreset(gains, it.eq.preamp))
    }
    Window("Equalizer curve", nav::back) {
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(6.un).plate(SkinMaker.WELL).padding(3.un)
                .semantics { contentDescription = "Equalizer curve, drawn with a finger. The ten sliders of the equalizer do the same without drawing." }
                .pointerInput(ui) {
                    fun at(p: Offset) = (p.x / size.width).coerceIn(0f, 1f) to ((.5f - p.y / size.height) * 2 * RANGE).coerceIn(-RANGE, RANGE)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var before = at(down.position)
                        val points = latest.toMutableList()
                        fun line(to: Pair<Float, Float>) {
                            val a = (before.first * (POINTS - 1)).roundToInt()
                            val b = (to.first * (POINTS - 1)).roundToInt()
                            for (i in minOf(a, b)..maxOf(a, b)) points[i] = if (a == b) to.second else before.second + (to.second - before.second) * (i - a) / (b - a)
                            before = to
                            drawing = points.toList()
                            finger = to
                        }
                        line(before)
                        drag(down.id) { it.consume(); line(at(it.position)) }
                        finger = null
                        use(points)
                        drawing = null
                    }
                }
                .drawBehind { graph(curve, ui) },
        )
        val at = finger
        Label(
            if (at == null) "Draw the line with a finger." else {
                val hz = LOW * Math.pow(2.0, at.first * OCTAVES)
                "${if (hz < 1000) "${hz.roundToInt()} Hz" else "%.1f kHz".format(java.util.Locale.US, hz / 1000)}: ${"%+.1f dB".format(java.util.Locale.US, at.second)}"
            },
            Modifier.fillMaxWidth().padding(horizontal = 10.un, vertical = 3.un), color = ui.onCase,
        )
        Row(Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un), Arrangement.spacedBy(2.un)) {
            Label("Preamp", Modifier.padding(start = 4.un, top = 9.un), color = ui.onCase)
            Fader(deck.value("preamp"), "Preamp", Modifier.weight(1f), deck.say("preamp"), { deck.release("preamp") }) { deck.slide("preamp", it) }
            Label(deck.say("preamp"), Modifier.padding(top = 9.un, end = 4.un), color = ui.onCase)
        }
        Row(Modifier.fillMaxWidth().padding(start = 6.un, end = 6.un, bottom = 6.un, top = 2.un), Arrangement.spacedBy(2.un)) {
            PushButton("Flat", Modifier.weight(1f)) { use(List(POINTS) { 0f }) }
            PushButton("Smooth", Modifier.weight(1f)) {
                use(List(POINTS) { i -> (-4..4).sumOf { k -> latest[(i + k).coerceIn(0, POINTS - 1)] * (5 - kotlin.math.abs(k)).toDouble() }.toFloat() / 25f })
            }
            PushButton("Sliders", Modifier.weight(1f), down = s.eqCurve == null) { app.settings.update { it.copy(eqCurve = null) } }
        }
    }
}

private val BAND_HZ = listOf(60.0, 170.0, 310.0, 600.0, 1000.0, 3000.0, 6000.0, 12000.0, 14000.0, 16000.0)

private fun DrawScope.graph(curve: List<Float>, ui: Ui) {
    val u = ui.u
    val w = (size.width / u).toInt()
    val h = (size.height / u).toInt()
    fun dot(x: Int, y: Int, tall: Int, c: Color) = drawRect(c, Offset(x * u, y * u), Size(u, tall * u))
    val grid = ui.dim.copy(alpha = .35f)
    for (hz in listOf(20, 50, 100, 200, 500, 1000, 2000, 5000, 10000)) {
        val x = (place(hz.toDouble()) * (w - 1)).roundToInt()
        for (y in 0 until h step 3) dot(x, y, 1, grid)
    }
    for (db in -9..9 step 3) {
        val y = ((.5f - db / (2 * RANGE)) * (h - 1)).roundToInt()
        for (x in 0 until w step if (db == 0) 1 else 3) dot(x, y, 1, if (db == 0) ui.dim else grid)
    }
    val middle = (h - 1) / 2
    var before = -1
    for (x in 0 until w) {
        val at = x.toFloat() / (w - 1) * (curve.size - 1)
        val i = at.toInt().coerceAtMost(curve.size - 2)
        val db = curve[i] + (curve[i + 1] - curve[i]) * (at - i)
        val y = ((.5f - db / (2 * RANGE)) * (h - 1)).roundToInt().coerceIn(0, h - 1)
        // the area under the line is dithered, as on a two-colour display
        for (fill in minOf(y, middle)..maxOf(y, middle)) if ((x + fill) % 2 == 0 && x % 2 == 0) dot(x, fill, 1, ui.text.copy(alpha = .45f))
        if (before < 0) before = y
        val from = minOf(y, if (y > before) before + 1 else before)
        dot(x, from, maxOf(y, before) - from + 1, ui.text)
        before = y
    }
}
