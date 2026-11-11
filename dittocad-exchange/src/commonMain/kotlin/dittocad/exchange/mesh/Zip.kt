package dittocad.exchange.mesh

/**
 * ZIP archives (PKWARE APPNOTE) of stored entries: each file as it is, uncompressed, with its CRC-32, then the central
 * directory. Enough for a 3MF package, which any reader of the format opens; nothing to load on any platform.
 */
internal object Zip {
    /** The archive of [entries], each a path and its bytes, in order. */
    fun stored(entries: List<Pair<String, ByteArray>>): ByteArray {
        val names = entries.map { it.first.encodeToByteArray() }
        val locals = entries.indices.map { LOCAL + names[it].size + entries[it].second.size }
        val central = entries.indices.sumOf { CENTRAL + names[it].size }
        val out = ByteWriter(locals.sum() + central + END)
        val offsets = locals.runningFold(0) { sum, size -> sum + size }
        val crcs = entries.map { crc32(it.second) }
        entries.forEachIndexed { i, (_, data) ->
            out.int(LOCAL_SIGNATURE)
            header(out, names[i], crcs[i], data.size)
            out.put(names[i])
            out.put(data)
        }
        entries.forEachIndexed { i, (_, data) ->
            out.int(CENTRAL_SIGNATURE)
            out.short(VERSION)
            header(out, names[i], crcs[i], data.size)
            out.short(0) // comment length
            out.short(0) // disk number
            out.short(0) // internal attributes
            out.int(0) // external attributes
            out.int(offsets[i])
            out.put(names[i])
        }
        out.int(END_SIGNATURE)
        out.short(0) // this disk
        out.short(0) // the central directory's disk
        out.short(entries.size)
        out.short(entries.size)
        out.int(central)
        out.int(offsets.last())
        out.short(0) // comment length
        return out.bytes
    }

    /** What the local and central headers share: version needed, flags, stored, no date, the CRC and the sizes, name, no extra. */
    private fun header(out: ByteWriter, name: ByteArray, crc: Int, size: Int) {
        out.short(VERSION)
        out.short(UTF8_NAMES)
        out.short(0) // stored
        out.short(0) // time
        out.short(DOS_EPOCH_DATE)
        out.int(crc)
        out.int(size)
        out.int(size)
        out.short(name.size)
        out.short(0) // extra length
    }

    /** CRC-32 (ISO 3309, as zip uses it) of [data]. */
    fun crc32(data: ByteArray): Int {
        var crc = -1
        for (byte in data) crc = TABLE[(crc xor byte.toInt()) and BYTE] xor (crc ushr Byte.SIZE_BITS)
        return crc.inv()
    }

    private val TABLE = IntArray(TABLE_SIZE) { n ->
        (0 until Byte.SIZE_BITS).fold(n) { c, _ -> if (c and 1 != 0) POLYNOMIAL xor (c ushr 1) else c ushr 1 }
    }

    private const val LOCAL_SIGNATURE = 0x04034b50
    private const val CENTRAL_SIGNATURE = 0x02014b50
    private const val END_SIGNATURE = 0x06054b50
    private const val VERSION = 20
    private const val UTF8_NAMES = 0x0800

    /** 1 January 1980, the first day a zip date can say. */
    private const val DOS_EPOCH_DATE = 0x21
    private const val LOCAL = 30
    private const val CENTRAL = 46
    private const val END = 22
    private const val POLYNOMIAL = 0xEDB88320.toInt()
    private const val TABLE_SIZE = 256
    private const val BYTE = 0xFF
}
