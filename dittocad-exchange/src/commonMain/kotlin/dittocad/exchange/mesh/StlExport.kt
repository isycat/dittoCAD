package dittocad.exchange.mesh

import dittocad.kernel.math.Vec3

/**
 * Binary STL (the de facto format, 3D Systems): one triangle soup of every volume. STL has no units and keeps 32-bit
 * floats; its 80-byte header says the file is in millimetres and how close the triangles come to the exact surfaces.
 */
object StlExport {
    /** The file for [meshes] of the part [name], meshed within [chord] millimetres. */
    fun write(name: String, meshes: List<SolidMesh>, chord: Double): ByteArray {
        val count = meshes.sumOf { it.triangles.size / CORNERS }
        val out = ByteWriter(HEADER + Int.SIZE_BYTES + count * TRIANGLE)
        // A header must not start with "solid", which marks the ASCII form.
        val header = "dittoCAD $name: millimetres, within $chord mm of the exact surfaces".encodeToByteArray()
        out.put(header.copyOf(HEADER))
        out.int(count)
        for (mesh in meshes) {
            val corner = { at: Int -> mesh.points[mesh.triangles[at]] }
            for (t in mesh.triangles.indices step CORNERS) facet(out, corner(t), corner(t + 1), corner(t + 2))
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
    private const val CORNERS = 3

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
