package dittocad.kernel

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.transformedAlike
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A body moved alike another copy is given that copy's faces' boxes, not working them out again, and they are the boxes
 * it would have worked out itself, to the last bit: each copy is the same faces and edges moved the same way. The
 * collision search moves a part's bodies again for each pair, and each copy's boxes were a sixth of its garbage.
 */
class MovedAlikeBoxesTest {
    @Test
    fun aCopyMovedAlikeHasTheBoxesItWouldWorkOut() {
        val solid = cylinder(3.0, 7.0)
        val turn = Transform.rotation(Vec3(0.3, 0.4, 0.86).normalized(), 0.7) after Transform.translation(Vec3(11.5, -2.25, 4.125))
        val like = solid.transformed(turn)
        val first = solid.transformedAlike(turn, like)
        val boxes = first.faces.map { it.bounds }
        val given = solid.transformedAlike(turn, like, boxes)
        val own = solid.transformedAlike(turn, like)
        assertEquals(own.faces.map { it.bounds }, given.faces.map { it.bounds })
        assertEquals(own.bounds, given.bounds)
    }
}
