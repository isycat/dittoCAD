package dittocad.exchange.f3d

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A Fusion design written here as Fusion writes one, its index and its objects: a root component holding two
 * occurrences of a bolt, the bolt's B-rep file, and where the design now shows the second occurrence.
 */
class F3dDesignTest {
    private class Bytes {
        val out = ArrayList<Byte>()

        fun int(v: Int) = repeat(4) { out += (v ushr (8 * it)).toByte() }

        fun long(v: Long) = repeat(8) { out += (v ushr (8 * it)).toByte() }

        fun double(v: Double) = long(v.toRawBits())

        fun ascii(s: String) {
            out += s.encodeToByteArray().toList()
        }

        fun utf16(s: String) {
            int(s.length)
            s.forEach { c ->
                out += c.code.toByte()
                out += (c.code ushr 8).toByte()
            }
        }

        fun ref(id: Int) {
            out += 1.toByte()
            int(id)
        }

        /** A 4 by 4 matrix by rows, its move in the last column. */
        fun matrix(t: Transform) {
            listOf(t.row0 to t.translation.x, t.row1 to t.translation.y, t.row2 to t.translation.z).forEach { (row, move) ->
                listOf(row.x, row.y, row.z, move).forEach(::double)
            }
            listOf(0.0, 0.0, 0.0, 1.0).forEach(::double)
        }

        fun object_(type: String, id: Int, body: Bytes.() -> Unit) {
            int(type.length)
            ascii(type)
            int(id)
            long(0)
            body()
        }
    }

    private fun meta(classes: Map<String, List<Int>>): ByteArray = Bytes().apply {
        int(6)
        ascii("Design")
        classes.forEach { (guid, ids) ->
            int(guid.length)
            ascii(guid)
            int(1)
            int("Fusion".length)
            ascii("Fusion")
            int(ids.size)
            ids.forEach { long(it.toLong()) }
        }
    }.out.toByteArray()

    private val second = Transform(Vec3.Y, -Vec3.X, Vec3.Z, Vec3(0.0, 2.0, 0.0))
    private val shown = Transform(Vec3.Y, -Vec3.X, Vec3.Z, Vec3(0.0, 5.0, 0.0))

    private fun bulk(withShown: Boolean): ByteArray = Bytes().apply {
        object_("310", 10) {
            utf16("PrismMaterial-018")
            utf16("(Unsaved)")
            ref(41)
        }
        object_("284", 11) {
            ref(10)
            ref(20)
            ref(21)
        }
        object_("272", 20) {
            ref(30)
            long(0)
            matrix(Transform(Vec3.X, Vec3.Y, Vec3.Z, Vec3(1.0, 0.0, 0.0)))
        }
        object_("272", 21) {
            ref(30)
            long(0)
            matrix(second)
        }
        object_("310", 30) {
            utf16("Bolt")
            ref(40)
        }
        object_("284", 31) { ref(30) }
        object_("322", 50) {
            utf16("BREP.a.smb")
            ref(40)
        }
        if (withShown) {
            object_("327", 60) {
                ref(30)
                ref(21)
                long(0)
                matrix(shown)
            }
        }
    }.out.toByteArray()

    private fun design(withShown: Boolean) = F3dDesign.read(
        meta(
            mapOf(
                F3dDesign.COMPONENT to listOf(10, 30),
                F3dDesign.CHILDREN to listOf(11, 31),
                F3dDesign.OCCURRENCE to listOf(20, 21),
                F3dDesign.BREP to listOf(50),
                F3dDesign.PLACED to listOf(60),
            ),
        ),
        bulk(withShown),
    )

    /** The same motion, minus zeros and all. */
    private fun assertSame(expected: Transform, actual: Transform) {
        val rows = listOf(expected.row0 to actual.row0, expected.row1 to actual.row1, expected.row2 to actual.row2)
        assertTrue((rows + (expected.translation to actual.translation)).all { (a, b) -> a.distanceTo(b) == 0.0 }, "$expected, not $actual")
    }

    @Test
    fun eachOccurrenceOfAComponentPlacesItsBodies() {
        val design = assertNotNull(design(withShown = false))
        val places = design.placements.getValue("BREP.a.smb")
        assertEquals(listOf(listOf("Bolt"), listOf("Bolt")), places.map { p -> p.path.map { it.second } })
        assertEquals(Vec3(1.0, 0.0, 0.0), places[0].placing.translation)
        assertSame(second, places[1].placing)
        assertEquals(emptySet(), design.unplaced)
    }

    @Test
    fun whereTheDesignShowsAnOccurrenceNowWins() {
        val places = assertNotNull(design(withShown = true)).placements.getValue("BREP.a.smb")
        assertSame(shown, places[1].placing)
        assertEquals(Vec3(1.0, 0.0, 0.0), places[0].placing.translation, "an occurrence shown nowhere else keeps its own")
    }
}
