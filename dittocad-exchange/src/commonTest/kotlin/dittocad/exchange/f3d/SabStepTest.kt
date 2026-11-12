package dittocad.exchange.f3d

import dittocad.exchange.mesh.Zip
import dittocad.exchange.step.StepImport
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ShapeManager binary files built here as ShapeManager writes them, record for record, in both of Fusion's forms (4- and
 * 8-byte numbers): read, written as STEP, and read back by the STEP reader as the solid they hold, in millimetres.
 */
class SabStepTest {
    /** The tokens of a SAB file, as ShapeManager's binary form tags them. */
    private class Sab(private val wide: Boolean) {
        val out = ArrayList<Byte>()

        private fun bytes(value: Long, n: Int) = repeat(n) { out += (value ushr (8 * it)).toByte() }

        private fun number(value: Long) = bytes(value, if (wide) 8 else 4)

        private fun double(value: Double) = bytes(value.toRawBits(), 8)

        fun pointer(index: Int) = out.add(0x0c).also { number(index.toLong()) }

        fun integer(value: Long) = out.add(0x04).also { number(value) }

        fun real(value: Double) = out.add(0x06).also { double(value) }

        fun logical(value: Boolean) = out.add(if (value) 0x0a else 0x0b)

        fun text(value: String) = out.add(0x07).also {
            out += value.length.toByte()
            out += value.encodeToByteArray().toList()
        }

        fun name(value: String) = out.add(0x0d).also {
            out += value.length.toByte()
            out += value.encodeToByteArray().toList()
        }

        fun part(value: String) = out.add(0x0e).also {
            out += value.length.toByte()
            out += value.encodeToByteArray().toList()
        }

        fun position(p: Vec3) = out.add(0x13).also { listOf(p.x, p.y, p.z).forEach(::double) }

        fun vector(p: Vec3) = out.add(0x14).also { listOf(p.x, p.y, p.z).forEach(::double) }

        fun end() = out.add(0x11)

        /** A record's start: its type, split at its hyphens, then no attributes, no history and no pattern. */
        fun record(type: String) {
            type.split('-').let { parts -> parts.dropLast(1).forEach(::part).also { name(parts.last()) } }
            pointer(-1)
            integer(-1)
            pointer(-1)
        }

        fun header() {
            out += (if (wide) "ASM BinaryFile8" else "ASM BinaryFile4").encodeToByteArray().toList()
            listOf(23200L, 0L, 2L, 3L).forEach(::number)
            text("Autodesk Neutron")
            text("ASM 232.3.0.65535 NT")
            text("Thu Nov 12 12:00:00 2026")
            real(10.0)
            real(1e-6)
            real(1e-10)
            name("asmheader")
            pointer(-1)
            integer(-1)
            text("232.3.0.65535")
            end()
        }

        fun close() {
            part("End")
            part("of")
            part("ASM")
            name("data")
        }
    }

    /**
     * A box of [size] centimetres from the origin as one body: records numbered as ShapeManager numbers them, the header
     * first, then the body, its lump, shell, faces, loops, coedges, edges, vertices, points, surfaces and curves.
     */
    private class Box(size: Vec3, wide: Boolean) {
        private val corners = List(CORNERS) { Vec3(size.x * (it and 1), size.y * (it shr 1 and 1), size.z * (it shr 2 and 1)) }

        /** Each face's corners anticlockwise seen from outside, and its outward normal. */
        private val faces = listOf(
            listOf(0, 2, 3, 1) to -Vec3.Z,
            listOf(4, 5, 7, 6) to Vec3.Z,
            listOf(0, 1, 5, 4) to -Vec3.Y,
            listOf(2, 6, 7, 3) to Vec3.Y,
            listOf(0, 4, 6, 2) to -Vec3.X,
            listOf(1, 3, 7, 5) to Vec3.X,
        )

        /** Each face's coedges: the face, and the corners each runs from and to. */
        private val uses = faces.flatMapIndexed { f, (loop, _) -> loop.indices.map { k -> Triple(f, loop[k], loop[(k + 1) % SIDES]) } }
        private val edges = uses.map { (_, a, b) -> minOf(a, b) to maxOf(a, b) }.distinct()
        private val face0 = 4
        private val loop0 = face0 + faces.size
        private val coedge0 = loop0 + faces.size
        private val edge0 = coedge0 + uses.size
        private val vertex0 = edge0 + edges.size
        private val point0 = vertex0 + corners.size
        private val plane0 = point0 + corners.size
        private val line0 = plane0 + faces.size
        private val sab = Sab(wide)

        val bytes: ByteArray = run {
            sab.header()
            sab.record("body").also { listOf(2, -1, -1).forEach(sab::pointer) }.also { sab.end() }
            sab.record("lump").also { listOf(-1, 3, 1).forEach(sab::pointer) }.also { sab.end() }
            sab.record("shell").also { listOf(-1, -1, face0, -1, 2).forEach(sab::pointer) }.also { sab.end() }
            faces.indices.forEach(::face)
            faces.indices.forEach(::loop)
            uses.indices.forEach(::coedge)
            edges.indices.forEach(::edge)
            corners.indices.forEach(::vertex)
            corners.forEach { p -> sab.record("point").also { sab.position(p) }.also { sab.end() } }
            faces.forEach(::plane)
            edges.forEach(::line)
            sab.close()
            sab.out.toByteArray()
        }

        private fun face(f: Int) {
            sab.record("face")
            listOf(if (f < faces.lastIndex) face0 + f + 1 else -1, loop0 + f, 3, -1, plane0 + f).forEach(sab::pointer)
            sab.logical(false)
            sab.logical(false)
            sab.end()
        }

        private fun loop(f: Int) {
            sab.record("loop")
            listOf(-1, coedge0 + SIDES * f, face0 + f).forEach(sab::pointer)
            sab.end()
        }

        private fun coedge(n: Int) {
            val (f, from, to) = uses[n]
            val k = n % SIDES
            val partner = uses.indexOfFirst { (_, a, b) -> a == to && b == from }
            sab.record("coedge")
            val around = listOf(coedge0 + SIDES * f + (k + 1) % SIDES, coedge0 + SIDES * f + (k + SIDES - 1) % SIDES)
            (around + listOf(coedge0 + partner, edge0 + edges.indexOf(minOf(from, to) to maxOf(from, to)))).forEach(sab::pointer)
            sab.logical(from > to)
            sab.pointer(loop0 + f)
            sab.integer(0)
            sab.pointer(-1)
            sab.end()
        }

        private fun edge(e: Int) {
            val (a, b) = edges[e]
            sab.record("edge")
            sab.pointer(vertex0 + a)
            sab.real(0.0)
            sab.pointer(vertex0 + b)
            sab.real(corners[a].distanceTo(corners[b]))
            sab.pointer(coedge0 + uses.indexOfFirst { (_, x, y) -> minOf(x, y) == a && maxOf(x, y) == b })
            sab.pointer(line0 + e)
            sab.logical(false)
            sab.text("convex")
            sab.end()
        }

        private fun vertex(v: Int) {
            sab.record("vertex")
            sab.pointer(edge0 + edges.indexOfFirst { it.first == v || it.second == v })
            sab.integer(0)
            sab.pointer(point0 + v)
            sab.end()
        }

        private fun plane(face: Pair<List<Int>, Vec3>) {
            val (loop, normal) = face
            sab.record("plane-surface")
            sab.position(corners[loop[0]])
            sab.vector(normal)
            sab.vector((corners[loop[1]] - corners[loop[0]]).normalized())
            sab.logical(false)
            sab.end()
        }

        private fun line(edge: Pair<Int, Int>) {
            val (a, b) = edge
            sab.record("straight-curve")
            sab.position(corners[a])
            sab.vector((corners[b] - corners[a]).normalized())
            sab.logical(false)
            sab.logical(false)
            sab.end()
        }

        private companion object {
            const val CORNERS = 8
            const val SIDES = 4
        }
    }

    private fun box(size: Vec3, wide: Boolean): ByteArray = Box(size, wide).bytes

    private fun readsAsTheBox(bytes: ByteArray) {
        val file = SabFile.read(bytes)
        assertEquals("body", file.records[1].type)
        val solids = SabStep.solids(file, "block")
        assertEquals(listOf("block"), solids.solids.map { it.name })
        assertEquals(0, solids.sheets)
        assertEquals(emptyList(), solids.losses)
        val read = StepImport.read(solids.solids.single().step).single()
        assertEquals(emptyList(), read.findings.map { it.message })
        assertEquals(6, read.body.faces.size)
        assertEquals(12, read.body.edges.size)
        val volume = MassProperties.of(read.body).volume
        assertTrue(abs(volume - 2.0 * 3.0 * 4.0 * 1000.0) < 1e-6, "a box of 20 x 30 x 40 mm: $volume mm³")
    }

    @Test
    fun aBoxOfFourByteNumbersReadsAsItsSolid() = readsAsTheBox(box(Vec3(2.0, 3.0, 4.0), wide = false))

    @Test
    fun aBoxOfEightByteNumbersReadsAsItsSolid() = readsAsTheBox(box(Vec3(2.0, 3.0, 4.0), wide = true))

    @Test
    fun anArchiveGivesItsBodiesAndSaysWhatItLeftOut() {
        val archive = Zip.stored(
            listOf(
                "Manifest.dat" to ByteArray(4),
                "FusionAssetName[Active]/Breps.BlobParts/BREP.0.smbh" to box(Vec3(2.0, 3.0, 4.0), wide = true),
            ),
        )
        val read = F3dArchive.read(archive, "Bracket")
        assertEquals(listOf("Bracket"), read.solids.map { it.name })
        assertEquals(listOf(F3dArchive.NOT_READ), read.losses)
    }
}
