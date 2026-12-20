package dittocad.kernel

import dittocad.kernel.boolean.BoundaryChanges
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.construct.FaceVanishing
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.edgesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BoundaryChangesTest {
    @Test
    fun onlyNewEdgesAndTheirNearbyPredecessorsAreCompared() {
        val original = box(2.0, 3.0, 4.0)
        val extended = box(2.0, 3.0, 5.0)
        val picked = original.faces.maxBy { it.bounds.center.z }
        val tolerance = Tolerance.DEFAULT
        val corners = original.vertices.map { it.position }
        val middles = original.edges.map { it.midpoint }
        val added = extended.vertices.map { it.position }.filter { p -> corners.none { it.distanceTo(p) <= tolerance.linear } } +
            extended.edges.map { it.midpoint }.filter { p -> middles.none { it.distanceTo(p) <= tolerance.linear } }
        val expected = added.map { (it - picked.bounds.center) dot picked.normalAt(picked.bounds.center) }.sorted()
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val before = Body(original.faces + far)
            val changes = BoundaryChanges(before)
            Simplifier(tolerance).run(extended.faces + far, changes)
            var candidates = 0
            val found = FaceVanishing.added(before, changes.edges, picked, tolerance) { box, margin ->
                before.edgesMeeting(box, margin).also { candidates += it.size }
            }
            assertEquals(expected, found.sorted())
            assertTrue(candidates > 0)
            changes.edges.size to candidates
        }
        assertEquals(counts.first(), counts.last())
    }
}
