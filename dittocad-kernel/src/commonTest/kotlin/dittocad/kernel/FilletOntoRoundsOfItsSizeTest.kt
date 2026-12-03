package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block with a round hole through its top and its side wall cut across the hole, the wall rounded where it meets the
 * top and where it meets the hole, both at one radius: the corner of the top, the hole and the wall, as a drill holder's
 * clamp has four times. A fillet round the hole's rim at the rounds' own radius runs on along the edges the rounds leave
 * there: its ball is held where it touches the top, the hole and the wall at once, the rounds end on it, and the sphere
 * it is closes the corner, the same solid as all three edges filleted at once.
 */
class FilletOntoRoundsOfItsSizeTest {
    @Test
    fun aRimFilletAsLargeAsTheRoundsBesideItClosesTheCornerWithItsBall() {
        val made = heldAtBothCorners(0.0)
        val corner = Vec3(-sqrt(HOLE * HOLE - SLOT * SLOT), -SLOT, HEIGHT)
        val centre = balls(made).map { (it.surface as Sphere).frame.origin }.minBy { it.distanceTo(corner) }
        assertEquals(HOLE + ROUND, sqrt(centre.x * centre.x + centre.y * centre.y), NEAR, "the ball a radius from the hole")
        assertEquals(-SLOT - ROUND, centre.y, NEAR, "the ball a radius from the wall")
        assertEquals(HEIGHT - ROUND, centre.z, NEAR, "the ball a radius under the top")
    }

    /** The same under a sloping top, whose edge round the hole is no circle: the rim's ball is rolled, not swept round an axis. */
    @Test
    fun underASlopingTopTheRolledRimEndsOnTheHeldBall() {
        heldAtBothCorners(SLOPE)
    }

    /** The rim chain filleted on the rounded block, sound, the same solid as from sharp, a ball at each corner. */
    private fun heldAtBothCorners(slope: Double): Body {
        val rounded = sharp(slope).let { Blends.fillet(it, wallEdges(it), ROUND, "r").orThrow() }
        val chain = rimChain(rounded)
        val rounds = rounded.faces.filter { (it.surface as? Cylinder)?.radius == ROUND }
        assertEquals(4, rounds.size, "the wall's four rounds")
        assertEquals(
            4,
            chain.count { edge -> rounded.facesOn(edge).any { it in rounds } },
            "at each corner the rim runs on along a round and the hole, then between the two rounds",
        )
        val made = Blends.fillet(rounded, chain, ROUND, "f").orThrow()
        val volume = checkedProperties(made).volume
        val atOnce = checkedProperties(sharp(slope).let { Blends.fillet(it, cornerEdges(it), ROUND, "f") }.orThrow()).volume
        assertEquals(atOnce, volume, VOLUME * atOnce, "the same solid as all three edges filleted at once")
        assertEquals(2, balls(made).size, "a ball closes each corner")
        assertTrue(rounds.all { round -> made.faces.any { it.name == round.name } }, "the rounds keep their names")
        return made
    }

    private fun balls(body: Body): List<Face> = body.faces.filter {
        (it.surface as? Sphere)?.radius?.let { r -> abs(r - ROUND) <= NEAR } ==
            true
    }

    /** The block, its wall at y = -[SLOT] across the hole, its top falling [slope] radians towards +x about the hole's axis. */
    private fun sharp(slope: Double): Body {
        val block = box(2 * HALF, HALF - SLOT, 2 * HEIGHT, Vec3(-HALF, -HALF, 0.0), "block")
        val above = box(4 * HALF, 4 * HALF, 2 * HEIGHT, Vec3(-2 * HALF, -2 * HALF, HEIGHT), "above")
            .transformed(Transform.rotation(Vec3.Y, slope, Vec3(0.0, 0.0, HEIGHT)))
        val hole = cylinder(HOLE, 3 * HEIGHT, Frame(Vec3(0.0, 0.0, -HEIGHT / 2), Vec3.X, Vec3.Y), "hole")
        return Booleans.subtract(Booleans.subtract(block, above).orThrow(), hole).orThrow()
    }

    /** The edges where the wall meets the top and where it meets the hole. */
    private fun wallEdges(body: Body): List<Edge> = body.edges.filter { edge ->
        val faces = body.facesOn(edge)
        faces.any { it.isWall() } && faces.any { it.isTop() || it.surface is Cylinder }
    }

    /** The top's edge round the hole, and both of the wall's. */
    private fun cornerEdges(body: Body): List<Edge> = wallEdges(body) + body.edges.filter { edge ->
        body.facesOn(edge).let { faces -> faces.any { it.isTop() } && faces.any { it.surface is Cylinder } }
    }

    /** The hole's rim and the edges it runs on into along the rounds, as "Select tangent edges" picks them. */
    private fun rimChain(body: Body): List<Edge> {
        val rim = body.edges.single { edge ->
            body.facesOn(edge).let { faces -> faces.any { it.isTop() } && faces.any { (it.surface as? Cylinder)?.radius == HOLE } }
        }
        return Blends.tangentEdges(body, listOf(rim))
    }

    private fun Face.isWall() = (surface as? Plane)?.let { abs(it.frame.z.y) == 1.0 && bounds.min.y >= -SLOT - NEAR } == true

    private fun Face.isTop() = (surface as? Plane)?.let { abs(it.frame.z.z) > abs(it.frame.z.x) && bounds.min.z >= HEIGHT / 2 } == true

    private companion object {
        const val HALF = 40.0
        const val SLOT = 3.0
        const val HEIGHT = 15.0
        const val HOLE = 22.0
        const val ROUND = 0.7
        const val SLOPE = 0.05
        const val NEAR = 1e-7
        const val VOLUME = 1e-9
    }
}
