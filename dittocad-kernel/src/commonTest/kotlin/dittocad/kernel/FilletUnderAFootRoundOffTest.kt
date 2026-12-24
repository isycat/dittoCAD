package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A plate's edge fillet, run over by the round of the plate's foot on a wall, taken off: the foot's round runs on over the gap. */
class FilletUnderAFootRoundOffTest {
    private val part: Body = run {
        val plate = block(Vec2(-WALL, 0.0), Vec2(LENGTH, WIDTH), HEIGHT, "plate")
        val sharp = Booleans.union(plate, block(Vec2(-WALL, -WIDTH), Vec2(0.0, WIDTH), 2 * HEIGHT, "wall")).orThrow()
        val rounded = Blends.fillet(sharp, sharp.edges.filter { it.endsAt(Vec3(LENGTH, 0.0, HEIGHT)) }, RADIUS, "edge").orThrow()
        val foot = rounded.edges.filter { edge ->
            val at = edge.midpoint
            abs(at.x) < NEAR && at.z > NEAR && at.z < HEIGHT + NEAR && at.y > -NEAR && at.y < WIDTH - NEAR
        }
        assertEquals(3, foot.size, "the foot on the top, the fillet and the front: ${foot.map { it.midpoint }}")
        Blends.fillet(rounded, foot, FOOT, "foot").orThrow()
    }

    @Test
    fun theFootsRoundRunsOnOverTheGap() {
        val fillet = part.faces.single { (it.surface as? Cylinder)?.frame?.z?.let { axis -> abs(axis.x) > 1 - NEAR } == true }
        val made = Heals.deleteFaces(part, setOf(fillet.name), alone = setOf(fillet.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(part), Tolerance.DEFAULT))
        val ball = part.faces.single { it.surface is Sphere }
        assertEquals(part.faces.map(Face::name) - fillet.name - ball.name, made.faces.map(Face::name), "the fillet and its ball go")
        assertTrue(made.vertices.any { it.position.distanceTo(tip) < Tolerance.DEFAULT.linear }, "the sharp edge ends on it over the gap")
        assertNear(filled, checkedProperties(made).volume - checkedProperties(part).volume, 1e-6, "the edge filled up to the foot's round:")
    }

    /** Where the plate's sharp edge comes out of the ball rolled round the fillet, on its far side from the wall. */
    private val tip = Vec3(FOOT + sqrt(FOOT * FOOT - (RADIUS + FOOT - sqrt(2.0) * RADIUS).let { it * it }), 0.0, HEIGHT)

    /** The edge filled from the foot's round to the ball, and what two crossed cylinders hold of the corner's cube past the ball. */
    private val filled: Double = run {
        val reach = sqrt((sqrt(2.0) - 1.0) * RADIUS)
        val slice = { root: Double ->
            val out = RADIUS + root * root
            val foot = FOOT + sqrt(FOOT * FOOT - (RADIUS + FOOT - out).let { it * it })
            (LENGTH - RADIUS - foot) * out * (PI / 2 - 2 * acos((RADIUS / out).coerceAtMost(1.0))) * 2 * root
        }
        (0 until SLICES).sumOf { slice(reach * (it + 0.5) / SLICES) } * reach / SLICES + (2.0 / 3.0 - PI / 6) * RADIUS * RADIUS * RADIUS
    }

    private fun block(from: Vec2, to: Vec2, height: Double, name: String): Body =
        Solids.extrude(Profile.polygon(listOf(from, Vec2(to.x, from.y), to, Vec2(from.x, to.y))), Frame.WORLD, height, name).orThrow()

    private fun Edge.endsAt(at: Vec3): Boolean = listOf(startVertex, endVertex).any { it.position.distanceTo(at) < NEAR }

    private companion object {
        const val WALL = 5.0
        const val LENGTH = 20.0
        const val WIDTH = 15.0
        const val HEIGHT = 10.0
        const val RADIUS = 2.0
        const val FOOT = 1.5
        const val NEAR = 1e-9
        const val SLICES = 20000
    }
}
