package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaperedCornerTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun sector(): Body {
        val section = listOf(Vec2(0.0, -2.0), Vec2(8.0, -2.0), Vec2(8.0, 4.0), Vec2(4.0, 4.0), Vec2(3.0, 0.0), Vec2(0.0, 0.0))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, PI / 2, "pocket").orThrow()
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val direction = b.position - a.position
        return Coedge(Edge(Line(a.position, direction.normalized()), 0.0, direction.length, a, b), true)
    }

    private fun flank(side: Coedge, wall: Face, name: FaceName): Face {
        val a = side.startVertex
        val b = side.endVertex
        val along = (b.position - a.position).normalized()
        val across = wall.normalAt(side.edge.midpoint) cross along
        val c = Vertex(b.position + across)
        val d = Vertex(a.position + across)
        val loop = Loop(listOf(side, line(b, c), line(c, d), line(d, a)))
        return Face(Plane(Frame(a.position, along, across)), true, listOf(loop), name)
    }

    // Keep the two end planes and continue each straight edge of the conical sector with a tangent flat.
    private fun corner(part: Body, wall: Face): Body {
        val (lines, arcs) = wall.loops.single().coedges.partition { it.edge.curve is Line }
        val flats = lines.mapIndexed { i, side -> flank(side.reversed(), wall, FaceName("flat$i")) }
        val ends = arcs.map { part.facesOn(it.edge).single { face -> face !== wall } }
        return Body(ends + flats + wall)
    }

    @Test
    fun onlyARecessBetweenTangentFlatsCarriesItsTaperToTheInsetFloor() {
        val part = sector()
        val wall = part.faces.single { it.surface is Cone }
        assertFalse(wall.forward)
        val cone = wall.surface as Cone
        val ends = wall.edges.mapNotNull { it.curve as? Circle }.map { (it.frame.origin - cone.frame.origin) dot cone.frame.z }
        val span = ends.min()..ends.max()
        fun at(height: Double, offset: Double) = Vec2(cone.radius + height * cone.slope + offset, height)
        val low = span.start
        val high = span.endInclusive
        val profile = listOf(at(low, 0.0), at(low, thickness), at(high, thickness), at(high, 0.0))
        val radial = TaperedRims(emptySet(), fit, part::facesOn)
        assertEquals(profile, radial.joined(wall, span, profile, thickness))
        val corner = corner(part, wall)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * it), "far$it").faces }
            val body = Body(corner.faces + far)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
            val moved = rims.joined(wall, span, profile, thickness)
            assertNear(at(low - thickness, thickness).x, moved[1].x)
            assertNear(low - thickness, moved[1].y)
            assertEquals(profile.last(), moved.last())
            val opened = TaperedRims(setOf(FaceName("flat0")), fit, body::facesOn)
            assertEquals(profile, opened.joined(wall, span, profile, thickness))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
