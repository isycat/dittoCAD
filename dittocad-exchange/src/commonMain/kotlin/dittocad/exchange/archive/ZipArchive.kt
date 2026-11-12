package dittocad.exchange.archive

import dittocad.exchange.mesh.Zip

/**
 * A ZIP archive (PKWARE APPNOTE) read: its entries by the central directory, each stored, deflated (method 8) or
 * zstandard-compressed (method 93, as .f3d files are written), and checked against its CRC-32 as it is read.
 */
class ZipArchive(private val data: ByteArray) {
    /** One file in the archive: its [name], how it is compressed, its sizes and its checksum. */
    class Entry internal constructor(
        val name: String,
        internal val method: Int,
        internal val crc: Int,
        val compressedSize: Int,
        val size: Int,
        internal val local: Int,
    )

    /** Every entry, folders too, in the central directory's order. */
    val entries: List<Entry> = directory()

    /** The entry named [name], if there is one. */
    operator fun get(name: String): Entry? = entries.firstOrNull { it.name == name }

    /** The bytes of [entry], decompressed and checked. */
    fun read(entry: Entry): ByteArray {
        ensure(int(entry.local) == LOCAL) { "${entry.name}: its local header is missing" }
        val start = entry.local + LOCAL_HEADER + short(entry.local + LOCAL_NAME_LENGTH) + short(entry.local + LOCAL_EXTRA_LENGTH)
        ensure(start + entry.compressedSize <= data.size) { "${entry.name}: the archive ends early" }
        val stored = data.copyOfRange(start, start + entry.compressedSize)
        val bytes = when (entry.method) {
            STORED -> stored
            DEFLATED -> Inflate.of(stored, entry.size)
            ZSTANDARD -> Zstd.of(stored, entry.size)
            else -> fail("${entry.name}: compressed by a method that is not read (${entry.method})")
        }
        ensure(bytes.size == entry.size && Zip.crc32(bytes) == entry.crc) {
            "${entry.name}: it does not decompress to what the archive recorded"
        }
        return bytes
    }

    private fun directory(): List<Entry> {
        val end = (data.size - END_RECORD downTo maxOf(0, data.size - END_RECORD - MAX_COMMENT)).firstOrNull { int(it) == END }
            ?: fail("not a ZIP archive: its directory's end is missing")
        var at = int(end + END_DIRECTORY_OFFSET)
        return List(short(end + END_ENTRIES)) {
            ensure(int(at) == CENTRAL) { "the archive's directory is corrupt" }
            val nameLength = short(at + NAME_LENGTH)
            val entry = Entry(
                name = data.decodeToString(at + CENTRAL_HEADER, at + CENTRAL_HEADER + nameLength),
                method = short(at + METHOD),
                crc = int(at + CRC),
                compressedSize = int(at + COMPRESSED_SIZE),
                size = int(at + SIZE),
                local = int(at + LOCAL_OFFSET),
            )
            ensure(entry.size >= 0 && entry.compressedSize >= 0 && entry.local >= 0) {
                "${entry.name}: an entry of 2 GB or more is not read"
            }
            at += CENTRAL_HEADER + nameLength + short(at + EXTRA_LENGTH) + short(at + COMMENT_LENGTH)
            entry
        }
    }

    private fun short(at: Int): Int = Zstd.le(data, at, Short.SIZE_BYTES).toInt()

    private fun int(at: Int): Int = Zstd.le(data, at, Int.SIZE_BYTES).toInt()

    private companion object {
        const val LOCAL = 0x04034b50
        const val CENTRAL = 0x02014b50
        const val END = 0x06054b50
        const val LOCAL_HEADER = 30
        const val LOCAL_NAME_LENGTH = 26
        const val LOCAL_EXTRA_LENGTH = 28
        const val CENTRAL_HEADER = 46
        const val METHOD = 10
        const val CRC = 16
        const val COMPRESSED_SIZE = 20
        const val SIZE = 24
        const val NAME_LENGTH = 28
        const val EXTRA_LENGTH = 30
        const val COMMENT_LENGTH = 32
        const val LOCAL_OFFSET = 42
        const val END_RECORD = 22
        const val END_ENTRIES = 10
        const val END_DIRECTORY_OFFSET = 16
        const val MAX_COMMENT = 0xFFFF
        const val STORED = 0
        const val DEFLATED = 8
        const val ZSTANDARD = 93
    }
}
