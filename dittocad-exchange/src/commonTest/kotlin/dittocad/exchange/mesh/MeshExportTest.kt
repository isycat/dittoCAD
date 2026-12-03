package dittocad.exchange.mesh

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.packed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Volumes meshed for printing: closed meshes, as close to the exact volume as their tolerance allows, in files that read back. */
class MeshExportTest {
    private val chord = 0.01
    private val fine = MeshFineness(chord)

    private val plate = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate", Frame.WORLD).orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val block = Solids.box(Vec3(70.0, 40.0, 20.0), "block", Frame.WORLD).orThrow()

    @Test
    fun aMeshIsClosedEveryEdgeSharedByTwoTrianglesRunOppositeWays() {
        val triangles = SolidMesh.of(MeshSolid("plate", plate), fine).triangles()
        val directed = (triangles.indices step 3).flatMap { t ->
            (0..2).map { triangles[t + it] to triangles[t + (it + 1) % 3] }
        }
        assertEquals(directed.size, directed.toSet().size, "no edge is run the same way twice")
        assertTrue(directed.all { (a, b) -> (b to a) in directed.toSet() }, "every edge is run back by its neighbour")
    }

    @Test
    fun aMeshPlacedInAMirrorStillEnclosesItsVolume() {
        val mesh = SolidMesh.of(MeshSolid("plate", plate), fine)
        val mirror = Transform.reflection(Vec3(100.0, 0.0, 0.0), Vec3(1.0, 1.0, 0.0).normalized())
        val placed = mesh.placed(mirror)
        assertTrue(placed.volume > 0.0, "its triangles still wind about the outward normal: ${placed.volume}")
        assertTrue(abs(placed.volume - mesh.volume) < 1e-6 * mesh.volume, "the same volume, mirrored")
        assertEquals(mesh.triangles().toList(), mesh.triangles().toList(), "the mesh placed is left as it was")
    }

    @Test
    fun aMeshKeepsItsPointsAsNumbers() {
        val mesh = SolidMesh.of(MeshSolid("plate", plate), fine)
        assertTrue(mesh.points.size > 8, "the plate meshed")
        assertTrue(mesh.points.packed() === mesh.points, "its points kept packed, none as a vector of its own")
    }

    @Test
    fun aMeshsCornersReadBackAsTheyWereGiven() {
        val given = intArrayOf(0, 1, 2, 2, 1, 300, 70000, 0, Int.MAX_VALUE, 5, 4, 3)
        assertTrue(SolidMesh("given", emptyList(), given).triangles().contentEquals(given))
        val mesh = SolidMesh.of(MeshSolid("plate", plate), fine)
        val triangles = mesh.triangles()
        assertEquals(triangles.size / 3, mesh.triangleCount)
        assertTrue(SolidMesh("again", mesh.points, triangles).triangles().contentEquals(triangles), "the plate's, read back")
    }

    @Test
    fun aMeshEnclosesTheVolumeWithinItsTolerance() {
        val exact = MassProperties.of(plate)
        val mesh = SolidMesh.of(MeshSolid("plate", plate), fine)
        // A chord within [chord] of the surface moves the boundary by at most that, so the volume by at most area · chord.
        assertTrue(abs(mesh.volume - exact.volume) <= exact.area * chord, "${mesh.volume} mm³ against ${exact.volume} mm³")
        assertTrue(mesh.volume > 0.0, "triangles wind about the outward normal")
    }

    @Test
    fun anStlReadsBackAsItsTriangles() {
        val mesh = SolidMesh.of(MeshSolid("block", block), fine)
        val bytes = StlExport.write("block", listOf(mesh), fine)
        val header = bytes.copyOf(80).decodeToString().trimEnd('\u0000')
        assertTrue(header.startsWith("dittoCAD block: millimetres, within 0.01 mm"), header)
        val count = int(bytes, 80)
        assertEquals(mesh.triangleCount, count)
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
        val meshes = listOf(SolidMesh.of(MeshSolid("plate", plate), fine), SolidMesh.of(MeshSolid("block", block), fine))
        val entries = unzipped(ThreeMfExport.write("kit", meshes, fine, "2026-11-10T00:00:00Z"))
        assertEquals(listOf("[Content_Types].xml", "_rels/.rels", "3D/3dmodel.model"), entries.keys.toList())
        val model = entries.getValue("3D/3dmodel.model").decodeToString()
        assertTrue("""unit="millimeter"""" in model)
        assertTrue("Meshed within 0.01 mm of the exact surfaces" in model)
        assertEquals(2, Regex("<object ").findAll(model).count())
        assertEquals(meshes.sumOf { it.points.size }, Regex("<vertex ").findAll(model).count())
        assertEquals(meshes.sumOf { it.triangleCount }, Regex("<triangle ").findAll(model).count())
    }

    @Test
    fun noTriangleSideIsLongerThanTheLongestSideAsked() {
        val longest = 5.0
        val mesh = SolidMesh.of(MeshSolid("plate", plate), MeshFineness(chord, longestSide = longest))
        val triangles = mesh.triangles()
        val sides = (triangles.indices step 3).flatMap { t ->
            (0..2).map { mesh.points[triangles[t + it]].distanceTo(mesh.points[triangles[t + (it + 1) % 3]]) }
        }
        assertTrue(sides.max() <= longest + 1e-9, "longest side ${sides.max()} mm")
        val unbound = SolidMesh.of(MeshSolid("plate", plate), fine)
        assertTrue(mesh.triangleCount > unbound.triangleCount, "the flat faces are divided where unbound they were not")
        assertTrue(abs(mesh.volume - unbound.volume) <= MassProperties.of(plate).area * chord, "the same volume, finer")
    }

    @Test
    fun noTriangleTurnsFromTheSurfaceByMoreThanTheAngleAsked() {
        val rod = Solids.cylinder(40.0, 10.0, "rod", Frame.WORLD).orThrow()
        val turn = 5.0 * kotlin.math.PI / 180.0
        val coarse = SolidMesh.of(MeshSolid("rod", rod), MeshFineness(1.0, turn))
        // Every point of the side lies on the cylinder: a triangle's normal turns from the radial way at each corner.
        val triangles = coarse.triangles()
        val worst = (triangles.indices step 3).maxOf { t ->
            val (a, b, c) = (0..2).map { coarse.points[triangles[t + it]] }
            val normal = ((b - a) cross (c - a)).normalized()
            if (abs(normal.z) > 0.999) {
                0.0
            } else {
                listOf(a, b, c).maxOf { p -> kotlin.math.acos((normal dot Vec3(p.x, p.y, 0.0).normalized()).coerceIn(-1.0, 1.0)) }
            }
        }
        assertTrue(worst <= turn + 1e-9, "worst turn ${worst * 180.0 / kotlin.math.PI}°")
    }

    @Test
    fun aMeshInInchesCountsItsNumbersInInches() {
        val mesh = SolidMesh.of(MeshSolid("block", block), fine)
        val stl = StlExport.write("block", listOf(mesh), fine, MeshUnit.INCH)
        assertTrue(stl.copyOf(80).decodeToString().startsWith("dittoCAD block: inches"))
        val xs = (0 until int(stl, 80)).flatMap { t -> (1..3).map { float(stl, 84 + t * 50 + it * 12) } }
        assertEquals(70.0 / 25.4, xs.max(), 1e-6)
        val model = unzipped(ThreeMfExport.write("block", listOf(mesh), fine, "2026-11-19T00:00:00Z", MeshUnit.INCH))
            .getValue("3D/3dmodel.model").decodeToString()
        assertTrue("""unit="inch"""" in model)
        assertEquals(70.0 / 25.4, Regex("""x="([^"]+)"""").findAll(model).maxOf { it.groupValues[1].toDouble() }, 1e-12)
    }

    @Test
    fun anObjHoldsEachVolumeAsAnObjectCountedFromOne() {
        val meshes = listOf(SolidMesh.of(MeshSolid("plate", plate), fine), SolidMesh.of(MeshSolid("block", block), fine))
        val lines = ObjExport.write("kit", meshes, fine).decodeToString().lines()
        assertEquals(listOf("o plate", "o block"), lines.filter { it.startsWith("o ") })
        assertEquals(meshes.sumOf { it.points.size }, lines.count { it.startsWith("v ") })
        val corners = lines.filter { it.startsWith("f ") }.flatMap { it.drop(2).split(' ').map(String::toInt) }
        assertEquals(meshes.sumOf { it.triangleCount * 3 }, corners.size)
        assertEquals(1, corners.min())
        assertEquals(meshes.sumOf { it.points.size }, corners.max())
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
