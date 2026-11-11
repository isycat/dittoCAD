package dittocad.exchange.mesh

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Volumes meshed for printing: closed meshes, as close to the exact volume as their tolerance allows, in files that read back. */
class MeshExportTest {
    private val chord = 0.01

    private val plate = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate", Frame.WORLD).orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val block = Solids.box(Vec3(70.0, 40.0, 20.0), "block", Frame.WORLD).orThrow()

    @Test
    fun aMeshIsClosedEveryEdgeSharedByTwoTrianglesRunOppositeWays() {
        val mesh = SolidMesh.of(MeshSolid("plate", plate), chord)
        val directed = (mesh.triangles.indices step 3).flatMap { t ->
            (0..2).map { mesh.triangles[t + it] to mesh.triangles[t + (it + 1) % 3] }
        }
        assertEquals(directed.size, directed.toSet().size, "no edge is run the same way twice")
        assertTrue(directed.all { (a, b) -> (b to a) in directed.toSet() }, "every edge is run back by its neighbour")
    }

    @Test
    fun aMeshEnclosesTheVolumeWithinItsTolerance() {
        val exact = MassProperties.of(plate)
        val mesh = SolidMesh.of(MeshSolid("plate", plate), chord)
        // A chord within [chord] of the surface moves the boundary by at most that, so the volume by at most area · chord.
        assertTrue(abs(mesh.volume - exact.volume) <= exact.area * chord, "${mesh.volume} mm³ against ${exact.volume} mm³")
        assertTrue(mesh.volume > 0.0, "triangles wind about the outward normal")
    }

    @Test
    fun anStlReadsBackAsItsTriangles() {
        val mesh = SolidMesh.of(MeshSolid("block", block), chord)
        val bytes = StlExport.write("block", listOf(mesh), chord)
        val header = bytes.copyOf(80).decodeToString().trimEnd('\u0000')
        assertTrue(header.startsWith("dittoCAD block: millimetres, within 0.01 mm"), header)
        val count = int(bytes, 80)
        assertEquals(mesh.triangles.size / 3, count)
        assertEquals(84 + count * 50, bytes.size)
        val volume = (0 until count).sumOf { t ->
            val (a, b, c) = (1..3).map { corner -> (0..2).map { float(bytes, 84 + t * 50 + corner * 12 + it * 4) } }
            (a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])) / 6
        }
        // A block's corners are exact in 32-bit floats; the sum is a double's.
        assertTrue(abs(volume - MassProperties.of(block).volume) <= 1e-12 * volume, "$volume mm³")
    }

    @Test
    fun crc32IsTheStandardOne() {
        assertEquals(0xCBF43926.toInt(), Zip.crc32("123456789".encodeToByteArray()))
    }

    @Test
    fun a3mfIsAZipOfTheModelInMillimetres() {
        val meshes = listOf(SolidMesh.of(MeshSolid("plate", plate), chord), SolidMesh.of(MeshSolid("block", block), chord))
        val entries = unzipped(ThreeMfExport.write("kit", meshes, chord, "2026-11-10T00:00:00Z"))
        assertEquals(listOf("[Content_Types].xml", "_rels/.rels", "3D/3dmodel.model"), entries.keys.toList())
        val model = entries.getValue("3D/3dmodel.model").decodeToString()
        assertTrue("""unit="millimeter"""" in model)
        assertTrue("Meshed within 0.01 mm of the exact surfaces" in model)
        assertEquals(2, Regex("<object ").findAll(model).count())
        assertEquals(meshes.sumOf { it.points.size }, Regex("<vertex ").findAll(model).count())
        assertEquals(meshes.sumOf { it.triangles.size / 3 }, Regex("<triangle ").findAll(model).count())
    }

    /** The entries of a stored zip, read by their local headers, each checked against its CRC. */
    private fun unzipped(zip: ByteArray): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var at = 0
        while (int(zip, at) == 0x04034b50) {
            val crc = int(zip, at + 14)
            val size = int(zip, at + 18)
            val nameLength = short(zip, at + 26)
            val extra = short(zip, at + 28)
            val name = zip.copyOfRange(at + 30, at + 30 + nameLength).decodeToString()
            val data = zip.copyOfRange(at + 30 + nameLength + extra, at + 30 + nameLength + extra + size)
            assertEquals(crc, Zip.crc32(data), "$name's CRC")
            entries[name] = data
            at += 30 + nameLength + extra + size
        }
        return entries
    }

    private fun int(bytes: ByteArray, at: Int) = (0..3).fold(0) { sum, k -> sum or ((bytes[at + k].toInt() and 0xFF) shl (8 * k)) }

    private fun short(bytes: ByteArray, at: Int) = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun float(bytes: ByteArray, at: Int) = Float.fromBits(int(bytes, at)).toDouble()
}
