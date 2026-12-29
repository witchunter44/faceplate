// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import java.nio.ByteBuffer

/** Where finished audio goes. Used on the audio thread only. Frames are frames of the engine. */
internal interface Sink {
    /** Takes [frames] frames from the start of [buffer], waiting for room. False when the output has gone away. */
    fun write(buffer: ByteBuffer, frames: Int): Boolean
    fun start()
    fun pause()

    /** Throws away what was not heard yet and starts counting from zero. */
    fun flush()

    /** Nothing more will be written for now: play the rest. */
    fun finish()

    /** Frames heard since the last flush, out of [written]. */
    fun heard(written: Long): Long
    fun ended(written: Long): Boolean
    fun setVolume(volume: Float)
    fun release()
}

/** Android's own output. */
internal class TrackSink(private val rate: Int, private var volume: Float) : Sink {
    private var track = create()
    private var flushed = true
    private var headHigh = 0L
    private var headLast = 0L
    private var finishing = false
    private val timestamp = AudioTimestamp()

    override fun write(buffer: ByteBuffer, frames: Int): Boolean {
        buffer.position(0).limit(frames * 8)
        while (buffer.hasRemaining()) {
            val n = track.write(buffer, buffer.remaining(), AudioTrack.WRITE_BLOCKING)
            if (n == AudioTrack.ERROR_DEAD_OBJECT) return false // the audio server restarted or the output went away
            if (n < 0) buffer.position(buffer.limit())
        }
        flushed = false
        return true
    }

    override fun start() {
        finishing = false
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
    }

    override fun pause() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
    }

    override fun flush() {
        if (!flushed) {
            if (track.playState == AudioTrack.PLAYSTATE_STOPPED) {
                // a stopped track may keep its counters; a new one is cheap and certain
                track.release()
                track = create()
            } else {
                track.pause()
                track.flush()
            }
        }
        flushed = true
        finishing = false
        headHigh = 0
        headLast = 0
    }

    override fun finish() {
        if (!finishing) track.stop() // in streaming mode the rest is still played
        finishing = true
    }

    private fun head(written: Long): Long {
        val h = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (h < headLast) headHigh += if (headLast - h > 0x80000000L) 0x100000000L else 0
        headLast = h
        return minOf(written, headHigh + h)
    }

    override fun heard(written: Long): Long {
        val head = head(written)
        if (!finishing && track.playState == AudioTrack.PLAYSTATE_PLAYING && track.getTimestamp(timestamp) && timestamp.framePosition > 0) {
            val estimate = timestamp.framePosition + (System.nanoTime() - timestamp.nanoTime) * rate / 1_000_000_000
            // right after a flush the timestamp can still speak of the audio before it
            if (estimate in head - rate..written) return estimate
        }
        return head
    }

    override fun ended(written: Long) = head(written) >= written

    override fun setVolume(volume: Float) {
        this.volume = volume
        track.setVolume(volume * volume)
    }

    override fun release() = track.release()

    private fun create(): AudioTrack {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(least * 2, rate / 4 * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.setVolume(volume * volume) }
    }
}

/** A DAC that belongs to nobody else while it plays. */
internal class DacSink(private val dac: Dac) : Sink {
    private val handle get() = dac.handle

    override fun write(buffer: ByteBuffer, frames: Int): Boolean {
        var done = 0
        while (done < frames) {
            val n = Native.usbWrite(handle, buffer, done, frames - done, 200)
            if (n < 0) return false
            done += n
        }
        return true
    }

    private var running = false
    private var sign: AudioTrack? = null

    override fun start() {
        if (!running) announce()
        running = true
        Native.usbSetPaused(handle, false)
    }

    override fun pause() {
        running = false
        Native.usbSetPaused(handle, true)
    }

    /**
     * Android gives the buttons of headsets and remote controls to the app that it heard last, and it hears nothing of
     * what goes to the DAC. A moment of silence through its own output tells it who is playing.
     */
    private fun announce() {
        sign?.release()
        sign = runCatching {
            val rate = 48000
            val silence = ShortArray(rate / 10)
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(silence.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
                .apply { write(silence, 0, silence.size); play() }
        }.getOrNull()
    }

    override fun flush() = Native.usbFlush(handle)
    override fun finish() = Unit
    override fun heard(written: Long) = minOf(written, Native.usbHeard(handle))
    override fun ended(written: Long) = Native.usbHeard(handle) >= written - 16 // turning PCM into DSD may leave a few frames over
    override fun setVolume(volume: Float) = Native.usbSetVolume(handle, volume)
    override fun release() { // the DAC stays open for the next track
        sign?.release()
        sign = null
    }
}
