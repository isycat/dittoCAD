package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Profiles turned about an axis, each against Pappus: a volume of turn × area × centroid's radius, an area of turn × length × centroid's radius. */
class RevolveTest {
    private fun polygon(vararg corners: Pair<Double, Double>) = Profile.polygon(corners.map { (x, y) -> Vec2(x, y) })

    private val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun turned(profile: Profile, angle: Double = 2 * PI): Body = Solids.revolve(profile, Frame.WORLD, yAxis, angle, "r").orThrow()

    private fun meshVolume(body: Body): Double = Tessellator(chordTolerance = 0.001).mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** Drawn within a thousandth of a millimetre of the surface, the mesh's volume is within that much of the solid's skin. */
    private fun assertMeshAgrees(body: Body) {
        val exact = checkedProperties(body)
        val mesh = meshVolume(body)
        assertTrue(abs(mesh - exact.volume) <= exact.area * 0.001, "mesh volume $mesh against ${exact.volume}")
    }

    @Test
    fun aRectangleOffTheAxisTurnsIntoATube() {
        val tube = turned(polygon(2.0 to 0.0, 5.0 to 0.0, 5.0 to 10.0, 2.0 to 10.0))
        assertSolid(tube, PI * (25.0 - 4.0) * 10.0, 2 * PI * (5.0 + 2.0) * 10.0 + 2 * PI * (25.0 - 4.0), faces = 4)
        assertMeshAgrees(tube)
    }

    @Test
    fun aRectangleOnTheAxisTurnsIntoACylinderAndATriangleIntoACone() {
        val cylinder = turned(polygon(0.0 to 0.0, 5.0 to 0.0, 5.0 to 10.0, 0.0 to 10.0))
        assertSolid(cylinder, PI * 25.0 * 10.0, 2 * PI * 5.0 * 10.0 + 2 * PI * 25.0, faces = 3)
        val cone = turned(polygon(0.0 to 0.0, 5.0 to 0.0, 0.0 to 10.0))
        assertSolid(cone, PI * 25.0 * 10.0 / 3, PI * 25.0 + PI * 5.0 * sqrt(125.0), faces = 2)
        assertTrue(cone.faces.any { it.surface is Cone })
        assertMeshAgrees(cone)
    }

    @Test
    fun aHalfDiscOnTheAxisTurnsIntoABallAndADiscOffItIntoARing() {
        val half =
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -5.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 5.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -5.0))),
                ),
            )
        val ball = turned(half)
        assertSolid(ball, 4.0 / 3 * PI * 125.0, 4 * PI * 25.0)
        assertTrue(ball.faces.all { it.surface is Sphere })
        assertMeshAgrees(ball)
        val ring = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)))
        assertSolid(ring, 2 * PI * 10.0 * PI * 9.0, 4 * PI * PI * 10.0 * 3.0, faces = 2)
        assertTrue(ring.faces.all { it.surface is Torus })
        assertMeshAgrees(ring)
    }

    @Test
    fun aTurnShortOfWholeIsClosedByTheProfileAtEitherEnd() {
        val quarter = turned(polygon(2.0 to 0.0, 5.0 to 0.0, 5.0 to 10.0, 2.0 to 10.0), PI / 2)
        assertSolid(quarter, PI * (25.0 - 4.0) * 10.0 / 4, (2 * PI * (5.0 + 2.0) * 10.0 + 2 * PI * (25.0 - 4.0)) / 4 + 2 * 30.0, faces = 6)
        assertMeshAgrees(quarter)
        val half =
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -5.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 5.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -5.0))),
                ),
            )
        val halfBall = turned(half, PI)
        assertSolid(halfBall, 2.0 / 3 * PI * 125.0, 2 * PI * 25.0 + PI * 25.0)
        assertMeshAgrees(halfBall)
    }

    @Test
    fun aProfileAcrossTheAxisIsRefused() {
        val across = Solids.revolve(polygon(-1.0 to 0.0, 5.0 to 0.0, 5.0 to 10.0, -1.0 to 10.0), Frame.WORLD, yAxis, 2 * PI, "r")
        assertEquals(FailureKind.INVALID_INPUT, assertIs<Outcome.Failed>(across).failure.kind)
    }

    /** The tube turned about a slanted axis away from the origin, on its left, keeps its volume and area. */
    @Test
    fun aProfileTurnsAboutAnyLineInItsPlaneOnEitherSide() {
        val volume = PI * (25.0 - 4.0) * 10.0
        val area = 2 * PI * (5.0 + 2.0) * 10.0 + 2 * PI * (25.0 - 4.0)
        // Mirrored: the profile on the axis's other side, x < 0, about the y axis pointing down.
        val mirrored = polygon(-2.0 to 0.0, -2.0 to 10.0, -5.0 to 10.0, -5.0 to 0.0)
        assertSolid(
            Solids.revolve(mirrored, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, -1.0)), 2 * PI, "r").orThrow(),
            volume,
            area,
            faces = 4,
        )
        // Turned through 30° and moved: the same tube about a line through (7, 3).
        val c = kotlin.math.cos(PI / 6)
        val s = kotlin.math.sin(PI / 6)
        val moved = { x: Double, y: Double -> (7.0 + x * c - y * s) to (3.0 + x * s + y * c) }
        val slanted = polygon(moved(2.0, 0.0), moved(5.0, 0.0), moved(5.0, 10.0), moved(2.0, 10.0))
        val about = Axis2(Vec2(7.0, 3.0), Vec2(-s, c))
        assertSolid(Solids.revolve(slanted, Frame.WORLD, about, 2 * PI, "r").orThrow(), volume, area, faces = 4)
    }
}
