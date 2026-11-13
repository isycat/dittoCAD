package dittocad.viewport

/** Where one axis sits in a HID input report: the report's id (0 where reports carry none), its bits and its range. */
data class AxisField(
    val axis: MotionAxis,
    val reportId: Int,
    val bitOffset: Int,
    val bitSize: Int,
    val logicalMin: Int,
    val logicalMax: Int,
) {
    /** The axis's value in [data], a report without its id byte, from -1 to 1; null where [data] is too short to hold it. */
    fun valueIn(data: ByteArray): Double? {
        if (bitOffset + bitSize > data.size * Byte.SIZE_BITS) return null
        val raw = (0 until bitSize).fold(0L) { bits, i ->
            val at = bitOffset + i
            bits or ((data[at / Byte.SIZE_BITS].toLong() shr (at % Byte.SIZE_BITS) and 1L) shl i)
        }
        // A range below zero makes the field signed, in two's complement over its bits.
        val value = if (logicalMin < 0 && raw and (1L shl (bitSize - 1)) != 0L) raw - (1L shl bitSize) else raw
        return normalised(value.toDouble())
    }

    private fun normalised(value: Double): Double = when {
        logicalMin < 0 && logicalMax > 0 -> value / if (value >= 0) logicalMax.toDouble() else -logicalMin.toDouble()
        logicalMax > logicalMin -> 2 * (value - logicalMin) / (logicalMax - logicalMin) - 1
        else -> 0.0
    }.coerceIn(-1.0, 1.0)
}

/**
 * A main input item of a multi-axis controller's report, as a report descriptor or the browser's WebHID describes it:
 * [count] fields of [size] bits each from [bitOffset] in report [reportId], named in turn by [usages] (32-bit, the usage
 * page in the high half; the last names those left over), and whether they carry values rather than constant padding
 * or an array of indices.
 */
data class InputItem(
    val reportId: Int,
    val bitOffset: Int,
    val size: Int,
    val count: Int,
    val logicalMin: Int,
    val logicalMax: Int,
    val usages: List<Int>,
    val variable: Boolean,
) {
    /** The axes among the fields. */
    val axes: List<AxisField> get() = if (!variable || usages.isEmpty()) {
        emptyList()
    } else {
        (0 until count).mapNotNull { i ->
            MotionAxis.entries.getOrNull(usages.getOrElse(i) { usages.last() } - FIRST_AXIS)
                ?.let { AxisField(it, reportId, bitOffset + i * size, size, logicalMin, logicalMax) }
        }
    }

    private companion object {
        // Generic Desktop's X; Y, Z, Rx, Ry and Rz follow it.
        const val FIRST_AXIS = (MotionLayout.GENERIC_DESKTOP shl 16) or 0x30
    }
}

/**
 * Where a six-axis controller puts its axes in its input reports, and whether those reports start with an id byte.
 * Translation and rotation often come in reports of their own; a report updates only the axes it carries.
 */
data class MotionLayout(val fields: List<AxisField>, val numbered: Boolean) {
    /** [previous] with the axes report [reportId] carries read from [data], the report without its id byte. */
    fun decode(reportId: Int, data: ByteArray, previous: SixAxis): SixAxis =
        fields.filter { it.reportId == reportId }.fold(previous) { motion, field ->
            field.valueIn(data)?.let { motion.with(field.axis, it) } ?: motion
        }

    /** As [decode], for a report as it is read from a device: its id byte first where reports are numbered. */
    fun decode(report: ByteArray, previous: SixAxis): SixAxis = when {
        !numbered -> decode(0, report, previous)
        report.isEmpty() -> previous
        else -> decode(report[0].toInt() and BYTE, report.copyOfRange(1, report.size), previous)
    }

    companion object {
        /**
         * The layout 3Dconnexion's devices use, for where no report descriptor can be read: report 1 holds x, y and z,
         * and on newer devices the three rotations after them, report 2 the rotations, each a little-endian 16-bit
         * signed value of about +-350 at full push.
         */
        val THREE_D_CONNEXION = MotionLayout(
            MotionAxis.entries.mapIndexed { i, axis -> AxisField(axis, 1, i * WORD, WORD, -FULL_SCALE, FULL_SCALE) } +
                listOf(MotionAxis.RX, MotionAxis.RY, MotionAxis.RZ).mapIndexed { i, axis ->
                    AxisField(axis, 2, i * WORD, WORD, -FULL_SCALE, FULL_SCALE)
                },
            numbered = true,
        )

        /** 3Dconnexion's USB vendor ids: Logitech's, which its older devices carry, and its own. */
        val THREE_D_CONNEXION_VENDORS = setOf(0x046d, 0x256f)

        /** The HID usage page and usage of a multi-axis controller: Generic Desktop's 0x08. */
        const val GENERIC_DESKTOP = 0x01
        const val MULTI_AXIS_CONTROLLER = 0x08

        /** The axes of a multi-axis controller [descriptor] describes, or null where it describes none. */
        fun parse(descriptor: ByteArray): MotionLayout? = DescriptorParser(descriptor).layout()

        /** The axes [items], a multi-axis controller's, carry, or null where they carry none. */
        fun of(items: List<InputItem>, numbered: Boolean): MotionLayout? =
            items.flatMap { it.axes }.takeIf { it.isNotEmpty() }?.let { MotionLayout(it, numbered) }

        private const val WORD = 16
        private const val FULL_SCALE = 350
        private const val BYTE = 0xff
    }
}

/** Reads a HID report descriptor's short items, as the HID 1.11 specification lays them out, for the axes it describes. */
private class DescriptorParser(private val bytes: ByteArray) {
    private data class Globals(
        val usagePage: Int = 0,
        val logicalMin: Int = 0,
        val logicalMax: Int = 0,
        val reportSize: Int = 0,
        val reportCount: Int = 0,
        val reportId: Int = 0,
    )

    private var globals = Globals()
    private val pushed = ArrayDeque<Globals>()
    private val usages = mutableListOf<Int>()
    private var usageMin: Int? = null
    private var usageMax: Int? = null
    private val collections = ArrayDeque<Int>()
    private val offsets = HashMap<Int, Int>()
    private val items = mutableListOf<InputItem>()
    private var numbered = false

    fun layout(): MotionLayout? {
        var at = 0
        while (at < bytes.size) {
            val prefix = bytes[at].toInt() and BYTE
            if (prefix == LONG_ITEM) {
                at += LONG_HEAD + (bytes.getOrNull(at + 1)?.toInt()?.and(BYTE) ?: 0)
                continue
            }
            val size = SIZES[prefix and TWO_BITS]
            if (at + 1 + size > bytes.size) break
            item((prefix shr 2) and TWO_BITS, prefix shr TAG_SHIFT, at + 1, size)
            at += 1 + size
        }
        return MotionLayout.of(items, numbered)
    }

    private fun unsigned(from: Int, size: Int): Int =
        (0 until size).fold(0) { value, i -> value or ((bytes[from + i].toInt() and BYTE) shl (i * Byte.SIZE_BITS)) }

    private fun signed(from: Int, size: Int): Int {
        val value = unsigned(from, size)
        val bits = size * Byte.SIZE_BITS
        return if (size in 1..3 && value and (1 shl (bits - 1)) != 0) value - (1 shl bits) else value
    }

    private fun item(type: Int, tag: Int, from: Int, size: Int) {
        val data = unsigned(from, size)
        when (type) {
            MAIN -> main(tag, data)
            GLOBAL -> global(tag, data, signed(from, size))
            LOCAL -> local(tag, if (size == EXTENDED_USAGE) data else (globals.usagePage shl USAGE_BITS) or data)
        }
    }

    private fun main(tag: Int, data: Int) {
        when (tag) {
            INPUT -> input(data)
            COLLECTION -> collections.addLast(usages.firstOrNull() ?: 0)
            END_COLLECTION -> collections.removeLastOrNull()
        }
        usages.clear()
        usageMin = null
        usageMax = null
    }

    private fun global(tag: Int, data: Int, signed: Int) {
        globals = when (tag) {
            USAGE_PAGE -> globals.copy(usagePage = data)
            LOGICAL_MIN -> globals.copy(logicalMin = signed)
            LOGICAL_MAX -> globals.copy(logicalMax = signed)
            REPORT_SIZE -> globals.copy(reportSize = data)
            REPORT_ID -> globals.copy(reportId = data).also { numbered = true }
            REPORT_COUNT -> globals.copy(reportCount = data)
            PUSH -> globals.also { pushed.addLast(it) }
            POP -> pushed.removeLastOrNull() ?: globals
            else -> globals
        }
    }

    private fun local(tag: Int, usage: Int) {
        when (tag) {
            USAGE -> usages += usage
            USAGE_MIN -> usageMin = usage
            USAGE_MAX -> usageMax = usage
        }
    }

    private fun input(flags: Int) {
        val g = globals
        val start = offsets[g.reportId] ?: 0
        offsets[g.reportId] = start + g.reportSize * g.reportCount
        if (MULTI_AXIS !in collections) return
        val ranged = usageMin?.let { low -> usageMax?.let { high -> (low..high).toList() } }.orEmpty()
        val variable = flags and CONSTANT == 0 && flags and VARIABLE != 0
        val named = usages.toList().ifEmpty { ranged }
        items += InputItem(g.reportId, start, g.reportSize, g.reportCount, g.logicalMin, g.logicalMax, named, variable)
    }

    private companion object {
        const val BYTE = 0xff
        const val LONG_ITEM = 0xfe
        val SIZES = intArrayOf(0, 1, 2, 4)
        const val TWO_BITS = 3
        const val TAG_SHIFT = 4

        // A long item's prefix, data size and tag before its data.
        const val LONG_HEAD = 3

        // A usage of four bytes names its page in its high half.
        const val EXTENDED_USAGE = 4
        const val USAGE_BITS = 16
        const val MAIN = 0
        const val GLOBAL = 1
        const val LOCAL = 2
        const val INPUT = 0x8
        const val COLLECTION = 0xa
        const val END_COLLECTION = 0xc
        const val USAGE_PAGE = 0x0
        const val LOGICAL_MIN = 0x1
        const val LOGICAL_MAX = 0x2
        const val REPORT_SIZE = 0x7
        const val REPORT_ID = 0x8
        const val REPORT_COUNT = 0x9
        const val PUSH = 0xa
        const val POP = 0xb
        const val USAGE = 0x0
        const val USAGE_MIN = 0x1
        const val USAGE_MAX = 0x2
        const val CONSTANT = 1
        const val VARIABLE = 2
        const val MULTI_AXIS = (MotionLayout.GENERIC_DESKTOP shl USAGE_BITS) or MotionLayout.MULTI_AXIS_CONTROLLER
    }
}
