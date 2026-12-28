package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BandRounds
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BandRoundsTest {
    private val radius = 4.0
    private val width = 3.0
    private val height = 12.0
    private val angle = PI / 3

    private fun sector(weight: Double = sqrt(0.5)): Body {
        val foot = Vec2(0.0, 0.0)
        val outer = radius + width
        val path = listOf(
            Segment.LineTo(Vec2(outer + radius, 0.0)),
            Segment.LineTo(Vec2(outer + radius, height)),
            Segment.ArcTo(Vec2(outer, height + radius), Vec2(outer, height), true),
            Segment.LineTo(Vec2(radius, height + radius)),
            Segment.LineTo(Vec2(0.0, height)),
            Segment.LineTo(foot),
        )
        val profile = Profile(ProfileLoop.Path(foot, path))
        val axis = Axis2(foot, Vec2(0.0, 1.0))
        val turned = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, angle, "sector").orThrow()
        val cone = turned.faces.single { it.surface is Cone }
        val pole = Vec3.Z * height
        val arcs = cone.edges.filter { it.curve is Line }.associateWith { edge ->
            val starts = edge.startVertex.position == pole
            val rim = if (starts) edge.endVertex.position else edge.startVertex.position
            val centre = rim - Vec3.Z * radius
            val inward = (pole - centre).normalized()
            val frame = if (starts) Frame(centre, inward, Vec3.Z) else Frame(centre, Vec3.Z, inward)
            Edge(Circle(frame, radius), 0.0, PI / 2, edge.startVertex, edge.endVertex)
        }
        val horn = patch(pole, weight)
        return Body(
            turned.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { it.copy(edge = arcs[it.edge] ?: it.edge) }) }
                if (face == cone) Face(horn, false, loops, face.name) else face.withLoops(loops)
            },
        )
    }

    private fun patch(pole: Vec3, turn: Double): BSplineSurface {
        val centre = pole + Vec3.Z * radius
        val weight = cos(angle / 2)
        val rim = listOf(
            centre + Vec3.X * radius,
            centre + Vec3(radius, radius * tan(angle / 2), 0.0),
            centre + Vec3(cos(angle), sin(angle), 0.0) * radius,
        )
        val net = listOf(rim, List(3) { centre }, List(3) { pole })
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val row = listOf(1.0, weight, 1.0)
        return BSplineSurface(2, 2, knots, knots, net, listOf(row, row.map { it * turn }, row))
    }

    private fun band(stock: Body) = stock.faces.single { face ->
        face.surface is Plane && face.edges.all { abs(it.midpoint.z - height - radius) < Tolerance.DEFAULT.linear }
    }

    // Integral of (centre + x) sqrt(radius² - x²) for the circular roof on either side of the join.
    private fun roof(centre: Double, x: Double): Double {
        val rise = sqrt(radius * radius - x * x)
        return centre * (x * rise + radius * radius * asin(x / radius)) / 2 - rise * rise * rise / 3
    }

    @Test
    fun deletingTheBandContinuesBothRoundsAtAnyLocation() {
        val stock = sector()
        val picked = band(stock).name
        val half = width / 2
        val outer = radius + width
        val base = (outer + radius) * (outer + radius) * height / 2
        val innerCap = roof(radius, half) - roof(radius, -radius)
        val outerCap = roof(outer, radius) - roof(outer, -half)
        val expected = angle * (base + innerCap + outerCap)
        val fit = Tolerance.DEFAULT
        listOf(Vec3.ZERO, Vec3(50.0, 22.0, -10.0)).forEach { shift ->
            val part = Body(stock.transformed(Transform.translation(shift)).faces)
            assertTrue(BodyCheck.findings(part).isEmpty())
            val result = Heals.deleteFaces(part, setOf(picked)).orThrow()
            assertTrue(BodyCheck.findingsSince(result, listOf(part), fit).isEmpty())
            assertEquals(expected, result.properties.volume, fit.linear * radius * radius)
            val arc = result.faces.single { it.surface is BSplineSurface }.edges.maxBy { it.midpoint.z }
            assertEquals(height + sqrt(radius * radius - half * half), arc.midpoint.z - shift.z, fit.linear)
        }
    }

    @Test
    fun theSamePolesWithDifferentWeightsDoNotMakeACircle() {
        val part = sector(1.0)
        assertNull(BandRounds(part, Tolerance.DEFAULT).continued(band(part)))
    }

    @Test
    fun onlyTheTwoRimsAreFollowed() {
        val part = sector()
        val pick = band(part)
        fun reads(count: Int): Int {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (80.0 + 2.0 * i), "other$i") }
            val stock = Body(part.faces + others.flatMap { it.faces })
            var visits = 0
            val extended = BandRounds(stock, Tolerance.DEFAULT).continued(pick) { edge ->
                stock.facesOn(edge).also { visits++ }
            }
            assertNotNull(extended)
            return visits
        }
        assertEquals(2, reads(10))
        assertEquals(2, reads(1000))
    }
}
