// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.engine

import java.nio.ByteBuffer

/** The functions of jni.cpp. Strings travel as UTF-8 bytes. */
internal object Native {
    init {
        System.loadLibrary("faceplate")
    }

    external fun create(rate: Int, raw: Boolean): Long
    external fun destroy(engine: Long)
    external fun open(fd: Int, name: ByteArray, startMs: Long, endMs: Long, keepDsd: Boolean, info: LongArray): Long
    external fun close(decoder: Long)
    external fun play(engine: Long, decoder: Long, serial: Long, gain: Float, startMs: Long)
    external fun setNext(engine: Long, after: Long, decoder: Long, serial: Long, gain: Float, fadeMs: Int)
    external fun seek(engine: Long, ms: Long)
    external fun stop(engine: Long)
    external fun decodingSerial(engine: Long): Long
    external fun render(engine: Long, buffer: ByteBuffer, frames: Int): Int
    external fun nextMark(engine: Long, out: LongArray): Boolean
    external fun setEqualizer(engine: Long, mode: Int, gains: FloatArray, preamp: Float, curve: FloatArray?)
    external fun curveOf(gains: FloatArray): FloatArray
    external fun setDirect(engine: Long, on: Boolean)
    external fun setGain(engine: Long, serial: Long, gain: Float)
    external fun setVolume(engine: Long, volume: Float, balance: Float)
    external fun spectrum(engine: Long, outFrame: Long, out: FloatArray, scope: Boolean)
    external fun readMetadata(fd: Int, name: ByteArray, numbers: LongArray): Array<ByteArray>?
    external fun readCover(fd: Int, name: ByteArray): ByteArray?
    external fun writeTags(fd: Int, name: ByteArray, pairs: Array<ByteArray>, cover: ByteArray?, mime: ByteArray): Boolean

    external fun meterOpen(decoder: Long): Long
    external fun meterStep(meter: Long): Boolean
    external fun meterResult(meter: Long, out: FloatArray): Boolean
    external fun meterClose(meter: Long)

    external fun usbOpen(fd: Int): Long
    external fun usbClose(dac: Long)
    external fun usbProblem(): ByteArray
    external fun usbDescribe(dac: Long): ByteArray
    external fun usbSupports(dac: Long, rate: Int, kind: Int): Boolean
    external fun usbBits(dac: Long): Int
    external fun usbHasVolume(dac: Long): Boolean
    external fun usbSetVolume(dac: Long, volume: Float)
    external fun usbStart(dac: Long, rate: Int, kind: Int): Boolean
    external fun usbWrite(dac: Long, buffer: ByteBuffer, from: Int, frames: Int, waitMs: Int): Int
    external fun usbSetPaused(dac: Long, paused: Boolean)
    external fun usbFlush(dac: Long)
    external fun usbHeard(dac: Long): Long
}
