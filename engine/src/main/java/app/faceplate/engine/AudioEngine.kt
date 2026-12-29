// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.engine

import android.content.Context
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** An opened track. It belongs to the engine once it is passed to [AudioEngine.play] or [AudioEngine.setNext]. */
class OpenTrack internal constructor(internal var handle: Long, val sampleRate: Int, val channels: Int, val bits: Int, val bitrate: Int, val durationMs: Long, internal val raw: Boolean) {
    internal fun take(): Long = handle.also { handle = 0 }

    /** Only for a track that was never played. */
    fun close() {
        if (handle != 0L) Native.close(take())
    }

    companion object {
        /** [startMs] and [endMs] cut one track out of an album file; [endMs] 0 means up to the end. Slow: call it off the main thread. */
        fun open(fd: ParcelFileDescriptor, name: String, startMs: Long = 0, endMs: Long = 0): OpenTrack? = open(fd, name, startMs, endMs, false)

        internal fun open(fd: ParcelFileDescriptor, name: String, startMs: Long, endMs: Long, keepDsd: Boolean): OpenTrack? {
            val i = LongArray(6)
            val handle = Native.open(fd.fd, name.encodeToByteArray(), startMs, endMs, keepDsd, i)
            return if (handle == 0L) null else OpenTrack(handle, i[0].toInt(), i[1].toInt(), i[2].toInt(), i[3].toInt(), i[4], i[5] != 0L)
        }
    }
}

/** Off, ten classic filters, or one long filter that leaves the phase alone. [curve] (evenly by octaves, 20 Hz to 20 kHz) replaces the sliders of the last one. */
class EqualizerSettings(val mode: Mode, val gainsDb: FloatArray, val preampDb: Float, val curve: FloatArray? = null) {
    enum class Mode { OFF, CLASSIC, LINEAR }

    companion object {
        /** The curve that ten sliders stand for. */
        fun curveOf(gainsDb: FloatArray): FloatArray = Native.curveOf(gainsDb)
    }
}

/**
 * Plays tracks one after another through a single output that is never reopened between them, unless a USB DAC follows the sample rate of the files.
 * All methods return at once; the work happens on the audio thread. Tracks are told apart by a serial number of the caller's choice.
 */
class AudioEngine(context: Context, private val usb: UsbOutput, private val listener: Listener) {
    /** Called on the audio thread. */
    interface Listener {
        /** This track is now coming out of the speaker. */
        fun onTrackHeard(serial: Long)

        /** The decoder has moved on to this track, so the one after it can be prepared. */
        fun onTrackDecoding(serial: Long)

        /** The last track has been played to its end. */
        fun onEnded()

        /** The decoder is already busy with the next track: open this one again to go to [ms]. */
        fun onReopen(serial: Long, ms: Long)

        /** The DAC was unplugged. The music has stopped; it can go on through another output. */
        fun onOutputLost()

        /** A DAC plays, in the given form, such as "96 kHz" or "DSD64"; null: Android's mixer does. */
        fun onOutput(dac: String?)
    }

    private class Anchor(val outFrame: Long, val serial: Long, val positionMs: Long)
    private class Clock(val frame: Long, val nanos: Long, val running: Boolean, val anchor: Anchor?, val rate: Int)
    private class Later(val open: OpenTrack, val serial: Long, val gain: Float)

    private val systemRate: Int = context.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 32000..192000 } ?: 48000
    private val systemShape = Shape(systemRate, false, false, systemRate, Shape.PCM)
    private val commands = LinkedBlockingQueue<() -> Unit>()
    private val gate = Any() // held while the native engine is replaced, and by everyone who calls it from another thread

    // settings, kept for the next native engine
    private var equalizer = EqualizerSettings(EqualizerSettings.Mode.OFF, FloatArray(10), 0f)
    private var volume = 1f
    private var balance = 0f

    @Volatile private var config = OutputConfig()
    @Volatile private var clock = Clock(0, 0, false, null, systemRate)
    @Volatile private var released = false

    // the DAC may be opened by the thread that opens files, which has to know what it can do
    private val dacLock = Any()
    private var dac: Dac? = null

    /** True while a DAC is kept away from Android, which then believes that it was unplugged. */
    @Volatile var exclusive = false
        private set

    // audio thread only, except for reading it under the gate
    private var shape = systemShape
    private var native = Native.create(systemRate, false)
    private var buffer: ByteBuffer = bufferFor(systemRate)
    private var sink: Sink? = null
    private var playing = false
    private var draining = false
    private var parked = false // the output was given back during a long pause
    private var base = 0L // engine frames rendered before the last flush
    private var written = 0L // frames given to the sink since then
    private val anchors = ArrayDeque<Anchor>()
    private var decoding = -1L
    private var later: Later? = null
    private val mark = LongArray(3)

    private val thread = Thread(::loop, "FaceplateAudio").apply { start() }

    // ------------------------------------------------------------ for everyone

    /** Opens a file the way the output wants it: DSD stays DSD when the DAC takes it. Slow. */
    fun open(fd: ParcelFileDescriptor, name: String, startMs: Long = 0, endMs: Long = 0): OpenTrack? {
        if (config.usb && config.dsd != DsdMode.PCM) {
            val open = OpenTrack.open(fd, name, startMs, endMs, true) ?: return null
            if (!open.raw) return open
            if (openDac()?.shapeForDsd(open.sampleRate, config) != null) return open
            open.close()
        }
        return OpenTrack.open(fd, name, startMs, endMs, false)
    }

    /** Takes effect with the next [play]; what is playing stops. */
    fun setOutput(value: OutputConfig) = post {
        if (config == value) return@post
        val keep = value.usb && config.usb
        config = value
        playing = false
        leave()
        if (!keep) closeDac()
    }

    fun play(open: OpenTrack, serial: Long, gain: Float, startMs: Long, start: Boolean) = post {
        dropLater()
        begin(open, serial, gain, startMs)
        playing = start
    }

    /** Sets what follows track [after]; null for nothing. [fadeMs]: how long the two overlap. */
    fun setNext(after: Long, open: OpenTrack?, serial: Long, gain: Float, fadeMs: Int = 0) = post {
        dropLater()
        val fits = open == null || shapeOf(open) == shape
        Native.setNext(native, after, if (fits) open?.take() ?: 0 else 0, serial, fair(gain), fadeMs)
        if (!fits && open != null) later = Later(open, serial, gain)
        draining = false
        decoding = Native.decodingSerial(native)
    }

    /** The loudness of a track became known while it was playing. */
    fun setGain(serial: Long, gain: Float) = post {
        Native.setGain(native, serial, fair(gain))
        later?.takeIf { it.serial == serial }?.let { later = Later(it.open, serial, gain) }
    }

    fun seek(ms: Long) = post {
        val serial = clock.anchor?.serial ?: return@post
        goTo(serial, ms)
    }

    fun setPlaying(value: Boolean) = post {
        if (value && parked) clock.anchor?.let { a -> if (!goTo(a.serial, positionOf(clock))) return@post }
        playing = value
        if (!value) {
            sink?.pause()
            tick()
        }
    }

    fun stop() = post {
        playing = false
        dropLater()
        flush()
        Native.stop(native)
        decoding = -1
        clock = Clock(base, System.nanoTime(), false, null, shape.engineRate)
    }

    /** The DAC was unplugged, perhaps during a pause. */
    fun dacGone() = post { if (exclusive) lost() }

    /** 0..1. Volume acts at once where the output has its own, balance (-1 left, 1 right) after the output buffer. */
    fun setVolume(value: Float, balance: Float) = post {
        volume = value
        this.balance = balance
        applyVolume()
        sink?.setVolume(volume)
    }

    fun setEqualizer(settings: EqualizerSettings) {
        synchronized(gate) {
            equalizer = settings
            applyEqualizer()
        }
    }

    /** Position in the track being heard. */
    val positionMs: Long get() = positionOf(clock)

    /** Fills [out] with bars (0..1) or, with [scope], with points of the wave (-1..1) of what is heard right now. */
    fun spectrum(out: FloatArray, scope: Boolean) = synchronized(gate) {
        if (!released) Native.spectrum(native, frameNow(clock), out, scope)
    }

    fun release() {
        post {
            released = true
            leave()
            closeDac()
        }
        thread.join(2000)
        if (!thread.isAlive) synchronized(gate) { Native.destroy(native) }
    }

    private fun positionOf(c: Clock): Long {
        val a = c.anchor ?: return 0
        return maxOf(0, a.positionMs + (frameNow(c) - a.outFrame) * 1000 / c.rate)
    }

    private fun frameNow(c: Clock) = if (c.running) c.frame + (System.nanoTime() - c.nanos).coerceIn(0, 300_000_000) * c.rate / 1_000_000_000 else c.frame

    private fun post(command: () -> Unit) {
        if (!released) commands.put(command)
    }

    // ------------------------------------------------------------ audio thread

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (!released) {
            val command = when {
                playing -> commands.poll()
                exclusive -> commands.poll(PATIENCE_S, TimeUnit.SECONDS)
                else -> commands.take()
            }
            if (command != null) {
                command()
                continue
            }
            if (!playing) {
                // a long pause: other apps may want to use the DAC
                if (exclusive) park()
                continue
            }
            val frames = Native.render(native, buffer, buffer.capacity() / 8)
            when {
                frames > 0 -> write(frames)
                frames < 0 -> drain()
            }
            if (playing) tick()
        }
    }

    private fun bufferFor(rate: Int): ByteBuffer = ByteBuffer.allocateDirect(rate / 50 / 4 * 4 * 8).order(ByteOrder.nativeOrder())

    private fun shapeOf(open: OpenTrack): Shape {
        val c = config
        if (!c.usb) return systemShape
        val d = openDac() ?: return if (open.raw) systemShape.copy(engineRate = open.sampleRate, raw = true) else systemShape
        return if (open.raw) d.shapeForDsd(open.sampleRate, c) ?: systemShape.copy(engineRate = open.sampleRate, raw = true) else d.shapeForPcm(open.sampleRate, c)
    }

    private fun openDac(): Dac? = synchronized(dacLock) {
        dac ?: (if (config.usb) usb.open() else null)?.also {
            dac = it
            exclusive = true
        }
    }

    private fun closeDac() = synchronized(dacLock) {
        dac?.close()
        dac = null
        if (exclusive) listener.onOutput(null)
        exclusive = false
    }

    private fun applyEqualizer() = equalizer.let { Native.setEqualizer(native, it.mode.ordinal, it.gainsDb, it.preampDb, it.curve) }

    /** The volume is set at the very end where that is possible, and calculated into the samples where it is not. */
    private fun applyVolume() = Native.setVolume(native, if (shape.usb && dac?.info?.ownVolume != true) volume else 1f, balance)

    private fun adopt(next: Shape) {
        if (next == shape) return
        leave()
        synchronized(gate) {
            Native.destroy(native)
            native = Native.create(next.engineRate, next.raw)
            shape = next
            applyEqualizer()
        }
        Native.setDirect(native, next.usb && config.direct)
        applyVolume()
        buffer = bufferFor(next.engineRate)
        base = 0
        written = 0
    }

    private fun begin(open: OpenTrack, serial: Long, gain: Float, startMs: Long) {
        val next = shapeOf(open)
        if (next.raw && !next.usb) {
            // the DAC went away between opening the file and playing it
            open.close()
            playing = false
            listener.onOutputLost()
            return
        }
        flush()
        adopt(next)
        Native.setDirect(native, next.usb && config.direct)
        Native.play(native, open.take(), serial, fair(gain), startMs)
        clock = Clock(base, System.nanoTime(), false, Anchor(base, serial, startMs), shape.engineRate)
        decoding = serial
        parked = false
        listener.onTrackHeard(serial)
        listener.onTrackDecoding(serial)
    }

    /** Untouched output means untouched loudness, too. */
    private fun fair(gain: Float) = if (shape.usb && config.direct) 1f else gain

    /** False when the track has to be opened again, because its decoder is gone. */
    private fun goTo(serial: Long, ms: Long): Boolean {
        val there = Native.decodingSerial(native) == serial
        if (there) jump(serial, ms) else listener.onReopen(serial, ms)
        return there
    }

    private fun jump(serial: Long, ms: Long) {
        flush()
        parked = false
        Native.seek(native, ms)
        clock = Clock(base, System.nanoTime(), false, Anchor(base, serial, ms), shape.engineRate)
    }

    private fun createSink(): Sink? {
        if (!shape.usb) return TrackSink(shape.engineRate, volume)
        val d = openDac() ?: return null
        if (!Native.usbStart(d.handle, shape.wireRate, shape.kind)) {
            usb.report(Native.usbProblem().decodeToString())
            closeDac()
            return null
        }
        listener.onOutput(shape.label)
        applyVolume()
        return DacSink(d).also { it.setVolume(volume) }
    }

    private fun write(frames: Int) {
        val out = sink ?: createSink()?.also { sink = it } ?: return lost()
        draining = false
        out.start()
        while (Native.nextMark(native, mark)) anchors += Anchor(mark[0], mark[1], mark[2])
        if (!out.write(buffer, frames)) {
            if (shape.usb) return lost()
            // go on with a new track
            leave()
            return
        }
        written += frames
        val now = Native.decodingSerial(native)
        if (now != decoding && now >= 0) {
            decoding = now
            listener.onTrackDecoding(now)
        }
    }

    private fun lost() {
        playing = false
        leave()
        closeDac()
        listener.onOutputLost()
    }

    /** Closes the output, but keeps the place in the music. */
    private fun leave() {
        val s = sink ?: return
        tick()
        clock = clock.let { Clock(it.frame, System.nanoTime(), false, it.anchor, it.rate) }
        s.release()
        sink = null
        base += written
        written = 0
    }

    private fun park() {
        leave()
        closeDac()
        parked = true
    }

    /** Everything has been rendered: let the output play out, then go on with a track of another kind or report the end once. */
    private fun drain() {
        val out = sink
        if (out != null && written > 0) {
            draining = true
            out.finish()
            if (!out.ended(written) && !stalled(out)) {
                Thread.sleep(10)
                return
            }
            tick()
            draining = false
            clock = clock.let { Clock(base + written, System.nanoTime(), false, it.anchor, it.rate) }
        }
        val next = later
        later = null
        if (next != null) {
            begin(next.open, next.serial, next.gain, 0)
            return
        }
        playing = false
        listener.onEnded()
    }

    private var stallHead = -1L
    private var stallSince = 0L
    private fun stalled(out: Sink): Boolean {
        val h = out.heard(written)
        if (h != stallHead) {
            stallHead = h
            stallSince = System.nanoTime()
        }
        return System.nanoTime() - stallSince > 500_000_000
    }

    private fun dropLater() {
        later?.open?.close()
        later = null
    }

    private fun flush() {
        draining = false
        anchors.clear()
        sink?.flush()
        while (Native.nextMark(native, mark)) Unit
        base += written
        written = 0
    }

    /** Publishes what is audible now, and tells the listener when that is a new track. */
    private fun tick() {
        val out = sink ?: return
        val frame = base + out.heard(written)
        var anchor = clock.anchor
        var changed = false
        while (anchors.isNotEmpty() && anchors.first().outFrame <= frame) {
            val next = anchors.removeFirst()
            changed = changed || next.serial != anchor?.serial
            anchor = next
        }
        clock = Clock(frame, System.nanoTime(), playing && !draining, anchor, shape.engineRate)
        if (changed && anchor != null) listener.onTrackHeard(anchor.serial)
    }

    private companion object {
        const val PATIENCE_S = 10L
    }
}

/** Measures how loud a whole track is. Slow: several seconds of work for a long one. */
object LoudnessScan {
    /** Loudness in LUFS and the highest sample, or null for silence and when [goOn] said no. The track is closed in any case. */
    fun measure(open: OpenTrack, goOn: () -> Boolean): Pair<Float, Float>? {
        val meter = Native.meterOpen(open.take())
        try {
            while (Native.meterStep(meter)) if (!goOn()) return null
            val out = FloatArray(2)
            return if (Native.meterResult(meter, out)) out[0] to out[1] else null
        } finally {
            Native.meterClose(meter)
        }
    }
}
