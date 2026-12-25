package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 40.0
private const val DEPTH = 30.0
private const val CIRCLE = 15.0
private const val HEIGHT = 20.0
private const val RADIUS = 4.0
private const val FLAT = 1e-9
private const val NEAR = 0.01

/**
 * Fillets of 4 mm on a loft from a 40 by 30 mm rectangle to a circle of radius 15 mm 20 mm above it, both centred on the
 * z axis: the circle's rim, which the loft divides in four, and the rectangle's rim. Each takes all four edges by
 * themselves, without the chain on.
 *
 * The volumes are those another modeller's fillets of the same edges take off the same solid. Its surfaces are fitted, so
 * they are held to a hundredth.
 */
class FilletOnALoftTest {
    private val loft: Body = Solids.loft(
        listOf(
            LoftSection.Planar(Profile.rectangle(WIDTH, DEPTH, Vec2(-WIDTH / 2, -DEPTH / 2)), at(0.0)),
            LoftSection.Planar(Profile.circle(CIRCLE), at(HEIGHT)),
        ),
        "loft",
    ).orThrow()

    private fun at(z: Double) = Frame(Vec3(0.0, 0.0, z), Vec3.X, Vec3.Y)

    private fun rim(z: Double): List<Edge> =
        loft.edges.filter { e -> listOf(e.start, (e.start + e.end) / 2, e.end).all { abs(e.curve.point(it).z - z) < FLAT } }

    private fun volume(body: Body) = MassProperties.of(body).volume

    private fun rounds(expected: Double, edges: List<Edge>) {
        assertEquals(4, edges.size, "the picked edges")
        val made = Blends.fillet(loft, edges, RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(loft), Tolerance.DEFAULT), "a sound solid")
        val change = volume(made) - volume(loft)
        assertTrue(abs(change - expected) < NEAR * abs(expected), "changes $change mm3, not $expected")
    }

    @Test
    fun theCirclesRimIsRounded() = rounds(-187.0248, rim(HEIGHT))

    @Test
    fun theRectanglesRimIsRounded() = rounds(-683.3113, rim(0.0))
}
