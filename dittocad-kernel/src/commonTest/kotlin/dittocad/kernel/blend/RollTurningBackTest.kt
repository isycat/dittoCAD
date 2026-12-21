package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.box
import dittocad.kernel.cylinder
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val FLOOR = 20.0
private const val WALL = 3.0
private const val RADIUS = 3.0

/**
 * A ball rolled over the top of a wall standing on a round floor that falls away beneath it: halfway along, the rim is
 * the radius above the floor, but towards its ends more than twice that, where no ball touches the floor and passes
 * through it. The ball's path turns back before then: a blend whose balls run past that turn folds over itself and is
 * refused, one along the path one way is kept.
 */
class RollTurningBackTest {
    // A floor round the x axis, its top at z = 0 along y = 0, and a wall 3 high on it for x from -10 to 0.
    private val body = Booleans.union(
        cylinder(FLOOR, 30.0, Frame.fromZ(Vec3(-10.0, 0.0, -FLOOR), Vec3.X, Vec3.Y), "floor"),
        box(10.0, 30.0, FLOOR + WALL, Vec3(-10.0, -15.0, -FLOOR), "wall"),
    ).orThrow()

    private val floor = body.faces.single { it.surface is Cylinder }
    private val wall = body.faces.single { face -> face.isPlaneThrough(Vec3.X, Vec3.ZERO) }
    private val top = body.faces.single { face -> face.isPlaneThrough(Vec3.Z, Vec3(0.0, 0.0, WALL)) }
    private val foot = body.edges.single { meets(it, floor, wall) }
    private val rim = body.edges.single { meets(it, top, wall) }
    private val roll = OverRoll(foot, body.usesOf.getValue(foot), Over(floor, wall, rim), RADIUS, Tolerance.DEFAULT)

    @Test
    fun aRollAlongItsPathOneWayIsKept() {
        roll.requireFollowsRim(roll.surfaceOver(listOf(centre(-ALONG, 1.0), centre(ALONG, 1.0))))
    }

    @Test
    fun aRollWhosePathTurnsBackIsRefused() {
        // From the near side at y = -5 round the path's turn near y = 11.4 and back to the wall's side at y = 5.
        val surface = roll.surfaceOver(listOf(centre(-ALONG, 1.0), centre(ALONG, -1.0)))
        val refused = assertFailsWith<FailureException> { roll.requireFollowsRim(surface) }
        assertTrue("its path turns back" in refused.failure.message, refused.failure.message)
    }

    // The ball's centre a radius from the rim at y and from the floor: (x, y, z) with y² + (z + 20)² = 23², x² + (z - 3)² = 9.
    private fun centre(y: Double, side: Double): Vec3 {
        val z = sqrt((FLOOR + RADIUS).pow(2) - y * y) - FLOOR
        val near = Vec3(side * sqrt(RADIUS * RADIUS - (z - WALL).pow(2)), y, z)
        return roll.path.point(roll.path.parameter(near)).also { assertTrue(it.distanceTo(near) < 1e-6, "on the path: $it") }
    }

    private fun meets(edge: Edge, a: Face, b: Face) = body.usesOf.getValue(edge).map { it.first }.let { a in it && b in it }

    private fun Face.isPlaneThrough(normal: Vec3, point: Vec3) =
        (surface as? Plane)?.let { abs(it.frame.z dot normal) > 0.5 && abs(it.signedDistance(point)) < 1e-9 } == true

    private companion object {
        const val ALONG = 5.0
    }
}
