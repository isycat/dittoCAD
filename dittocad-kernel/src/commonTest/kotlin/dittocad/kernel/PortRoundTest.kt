package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.PortRoll
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.portCandidates
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PortRoundTest {
    private val radius = 0.2
    private val thickness = 0.1
    private val base = 8.0
    private val distance = 1.0
    private val first = 10.3
    private val last = 10.7
    private val near = Vec3(distance, 10.5, 2.0)
    private val tolerance = Tolerance.DEFAULT
    private val block = Solids.box(Vec3(distance - radius, 12.0, 5.0), "side").orThrow()
    private val side = block.faces.single { it.normalAt(near).distanceTo(Vec3.X) < tolerance.angular }
    private val taper = run {
        val zero = Vec2(0.0, 0.0)
        val profile = Profile.polygon(listOf(zero, Vec2(base, 0.0), Vec2(base + 5.0, 5.0), Vec2(0.0, 5.0)))
        val axis = Axis2(zero, Vec2(0.0, 1.0))
        Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), axis, 2 * PI, "cone").orThrow().faces.single { it.surface is Cone }
    }
    private val roll = PortRoll(side, taper, radius, radius + thickness, near, listOf(first, last))

    // Two exact rational circular sections, joined linearly along the flaring wall.
    private fun written(): BSplineSurface {
        fun arc(s: Double): Pair<List<Vec3>, Double> {
            val rho = hypot(s, distance)
            val centre = Vec3(distance, s, rho - base - radius * sqrt(2.0))
            val m = Vec3(distance, s, -rho).normalized()
            val n = Vec3.X
            val d = 1 + (m dot n)
            val section = listOf(n, (m + n) / d, m).map { centre - it * radius }
            return section to sqrt(d / 2)
        }
        val sections = listOf(arc(10.0), arc(11.0))
        val net = (0..2).map { i -> sections.map { it.first[i] } }
        val weights = (0..2).map { i -> sections.map { if (i == 1) it.second else 1.0 } }
        return BSplineSurface(2, 1, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), net, weights)
    }

    @Test
    fun bothBoreCutsStayOnTheWrittenOffset() {
        val spline = written()
        assertTrue(roll.spans(tolerance))
        assertTrue(roll.fits(spline))
        val offset = OffsetSurface(spline, thickness)
        listOf(first, last).forEach { r ->
            val bore = Cylinder(Frame.WORLD, r)
            val seam = roll.section(bore, offset) as IntersectionCurve
            assertSame(offset, seam.first)
            val middle = seam.point((seam.knots.first() + seam.knots.last()) / 2)
            assertEquals(0.0, bore.signedDistance(middle), tolerance.linear)
            assertEquals(0.0, offset.signedDistance(middle), tolerance.linear)
            val wallEdge = roll.touching(side, r)
            val coneEdge = roll.touching(taper, r)
            assertEquals(distance - radius - thickness, wallEdge.x, tolerance.linear)
            assertEquals(r - base + thickness * sqrt(2.0), coneEdge.z, tolerance.linear)
            assertEquals(0.0, bore.signedDistance(wallEdge), tolerance.linear)
            assertEquals(0.0, bore.signedDistance(coneEdge), tolerance.linear)
        }
    }

    private fun visits(count: Int): Int {
        val distant = List(count) { i ->
            val frame = Frame.WORLD.copy(origin = Vec3(2.0 * (i + 1), 0.0, 0.0))
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow()
        }
        val assembly = Body(block.faces + distant.flatMap { it.faces })
        val failure = Failure(FailureKind.UNSUPPORTED_GEOMETRY, "offset misses corner", listOf(near - Vec3.X * radius))
        val read = assembly.portCandidates(failure, tolerance)
        assertSame(side, read.single())
        return read.size
    }

    @Test
    fun onlyTheSideAtTheMissIsRead() {
        assertEquals(visits(10), visits(1000))
    }
}
