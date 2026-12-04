package dittocad.exchange.mesh

import dittocad.kernel.math.Vec3

/**
 * Binary STL (the de facto format, 3D Systems): one triangle soup of every volume. STL has no units and keeps 32-bit
 * floats; its 80-byte header says the unit the numbers count in and how finely the triangles were made.
 */
object StlExport {
    /** The file for [meshes] of the part [name], meshed as fine as [fineness], its numbers in [unit]. */
    fun write(name: String, meshes: List<SolidMesh>, fineness: MeshFineness, unit: MeshUnit = MeshUnit.MILLIMETRE): ByteArray {
        val count = meshes.sumOf { it.triangleCount }
        val out = ByteWriter(HEADER + Int.SIZE_BYTES + count * TRIANGLE)
        // A header must not start with "solid", which marks the ASCII form.
        val header = "dittoCAD $name: ${unit.plural}, ${fineness.said}".encodeToByteArray()
        out.put(header.copyOf(HEADER))
        out.int(count)
        val scale = 1.0 / unit.millimetres
        for (mesh in meshes) {
            // Its points read once: a mesh kept on a shelf reads them back at each ask ([MeshShelf]).
            val (points, triangles) = mesh.points to mesh.triangles()
            val corner = { at: Int -> points[triangles[at]] * scale }
            for (t in triangles.indices step CORNERS) facet(out, corner(t), corner(t + 1), corner(t + 2))
        }
        return out.bytes
    }

    /** A facet: its normal, by its winding, its corners [a], [b] and [c], and no attributes. */
    private fun facet(out: ByteWriter, a: Vec3, b: Vec3, c: Vec3) {
        val normal = ((b - a) cross (c - a)).let { if (it.length == 0.0) it else it.normalized() }
        for (v in listOf(normal, a, b, c)) {
            out.float(v.x)
            out.float(v.y)
            out.float(v.z)
        }
        out.short(0)
    }

    private const val HEADER = 80

    /** A facet's normal and three corners, as 32-bit floats, and its two-byte attribute count. */
    private const val TRIANGLE = 12 * Float.SIZE_BYTES + Short.SIZE_BYTES
}

/** A little-endian byte buffer of [size] bytes, filled in order. */
internal class ByteWriter(size: Int) {
    val bytes = ByteArray(size)
    private var at = 0

    fun put(data: ByteArray) {
        data.copyInto(bytes, at)
        at += data.size
    }

    fun int(value: Int) = little(value, Int.SIZE_BYTES)

    fun short(value: Int) = little(value, Short.SIZE_BYTES)

    private fun little(value: Int, size: Int) {
        for (k in 0 until size) bytes[at++] = (value ushr (Byte.SIZE_BITS * k)).toByte()
    }

    fun float(value: Double) = int(value.toFloat().toRawBits())
}
