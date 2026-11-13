package dittocad.desktop

import dittocad.ui.MotionConnecting
import dittocad.ui.MotionInput
import dittocad.viewport.MotionLayout
import org.hid4java.HidDevice
import org.hid4java.HidManager
import org.hid4java.HidServices
import org.hid4java.HidServicesSpecification
import kotlin.concurrent.thread

/**
 * Reads six-axis controllers over HID, through hidapi, on a daemon thread of its own: never the window's or the
 * renderer's. It opens the first multi-axis controller attached, looks for one every couple of seconds while none is
 * open, and goes back to looking when the one open is unplugged. Each report only overwrites [MotionInput]'s latest
 * motion. The device's own report descriptor says where its axes are; where none can be read, 3Dconnexion's layout.
 */
internal object HidMotion {
    /** A [MotionInput] fed by a reading thread started now. */
    fun started(): MotionInput = MotionInput(MotionConnecting.Automatic).also { input ->
        thread(isDaemon = true, name = "3D mouse") { read(input) }
    }

    private fun read(input: MotionInput) {
        val services = HidManager.getHidServices(HidServicesSpecification().apply { isAutoStart = false })
        while (true) {
            val device = multiAxis(services)?.takeIf { it.open() }
            if (device == null) {
                Thread.sleep(RESCAN_MILLIS)
                continue
            }
            readFrom(device, input)
        }
    }

    private fun multiAxis(services: HidServices): HidDevice? = services.attachedHidDevices.firstOrNull {
        it.usagePage and USAGE_MASK == MotionLayout.GENERIC_DESKTOP && it.usage and USAGE_MASK == MotionLayout.MULTI_AXIS_CONTROLLER
    }

    // Until the device goes: a read that fails is a device unplugged.
    private fun readFrom(device: HidDevice, input: MotionInput) {
        val descriptor = ByteArray(DESCRIPTOR_BYTES).let { it.copyOf(device.getReportDescriptor(it).coerceAtLeast(0)) }
        val layout = MotionLayout.parse(descriptor) ?: MotionLayout.THREE_D_CONNEXION
        input.connected(device.product?.takeIf { it.isNotBlank() } ?: device.manufacturer ?: DEVICE)
        val report = ByteArray(REPORT_BYTES)
        try {
            while (true) {
                val read = device.read(report, READ_TIMEOUT_MILLIS)
                if (read < 0) break
                if (read > 0) input.report(layout.decode(report.copyOf(read), input.motion()))
            }
        } finally {
            device.close()
            input.connected(null)
        }
    }

    // hidapi's usages are 16 bits; hid4java widens them with their sign.
    private const val USAGE_MASK = 0xffff
    private const val RESCAN_MILLIS = 2000L
    private const val READ_TIMEOUT_MILLIS = 500
    private const val DESCRIPTOR_BYTES = 4096
    private const val REPORT_BYTES = 64
    private const val DEVICE = "3D mouse"
}
