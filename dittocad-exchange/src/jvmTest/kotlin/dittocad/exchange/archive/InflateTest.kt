package dittocad.exchange.archive

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Deflate as the JDK's zlib writes it, at every level and strategy, inflates to what was compressed. */
class InflateTest {
    private val samples: List<ByteArray> = listOf(
        ByteArray(0),
        "a".encodeToByteArray(),
        "the solid of a part, its faces, edges and vertices; ".repeat(400).encodeToByteArray(),
        Random(7).nextBytes(20_000),
        ByteArray(70_000) { (it / 300 % 7).toByte() },
        Random(9).let { r -> ByteArray(50_000) { "abcdefgh"[r.nextInt(if (it % 1000 < 500) 2 else 8)].code.toByte() } },
    )

    private fun deflated(data: ByteArray, level: Int, strategy: Int): ByteArray {
        val deflater = Deflater(level, true).apply {
            setStrategy(strategy)
            setInput(data)
            finish()
        }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        return out.toByteArray()
    }

    @Test
    fun everyLevelAndStrategyInflatesBack() {
        for (data in samples) {
            for (level in listOf(0, 1, 6, 9)) {
                for (strategy in listOf(Deflater.DEFAULT_STRATEGY, Deflater.FILTERED, Deflater.HUFFMAN_ONLY)) {
                    assertContentEquals(
                        data,
                        Inflate.of(deflated(data, level, strategy)),
                        "level $level, strategy $strategy, ${data.size} bytes",
                    )
                }
            }
        }
    }

    @Test
    fun aDeflatedArchiveReadsBackChecked() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            samples.forEachIndexed { i, data ->
                zip.putNextEntry(ZipEntry("folder[Active]/entry$i.dat"))
                zip.write(data)
                zip.closeEntry()
            }
        }
        val archive = ZipArchive(out.toByteArray())
        assertEquals(samples.indices.map { "folder[Active]/entry$it.dat" }, archive.entries.map { it.name })
        samples.forEachIndexed { i, data -> assertContentEquals(data, archive.read(archive.entries[i])) }
    }
}
