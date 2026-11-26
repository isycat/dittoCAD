package dittocad.kernel.topology

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where a point lies in a face is found by the edges near it and across its scan, never by weighing them all. */
class FaceLocateWorkTest {
    /** The top of a plate with [side] by [side] round holes, and the edges weighed to place points between and in them. */
    private fun weighed(side: Int): Pair<Long, List<Containment>> {
        val plate = Profile(
            Profile.rectangle(PITCH * side, PITCH * side).outer,
            (0 until side * side).map {
                ProfileLoop.Round(Vec2(PITCH * (it % side) + PITCH / 2, PITCH * (it / side) + PITCH / 2), RADIUS)
            },
        )
        val body = Solids.extrude(plate, Frame.WORLD, 1.0, "plate").orThrow()
        val top = body.faces.single { (it.surface as? Plane)?.let { plane -> plane.frame.origin.z > 0.5 } == true }
        // Beside the first hole, in it, on its rim and past the plate's end: the same whatever the holes beyond.
        val points = listOf(
            Vec3(1.0, 1.0, 1.0),
            Vec3(PITCH / 2, PITCH / 2, 1.0),
            Vec3(PITCH / 2 + RADIUS, PITCH / 2, 1.0),
            Vec3(-1.0, 1.0, 1.0),
        )
        top.edgeTree
        val before = EdgesWeighed.count
        val found = points.map { top.locate(it, Tolerance.DEFAULT) }
        return EdgesWeighed.count - before to found
    }

    @Test
    fun aPointIsPlacedByTheEdgesAcrossItsScanNotByEveryEdgeOfTheFace() {
        val (few, many) = weighed(FEW) to weighed(MANY)
        assertEquals(listOf(Containment.INSIDE, Containment.OUTSIDE, Containment.BOUNDARY, Containment.OUTSIDE), few.second)
        assertEquals(few.second, many.second)
        // A scan crosses one row of holes, so the rims weighed grow with a side of the grid, never with its holes: a
        // hundred times the holes, ten times the side, weighs no more than ten times the edges (once the plate's own
        // sides are counted in with the few).
        assertTrue(
            many.first <= few.first * MANY / FEW,
            "${many.first} edges weighed among ${MANY * MANY} holes, ${few.first} among ${FEW * FEW}",
        )
    }

    private companion object {
        const val PITCH = 10.0
        const val RADIUS = 2.0
        const val FEW = 3
        const val MANY = 30
    }
}
