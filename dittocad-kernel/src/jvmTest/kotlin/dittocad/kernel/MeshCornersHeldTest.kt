package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.mesh.MeshCorners
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face mesh keeps its triangles' corners in two bytes each where every index fits in them, as every face of a
 * display mesh's does: four-byte indices held 14 MB of the RC buggy's at rest (2026-12-03). A face of more points keeps
 * four, and reads the same.
 */
class MeshCornersHeldTest {
    @Test
    fun aFaceMeshKeepsTwoBytesACorner() {
        val ball = Solids.cylinder(10.0, 20.0, "drum", Frame.WORLD).orThrow()
        val faces = Tessellator(CHORD).mesh(ball).orThrow().faces
        val corners = faces.sumOf { it.triangles.size }
        val bytes = faces.sumOf { bytesHeld(it.triangles) }
        assertTrue(corners > 0, "meshed")
        assertEquals(corners * Char.SIZE_BYTES.toLong(), bytes, "two bytes a corner")
    }

    @Test
    fun cornersPastTwoBytesAreKeptWholeAndReadAlike() {
        val many = IntArray(Char.MAX_VALUE.code + 4) { it }
        val kept = MeshCorners.of(many)
        assertEquals(many.size * Int.SIZE_BYTES.toLong(), bytesHeld(kept), "four bytes a corner")
        assertContentEquals(many, kept.toIntArray())
        assertEquals(Char.MAX_VALUE.code + 1, kept[Char.MAX_VALUE.code + 1])
        val few = intArrayOf(0, Char.MAX_VALUE.code, 2)
        assertContentEquals(few, MeshCorners.of(few).toIntArray(), "the largest two-byte index read back")
    }

    // The bytes of the arrays [corners] keeps.
    private fun bytesHeld(corners: MeshCorners): Long = MeshCorners::class.java.declaredFields.sumOf { field ->
        field.isAccessible = true
        when (val held = field.get(corners)) {
            is CharArray -> held.size.toLong() * Char.SIZE_BYTES
            is IntArray -> held.size.toLong() * Int.SIZE_BYTES
            else -> 0L
        }
    }

    private companion object {
        const val CHORD = 0.001
    }
}
