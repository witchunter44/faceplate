// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.engine

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build

/** How DSD files leave for a DAC. */
enum class DsdMode { PCM, DOP, NATIVE }

/** What the user wants from a USB DAC. Without [usb] everything goes through Android's mixer. */
data class OutputConfig(
    val usb: Boolean = false,
    /** Leaves out the equalizer, the levelling and the limiter. */
    val direct: Boolean = true,
    /** Highest power of two the sample rate may be multiplied with: 0 none, 1 double, 2 four times, 9 as far as the DAC goes. */
    val upsample: Int = 0,
    val dsd: DsdMode = DsdMode.DOP,
    /** Turns everything that is not DSD into DSD: 64 or 128; 0 off. */
    val toDsd: Int = 0,
)

/** What is known about the DAC on the cable. */
data class DacInfo(val name: String, val details: String = "", val bits: Int = 0, val rates: List<Int> = emptyList(), val dsd: List<Int> = emptyList(), val nativeDsd: Boolean = false, val ownVolume: Boolean = false)

data class DacState(val device: DacInfo? = null, val allowed: Boolean = false, val problem: String? = null)

/** The form the engine has to deliver audio in, and what the output does with it. */
internal data class Shape(val engineRate: Int, val raw: Boolean, val usb: Boolean, val wireRate: Int, val kind: Int) {
    /** What the listener gets, in words. */
    val label: String
        get() = when {
            kind == PCM -> if (wireRate % 1000 == 0) "${wireRate / 1000} kHz" else "${wireRate / 1000.0} kHz"
            else -> "DSD${wireRate * 16 / 44100}"
        }

    companion object {
        const val PCM = 0
        const val DOP = 1
        const val NATIVE_DSD = 2
        const val MADE_DOP = 3
        const val MADE_NATIVE = 4
    }
}

/** An open DAC. Closing it hands the device back to Android. */
internal class Dac(private val connection: UsbDeviceConnection, val handle: Long, name: String) {
    private val able = (0..4).map { kind -> RATES.filter { Native.usbSupports(handle, it, kind) }.toSet() }
    val info = DacInfo(
        name, Native.usbDescribe(handle).decodeToString(), Native.usbBits(handle), able[Shape.PCM].toList(),
        (able[Shape.DOP] + able[Shape.NATIVE_DSD]).map { it * 16 / 44100 }.filter { it in listOf(64, 128, 256, 512) }.distinct().sorted(), able[Shape.NATIVE_DSD].isNotEmpty(), Native.usbHasVolume(handle),
    )

    fun close() {
        Native.usbClose(handle)
        connection.close()
    }

    private fun supports(rate: Int, kind: Int) = rate in able[kind]

    /** Null when DSD of this rate has to become PCM first. */
    fun shapeForDsd(rate: Int, config: OutputConfig): Shape? {
        val kinds = when (config.dsd) {
            DsdMode.PCM -> return null
            DsdMode.DOP -> listOf(Shape.DOP)
            DsdMode.NATIVE -> listOf(Shape.NATIVE_DSD, Shape.DOP)
        }
        return kinds.firstOrNull { supports(rate, it) }?.let { Shape(rate, true, true, rate, it) }
    }

    fun shapeForPcm(rate: Int, config: OutputConfig): Shape {
        if (config.toDsd > 0) for (times in listOf(config.toDsd, 64)) {
            val word = 44100 / 16 * times + 44100 % 16 * times / 16
            val kinds = if (config.dsd == DsdMode.NATIVE) listOf(Shape.MADE_NATIVE, Shape.MADE_DOP) else listOf(Shape.MADE_DOP)
            kinds.firstOrNull { supports(word, it) }?.let { return Shape(MODULATOR_RATE, false, true, word, it) }
        }
        return Shape(pcmRate(rate, able[Shape.PCM], config.upsample), false, true, 0, Shape.PCM).let { it.copy(wireRate = it.engineRate) }
    }

    companion object {
        const val MODULATOR_RATE = 352800
        private val RATES = listOf(32000, 44100, 48000, 64000, 88200, 96000, 128000, 176400, 192000, 352800, 384000, 705600, 768000, 1411200)

        /**
         * The rate to play a file of [rate] at: itself, or a power of two times itself when it may be raised or when the DAC does not know it.
         * Whole multiples keep the arithmetic simple and exact; only a DAC that knows none of them gets something else.
         */
        fun pcmRate(rate: Int, able: Set<Int>, upsample: Int): Int {
            val up = generateSequence(rate) { it * 2 }.takeWhile { it <= 768000 }.toList()
            val down = generateSequence(rate) { if (it % 2 == 0) it / 2 else null }.drop(1).takeWhile { it >= 32000 }.toList()
            val order = up.take(upsample + 1).reversed() + up.drop(upsample + 1) + down
            return order.firstOrNull { it in able } ?: able.filter { it >= rate }.minOrNull() ?: able.max()
        }
    }
}

/** Finds a DAC on the USB port and asks for the right to use it. Call it on the main thread; [open] works anywhere. */
class UsbOutput(private val context: Context, private val changed: (DacState) -> Unit) {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val action = "${context.packageName}.USB_PERMISSION"
    @Volatile var state = DacState()
        private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val before = state.device?.name
            refresh()
            if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED && before == null && state.device != null) onAttached()
        }
    }

    /** A DAC was plugged in while the app was running. */
    var onAttached: () -> Unit = {}

    init {
        val filter = IntentFilter(action).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (manager != null) {
            // the two system broadcasts arrive whether a receiver is exported or not
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, filter)
            refresh()
        }
    }

    private fun device(): UsbDevice? = runCatching {
        manager?.deviceList?.values?.firstOrNull { d ->
            (0 until d.interfaceCount).map { d.getInterface(it) }.any { i ->
                i.interfaceClass == UsbConstants.USB_CLASS_AUDIO && i.interfaceSubclass == 2 &&
                    (0 until i.endpointCount).any { e -> i.getEndpoint(e).let { it.direction == UsbConstants.USB_DIR_OUT && it.type == UsbConstants.USB_ENDPOINT_XFER_ISOC } }
            }
        }
    }.getOrNull()

    private fun nameOf(d: UsbDevice) = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").trim().ifEmpty { "USB DAC" }

    fun refresh() {
        val d = device()
        val name = d?.let(::nameOf)
        publish(if (d == null || name == null) DacState() else DacState(state.device?.takeIf { it.name == name } ?: DacInfo(name), manager?.hasPermission(d) == true, state.problem.takeIf { state.device?.name == name }))
    }

    private fun publish(next: DacState) {
        if (next == state) return
        state = next
        changed(next)
    }

    /** Shows the system's question whether Faceplate may use the device. The answer arrives through the change listener. */
    fun askPermission() {
        val d = device() ?: return
        if (manager?.hasPermission(d) == true) return refresh()
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        manager?.requestPermission(d, PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags))
    }

    /** Slow. Null when there is no DAC, no permission, or when it cannot be used; [state] says why. */
    internal fun open(): Dac? {
        val d = device() ?: return null
        val usb = manager ?: return null
        if (!usb.hasPermission(d)) return null
        val name = nameOf(d)
        val connection = runCatching { usb.openDevice(d) }.getOrNull()
        val handle = connection?.let { Native.usbOpen(it.fileDescriptor) } ?: 0L
        if (connection == null || handle == 0L) {
            connection?.close()
            publish(DacState(DacInfo(name), true, if (connection == null) "cannot open the device" else Native.usbProblem().decodeToString()))
            return null
        }
        return Dac(connection, handle, name).also { publish(DacState(it.info, true)) }
    }

    internal fun report(problem: String) = publish(state.copy(problem = problem))
}
