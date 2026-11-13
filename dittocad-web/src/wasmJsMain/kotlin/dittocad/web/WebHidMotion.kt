@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.web

import dittocad.ui.MotionConnecting
import dittocad.ui.MotionInput
import dittocad.viewport.InputItem
import dittocad.viewport.MotionLayout

/**
 * Six-axis controllers in the browser, through WebHID: the user picks one from Settings, as WebHID asks a user's
 * gesture for; one already granted is opened as the page loads and again when it is plugged back in. Each input report
 * only overwrites [MotionInput]'s latest motion. The layout comes from the collections WebHID parses from the device's
 * descriptor; where they name no axes, 3Dconnexion's layout. A browser without WebHID says so in Settings.
 */
internal object WebHidMotion {
    fun input(): MotionInput = if (!hasWebHid()) {
        MotionInput(MotionConnecting.Unavailable("This browser has no WebHID"))
    } else {
        MotionInput(MotionConnecting.OnRequest { input -> requestHid { open(it, input) } }).also { input ->
            grantedHid { open(it, input) }
            watchHid(
                onConnect = { if (opened == null) open(it, input) },
                onDisconnect = { gone -> if (opened?.let { same(it, gone) } == true) close(input) },
            )
        }
    }

    private var opened: JsAny? = null

    private fun open(device: JsAny, input: MotionInput) {
        // A device picked in place of another is used instead of it.
        opened?.takeIf { !same(it, device) }?.let(::closeHid)
        opened = device
        val layout = MotionLayout.of(itemsOf(hidItems(device)), numbered = true) ?: MotionLayout.THREE_D_CONNEXION
        openHid(device, onReport = { id, data -> input.report(layout.decode(id, bytesOf(data), input.motion())) }) {
            input.connected(hidName(device).ifBlank { DEVICE })
        }
    }

    private fun close(input: MotionInput) {
        opened = null
        input.connected(null)
    }

    // WebHID's items as hidItems lays them out flat: report id, bit offset, size, count, logical minimum and maximum,
    // flags (1 constant, 2 array), the number of usages, then the usages.
    private fun itemsOf(flat: JsArray<JsNumber>): List<InputItem> {
        val numbers = (0 until flat.length).map { flat[it]?.toInt() ?: 0 }
        return generateSequence(0) { at -> (at + ITEM_HEAD + numbers[at + USAGE_COUNT]).takeIf { it < numbers.size } }
            .takeWhile { it < numbers.size }
            .map { at ->
                val flags = numbers[at + FLAGS]
                InputItem(
                    reportId = numbers[at],
                    bitOffset = numbers[at + 1],
                    size = numbers[at + 2],
                    count = numbers[at + 3],
                    logicalMin = numbers[at + 4],
                    logicalMax = numbers[at + 5],
                    usages = numbers.subList(at + ITEM_HEAD, at + ITEM_HEAD + numbers[at + USAGE_COUNT]),
                    variable = flags and (CONSTANT or ARRAY) == 0,
                )
            }.toList()
    }

    private fun bytesOf(data: JsAny): ByteArray = ByteArray(byteLength(data)) { byteAt(data, it).toByte() }

    private const val FLAGS = 6
    private const val USAGE_COUNT = 7
    private const val ITEM_HEAD = 8
    private const val CONSTANT = 1
    private const val ARRAY = 2
    private const val DEVICE = "3D mouse"
}

@JsFun("() => navigator.hid != null")
private external fun hasWebHid(): Boolean

@JsFun(
    """(onDevice) => {
    navigator.hid.requestDevice({ filters: [{ usagePage: 1, usage: 8 }] })
        .then(devices => { if (devices.length > 0) onDevice(devices[0]); })
        .catch(error => console.error('WebHID: ' + error));
}""",
)
private external fun requestHid(onDevice: (JsAny) -> Unit)

@JsFun(
    """(onDevice) => {
    navigator.hid.getDevices()
        .then(devices => {
            const device = devices.find(d => d.collections.some(c => c.usagePage === 1 && c.usage === 8));
            if (device) onDevice(device);
        })
        .catch(error => console.error('WebHID: ' + error));
}""",
)
private external fun grantedHid(onDevice: (JsAny) -> Unit)

@JsFun(
    """(onConnect, onDisconnect) => {
    navigator.hid.addEventListener('connect', e => {
        if (e.device.collections.some(c => c.usagePage === 1 && c.usage === 8)) onConnect(e.device);
    });
    navigator.hid.addEventListener('disconnect', e => onDisconnect(e.device));
}""",
)
private external fun watchHid(onConnect: (JsAny) -> Unit, onDisconnect: (JsAny) -> Unit)

@JsFun(
    """(device, onReport, onOpen) => {
    device.oninputreport = e => onReport(e.reportId, e.data);
    (device.opened ? Promise.resolve() : device.open())
        .then(() => onOpen())
        .catch(error => console.error('WebHID: ' + error));
}""",
)
private external fun openHid(device: JsAny, onReport: (Int, JsAny) -> Unit, onOpen: () -> Unit)

// Each input item of the multi-axis controller's collections, the bit offsets counted along each report in the order
// WebHID lists its items.
@JsFun(
    """(device) => {
    const out = [];
    const offsets = new Map();
    const walk = (collections, inside) => collections.forEach(c => {
        const here = inside || (c.usagePage === 1 && c.usage === 8);
        (c.inputReports || []).forEach(r => r.items.forEach(item => {
            const offset = offsets.get(r.reportId) || 0;
            offsets.set(r.reportId, offset + item.reportSize * item.reportCount);
            if (!here) return;
            const usages = item.isRange
                ? Array.from({ length: item.usageMaximum - item.usageMinimum + 1 }, (_, k) => item.usageMinimum + k)
                : item.usages;
            out.push(r.reportId, offset, item.reportSize, item.reportCount, item.logicalMinimum, item.logicalMaximum,
                (item.isConstant ? 1 : 0) | (item.isArray ? 2 : 0), usages.length, ...usages);
        }));
        walk(c.children || [], here);
    });
    walk(device.collections, false);
    return out;
}""",
)
private external fun hidItems(device: JsAny): JsArray<JsNumber>

@JsFun("(device) => { device.oninputreport = null; device.close(); }")
private external fun closeHid(device: JsAny)

@JsFun("(device) => device.productName || ''")
private external fun hidName(device: JsAny): String

@JsFun("(one, other) => one === other")
private external fun same(one: JsAny, other: JsAny): Boolean

@JsFun("(data) => data.byteLength")
private external fun byteLength(data: JsAny): Int

@JsFun("(data, at) => data.getUint8(at)")
private external fun byteAt(data: JsAny, at: Int): Int
