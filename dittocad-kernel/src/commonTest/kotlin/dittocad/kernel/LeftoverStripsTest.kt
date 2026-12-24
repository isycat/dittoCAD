package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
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
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** A strip a file leaves between two fillets, offset as the piece of a fillet it is. */
class LeftoverStripsTest {
    /** A point of the fillet round the block's upright edge, [turn] round it at the height [z]. */
    private fun at(turn: Double, z: Double) = Vec3(WIDE - RADIUS + RADIUS * cos(turn), WIDE - RADIUS + RADIUS * sin(turn), z)

    /** The height of the strip's upper border, which slants across the fillet. */
    private fun upper(turn: Double) = MIDDLE + SLANT * RADIUS * sin(turn)

    /** The fillet's section between the corners [a] and [b], a circle through the point of it halfway round at [z]. */
    private fun arc(a: Vertex, b: Vertex, z: Double): Edge {
        val (ab, ac) = at(PI / 4, z) - a.position to b.position - a.position
        val normal = ab cross ac
        val centre = a.position + ((normal cross ab) * (ac dot ac) + (ac cross normal) * (ab dot ab)) / (2.0 * (normal dot normal))
        val x = (a.position - centre).normalized()
        val circle = Circle(Frame(centre, x, normal.normalized() cross x), a.position.distanceTo(centre))
        return Edge(circle, 0.0, circle.parameter(b.position), a, b)
    }

    /** The fillet between two of its sections as a B-spline, the net's middle row where the sections' tangents meet. */
    private fun spline(low: (Double) -> Double, high: (Double) -> Double): Surface {
        val corner = Vec3(WIDE, WIDE, 0.0)
        val rows = listOf(at(0.0, 0.0) to 0.0, corner to PI / 2, at(PI / 2, 0.0) to PI / 2)
        val net = rows.map { (foot, turn) -> listOf(foot + Vec3.Z * low(turn), foot + Vec3.Z * high(turn)) }
        val bend = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 1, bend, listOf(0.0, 0.0, 1.0, 1.0), net, listOf(1.0, sqrt(0.5), 1.0).map { listOf(it, it) })
    }

    /** A block with one upright edge filleted, the fillet written as a cylinder, a strip narrower than 0.01 mm and a B-spline above it. */
    private fun block(): Body {
        val section = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, WIDE), Vec2(0.0, WIDE)))
        val sharp = Solids.extrude(section, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "block").orThrow()
        val upright = sharp.edges.single { it.midpoint.distanceTo(Vec3(WIDE, WIDE, HIGH / 2)) < 1e-9 }
        val body = Blends.fillet(sharp, listOf(upright), RADIUS, "round").orThrow()
        val fillet = body.faces.single { it.surface is Cylinder }
        val uses = fillet.loops.single().coedges
        val ends = uses.filter { it.edge.curve is Circle }.map { it.edge }.sortedBy { it.midpoint.z }
        val rails = uses.filter { it.edge.curve is Line }.map { it.edge }.sortedBy { it.midpoint.y }
        val corners = rails.mapIndexed { i, rail ->
            val turn = i * PI / 2
            val (foot, top) = listOf(rail.startVertex, rail.endVertex).sortedBy { it.position.z }
            listOf(foot, Vertex(at(turn, MIDDLE - NARROW)), Vertex(at(turn, upper(turn))), top)
        }
        val low = arc(corners[0][1], corners[1][1], MIDDLE - NARROW)
        val high = arc(corners[0][2], corners[1][2], upper(PI / 4))
        val sections = listOf(ends[0], low, high, ends[1])
        val pieces = corners.map { it.zipWithNext { a, b -> Edge(Line(a.position, Vec3.Z), 0.0, a.position.distanceTo(b.position), a, b) } }
        val surfaces = listOf(fillet.surface, spline({ MIDDLE - NARROW }, ::upper), spline(::upper) { HIGH })
        val round = surfaces.mapIndexed { i, surface ->
            // Up the first rail, across, down the second and back leaves the material outside: the other way round.
            val loop = chain(corners[0][i], listOf(sections[i], pieces[1][i], sections[i + 1], pieces[0][i]))
            val middle = at(PI / 4, (sections[i].midpoint.z + sections[i + 1].midpoint.z) / 2)
            val outward = surface.normal(surface.parameters(middle)) dot (middle - at(PI / 4 + PI, middle.z)) > 0.0
            Face(surface, outward, listOf(loop), NAMES[i])
        }
        val split = rails.zip(pieces).toMap()
        val rest = body.faces.filter { it !== fillet }.map { face ->
            val loops = face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        val up = split[use.edge]?.map { Coedge(it, true) } ?: return@flatMap listOf(use)
                        if (use.startVertex.position.z < use.endVertex.position.z) up else up.asReversed().map(Coedge::reversed)
                    },
                )
            }
            Face(face.surface, face.forward, loops, face.name)
        }
        return Body(rest + round)
    }

    private fun chain(from: Vertex, edges: List<Edge>): Loop = Loop(
        edges.fold(from to emptyList<Coedge>()) { (at, uses), edge ->
            Coedge(edge, edge.startVertex === at).let { it.endVertex to uses + it }
        }.second,
    )

    /** The strip carries the fillet below it: a ring's sector from the foot of the block up to the strip's slanting border. */
    @Test
    fun aStripBetweenFilletsOffsetsTheFilletItIsAPieceOf() = listOf(BY, -BY).forEach { by ->
        val body = block()
        assertEquals(emptyList(), BodyCheck.findings(body, Tolerance.DEFAULT.over(body)))
        val made = FaceOffsets.offset(body, NAMES[1], by).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made, Tolerance.DEFAULT.over(body)))
        assertEquals(RADIUS + by, (made.faceCalled(NAMES[0])?.surface as Cylinder).radius, 1e-9)
        val section = ((RADIUS + by) * (RADIUS + by) - RADIUS * RADIUS) / 2
        assertEquals(section * (MIDDLE * PI / 2 + SLANT * RADIUS), made.properties.volume - body.properties.volume, 1e-4)
        assertEquals(body.faces.single { it.name == NAMES[2] }.surface, made.faceCalled(NAMES[2])?.surface)
        // The strip is gone, and a wall stands on each side the fillet ran on smoothly past.
        assertEquals(body.faces.size - 1 + 3, made.faces.size)
    }

    private companion object {
        const val WIDE = 10.0
        const val HIGH = 12.0
        const val RADIUS = 3.0
        const val MIDDLE = 6.0
        const val NARROW = 0.002
        const val SLANT = 0.002
        const val BY = 0.5
        val NAMES = listOf("fillet", "strip", "next").map(::FaceName)
    }
}
