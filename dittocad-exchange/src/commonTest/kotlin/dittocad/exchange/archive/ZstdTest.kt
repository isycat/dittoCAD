package dittocad.exchange.archive

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

/** Zstandard frames built by hand from RFC 8878: raw, run-length and compressed blocks, one frame after another. */
class ZstdTest {
    private fun frame(vararg blocks: ByteArray): ByteArray =
        byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0x00, 0x58) + blocks.fold(ByteArray(0)) { all, b -> all + b }

    /** A block's header: [size], its [type], and whether it is the [last]. */
    private fun header(size: Int, type: Int, last: Boolean): ByteArray {
        val value = (size shl 3) or (type shl 1) or (if (last) 1 else 0)
        return byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte())
    }

    @Test
    fun rawAndRunLengthBlocks() {
        val raw = "solid".encodeToByteArray()
        val bytes = frame(header(raw.size, 0, false) + raw, header(4, 1, true) + byteArrayOf('!'.code.toByte()))
        assertContentEquals("solid!!!!".encodeToByteArray(), Zstd.of(bytes))
    }

    @Test
    fun aCompressedBlockOfRawLiteralsAndNoSequences() {
        val text = "faces".encodeToByteArray()
        // Literals: raw, size in the 5 bits above the type and format; then zero sequences.
        val content = byteArrayOf((text.size shl 3).toByte()) + text + byteArrayOf(0)
        assertContentEquals(text, Zstd.of(frame(header(content.size, 2, true) + content)))
    }

    @Test
    fun aCompressedBlockOfRunLengthLiterals() {
        val content = byteArrayOf(((7 shl 3) or 1).toByte(), 'x'.code.toByte(), 0)
        assertContentEquals("xxxxxxx".encodeToByteArray(), Zstd.of(frame(header(content.size, 2, true) + content)))
    }

    @Test
    fun framesFollowOneAnother() {
        val one = frame(header(1, 1, true) + byteArrayOf('a'.code.toByte()))
        val skippable = byteArrayOf(0x50, 0x2A, 0x4D, 0x18, 2, 0, 0, 0, 9, 9)
        assertContentEquals("aa".encodeToByteArray(), Zstd.of(one + skippable + one))
    }

    @Test
    fun whatIsNotZstandardIsRefused() {
        assertFailsWith<ArchiveException> { Zstd.of("PK".encodeToByteArray() + ByteArray(8)) }
    }
}
