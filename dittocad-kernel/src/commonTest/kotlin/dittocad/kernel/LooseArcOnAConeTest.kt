package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Where a slanted plane cuts a cone, a file may write the edge as an arc through its ends and middle: it lies on the cone
 * at those three points and strays from it between, once each side of the middle. The solid holds it as loose as it
 * strays there, not as little as at the three points (the RC buggy's shock spring seat: arcs 5.6 µm off its end cone
 * between, 0.14 µm at the three, and every chamfer of its teeth refused where a cut crossed one).
 */
class LooseArcOnAConeTest {
    @Test
    fun anArcThroughAConicsEndsAndMiddleIsHeldAsLooseAsItStraysBetween() {
        val cut = slanted()
        val cone = cut.faces.single { it.surface is Cone }
        val edge = cone.edges.filter { e ->
            cut.facesOn(e).any {
                it.surface is Plane &&
                    abs((it.surface as Plane).frame.z.y) < 1.0 - TILT_FLOOR
            }
        }
            .maxBy { it.curve.point(it.start).distanceTo(it.curve.point(it.end)) }
        val arc = arcThrough(edge)
        val body = rewritten(cut, edge, arc)
        val written = body.edges.single { it.curve === arc.curve }
        val strays = (0..GAUGES).map {
            arc.start + (arc.end - arc.start) * it / GAUGES
        }.maxOf { abs(cone.surface.signedDistance(arc.curve.point(it))) }
        val atThree = listOf(arc.start, (arc.start + arc.end) / 2, arc.end).maxOf { abs(cone.surface.signedDistance(arc.curve.point(it))) }
        assertTrue(strays > atThree * BETWEEN, "the arc strays between its three points: $strays there, $atThree at them")
        val held = assertNotNull(body.looseness[written], "the arc is loose")
        assertTrue(held >= strays * (1 - ROUNDING), "held as loose as it strays: $held for $strays")
    }

    /** A cone 10 high, 10 to 5 in radius, cut by a plane slanted across its side. */
    private fun slanted(): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(5.0, 10.0), Vec2(0.0, 10.0))
        val path = ProfileLoop.Path(outline.first(), outline.drop(1).plus(outline.first()).map { Segment.LineTo(it) })
        val cone = Solids.revolve(Profile(path), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "c").orThrow()
        // The plane x + y = 12, the box past it reaching well beyond the cone every other way.
        val tilt = Vec3(1.0, 1.0, 0.0).normalized()
        val along = Vec3(-1.0, 1.0, 0.0).normalized()
        val corner = Vec3(12.0, 0.0, -20.0) - along * 30.0
        val box = Solids.box(Vec3(40.0, 60.0, 40.0), "b", Frame(corner, tilt, along)).orThrow()
        return Booleans.subtract(cone, box).orThrow()
    }

    /** The arc through [edge]'s ends and middle, as a file writes it, from start to end. */
    private fun arcThrough(edge: Edge): Edge {
        val (a, b, c) = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(edge.curve::point)
        val (ab, ac) = (b - a) to (c - a)
        val normal = ab cross ac
        val centre = a + ((normal cross ab) * (ac dot ac) + (ac cross normal) * (ab dot ab)) * (1.0 / (2 * (normal dot normal)))
        val x = (a - centre).normalized()
        val z = normal.normalized()
        val circle = Circle(Frame(centre, x, z cross x), a.distanceTo(centre))
        val end = (c - centre).let { atan2(it dot circle.frame.y, it dot x) }.let { if (it < 0) it + 2 * PI else it }
        return Edge(circle, 0.0, end, edge.startVertex, edge.endVertex)
    }

    /** [body] with [edge] written as [arc]. */
    private fun rewritten(body: Body, edge: Edge, arc: Edge): Body = Body(
        body.faces.map { face ->
            Face(
                face.surface,
                face.forward,
                face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === edge) Coedge(arc, it.forward) else it }) },
                face.name,
            )
        },
    )

    private companion object {
        /** How finely the test gauges the arc along it, to know how far it strays. */
        const val GAUGES = 2000

        /** How much further off than at its three points the arc must stray between for the test to say anything. */
        const val BETWEEN = 10.0

        /** How near the stray held is to the one gauged finely: the search's rounding. */
        const val ROUNDING = 1e-2

        /** How far from square to the axis a plane is to be the slanted one. */
        const val TILT_FLOOR = 1e-6
    }
}
