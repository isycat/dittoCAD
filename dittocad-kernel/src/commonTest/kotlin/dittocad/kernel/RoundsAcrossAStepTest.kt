package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 5.0
private const val THIN = 3.55
private const val STEP = 20.0
private const val TOP = 50.0
private const val DEPTH = 30.0
private const val NEAR = 1e-9

/**
 * Fillets on both edges of a step, the convex one and the concave one, larger together than the step is wide: a thin
 * shaft standing on a wider one, 1.45 mm between them, both circles of the shoulder picked in one fillet. The rounds
 * run into each other across the shoulder, each touching its own wall and the other round, and leave nothing of the
 * shoulder: an S in section. Below half the step's width each is the ordinary round of its edge.
 *
 * It was refused past the step's width, each round's cut running past the other edge, and between half the width and the
 * width it left the concave round hanging over a groove under the shoulder's plane.
 */
class RoundsAcrossAStepTest {
    private val section = Profile.polygon(
        listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN, TOP), Vec2(0.0, TOP)),
    )
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val shaft = Solids.revolve(section, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
    private val bar = Solids.extrude(section, frame, DEPTH, "bar").orThrow()

    private fun between(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b)).single()

    /** The rounds of the shaft's shoulder: the convex one's torus, then the concave one's. */
    private fun rounds(made: Body): Pair<Torus, Torus> {
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(6, made.faces.size, "two ends, two walls and two rounds: nothing of the shoulder")
        val convex = made.facesCalled(FaceName("fillet[shaft.side1|shaft.side2]")).single().surface as Torus
        val concave = made.facesCalled(FaceName("fillet[shaft.side2|shaft.side3]")).single().surface as Torus
        return convex to concave
    }

    /** Each round touches its wall, they touch each other, and the circle they share lies in the shoulder's plane. */
    private fun assertAnS(made: Body, round: Double, fill: Double) {
        val (convex, concave) = rounds(made)
        assertEquals(round, convex.minor, NEAR, "the convex round's radius")
        assertEquals(fill, concave.minor, NEAR, "the concave round's radius")
        assertEquals(WIDE - round, convex.major, NEAR, "the convex round touches the wide wall")
        assertEquals(THIN + fill, concave.major, NEAR, "the concave round touches the thin wall")
        val (low, high) = convex.frame.origin.z to concave.frame.origin.z
        assertEquals(round + fill, hypot(concave.major - convex.major, high - low), NEAR, "the rounds touch each other")
        assertEquals(STEP, low + (high - low) * round / (round + fill), NEAR, "they meet in the shoulder's plane")
    }

    @Test
    fun roundsLargerThanTheStepRunIntoEachOther() {
        listOf(0.75, 1.0, 1.45, 2.0, 3.0).forEach { radius ->
            val edges = listOf(between(shaft, "shaft.side1", "shaft.side2"), between(shaft, "shaft.side2", "shaft.side3"))
            assertAnS(Blends.filletMade(shaft, edges, radius, "fillet").orThrow(), radius, radius)
            assertAnS(Blends.fillet(shaft, edges, radius, "fillet").orThrow(), radius, radius)
        }
    }

    @Test
    fun roundsOfDifferentRadiiRunIntoEachOther() {
        listOf(3.0 to 1.0, 1.0 to 3.0, 0.5 to 1.2).forEach { (round, fill) ->
            val radii = mapOf(between(shaft, "shaft.side1", "shaft.side2") to round, between(shaft, "shaft.side2", "shaft.side3") to fill)
            assertEquals(1, Blends.passingAcross(shaft, radii).size, "the rounds pass each other on the shoulder")
            assertAnS(Blends.filletEach(shaft, radii, "fillet").orThrow(), round, fill)
        }
    }

    @Test
    fun roundsWithRoomOnTheShoulderAreEachItsOwn() {
        val edges = listOf(between(shaft, "shaft.side1", "shaft.side2"), between(shaft, "shaft.side2", "shaft.side3"))
        assertEquals(emptyList(), Blends.passingAcross(shaft, edges.associateWith { 0.7 }), "side by side on the shoulder")
        val made = Blends.filletMade(shaft, edges, 0.7, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertTrue(made.facesCalled(FaceName("shaft.side2")).single().surface is Plane, "the shoulder between the rounds")
    }

    @Test
    fun roundsAcrossAStraightStepRunIntoEachOther() {
        listOf(1.0, 2.0, 3.0).forEach { radius ->
            val edges = listOf(between(bar, "bar.side1", "bar.side2"), between(bar, "bar.side2", "bar.side3"))
            val made = Blends.filletMade(bar, edges, radius, "fillet").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
            assertEquals(emptyList(), made.facesCalled(FaceName("bar.side2")), "nothing of the step's face")
            val convex = made.facesCalled(FaceName("fillet[bar.side1|bar.side2]")).single().surface as Cylinder
            val concave = made.facesCalled(FaceName("fillet[bar.side2|bar.side3]")).single().surface as Cylinder
            val apart = (concave.frame.origin - convex.frame.origin).let { it - convex.frame.z * (it dot convex.frame.z) }
            assertEquals(radius, convex.radius, NEAR, "the convex round's radius")
            assertEquals(radius, concave.radius, NEAR, "the concave round's radius")
            assertEquals(2 * radius, apart.length, NEAR, "the rounds touch each other")
            // Rounds of one radius are each the other turned about the line they share: what one takes the other adds.
            assertEquals(bar.properties.volume, made.properties.volume, NEAR * bar.properties.volume, "the volume it had")
        }
    }
}
