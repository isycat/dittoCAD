package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.SimplifierWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 404: after a Boolean, edges of one curve that meet at a vertex no face turns at are joined. One vertex was joined
 * per look over every face's edges, so a Boolean that left a long edge in many pieces looked over the faces as many times.
 * A block with grooves cut across its top, filled again in one union: its top's two long edges come back in pieces, two
 * a groove each. The joins are now made a pass at a time, every vertex whose edges the pass has not replaced: along a
 * run of pieces each pass joins every other vertex, so the passes grow as the pieces' logarithm, where they were one
 * a join (about 160 for 40 grooves).
 */
class EdgeJoinWorkTest {
    private fun filled(grooves: Int): Pair<Body, Long> {
        val long = 4.0 * grooves + 4.0
        val block = (0 until grooves).fold(box(long, 10.0, 10.0, name = "block")) { body, k ->
            Booleans.subtract(body, box(2.0, 12.0, 2.0, Vec3(2.0 + 4.0 * k, -1.0, 8.0), "groove$k")).orThrow()
        }
        val lid = box(long, 10.0, 2.0, Vec3(0.0, 0.0, 8.0), "lid")
        val before = SimplifierWork.passes
        val made = Booleans.union(block, lid).orThrow()
        return made to SimplifierWork.passes - before
    }

    @Test
    fun aLongEdgeInManyPiecesIsJoinedInAFewPasses() {
        val (few, fewPasses) = filled(5)
        val (many, manyPasses) = filled(40)
        assertNear(4.0 * 5 + 4.0, checkedProperties(few).volume / 100.0, 1e-12, "the block whole again:")
        assertNear(4.0 * 40 + 4.0, checkedProperties(many).volume / 100.0, 1e-12, "the block whole again:")
        assertEquals(6, many.faces.size, "a box again, its top one face and its long edges one each")
        assertTrue(fewPasses <= passesFor(5) && manyPasses <= passesFor(40), "passes: $fewPasses for 5 grooves, $manyPasses for 40")
    }

    /**
     * Each join rebuilds only the faces that use its two edges. It looked over every face's edges, so the uses looked over
     * grew as the joins times the faces; they now grow as the joins do.
     */
    @Test
    fun aJoinLooksOnlyAtTheFacesThatUseItsEdges() {
        val before = SimplifierWork.uses
        filled(5)
        val few = SimplifierWork.uses - before
        val between = SimplifierWork.uses
        filled(40)
        val many = SimplifierWork.uses - between
        assertTrue(many <= 10 * few, "edge uses looked over: $few for 5 grooves, $many for 40")
    }

    /** A run of 2·[grooves] + 1 pieces halved each pass, with a pass to find nothing left and one to spare. */
    private fun passesFor(grooves: Int): Long = ceil(log2(2.0 * grooves + 1)).toLong() + 2
}
